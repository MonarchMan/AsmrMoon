package dev.asmrmoon.ui.community

import android.net.Uri
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.data.repository.Discussion
import dev.asmrmoon.domain.ThreadRow
import dev.asmrmoon.domain.threadCount
import dev.asmrmoon.model.Comment
import dev.asmrmoon.model.CommentOrder
import dev.asmrmoon.ui.components.FullPage
import dev.asmrmoon.ui.components.RefreshArea
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.SegmentedPicker
import dev.asmrmoon.ui.theme.LocalNight
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 资源的整场讨论只占一个导航层。主楼和所有展开的回复共用同一个滚动容器。 */
@Composable
fun Comments(chat: CommentRepository, path: String, signedIn: Boolean, focusId: Long?,
    prepare: suspend (Uri) -> ByteArray, message: (String) -> Unit, onContextClosed: () -> Unit, close: () -> Unit) {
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
    val rows by remember(state) { derivedStateOf { state.rows() } }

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
                    val entries = rows
                    itemsIndexed(entries, key = { _, row -> row.key }, contentType = { _, row ->
                        when (row) {
                            is ThreadRow.Post -> if (row.reply) "reply" else "post"
                            is ThreadRow.Footer -> "footer"
                        }
                    }) { index, row ->
                        // 由列表按正文实际高度统一排位。相邻行独立平移会在长文收起时穿过其他楼层。
                        val main = row is ThreadRow.Post && !row.reply
                        val motion = if (main) Modifier else Modifier.animateItem(
                            fadeInSpec = tween(170), placementSpec = null, fadeOutSpec = null)
                        when (row) {
                            is ThreadRow.Post -> {
                                val item = row.item
                                val branch = state.branches[item.id]
                                val count = if (row.reply) 0 else maxOf(item.threadCount(), branch?.page?.rows?.size ?: 0)
                                // 依据整楼相邻行判断边界，滚动时不把屏幕首尾误当成圆角。
                                val previous = (entries.getOrNull(index - 1) as? ThreadRow.Post)?.takeIf { it.reply }
                                val next = entries.getOrNull(index + 1)
                                val surface = if (!row.reply) motion else {
                                    val footer = next as? ThreadRow.Footer
                                    motion.threadSurface(first = previous == null,
                                        last = footer != null && !footer.isVisible(state.branches[footer.parent]))
                                }
                                Column(surface.focusedComment(locator.highlight?.id == item.id)) {
                                    if (!row.reply && item.id != state.roots.firstOrNull()?.id) HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                                    CommentRow(item, row.reply, branch?.expanded == true, count, signedIn, canStartWrite,
                                        path, onToggle = { toggle(item) }, onCard = { card = it },
                                        onContext = locator::find, onAction = { choice ->
                                            if (choice == "赞") state.like(item, message)
                                            else { target = item; action = choice }
                                        },
                                        fullText = state.fullText[item.id] == true,
                                        onTextToggle = {
                                            val open = state.fullText[item.id] == true
                                            // 收起时若长文开头已离屏，先锚定这一条，避免滚入后面的评论。
                                            if (open) {
                                                val visible = state.scroll.layoutInfo.visibleItemsInfo
                                                    .firstOrNull { it.key == row.key }
                                                if (visible != null && visible.offset < 0) {
                                                    state.scroll.requestScrollToItem(visible.index)
                                                }
                                            }
                                            state.fullText[item.id] = !open
                                        },
                                        deleted = item.id in state.deleted, parent = row.parent,
                                        previousLikes = previous?.item?.up,
                                        followedByReply = row.reply && next is ThreadRow.Post && next.reply,
                                        liking = item.id in state.liking)
                                }
                            }
                            is ThreadRow.Footer -> state.branches[row.parent]?.let { branch ->
                                if (row.isVisible(branch)) BranchFooter(motion, branch, row.visible, row.hasMore,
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

/** 短楼全部读完后保留楼尾的定位键，但由最后一条回复绘制底部圆角。 */
internal fun ThreadRow.Footer.isVisible(branch: Branch?): Boolean = branch != null &&
    (visible !in 1..4 || hasMore || branch.loading || branch.error != null)

/** 每楼只有外侧四角裁剪。高亮与按压反馈留在底板内，中间行不额外创建裁剪图层。 */
@Composable
private fun Modifier.threadSurface(first: Boolean, last: Boolean): Modifier {
    val tint = colors.primary.copy(alpha = if (LocalNight.current) .085f else .075f)
    val inset = padding(start = 32.dp)
    val top = if (first) 16.dp else 0.dp
    val bottom = if (last) 16.dp else 0.dp
    val surface = if (first || last) inset.clip(RoundedCornerShape(top, top, bottom, bottom)) else inset
    return surface.background(tint).padding(horizontal = 8.dp)
}

/** 直接与深层回复共用主楼末尾的唯一加载入口。 */
@Composable
private fun BranchFooter(modifier: Modifier, branch: Branch, visible: Int, hasMore: Boolean,
    more: () -> Unit, collapse: () -> Unit) {
    Column(modifier.fillMaxWidth().threadSurface(first = visible == 0, last = true).padding(horizontal = 6.dp)) {
        if (branch.error != null) Text(branch.error, Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        // 普通楼尾把文字向上一条回复靠拢，按钮的触控范围不变。
        val padding = if (visible > 0 && branch.error == null && !branch.loading)
            PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 12.dp)
        else ButtonDefaults.TextButtonContentPadding
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                when {
                    branch.loading -> CircularProgressIndicator(
                        Modifier.padding(start = 12.dp).size(18.dp).semantics { contentDescription = "正在加载回复" },
                        strokeWidth = 2.dp)
                    branch.error != null -> TextButton(more) { Text("重试") }
                    hasMore -> TextButton(more, contentPadding = padding) { Text("展开更多") }
                    visible == 0 -> Text("暂无回复", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (visible >= 5) TextButton(collapse, contentPadding = padding) { Text("收起回复") }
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
