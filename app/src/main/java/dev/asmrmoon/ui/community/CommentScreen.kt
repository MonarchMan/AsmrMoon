package dev.asmrmoon.ui.community

import android.net.Uri
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 资源的整场讨论只占一个导航层。主楼和所有展开的回复共用同一个滚动容器。 */
@Composable
fun Comments(chat: CommentRepository, path: String, signedIn: Boolean, focusId: Long?,
    prepare: suspend (Uri) -> ByteArray, onContextClosed: () -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember(chat, path) { CommentState(chat, path, scope) }
    val current = state.session
    val locator = remember(state) { CommentLocator() }
    var card by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Comment?>(null) }
    val draft = remember(state) { CommentDraft() }
    LaunchedEffect(state) { state.load() }
    val writable = signedIn && current != null && current.rights.writable(current.enabled)
    // 等主楼落位再开放新的写入，避免发表回显覆盖仍在途的首屏。已弹出的编辑器不随翻页消失。
    val canStartWrite = writable && state.ready && !state.loading
    val rows by remember(state) {
        derivedStateOf {
            threadRows(state.roots) { id -> state.branches[id]?.takeIf { it.expanded }?.page?.rows }
        }
    }

    // 1、写入、资料卡和定位独立于列表项的复用与回收。
    LocateComment(locator, state, writable, focusId, onContextClosed) { rows }
    if (current != null) {
        if (action.isNotEmpty() && writable) {
            Editor(current, action, target, draft, prepare,
                cancelReply = { target = null; action = "发表" },
                close = { action = ""; target = null },
                submit = state::submit,
                done = { action = ""; target = null })
        }
        card?.let { uuid ->
            UserCard(current, uuid, { card = null }) { card = null; locator.clear(); state.reset() }
        }
    }

    val reveal = with(LocalDensity.current) { 116.dp.toPx() }
    var movement by remember { mutableStateOf<Job?>(null) }

    // 1.a、只移动必要的距离。先等本帧列表插入，用户已经滚动或父项离屏时不打断阅读。
    fun toggle(item: Comment) {
        movement?.cancel()
        state.toggle(item)
        if (state.branches[item.id]?.expanded != true) return
        movement = scope.launch {
            withFrameNanos { }
            val list = state.scroll
            if (list.isScrollInProgress) return@launch
            val info = list.layoutInfo
            val post = info.visibleItemsInfo.firstOrNull { it.key == "post:${item.id}" } ?: return@launch
            val room = info.viewportEndOffset - post.offset - post.size
            val delta = minOf(reveal, info.viewportSize.height * .46f) - room
            if (delta > 0) list.animateScrollBy(delta, tween(220))
        }
    }

    // 1.b、从长楼底部收起时先找到原楼，防止移除当前可见项后跳到下一条主楼。
    fun collapse(parent: Long) {
        movement?.cancel()
        val branch = state.branches[parent]?.takeIf { it.expanded } ?: return
        val index = rows.indexOfFirst { it.key == "post:$parent" }
        if (index < 0) return
        val position = state.scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "post:$parent" }
        if (position == null || position.offset < 0) {
            state.scroll.requestScrollToItem(index + if (current != null && !writable) 1 else 0)
        }
        state.branches[parent] = branch.copy(expanded = false)
    }

    // 2、排序仅作用于主楼。只读说明随列表滚动，为横屏和大字保留正文空间。
    FullPage(close, "评论 · ${state.total ?: "…"}", actions = {
        if (writable) TextButton({ target = null; action = "发表" }, enabled = canStartWrite) { Text("写评论") }
    }) {
        Column {
            SegmentedPicker(CommentOrder.entries.map { it.title }, state.order.ordinal) { index ->
                if (index != state.order.ordinal) {
                    locator.clear()
                    state.load(sort = CommentOrder.entries[index])
                }
            }
            LocationHint(locator, state)
            if (state.syncFailed) {
                TextButton(state::retrySync) { Text("已发送，点此重新加载评论") }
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
                        // 主楼只移动位置，楼内回复随列表回流淡入淡出。排序切换不交叠两批主楼。
                        val main = row is ThreadRow.Post && !row.reply
                        val motion = Modifier.animateItem(
                            fadeInSpec = if (main) null else tween(170),
                            placementSpec = tween(230),
                            fadeOutSpec = if (main) null else tween(125),
                        )
                        when (row) {
                            is ThreadRow.Post -> {
                                val item = row.item
                                val branch = state.branches[item.id]
                                val count = maxOf(item.reply_count, item.children.orEmpty().size, branch?.page?.rows?.size ?: 0,
                                    if (item.more_children > 0) 1 else 0)
                                Column(motion.focusedComment(locator.highlight?.id == item.id)) {
                                    if (!row.reply && item.id != state.roots.firstOrNull()?.id) HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                                    CommentRow(item, row.reply, branch?.expanded == true, count, signedIn, canStartWrite,
                                        path, onToggle = { toggle(item) }, onCard = { card = it },
                                        onContext = locator::find, onAction = { target = item; action = it },
                                        fullText = state.fullText[item.id] == true,
                                        onTextToggle = { state.fullText[item.id] = state.fullText[item.id] != true },
                                        deleted = item.id in state.deleted)
                                }
                            }
                            is ThreadRow.Footer -> state.branches[row.parent]?.let { branch ->
                                BranchFooter(motion, branch, row.visible,
                                    more = { state.moreReplies(row.parent) }, collapse = { collapse(row.parent) })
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
private fun BranchFooter(modifier: Modifier, branch: Branch, visible: Int, more: () -> Unit, collapse: () -> Unit) {
    if (!branch.page.hasMore && visible in 1..4) return
    Column(modifier.fillMaxWidth().threadSurface(true).padding(horizontal = 6.dp)) {
        if (branch.error != null) Text(branch.error, Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                when {
                    branch.loading -> CircularProgressIndicator(
                        Modifier.padding(start = 12.dp).size(18.dp).semantics { contentDescription = "正在加载回复" },
                        strokeWidth = 2.dp)
                    branch.error != null -> TextButton(more) { Text("重试") }
                    branch.page.hasMore -> TextButton(more) { Text("查看更多回复") }
                    visible == 0 -> Text("暂无回复", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (visible >= 5) TextButton(collapse) { Text("收起回复") }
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
