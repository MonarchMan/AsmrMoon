package dev.asmrmoon.ui.community

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.asmrmoon.data.repository.chatImage
import dev.asmrmoon.data.repository.validUser
import dev.asmrmoon.domain.commentUrl
import dev.asmrmoon.model.Comment
import dev.asmrmoon.ui.components.ActionItem
import dev.asmrmoon.ui.components.MoonMenu
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.artworkPress
import dev.asmrmoon.ui.components.iconPress
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.components.textAction
import dev.asmrmoon.ui.components.TierIcon
import dev.asmrmoon.ui.detail.shareResource
import dev.asmrmoon.ui.theme.colors
import java.time.LocalDate
import java.time.ZoneId

// 主楼把头像热区向正文挪 4 dp。相邻回复则让左侧作者与上一行右侧按钮共用 4 dp 留白。
private val AuthorTouchShift = 4.dp
private val SharedReplySpace = 4.dp

/** 主楼统一控制整楼展开。楼内不再增加缩进，只有回复其他子评论时才传入实际父评论。 */
@Composable
internal fun CommentRow(
    item: Comment, reply: Boolean, expanded: Boolean, count: Int, signedIn: Boolean, writable: Boolean,
    path: String, onToggle: () -> Unit, onCard: (String) -> Unit, onContext: (Long) -> Unit, onAction: (String) -> Unit,
    fullText: Boolean, onTextToggle: () -> Unit, deleted: Boolean, parent: Comment?, previousLikes: Int?,
    followedByReply: Boolean, liking: Boolean,
) {
    val showReplies = !reply && (count > 0 || expanded)
    Column(Modifier.fillMaxWidth()) {
        if (!deleted) CommentHeader(item, reply, parent, signedIn, writable, previousLikes, onCard, onContext)
        Column(Modifier.fillMaxWidth().padding(start = if (reply) 32.dp else 40.dp)) {
            if (deleted) {
                Text("此评论已删除", Modifier.padding(vertical = 8.dp), color = colors.onSurfaceVariant)
                if (showReplies) ReplyToggle(expanded, count, onToggle, Modifier.padding(bottom = 10.dp))
            } else {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(
                    fontSize = if (reply) 15.sp else 16.sp, lineHeight = if (reply) 22.sp else 24.sp,
                )) {
                    ThreadBody(item.html, reply, fullText, onTextToggle) { interactive ->
                        CommentActions(item, writable, liking, path, onAction, interactive, followedByReply) { inset ->
                            if (showReplies) ReplyToggle(expanded, count, onToggle, inset = inset)
                        }
                    }
                }
            }
        }
    }
}

/** 展开入口与日期共享左侧空间，和点赞等操作保留各自的热区。 */
@Composable
private fun ReplyToggle(expanded: Boolean, count: Int, onToggle: () -> Unit, modifier: Modifier = Modifier,
    inset: Dp = 0.dp) {
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180), label = "回复展开状态")
    // 两个状态使用较长文案的宽度，避免「收起回复」在大字号下跳回上一行。
    val label = "展开 $count 条回复"
    val style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp)
    val measure = rememberTextMeasurer()
    val width = with(LocalDensity.current) { measure.measure(label, style).size.width.toDp() }
    Row(modifier.commentAction(inset, click = onToggle), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp).rotate(angle), tint = colors.primary)
        Text(if (expanded) "收起回复" else label, Modifier.widthIn(min = width), color = colors.primary, style = style)
    }
}

/** 主楼头像热区下沿借用正文首行的非交互空间，不把这部分高度计入排版。 */
private fun Modifier.authorSpacing(reply: Boolean, writable: Boolean, previousLikes: Int?) = layout { child, limits ->
    val header = child.measure(limits)
    val normal = ((48.dp.roundToPx() - header.height) / 2).coerceAtLeast(0)
    if (!reply || previousLikes == null) {
        val inset = if (reply) 0 else (AuthorTouchShift * 2).roundToPx()
        return@layout layout(header.width, normal + header.height - inset) { header.placeRelative(0, normal) }
    }
    // 1、保守预留前一行的点赞、更多、可选回复及赞数。长数字和大字号按实际字宽放宽。
    val buttonWidth = 48.dp.roundToPx()
    val replyWidth = if (writable) maxOf(buttonWidth, 26.sp.roundToPx() + 8.dp.roundToPx()) else 0
    val count = previousLikes.takeIf { it > 0 }?.toString()?.length ?: 0
    val likeWidth = maxOf(buttonWidth, 34.dp.roundToPx() + count * 12.sp.roundToPx())
    val space = limits.maxWidth - buttonWidth - replyWidth - likeWidth
    // 2、长昵称可能延伸到上一条操作区，此时补回上一条让出的空间。
    val top = if (header.width <= space) 0 else normal + SharedReplySpace.roundToPx()
    layout(header.width, top + header.height) { header.placeRelative(0, top) }
}

/** 姓名可长按查看。定位只信任列表确认的父项，直接回复主楼时不重复展示主楼作者。 */
@Composable
private fun CommentHeader(item: Comment, reply: Boolean, parent: Comment?, signedIn: Boolean, writable: Boolean,
    previousLikes: Int?, onCard: (String) -> Unit, onContext: (Long) -> Unit) {
    val author = item.author
    val name = author?.name?.trim().orEmpty().ifBlank { "匿名" }
    val nameSize = if (reply) 13.sp else 14.sp
    val uuid = remember(author?.uuid) { author?.uuid?.takeIf(::validUser) }
    val press = if (signedIn && uuid != null) rememberPress(uuid) else null
    val card = if (press != null && uuid != null)
        Modifier.pressClick(press, onClickLabel = "查看${name}的资料") { onCard(uuid) } else Modifier
    val height = if (reply) 24.dp else 32.dp
    val line = if (reply) 18.sp else 20.sp
    // 系统把 48 dp 热区对称补齐。底部增加两倍偏移，使顶部留白从 8 dp 缩到 4 dp。
    Row(Modifier.authorSpacing(reply, writable, previousLikes).then(card)
        .padding(bottom = if (reply) 0.dp else AuthorTouchShift * 2).heightIn(min = height),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CommentAvatar(author?.pic, name, height, if (reply) 12.sp else 15.sp,
            if (press != null) Modifier.artworkPress(press, CircleShape) else Modifier)
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (reply) 2.dp else 4.dp)) {
            NameText(name, Modifier.weight(1f, fill = false), color = colors.onSurface,
                fontSize = nameSize, lineHeight = line, fontWeight = FontWeight.Medium)
            if (author?.kind == null || author.kind == "user") TierIcon(author?.tier, 16.dp, describe = true)
            if (reply && parent != null) {
                Text("回复", color = colors.onSurfaceVariant, fontSize = nameSize, lineHeight = line)
                val target = parent.author?.name?.trim().orEmpty().ifBlank { "匿名" }
                NameText(target, Modifier.weight(1f, fill = false)
                    .textAction(onClickLabel = "定位被回复评论") { onContext(parent.id) }
                    .sizeIn(minWidth = 48.dp, minHeight = height), color = colors.primary,
                    fontSize = nameSize, lineHeight = line)
            }
        }
    }
}

/** 只请求已通过站点域名校验的头像。缺图、加载中和加载失败时按完整 Unicode 码点取首字。 */
@Composable
internal fun CommentAvatar(pic: String?, name: String, size: Dp, fontSize: TextUnit, modifier: Modifier = Modifier) {
    val url = remember(pic) { chatImage(pic) }
    var loaded by remember(url) { mutableStateOf(false) }
    Box(Modifier.size(size).then(modifier).clip(CircleShape).background(colors.primaryContainer),
        contentAlignment = Alignment.Center) {
        if (!loaded) Text(name.take(Character.charCount(name.codePointAt(0))), Modifier.clearAndSetSemantics { },
            color = colors.onPrimaryContainer, fontSize = fontSize, lineHeight = fontSize * 1.15f, maxLines = 1)
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

/** 短评由系统上下各扩展 10 dp。紧邻全文时把 20 dp 补在下方，额外留白不参与缩放。 */
@Composable
private fun Modifier.commentAction(inset: Dp, enabled: Boolean = true, click: () -> Unit): Modifier {
    val press = rememberPress()
    return pressClick(press, enabled, role = Role.Button, onClick = click)
        .padding(bottom = inset).iconPress(press).sizeIn(minWidth = 48.dp, minHeight = 28.dp)
}

/** 日期后优先放整楼开关。放不下时将开关移到日期正下方，最窄时操作组独占一行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommentActions(item: Comment, writable: Boolean, liking: Boolean, path: String,
    onAction: (String) -> Unit, interactiveBody: Boolean, followedByReply: Boolean, replies: @Composable (Dp) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val time = remember(item.created_at, zone, today) { commentTime(item.created_at, zone, today) }
    val inset = if (interactiveBody) 20.dp else 0.dp
    val gapBetweenRows = 20.dp - inset
    // 仅连续的短回复共用留白。全文按钮、最后一条和楼尾仍保留独立的触控区域。
    val bottom = if (followedByReply && !interactiveBody) gapBetweenRows / 2 - SharedReplySpace else gapBetweenRows / 2
    Layout(modifier = Modifier.fillMaxWidth().padding(bottom = bottom), content = {
        if (time != null) Text(time, Modifier.padding(bottom = inset),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        else Spacer(Modifier.size(0.dp))
        Box { replies(inset) }
        FlowRow(horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.spacedBy(gapBetweenRows),
            itemVerticalAlignment = Alignment.CenterVertically) {
            if (writable) Box(Modifier.commentAction(inset, !liking) { onAction("回复") }.padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center) {
                Text("回复", color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
            }
            LikeButton(item, writable && !liking, inset) { onAction("赞") }
            CommentMenu(item, writable, liking, path, inset, onAction)
        }
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val date = children[0].measure(loose)
        val toggle = children[1].measure(loose)
        val buttons = children[2].measure(loose)
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val start = if (date.width == 0) 0 else date.width + gap
        val end = width - buttons.width
        val hasToggle = toggle.width > 0
        val inline = start + (if (hasToggle) toggle.width + gap else 0) <= end
        val dateFits = start <= end
        // 按钮视觉高度为 28 dp，上下各有 10 dp 热区。纵向错开时只在横向相交处补足。
        val clearance = if (hasToggle && toggle.width > end) gapBetweenRows.roundToPx() else 0
        when {
            inline -> {
                val height = maxOf(date.height, toggle.height, buttons.height)
                layout(width, height) {
                    date.placeRelative(0, (height - date.height) / 2)
                    toggle.placeRelative(start, (height - toggle.height) / 2)
                    buttons.placeRelative(end, (height - buttons.height) / 2)
                }
            }
            dateFits -> {
                val top = maxOf(date.height, buttons.height)
                layout(width, top + clearance + toggle.height) {
                    date.placeRelative(0, (top - date.height) / 2)
                    buttons.placeRelative(end, (top - buttons.height) / 2)
                    toggle.placeRelative(0, top + clearance)
                }
            }
            else -> {
                val bottom = date.height + toggle.height + clearance
                layout(width, bottom + buttons.height) {
                    date.placeRelative(0, 0)
                    toggle.placeRelative(0, date.height)
                    buttons.placeRelative(end, bottom)
                }
            }
        }
    }
}

/** 只在已展示的未点赞项变成已点赞时轻弹。请求失败和列表重新进入屏幕不触发动效。 */
@Composable
private fun LikeButton(item: Comment, enabled: Boolean, inset: Dp, like: () -> Unit) {
    val liked = item.my_vote == 1
    val count = item.up.coerceAtLeast(0)
    val scale = remember(item.id) { Animatable(1f) }
    var previous by remember(item.id) { mutableStateOf(liked) }
    LaunchedEffect(item.id, liked) {
        if (liked == previous) return@LaunchedEffect
        previous = liked
        if (liked) scale.animateTo(1.18f, tween(90))
        scale.animateTo(1f, spring(dampingRatio = .65f, stiffness = 550f))
    }
    val tint by animateColorAsState(if (liked) colors.primary else colors.onSurfaceVariant, tween(150), label = "点赞色")
    Row(Modifier.commentAction(inset, enabled, like)
        .semantics {
            contentDescription = if (liked) "取消点赞" else "点赞"
            if (count > 0) stateDescription = "$count 个赞"
        }.padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(if (liked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp, null,
            Modifier.size(18.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value }, tint = tint)
        // 动画中可能同时存在新旧两个数字，读屏始终只播报按钮上的最新状态。
        AnimatedContent(count, Modifier.clearAndSetSemantics { }, transitionSpec = {
            val direction = if (targetState > initialState) 1 else -1
            (slideInVertically(tween(160)) { direction * it } + fadeIn(tween(140))) togetherWith
                (slideOutVertically(tween(160)) { -direction * it } + fadeOut(tween(110)))
        }, label = "点赞数") { number ->
            if (number > 0) Text(number.toString(), Modifier.padding(start = 4.dp), color = tint,
                fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 只读时保留分享。投票请求尚未结束时不允许同时踩同一条，删除权限以当前评论为准。 */
@Composable
private fun CommentMenu(item: Comment, writable: Boolean, liking: Boolean, path: String, inset: Dp,
    onAction: (String) -> Unit) {
    val shareable = remember(path, item.id) { commentUrl(path, item.id) != null }
    if (!shareable && !writable) return
    val context = LocalContext.current
    var menu by remember(item.id) { mutableStateOf(false) }
    Box {
        Box(Modifier.commentAction(inset) { menu = true }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.MoreVert, "更多", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        }
        MoonMenu("评论操作", menu, { menu = false }) {
            if (shareable) ActionItem(Icons.Rounded.Share, "分享评论") {
                menu = false
                shareResource(context, path, item.id)
            }
            if (writable) {
                fun perform(action: String) {
                    menu = false
                    onAction(action)
                }
                ActionItem(Icons.Rounded.ThumbDown, "踩", enabled = !liking) { perform("踩") }
                ActionItem(Icons.Rounded.Flag, "举报", enabled = !liking) { perform("举报") }
                if (item.can?.delete == true) {
                    ActionItem(Icons.Rounded.DeleteOutline, "删除", enabled = !liking, destructive = true) { perform("删除") }
                }
            }
        }
    }
}
