package dev.asmrmoon.ui.community

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.data.repository.Discussion
import dev.asmrmoon.domain.ThreadRow
import dev.asmrmoon.domain.threadRows
import dev.asmrmoon.model.Comment
import dev.asmrmoon.model.CommentOrder
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.SegmentedPicker

/** 资源的整场讨论只占一个导航层。主楼和所有展开的回复共用同一个滚动容器。 */
@Composable
fun Comments(chat: CommentRepository, path: String, signedIn: Boolean, focusId: Long?,
    prepare: suspend (Uri) -> ByteArray, onContextClosed: () -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember(chat, path) { CommentState(chat, path, scope) }
    val current = state.session
    var anchor by remember(focusId) { mutableStateOf(focusId) }
    var card by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Comment?>(null) }
    LaunchedEffect(state) { state.load() }
    val writable = signedIn && current != null && current.rights.writable(current.enabled)
    val rows by remember(state) {
        derivedStateOf {
            threadRows(state.roots) { id -> state.branches[id]?.takeIf { it.expanded }?.page?.rows }
        }
    }

    // 1、写入、资料卡和定位独立于列表项的复用与回收。
    if (current != null) {
        anchor?.let { id -> key(id) {
            CommentContext(chat, path, current, id, { state.session = it }) { anchor = null; onContextClosed() }
        } }
        if (action.isNotEmpty() && writable) {
            Editor(current, action, target, prepare, { action = "" }, { action = ""; state.reset() })
        }
        card?.let { uuid ->
            UserCard(current, uuid, { card = null }) { card = null; state.reset() }
        }
    }

    // 2、排序仅作用于主楼。只读说明随列表滚动，为横屏和大字保留正文空间。
    FullPage(close, "评论 · ${current?.rights?.comment_count ?: "…"}", actions = {
        if (writable) TextButton({ target = null; action = "发表" }) { Text("写评论") }
    }) {
        Column {
            SegmentedPicker(CommentOrder.entries.map { it.title }, state.order.ordinal) { index ->
                if (index != state.order.ordinal) state.load(sort = CommentOrder.entries[index])
            }
            RefreshArea(state.loading && !state.failedPage, {
                if (!state.loading) state.load(refresh = true, more = state.error != null && state.failedPage)
            }) {
                LazyColumn(Modifier.fillMaxSize(), state = state.scroll) {
                    if (current != null && !writable) item("notice") {
                        ReadOnlyHint(current, signedIn)
                    }
                    items(rows, key = { it.key }, contentType = {
                        when (it) {
                            is ThreadRow.Post -> if (it.reply) "reply" else "post"
                            is ThreadRow.Footer -> "footer"
                        }
                    }) { row ->
                        when (row) {
                            is ThreadRow.Post -> {
                                val item = row.item
                                val branch = state.branches[item.id]
                                val count = maxOf(item.reply_count, item.children.orEmpty().size, branch?.page?.rows?.size ?: 0,
                                    if (item.more_children > 0) 1 else 0)
                                Column {
                                    if (!row.reply && item.id != state.roots.firstOrNull()?.id) HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                                    CommentRow(item, row.reply, branch?.expanded == true, count, signedIn, writable,
                                        path, onToggle = { state.toggle(item) }, onCard = { card = it },
                                        onContext = { anchor = it }, onAction = { target = item; action = it })
                                }
                            }
                            is ThreadRow.Footer -> state.branches[row.parent]?.let { branch ->
                                BranchFooter(branch) { state.moreReplies(row.parent) }
                            }
                        }
                    }
                    item("next") { RootFooter(state) }
                }
            }
        }
    }
}

/** 单个楼层的失败只允许重试自己的游标，不能改变其他楼层的状态。 */
@Composable
private fun BranchFooter(branch: Branch, more: () -> Unit) {
    if (!branch.page.hasMore && branch.page.rows.isNotEmpty()) return
    Column(Modifier.fillMaxWidth().threadSurface(true).padding(horizontal = 12.dp)) {
        when {
            branch.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
            branch.error != null -> {
                Text(branch.error, color = MaterialTheme.colorScheme.error)
                TextButton(more) { Text("重试") }
            }
            branch.page.hasMore -> TextButton(more) { Text("查看更多回复") }
            else -> Text("暂无回复", Modifier.padding(vertical = 12.dp))
        }
    }
}

/** 顶层翻页失败时保留前面各页与展开状态。 */
@Composable
private fun RootFooter(state: CommentState) {
    val error = state.error
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            state.loading -> if (state.failedPage) LinearProgressIndicator()
            error != null && state.failedPage -> {
                Text(error, color = MaterialTheme.colorScheme.error)
                TextButton({ state.load(more = true) }) { Text("继续加载") }
            }
            error != null -> RetryHint(error)
            state.next != null -> TextButton({ state.load(more = true) }) { Text("加载更多") }
            state.roots.isEmpty() -> Text("暂无评论", Modifier.padding(vertical = 16.dp))
        }
    }
}

/** 阅读权限与发言权限分别提示，不把站点关闭误报为账号异常。 */
@Composable
private fun ReadOnlyHint(current: Discussion, signedIn: Boolean) {
    Text(when {
        !current.enabled -> "站点已关闭评论，历史内容仅供查看"
        current.rights.closed -> "此页已关闭评论"
        !signedIn -> "登录后查看发言权限"
        current.rights.admin_only -> "仅管理员可评论"
        else -> "当前账号暂无发言权限"
    }, Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.secondary,
        style = MaterialTheme.typography.bodySmall)
}
