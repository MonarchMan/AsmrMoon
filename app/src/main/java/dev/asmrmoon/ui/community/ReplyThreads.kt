package dev.asmrmoon.ui.community

import androidx.compose.runtime.mutableStateMapOf
import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.domain.ReplyPage
import dev.asmrmoon.domain.ReplyWindow
import dev.asmrmoon.domain.ThreadRow
import dev.asmrmoon.domain.threadRows
import dev.asmrmoon.model.Comment
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 真实父项独立保存游标。只有主楼使用展开和加载状态，失败时记下要重试的实际父编号。 */
internal data class Branch(
    val page: ReplyPage,
    val expanded: Boolean = false,
    val error: String? = null,
    val failedParent: Long? = null,
    val request: Any? = null,
    val window: ReplyWindow = ReplyWindow(),
) {
    val loading get() = request != null
}

/** 一楼一个加载入口。每楼串行推进，整个页面至多并发读取两份回复。 */
internal class ReplyThreads(
    private val scope: CoroutineScope,
    private val fetch: suspend (Long, String?) -> CommentPage,
) {
    val branches = mutableStateMapOf<Long, Branch>()
    private val permits = Semaphore(2)

    /** 首次按整楼显示五条。收起保留名额和分页，再次打开只续完中断的批次。 */
    fun toggle(root: Comment) {
        val branch = branches[root.id] ?: Branch(ReplyPage.preview(root))
        branches[root.id] = branch.copy(expanded = !branch.expanded)
        if (branch.expanded || branch.error != null) return
        rememberPreviews(branch.page)
        fill(root)
    }

    /** 服务器可能直接返回多级预览，保留每个真实父编号，使点赞与局部更新也能找到预览中的行。 */
    fun rememberPreviews(page: ReplyPage) {
        val queue = ArrayDeque(page.rows)
        while (queue.isNotEmpty()) {
            val item = queue.removeFirst()
            if (item.children.isNullOrEmpty() || item.id in branches) continue
            val preview = ReplyPage.preview(item)
            branches[item.id] = Branch(preview)
            queue.addAll(preview.rows)
        }
    }

    /** UI 和补读使用同一份去重、平铺后的楼层计数，不依赖可能过时的站点总数。 */
    fun rows(roots: List<Comment>) = threadRows(roots, { branches[it]?.expanded == true },
        { branches[it]?.window }) { branches[it]?.page }

    /** 主楼本身与楼尾始终不占回复名额。 */
    private fun List<ThreadRow>.replyIds(): Set<Long> = mapNotNullTo(linkedSetOf()) {
        (it as? ThreadRow.Post)?.takeIf { post -> post.reply }?.item?.id
    }

    /** 收起只影响显示。定位或发言回显仍要保留收起前的阅读范围。 */
    fun visibleIds(root: Comment): Set<Long> {
        val branch = branches[root.id] ?: return emptySet()
        return threadRows(listOf(root), { true }, { branch.window }) { branches[it]?.page }.replyIds()
    }

    /** 为已读行和指定路径留出名额，不为定位去扫描其他分页。 */
    fun reveal(root: Comment, ids: Set<Long>) {
        val branch = branches[root.id] ?: return
        branches[root.id] = branch.copy(window = ReplyWindow(maxOf(branch.window.limit, ids.size), ids))
    }

    /** 主动展开先释放缓存的十条。重试沿用上次目标，不能因每次失败再多放十条。 */
    fun advance(root: Comment) {
        val branch = branches[root.id]?.takeIf { it.expanded && !it.loading } ?: return
        val footer = rows(listOf(root)).lastOrNull() as? ThreadRow.Footer ?: return
        if (!footer.hasMore) return
        if (branch.error == null) {
            val limit = footer.visible + ReplyWindow.STEP
            branches[root.id] = branch.copy(window = branch.window.copy(limit = limit))
        }
        fill(root)
    }

    /** 请求和可见行取自同一次遍历。收起期间到达的新内容仍需为这些行留位。 */
    private data class Read(val parent: Comment, val shown: Set<Long>)

    /** 1、优先重试失败的游标，再补有回复但尚无预览的对话，最后依次读取其他分页。 */
    private fun next(root: Comment): Read? {
        val branch = branches[root.id]?.takeIf { it.expanded } ?: return null
        val rows = rows(listOf(root))
        val footer = rows.lastOrNull() as? ThreadRow.Footer ?: return null
        if (footer.visible >= branch.window.limit) return null
        val target = footer.pending.firstOrNull { it.id == branch.failedParent }
            ?: footer.pending.firstOrNull { parent ->
                val page = branches[parent.id]?.page ?: ReplyPage.preview(parent)
                page.rows.isEmpty() && page.next == null
            } ?: footer.pending.firstOrNull() ?: return null
        return Read(target, rows.replyIds())
    }

    /** 2、补足本批即停。一页可能只有一个后代，也可能带回十条直接回复，余量留在原分页。 */
    private fun fill(root: Comment) {
        val id = root.id
        val initial = branches[id]?.takeIf { it.expanded && !it.loading } ?: return
        val first = next(root) ?: return
        val request = Any()
        branches[id] = initial.copy(request = request, error = null, failedParent = null,
            window = initial.window.copy(retained = first.shown))
        scope.launch {
            var read = first
            var emptyPages = 0
            try {
                while (branches[id]?.request === request) {
                    val parent = read.parent
                    val page = branches[parent.id]?.page ?: ReplyPage.preview(parent)
                    val response = permits.withPermit {
                        if (branches[id]?.request !== request || branches[id]?.expanded != true) return@launch
                        fetch(parent.id, page.next)
                    }
                    // 2.a、排序、刷新或写入会使旧请求失效。收起则保留返回的数据，但不重新打开。
                    if (branches[id]?.request !== request) return@launch
                    val branch = branches[parent.id] ?: Branch(page)
                    val merged = branch.page.merge(parent.id, response)
                    branches[parent.id] = branch.copy(page = merged)
                    rememberPreviews(merged)
                    val following = next(root) ?: return@launch
                    // 2.b、站点若不断换游标却没有可显示的新回复，保留新游标交给用户重试，避免空转。
                    emptyPages = if (following.parent.id == parent.id && following.shown.size <= read.shown.size)
                        emptyPages + 1 else 0
                    if (emptyPages >= 3) {
                        branches[id]?.let { branches[id] = it.copy(error = "未获取到新回复", failedParent = parent.id) }
                        return@launch
                    }
                    reveal(root, following.shown)
                    read = following
                }
            } catch (e: Exception) {
                ensureActive()
                branches[id]?.takeIf { it.request === request }?.let {
                    branches[id] = it.copy(error = describe(e), failedParent = read.parent.id)
                }
            } finally {
                branches[id]?.takeIf { it.request === request }?.let {
                    branches[id] = it.copy(request = null)
                }
            }
        }
    }
}
