package dev.asmrmoon.ui.community

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.asmrmoon.data.repository.chatImage
import dev.asmrmoon.data.repository.validUser
import dev.asmrmoon.domain.commentUrl
import dev.asmrmoon.model.Comment
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.TierIcon
import dev.asmrmoon.ui.detail.shareResource
import dev.asmrmoon.ui.theme.colors

/** 所有楼内回复和分页行只缩进一次。底色与细线贴合行边界，跨行保持连续。 */
@Composable
internal fun Modifier.threadSurface(reply: Boolean): Modifier {
    if (!reply) return this
    val tint = colors.primary
    return padding(start = 32.dp).drawBehind {
        drawRect(tint, alpha = .045f)
        val width = .5.dp.toPx().coerceAtLeast(1f)
        val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
        drawRect(tint, Offset(start, 0f), Size(width, size.height), alpha = .22f)
    }.padding(horizontal = 10.dp)
}

/** 主楼与回复共用一行结构。展开状态和数量由列表提供，操作始终针对当前评论。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CommentRow(
    item: Comment, reply: Boolean, expanded: Boolean, count: Int, signedIn: Boolean, writable: Boolean,
    path: String, onToggle: () -> Unit, onCard: (String) -> Unit, onContext: (Long) -> Unit, onAction: (String) -> Unit,
    fullText: Boolean, onTextToggle: () -> Unit, deleted: Boolean,
) {
    Column(Modifier.fillMaxWidth().threadSurface(reply).padding(top = 4.dp)) {
        if (deleted) {
            Text("此评论已删除", Modifier.padding(vertical = 8.dp), color = colors.onSurfaceVariant)
        } else {
            CommentHeader(item, reply, signedIn, onCard, onContext)
            ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(
                fontSize = if (reply) 15.sp else 16.sp, lineHeight = if (reply) 22.sp else 24.sp,
            )) {
                ThreadBody(item.html, reply, fullText, onTextToggle)
            }
        }
        // 大字体下操作换行，避免横向滑动才能找到「更多」。
        FlowRow(Modifier.fillMaxWidth()) {
            if (count > 0) {
                val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180), label = "回复展开状态")
                TextButton(onToggle, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp).rotate(angle))
                    Text(if (expanded) "收起回复" else "展开 ${count} 条回复")
                }
            }
            if (writable && !deleted) CommentButton("回复") { onAction("回复") }
            if (!deleted) CommentMenu(item, writable, path, onContext, onAction)
        }
    }
}

/** 日期单独成行，作者和实际回复对象各自省略、长按查看。资料卡只使用发言人的有效标识。 */
@Composable
private fun CommentHeader(item: Comment, reply: Boolean, signedIn: Boolean, onCard: (String) -> Unit,
    onContext: (Long) -> Unit) {
    val author = item.author
    val name = author?.name?.trim().orEmpty().ifBlank { "匿名" }
    val target = item.reply_to?.takeIf { reply }?.name?.trim()?.takeIf(String::isNotEmpty)
    val uuid = remember(author?.uuid) { author?.uuid?.takeIf(::validUser) }
    val card = if (signedIn && uuid != null) Modifier.clickable(onClickLabel = "查看${name}的资料") {
        onCard(uuid)
    } else Modifier
    Row(Modifier.fillMaxWidth().then(card).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CommentAvatar(author?.pic, name, reply)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                NameText(name, Modifier.weight(1f, fill = false), color = colors.primary,
                    fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (author?.kind == null || author.kind == "user") TierIcon(author?.tier, 16.dp, describe = true)
                if (target != null) {
                    Text("回复", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    val parent = item.reply_to.id.takeIf { it > 0 && (item.parent_id == null || it == item.parent_id) }
                    NameText(target, Modifier.weight(1f, fill = false)
                        .then(if (parent != null) Modifier.clickable(onClickLabel = "定位被回复评论") {
                            onContext(parent)
                        }.sizeIn(minWidth = 48.dp, minHeight = 48.dp) else Modifier),
                        color = colors.primary, fontSize = 14.sp)
                }
            }
            item.created_at?.take(10)?.takeIf(String::isNotBlank)?.let {
                Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** 只请求已通过站点域名校验的头像。缺图、加载中和加载失败时按完整 Unicode 码点取首字。 */
@Composable
private fun CommentAvatar(pic: String?, name: String, reply: Boolean) {
    val url = remember(pic) { chatImage(pic) }
    var loaded by remember(url) { mutableStateOf(false) }
    Box(Modifier.size(if (reply) 26.dp else 36.dp).clip(CircleShape).background(colors.primaryContainer),
        contentAlignment = Alignment.Center) {
        if (!loaded) Text(name.take(Character.charCount(name.codePointAt(0))), Modifier.clearAndSetSemantics { },
            color = colors.onPrimaryContainer, fontSize = if (reply) 12.sp else 15.sp, maxLines = 1)
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

/** 文字按钮统一触控尺寸，缩窄横向内边距给回复计数留出空间。 */
@Composable
private fun CommentButton(label: String, click: () -> Unit) {
    TextButton(click, Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentPadding = PaddingValues(horizontal = 6.dp)) { Text(label) }
}

/** 只读状态仍可查看上下文、分享有效链接，写操作须同时满足页面和单条评论的权限。 */
@Composable
private fun CommentMenu(item: Comment, writable: Boolean, path: String, onContext: (Long) -> Unit,
    onAction: (String) -> Unit) {
    val context = LocalContext.current
    var menu by remember(item.id) { mutableStateOf(false) }
    Box {
        CommentButton("更多 · ${item.up} 赞") { menu = true }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("查看上下文") }, {
                menu = false
                onContext(item.id)
            })
            if (commentUrl(path, item.id) != null) DropdownMenuItem({ Text("分享评论") }, {
                menu = false
                shareResource(context, path, item.id)
            })
            if (writable) {
                val actions = listOf("赞", "踩", "举报") + if (item.can?.delete == true) listOf("删除") else emptyList()
                actions.forEach { action ->
                    DropdownMenuItem({ Text(action) }, { menu = false; onAction(action) })
                }
            }
        }
    }
}
