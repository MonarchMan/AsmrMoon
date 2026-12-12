package dev.asmrmoon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors

/** 作者头像只提供长按锚点，作品角标与常规列表按钮共用菜单。 */
internal enum class MenuPlacement { BUTTON, CORNER, LONG_PRESS }

/** 每个条目持有独立锚点。同一作品出现在多个列表时，仅展开被操作的菜单。 */
@Composable
internal fun ResourceMenu(shell: Shell, item: MediaEntry, rows: List<MediaEntry>, cloud: Boolean = false,
    player: Boolean = false, placement: MenuPlacement = MenuPlacement.BUTTON, anchor: Any = remember(item.path) { Any() },
    beforeOpen: () -> Unit = {}) {
    val ui = shell.ui
    val context = androidx.compose.ui.platform.LocalContext.current
    fun close() { if (ui.actions === anchor) ui.actions = null }
    DisposableEffect(anchor, ui) { onDispose { close() } }
    Box {
        val open = { beforeOpen(); ui.actions = anchor }
        when (placement) {
            MenuPlacement.BUTTON -> Glyph(if (player) Icons.Rounded.MoreHoriz else Icons.Rounded.MoreVert,
                "更多操作", action = open)
            // 只移动可见角标，保留 48 dp 触控区，圆形裁剪让格子中央仍可点按播放。
            MenuPlacement.CORNER -> Box(Modifier.size(48.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClick = open).padding(4.dp), contentAlignment = Alignment.TopEnd) {
                Icon(Icons.Rounded.MoreHoriz, "更多操作", Modifier.size(24.dp)
                    .background(colors.surface.copy(alpha = .9f), CircleShape).padding(2.dp), tint = colors.onSurface)
            }
            MenuPlacement.LONG_PRESS -> Unit
        }
        DropdownMenu(ui.actions === anchor, ::close) {
            if (item.kind != MediaType.FOLDER && !item.unavailable) ActionItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "加入队列") {
                close()
                shell.access(item) { ui.message(when {
                    shell.playback.controller == null -> "正在连接播放服务"
                    shell.vm.player.append(item) -> "已添加到播放队列"
                    else -> "已在播放队列中"
                }) }
            }
            ActionItem(Icons.Rounded.Info, "详情") {
                close()
                if (player) ui.selectPlayerTab(0) else shell.details(item, rows, cloud)
            }
            val liked = favoriteChecked(shell, item, cloud)
            ActionItem(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "取消收藏" else "收藏") {
                close(); shell.favorite(item, cloud)
            }
            if (!item.unavailable) ActionItem(Icons.Rounded.Download, "下载") {
                close()
                shell.access(item) {
                    try { shell.vm.download(item); ui.message("已加入下载任务") }
                    catch (_: IllegalStateException) { ui.message("请回到应用前台后重新下载") }
                }
            }
            ActionItem(Icons.Rounded.Share, "分享") {
                close()
                dev.asmrmoon.ui.detail.shareResource(context, item.path)
            }
            if (player) {
                authorOf(item)?.let { author -> ActionItem(Icons.Rounded.Person, "作者") { close(); shell.folder(author) } }
                ActionItem(Icons.Rounded.Forum, "评论") { close(); ui.discussion = item.path }
            }
        }
    }
}

/** 使用系统菜单项的最小触控高度、键盘导航和焦点反馈。 */
@Composable
private fun ActionItem(icon: ImageVector, label: String, action: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = action)
}
