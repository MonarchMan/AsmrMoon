package dev.asmrmoon.ui.community

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.asmrmoon.data.repository.InboxPage
import dev.asmrmoon.data.repository.ReadTarget

/** 每次翻页都创建独立请求。失败重试时即使游标相同，LaunchedEffect 也能再次执行。 */
internal class InboxRequest(val cursor: String? = null)

/** 仅随当前账号的社区或独立消息入口存活。切换社区标签复用原列表，主动切换消息筛选才重新取第一页。 */
internal class InboxSession(val user: String) {
    /** 从消息详情继续访问目录后，重新进入同一会话时直达离开前的标签。 */
    var page = 0
    /** 系统提醒只发起一次定位，社区的当前标签由横向分页器维护。 */
    var requestInbox by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var pages by mutableStateOf(InboxPages(false))
        private set

    fun select(unread: Boolean) {
        if (unread != pages.onlyUnread) pages = InboxPages(unread)
    }
}

/** 消息、游标、失败提示和滚动锚点同生共灭。未完成的请求可在回到列表时接续。 */
internal class InboxPages(val onlyUnread: Boolean) {
    private var page by mutableStateOf(InboxPage(emptyList(), null))
    val scroll by lazy { LazyListState() }
    val rows get() = page.items
    val hasMore get() = page.cursor != null
    var request by mutableStateOf(InboxRequest())
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun refresh() = start(null)
    fun more() { page.cursor?.let(::start) }

    private fun start(cursor: String?) {
        request = InboxRequest(cursor)
        loading = true
        error = null
    }

    /** 1、刷新替换原列表，翻页按消息 ID 去重。已失效的请求不能回填。 */
    fun loaded(source: InboxRequest, result: InboxPage) {
        if (source !== request || !loading) return
        val previous = if (source.cursor == null) emptyList() else rows
        page = result.copy(items = (previous + result.items).distinctBy { it.id.asString })
        loading = false
    }

    /** 失败只结束本次请求，保留原数据和游标，等待用户显式重试。 */
    fun failed(source: InboxRequest, message: String) {
        if (source !== request || !loading) return
        loading = false
        error = message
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
