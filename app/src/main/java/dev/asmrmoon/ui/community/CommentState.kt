package dev.asmrmoon.ui.community

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.data.repository.Discussion
import dev.asmrmoon.domain.ReplyPage
import dev.asmrmoon.model.Comment
import dev.asmrmoon.model.CommentOrder
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException

/** 一个父评论的展开状态与分页互相独立。收起只改变可见性，已发出的读取仍可供再展开复用。 */
internal data class Branch(
    val page: ReplyPage,
    val expanded: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

/** 页面和账号共同限定一份阅读状态。所有可见数据只在界面协程中更新，离开页面即取消请求。 */
internal class CommentState(
    private val chat: CommentRepository,
    val path: String,
    private val scope: CoroutineScope,
) {
    val scroll = LazyListState()
    var session by mutableStateOf<Discussion?>(null)
    var order by mutableStateOf(CommentOrder.NEWEST)
        private set
    var roots by mutableStateOf<List<Comment>>(emptyList())
        private set
    val branches = mutableStateMapOf<Long, Branch>()
    var next by mutableStateOf<String?>(null)
        private set
    var failedPage by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var generation = 0
    private val seen = mutableSetOf<String>()
    private val renewal = Mutex()

    /** 只合并换票，楼层读取可以并行。过期票据只对幂等读取重试一次。 */
    private suspend fun active(version: Int, refresh: Boolean = false, previous: Discussion? = null): Discussion =
        renewal.withLock {
            if (version != generation) throw CancellationException()
            val current = session
            if (current != null && current.valid() && (!refresh || previous != null && current !== previous)) {
                return@withLock current
            }
            val result = chat.discussion(path, force = refresh || current != null)
            if (version != generation) throw CancellationException()
            session = result
            result
        }

    private suspend fun <T> read(version: Int, refresh: Boolean = false, block: suspend (Discussion) -> T): T {
        val current = active(version, refresh)
        return try {
            block(current)
        } catch (e: Exception) {
            val status = (e as? SiteError)?.status ?: (e as? HttpException)?.code()
            if (status != 401) throw e
            block(active(version, refresh = true, previous = current))
        }
    }

    /** 只在屏蔽等确实改变可见范围时丢弃旧数据。 */
    fun reset() {
        generation++
        roots = emptyList()
        next = null
        branches.clear()
        loading = false
        session = null
        load(refresh = true)
    }

    /** 1、排序替换主楼。手动刷新保留旧画面至成功，翻页失败保留原游标。 */
    fun load(sort: CommentOrder = order, refresh: Boolean = false, more: Boolean = false) {
        if (loading && sort == order || more && next == null) return
        val cursor = if (more) next else null
        if (sort != order || refresh) {
            generation++
            branches.entries.toList().forEach { (id, branch) ->
                if (branch.loading) branches[id] = branch.copy(loading = false)
            }
        }
        if (sort != order) {
            order = sort
            roots = emptyList()
            next = null
            branches.clear()
            scroll.requestScrollToItem(0)
        }
        loading = true
        error = null
        failedPage = more
        val version = generation
        scope.launch {
            try {
                val result = read(version, refresh) { it.list(null, cursor, sort) }
                if (version != generation) return@launch
                if (cursor == null) {
                    seen.clear()
                    branches.clear()
                } else seen.add(cursor)
                val old = if (cursor == null) emptyList() else roots
                val incoming = result.items.orEmpty().filterNotNull().filter { it.id > 0 }
                roots = (old + incoming).distinctBy { it.id }
                next = result.next_cursor?.takeIf { it.isNotBlank() && it !in seen }
            } catch (e: Exception) {
                ensureActive()
                if (version == generation) error = describe(e)
            } finally {
                if (version == generation) loading = false
            }
        }
    }

    /** 2、站点有预览时立即展示，没有预览时才自动请求直接回复首页。 */
    fun toggle(item: Comment) {
        val branch = branches[item.id] ?: Branch(ReplyPage.preview(item))
        branches[item.id] = branch.copy(expanded = !branch.expanded)
        if (!branch.expanded && branch.page.rows.isEmpty() && branch.error == null) moreReplies(item.id)
    }

    /** 3、同一父楼只允许一次翻页，完成时沿用用户最新的展开状态。 */
    fun moreReplies(id: Long) {
        val branch = branches[id] ?: return
        if (branch.loading || !branch.page.hasMore) return
        branches[id] = branch.copy(loading = true, error = null)
        val version = generation
        scope.launch {
            try {
                val response = read(version) { it.list(id, branch.page.next, order) }
                if (version != generation) return@launch
                val current = branches[id] ?: return@launch
                branches[id] = current.copy(page = branch.page.merge(id, response), loading = false)
            } catch (e: Exception) {
                ensureActive()
                if (version == generation) {
                    val current = branches[id] ?: return@launch
                    branches[id] = current.copy(loading = false, error = describe(e))
                }
            }
        }
    }
}
