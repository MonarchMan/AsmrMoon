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
    val request: Any? = null,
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
    val fullText = mutableStateMapOf<Long, Boolean>()
    val deleted = mutableStateMapOf<Long, Boolean>()
    private var totalDelta by mutableIntStateOf(0)
    val total get() = session?.rights?.comment_count?.let { (it + totalDelta).coerceAtLeast(0) }
    var syncFailed by mutableStateOf(false)
        private set
    private var syncParent: Long? = null
    var next by mutableStateOf<String?>(null)
        private set
    var failedPage by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var generation = 0
    private var revision = 0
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
            totalDelta = 0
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
        fullText.clear()
        deleted.clear()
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
            syncFailed = false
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
        val beforeWrite = revision
        scope.launch {
            try {
                val result = read(version, refresh) { it.list(null, cursor, sort) }
                if (version != generation || revision != beforeWrite) return@launch
                if (cursor == null) {
                    seen.clear()
                    branches.clear()
                    deleted.clear()
                } else seen.add(cursor)
                val old = if (cursor == null) emptyList() else roots
                val incoming = result.items.orEmpty().filterNotNull().filter { it.id > 0 }
                roots = (old + incoming).distinctBy { it.id }
                next = result.next_cursor?.takeIf { it.isNotBlank() && it !in seen }
            } catch (e: Exception) {
                ensureActive()
                if (version == generation && revision == beforeWrite) error = describe(e)
            } finally {
                if (version == generation) loading = false
            }
        }
    }

    /** 发送只执行一次。成功即关闭编辑器，补读失败另给重试入口，不能诱导用户再次发言。 */
    suspend fun submit(action: String, target: Comment?, text: String) {
        val version = generation
        val active = active(version)
        val posted = active.change(action, target, text)
        if (version != generation || action == "举报") return
        // 1、正加载的旧页可能包含修改前的投票数或已删除的评论。保留已有页，允许重试被打断的游标。
        revision++
        if (target != null) {
            // 不影响同时展开的其他楼。替换相关页的实例，使其先前发出的翻页结果不能再写回。
            val parent = branches.entries.firstOrNull { it.value.page.rows.any { row -> row.id == target.id } }?.key
            for (id in listOfNotNull(parent, target.id)) {
                val branch = branches[id] ?: continue
                if (branch.loading) branches[id] = branch.copy(loading = false)
            }
        }
        when (action) {
            "发表", "回复" -> {
                totalDelta++
                if (target != null) {
                    val branch = branches[target.id] ?: Branch(ReplyPage.preview(target))
                    val page = branch.page
                    branches[target.id] = branch.copy(expanded = true, error = null,
                        page = if (posted == null) page else page.copy(rows = (listOf(posted) + page.rows).distinctBy { it.id }))
                    replace(target.id) { it.copy(reply_count = it.reply_count + 1) }
                } else if (posted != null) {
                    roots = (listOf(posted) + roots).distinctBy { it.id }
                    scroll.requestScrollToItem(0)
                }
                if (posted == null) syncPosted(target?.id)
            }
            "赞", "踩" -> target?.let { voted ->
                val choice = if (action == "赞") 1 else -1
                val vote = if (voted.my_vote == choice) 0 else choice
                replace(voted.id) { row ->
                    row.copy(my_vote = vote, up = adjusted(row.up, row.my_vote, vote, 1),
                        down = adjusted(row.down, row.my_vote, vote, -1))
                }
            }
            "删除" -> target?.let { remove(it) }
        }
    }

    /** 站点允许撤销与切换投票，单个计数始终非负。 */
    private fun adjusted(count: Int, from: Int, to: Int, kind: Int): Int =
        (count - (if (from == kind) 1 else 0) + (if (to == kind) 1 else 0)).coerceAtLeast(0)

    /** 只替换当前可见来源中的一项。已打开的父楼以自己的分页为准，不再回读原始预览。 */
    private fun replace(id: Long, update: (Comment) -> Comment?) {
        fun List<Comment>.updated() = mapNotNull { if (it.id == id) update(it) else it }
        if (roots.any { it.id == id }) roots = roots.updated()
        else branches.entries.firstOrNull { (_, branch) -> branch.page.rows.any { it.id == id } }?.let { (parent, branch) ->
            branches[parent] = branch.copy(page = branch.page.copy(rows = branch.page.rows.updated()))
        }
    }

    /** 删除有后续讨论的父项时保留占位，避免其他人的回复一并消失。 */
    private fun remove(item: Comment) {
        totalDelta--
        fullText.remove(item.id)
        val own = branches[item.id]?.page ?: ReplyPage.preview(item)
        if (own.hasMore || own.rows.isNotEmpty()) {
            deleted[item.id] = true
            replace(item.id) { it.copy(author = null, html = null, can = null) }
            return
        }
        val parent = branches.entries.firstOrNull { it.value.page.rows.any { row -> row.id == item.id } }?.key
        branches.remove(item.id)
        replace(item.id) { null }
        if (parent != null) {
            replace(parent) {
                it.copy(reply_count = (it.reply_count - 1).coerceAtLeast(0),
                    children = it.children?.filterNotNull()?.filterNot { child -> child.id == item.id },
                    more_children = if (branches[parent]?.page?.hasMore == true) it.more_children else 0)
            }
            if (branches[parent]?.page?.let { it.rows.isEmpty() && !it.hasMore } == true) branches.remove(parent)
        }
    }

    /** 服务端有时只确认收件。补读首批并合并到既有分页，不能把待审核内容伪装成可见的评论。 */
    private fun syncPosted(parent: Long?) {
        val version = generation
        val beforeWrite = revision
        syncFailed = false
        syncParent = parent
        scope.launch {
            try {
                val page = read(version) { it.list(parent, null, order, force = true) }
                if (generation != version || revision != beforeWrite) return@launch
                if (parent == null) {
                    val incoming = page.items.orEmpty().filterNotNull().filter { it.id > 0 }
                    roots = (incoming + roots).distinctBy { it.id }
                    if (seen.isEmpty()) next = page.next_cursor?.takeIf(String::isNotBlank)
                } else {
                    val branch = branches[parent] ?: return@launch
                    val fresh = ReplyPage(emptyList(), null, true).merge(parent, page)
                    val all = (fresh.rows + branch.page.rows).distinctBy { it.id }
                    val base = if (branch.page.rows.size > fresh.rows.size) branch.page else fresh
                    branches[parent] = branch.copy(page = base.copy(rows = all), error = null)
                }
            } catch (e: Exception) {
                ensureActive()
                if (version == generation && revision == beforeWrite) syncFailed = true
            }
        }
    }

    /** 仅补读，不再提交正文和附件。 */
    fun retrySync() {
        if (syncFailed) syncPosted(syncParent)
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
        val request = Any()
        branches[id] = branch.copy(loading = true, error = null, request = request)
        val version = generation
        scope.launch {
            try {
                val response = read(version) { it.list(id, branch.page.next, order) }
                if (version != generation) return@launch
                val current = branches[id]?.takeIf { it.loading && it.request === request } ?: return@launch
                branches[id] = current.copy(page = branch.page.merge(id, response), loading = false)
            } catch (e: Exception) {
                ensureActive()
                if (version == generation) {
                    val current = branches[id]?.takeIf { it.loading && it.request === request } ?: return@launch
                    branches[id] = current.copy(loading = false, error = describe(e))
                }
            }
        }
    }
}
