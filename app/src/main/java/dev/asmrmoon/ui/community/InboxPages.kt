package dev.asmrmoon.ui.community

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.asmrmoon.data.repository.InboxPage
import dev.asmrmoon.data.repository.ReadTarget

/** 每次翻页都创建独立请求。失败重试时即使游标相同，LaunchedEffect 也能再次执行。 */
internal class InboxRequest(val cursor: String? = null)

/** 每个账号的全部和未读视图分别持有分页状态，只在成功后推进游标。 */
internal class InboxPages(private val onlyUnread: Boolean) {
    private var page by mutableStateOf(InboxPage(emptyList(), null))
    val rows get() = page.items
    val hasMore get() = page.cursor != null
    var request by mutableStateOf(InboxRequest())
        private set

    fun refresh() { request = InboxRequest() }
    fun more() { page.cursor?.let { request = InboxRequest(it) } }

    /** 1、刷新替换原列表，翻页按消息 ID 去重。已失效的请求不能回填。 */
    fun loaded(source: InboxRequest, result: InboxPage) {
        if (source !== request) return
        val previous = if (source.cursor == null) emptyList() else rows
        page = result.copy(items = (previous + result.items).distinctBy { it.id.asString })
    }

    /** 2、标记成功后移除已读项。读完当前页时补一页，全部已读时同时作废后续游标。 */
    fun marked(target: ReadTarget) {
        val updated = rows.map {
            if (target == ReadTarget.All || target is ReadTarget.One && target.id == it.id) it.copy(read = true) else it
        }
        page = when {
            !onlyUnread -> page.copy(items = updated)
            target == ReadTarget.All -> InboxPage(emptyList(), null)
            else -> page.copy(items = updated.filterNot { it.read })
        }
        if (onlyUnread && rows.isEmpty() && hasMore) more()
    }
}
