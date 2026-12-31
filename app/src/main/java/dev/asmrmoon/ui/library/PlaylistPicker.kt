package dev.asmrmoon.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle
import kotlinx.coroutines.launch

/** 单项、批量和队列共用。新歌单仅暂存名称，取消整个选择框时不留下空歌单。 */
@Composable
internal fun AddToPlaylist(shell: Shell, entries: List<MediaEntry>, complete: (Set<String>) -> Unit = {}, close: () -> Unit) {
    val vm = shell.vm
    val items by vm.playlists.items.collectAsStateWithLifecycle()
    val error by vm.playlists.error.collectAsStateWithLifecycle()
    val preference by vm.settings.destination.collectAsStateWithLifecycle()
    val owner by vm.account.username.collectAsStateWithLifecycle()
    val busy by vm.batches.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val rows = remember { entries.distinctBy { it.path } }
    val paths = remember { rows.filter { it.kind != MediaType.FOLDER }.map { it.path } }
    val localOnly = rows.all { it.origin == MediaOrigin.DEVICE }
    val destination = if (localOnly) FavoriteDestination.LOCAL else preference
    val site = destination != FavoriteDestination.LOCAL
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var favorite by remember(owner, destination) { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val membership by vm.library.site.membership.collectAsStateWithLifecycle()
    LaunchedEffect(owner, site) {
        if (site && owner != null) rows.filter { it.origin != MediaOrigin.DEVICE }.forEach { vm.library.site.observe(it.path) }
    }
    val saved = rows.count { row ->
        val local = row.path in shell.liked
        val online = membership[row.path] == true
        when {
            row.origin == MediaOrigin.DEVICE || !site -> local
            destination == FavoriteDestination.BOTH -> online && local
            else -> online
        }
    }
    fun submit() {
        if (saving) return
        if (favorite && site && owner == null) {
            close()
            shell.account()
            return
        }
        if (favorite && site && owner == "已保存的账号") {
            shell.ui.message("请先联网验证账号")
            return
        }
        val target = destination.takeIf { favorite }
        val ids = chosen
        val newName = name
        val account = owner
        saving = true
        scope.launch {
            val remaining = vm.batches.save(rows, ids, newName, account, target)
            saving = false
            close()
            complete(remaining)
        }
    }
    if (creating) {
        PlaylistName(shell, stage = { name = it }) { creating = false }
        return
    }
    val canSave = !busy && !saving && (favorite || chosen.isNotEmpty() || name != null)
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text("加入歌单") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    val hint = when (destination) {
                        FavoriteDestination.LOCAL -> "本地收藏"
                        FavoriteDestination.SITE -> "站点收藏"
                        FavoriteDestination.BOTH -> "本地和站点收藏"
                    }
                    PlaylistTarget(Icons.Rounded.FavoriteBorder, "我的收藏", hint, saved, rows.size,
                        favorite, !saving) { favorite = it }
                    if (site && favorite) Label("确认后将写入账号「${owner ?: "请先登录"}」的站点收藏。本机文件仅存本地。", lines = 4)
                    if (paths.size < rows.size) Label("目录仅可加入我的收藏，普通歌单只收录音视频。", lines = 3)
                    error?.let { Label(it) }
                    if (paths.isNotEmpty() && name == null)
                        MenuRow(Icons.Rounded.Add, "新建歌单") { if (!saving) creating = true }
                    name?.let { title ->
                        PlaylistTarget(Icons.AutoMirrored.Rounded.QueueMusic, title, "新建歌单", 0, paths.size,
                            true, !saving) { name = null }
                    }
                }
                if (paths.isNotEmpty()) items(items, key = { it.id }) { item ->
                    val count = remember(item.paths, paths) {
                        val known = item.paths.toHashSet()
                        paths.count { it in known }
                    }
                    PlaylistTarget(Icons.AutoMirrored.Rounded.QueueMusic, item.name, "${item.paths.size} 个作品",
                        count, paths.size, item.id in chosen, !saving) {
                        chosen = if (it) chosen + item.id else chosen - item.id
                    }
                }
            }
        }, confirmButton = { TextButton(::submit, enabled = canSave) {
            Text(if (saving) "正在加入" else if (favorite && site && owner == null) "登录" else "确定")
        } }, dismissButton = { TextButton(close, enabled = !saving) { Text("取消") } })
}

/** 已收录项的勾选只读，部分收录时允许补齐，绝不通过取消勾选删除原有作品。 */
@Composable
private fun PlaylistTarget(icon: ImageVector, title: String, hint: String, count: Int, total: Int,
    chosen: Boolean, enabled: Boolean, toggle: (Boolean) -> Unit) {
    val full = count == total
    Row(Modifier.fillMaxWidth().toggleable(full || chosen, enabled && !full, Role.Checkbox, onValueChange = toggle)
        .heightIn(min = ResourceListStyle.rowHeight).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap)) {
        MenuIcon(icon)
        Column(Modifier.weight(1f).padding(vertical = ResourceListStyle.textPadding)) {
            ResourceTitle(title)
            ResourceLabel(when {
                full -> "$hint · 已收录"
                count > 0 -> "$hint · 已收录 $count/$total"
                else -> hint
            }, lines = 2)
        }
        Checkbox(full || chosen, null, enabled = enabled && !full)
    }
}
