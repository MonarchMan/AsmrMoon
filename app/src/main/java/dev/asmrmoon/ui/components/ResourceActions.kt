package dev.asmrmoon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.net.toUri
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors

/** 资料库作者头像只提供长按锚点，作品角标与常规列表按钮共用菜单。 */
internal enum class MenuPlacement { BUTTON, CORNER, LONG_PRESS }

/** 收藏入口固定操作所属来源。历史与未指定的入口沿用全局收藏偏好。 */
internal enum class LibrarySection(val destination: FavoriteDestination? = null) {
    HISTORY, FAVORITES(FavoriteDestination.LOCAL), SITE(FavoriteDestination.SITE), SITE_UNFILTERED(FavoriteDestination.SITE)
}
internal val LocalLibrarySection = staticCompositionLocalOf<LibrarySection?> { null }

/** 每个条目持有独立锚点。同一作品出现在多个列表时，仅展开被操作的菜单。 */
@Composable
internal fun ResourceMenu(shell: Shell, item: MediaEntry, rows: List<MediaEntry>, cloud: Boolean = false,
    player: Boolean = false, placement: MenuPlacement = MenuPlacement.BUTTON, anchor: Any = remember(item.path) { Any() },
    localOnly: Boolean = false, onSelect: (() -> Unit)? = null, beforeOpen: () -> Unit = {}) {
    val ui = shell.ui
    val files by shell.vm.offline.collectAsStateWithLifecycle()
    val saved = files[item.path]
    var adding by remember(item.path) { mutableStateOf(false) }
    if (adding) dev.asmrmoon.ui.library.AddToPlaylist(shell, listOf(item.path)) { adding = false }
    var deleting by remember(item.path) { mutableStateOf(false) }
    var subscribing by remember(item.path) { mutableStateOf(false) }
    if (subscribing) {
        val rules by shell.vm.subscriptions.collectAsStateWithLifecycle()
        dev.asmrmoon.ui.settings.SubscriptionEditor(shell, item.path, rules.find { it.path == item.path }) {
            subscribing = false
        }
    }
    if (deleting && saved != null) DeleteDownloads(listOf(saved), shell) { deleting = false }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun close() { if (ui.actions === anchor) ui.actions = null }
    DisposableEffect(anchor, ui) { onDispose { close() } }
    Box {
        val open = { beforeOpen(); ui.actions = anchor }
        when (placement) {
            MenuPlacement.BUTTON -> Glyph(Icons.Rounded.MoreHoriz,
                "更多操作", action = open)
            // 48 dp 触控区会覆盖小格的部分封面，按住这里也应选中，短按仍开菜单。
            MenuPlacement.CORNER -> Box(Modifier.size(48.dp).clip(CircleShape)
                .then(if (onSelect != null) Modifier.selectionClick(item.path, onSelect, open, Role.Button)
                    else Modifier.clickable(role = Role.Button, onClick = open))
                .padding(4.dp), contentAlignment = Alignment.TopEnd) {
                Icon(Icons.Rounded.MoreHoriz, "更多操作", Modifier.size(24.dp)
                    .background(colors.surface.copy(alpha = .9f), CircleShape).padding(2.dp), tint = colors.onSurface)
            }
            MenuPlacement.LONG_PRESS -> Unit
        }
        MoonMenu("更多操作", ui.actions === anchor, ::close) {
            val deviceActions = dev.asmrmoon.ui.library.LocalDeviceActions.current
            if (item.origin == MediaOrigin.DEVICE && item.kind == MediaType.FOLDER) {
                ActionItem(Icons.Rounded.FolderOpen, "打开文件夹") {
                    close()
                    shell.nav.navigate("device/${item.path}") { launchSingleTop = true }
                }
                if (deviceActions != null && item.path in deviceActions.roots) {
                    ActionItem(Icons.Rounded.RemoveCircleOutline, "移除文件夹") { close(); deviceActions.remove(item) }
                }
                return@MoonMenu
            }
            if (item.kind != MediaType.FOLDER && !item.unavailable) {
                ActionItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "加入队列") {
                    close()
                    shell.access(item) { ui.message(when {
                        shell.playback.controller == null -> "正在连接播放服务"
                        shell.vm.player.append(item, localOnly) -> "已添加到播放队列"
                        else -> "已在播放队列中"
                    }) }
                }
                // 当前作品不能插入自身之后，其他已排队的作品可直接提前。
                if (item.path != shell.playback.path) ActionItem(Icons.Rounded.SkipNext, "下一首播放") {
                    close()
                    shell.access(item) { ui.message(when {
                        shell.playback.controller == null -> "正在连接播放服务"
                        !shell.vm.player.playNext(item, localOnly) -> "已在播放队列中"
                        shell.playback.path == null -> "已添加到播放队列"
                        else -> "已设为下一首"
                    }) }
                }
                ActionItem(Icons.Rounded.LibraryAdd, "加入歌单") {
                    close()
                    shell.access(item) { adding = true }
                }
            }
            val section = LocalLibrarySection.current
            if (section == LibrarySection.HISTORY) {
                if (!item.unavailable) ActionItem(Icons.Rounded.Replay, "从头播放") {
                    close()
                    shell.start(item, rows, fromStart = true)
                }
                ActionItem(Icons.Rounded.History, "移除记录") {
                    close()
                    shell.vm.library.removeRecent(item.path)
                    ui.message("已移除播放记录，保留播放进度")
                }
            }
            ActionItem(Icons.Rounded.Info, "详情") {
                close()
                if (player) ui.selectPlayerTab(0) else shell.details(item, rows, section, localOnly)
            }
            val device = item.origin == MediaOrigin.DEVICE
            val target = if (device) FavoriteDestination.LOCAL else section?.destination
            val liked = favoriteChecked(shell, item, cloud, target)
            if (!device || !item.unavailable || liked) {
                val label = if (liked) "取消${target?.title ?: "收藏"}" else "收藏"
                ActionItem(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, label) {
                    close()
                    shell.favorite(item, cloud, target)
                }
            }
            // 失效但仍在索引中的文档才有原件可重新定位。已主动移除的记录只允许清理。
            if (device) {
                if (item.unavailable && shell.device?.containsKey(item.path) == true) {
                    ActionItem(Icons.Rounded.FindInPage, "重新定位") { close(); ui.relinkRequest = item }
                }
                if (deviceActions != null) ActionItem(Icons.Rounded.RemoveCircleOutline, "从媒体库移除") {
                    close()
                    deviceActions.remove(item)
                }
                return@MoonMenu
            }
            if (saved != null) ActionItem(Icons.Rounded.DeleteOutline, "删除下载") {
                close(); deleting = true
            } else if (!item.unavailable) ActionItem(Icons.Rounded.Download, "下载") {
                close()
                shell.access(item) {
                    shell.vm.download(item)
                }
            }
            if (item.kind == MediaType.FOLDER && !item.unavailable && item.path != "/") {
                ActionItem(Icons.Rounded.AttachFile, "附件") {
                    close()
                    shell.access(item) {
                        ui.libraryPanel = null
                        shell.nav.navigate("attachments/" + android.net.Uri.encode(item.path))
                    }
                }
                val rules by shell.vm.subscriptions.collectAsStateWithLifecycle()
                val exists = rules.any { it.path == item.path }
                ActionItem(Icons.Rounded.Subscriptions, if (exists) "管理订阅" else "订阅下载") {
                    close()
                    if (exists) shell.nav.navigate("subscriptions")
                    else shell.access(item) { subscribing = true }
                }
            }
            ActionItem(Icons.Rounded.Share, "分享") {
                close()
                if (saved != null && item.kind != MediaType.HLS) shareDownload(context, saved)
                else dev.asmrmoon.ui.detail.shareResource(context, item.path)
            }
            if (player) {
                authorOf(item)?.let { author -> ActionItem(Icons.Rounded.Person, "作者") { close(); shell.folder(author) } }
                ActionItem(Icons.Rounded.Forum, "评论") { close(); ui.discussion = item.path }
            }
        }
    }
}

/** 只向用户手动选中的目标应用授予单文件读权限。 */
internal fun shareDownload(context: android.content.Context, file: Offline) {
    val uri = file.uri.toUri()
    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.name.substringAfterLast('.').lowercase())
            ?: "application/octet-stream"
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(android.content.Intent.createChooser(intent, null))
}

/** 用户确认后只删除下载文件，收藏、历史、播放进度保持不变。 */
@Composable
internal fun DeleteDownloads(rows: List<Offline>, shell: Shell, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("删除 ${rows.size} 个本地文件？") },
        text = { Text("仅移除所选下载，保留收藏、历史与播放进度。") },
        confirmButton = { TextButton(onClick = { shell.vm.deleteDownloads(rows); close() }) { Text("删除") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

/** 使用系统菜单项的最小触控高度、键盘导航和焦点反馈。 */
@Composable
private fun ActionItem(icon: ImageVector, label: String, action: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) },
        modifier = Modifier.clip(RoundedCornerShape(12.dp)), onClick = action)
}
