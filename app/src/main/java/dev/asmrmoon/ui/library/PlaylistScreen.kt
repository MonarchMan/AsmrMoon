package dev.asmrmoon.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.matchesLibrary
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.Playlist
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.*

/** 设备歌单独立于登录身份，进入详情使用稳定标识，重命名不影响返回栈。 */
@Composable
internal fun PlaylistsScreen(shell: Shell) {
    val state = shell.vm.playlists
    val items by state.items.collectAsStateWithLifecycle()
    val error by state.error.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val visible = remember(items, query, shell.device) {
        val term = query.trim()
        if (term.isEmpty()) items else items.filter { playlist ->
            playlist.name.contains(term, true) || playlist.paths.any { shell.resolve(it)?.matchesLibrary(term) == true }
        }
    }
    PageList(shell, "我的歌单", back = true, actions = {
        Glyph(Icons.Rounded.Add, "新建歌单") { creating = true }
    }) {
        item { LocalSearch(shell, query, "搜索歌单或作品") { query = it } }
        if (items.isNotEmpty() && visible.isEmpty()) item { Label("没有匹配的歌单") }
        if (items.isEmpty()) item {
            Label(error ?: "点右上角新建歌单，也可以从播放队列保存", Modifier.padding(16.dp), lines = 3)
        }
        itemsIndexed(visible, key = { _, item -> item.id }) { index, item ->
            Row(Modifier.fillMaxWidth().resourceGroup(index, visible.size)
                .clickable { shell.mine("playlists/" + item.id) }
                .heightIn(min = 68.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val first = item.paths.firstNotNullOfOrNull { path -> shell.resolve(path)?.takeUnless { it.unavailable } }
                if (first == null) MenuIcon(Icons.AutoMirrored.Rounded.QueueMusic)
                else MoonArt(first, Modifier.size(46.dp), cachedOnly = true)
                Column(Modifier.weight(1f)) {
                    NameText(item.name, fontWeight = FontWeight.Medium)
                    Label("${item.paths.size} 个作品")
                }
                PlaylistMenu(shell, item)
            }
        }
    }
    if (creating) PlaylistName(shell) { creating = false }
}

/** 作品和队列共用同一入口。点击已有歌单追加去重，也可新建并一次写入本次选择。 */
@Composable
internal fun AddToPlaylist(shell: Shell, paths: List<String>, close: () -> Unit) {
    val state = shell.vm.playlists
    val items by state.items.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (items.isEmpty() || creating) PlaylistName(shell, paths = paths, close = close)
    else AlertDialog(onDismissRequest = close, title = { Text("加入歌单") },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                item { MenuRow(Icons.Rounded.Add, "新建歌单") { creating = true } }
                items(items, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().rowPress {
                        state.add(item.id, paths, shell.ui.message)
                        close()
                    }.heightIn(min = 54.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MenuIcon(Icons.AutoMirrored.Rounded.QueueMusic)
                        NameText(item.name, Modifier.weight(1f))
                        Label(item.paths.size.toString())
                    }
                }
            }
        }, confirmButton = { TextButton(close) { Text("取消") } })
}

/** 同名检查提供即时反馈，仓库提交时还会在原子更新中按最新歌单复核。 */
@Composable
private fun PlaylistName(shell: Shell, editing: Playlist? = null, paths: List<String> = emptyList(), close: () -> Unit) {
    val state = shell.vm.playlists
    val items by state.items.collectAsStateWithLifecycle()
    var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    val value = name.trim()
    val duplicate = items.any { it.id != editing?.id && it.name.equals(value, ignoreCase = true) }
    FormDialog(onDismissRequest = close, singleField = true, title = { Text(if (editing == null) "新建歌单" else "重命名歌单") },
        text = {
            OutlinedTextField(value = name, onValueChange = { if (it.length <= 60) name = it },
                singleLine = true, label = { Text("歌单名称") }, isError = duplicate,
                supportingText = if (duplicate) ({ Text("歌单名称已存在") }) else null)
        }, dismissButton = { TextButton(close) { Text("取消") } },
        confirmButton = {
            TextButton({
                if (editing == null) state.create(value, paths, shell.ui.message)
                else state.rename(editing.id, value, shell.ui.message)
                close()
            }, enabled = !duplicate && value.isNotBlank() && value != editing?.name) {
                Text(if (editing == null) "创建" else "保存")
            }
        })
}

@Composable
private fun PlaylistMenu(shell: Shell, item: Playlist) {
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Box {
        Glyph(Icons.Rounded.MoreVert, "管理歌单") { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem({ Text("重命名") }, { expanded = false; editing = true })
            DropdownMenuItem({ Text("删除歌单", color = colors.error) }, { expanded = false; deleting = true })
        }
    }
    if (editing) PlaylistName(shell, item) { editing = false }
    if (deleting) FormDialog(onDismissRequest = { deleting = false }, title = { Text("删除歌单？") },
        text = { Text("仅移除「${item.name}」，保留下载、收藏与当前队列。") },
        confirmButton = { TextButton({
            deleting = false
            shell.vm.playlists.delete(item.id, shell.ui.message)
        }) { Text("删除", color = colors.error) } },
        dismissButton = { TextButton({ deleting = false }) { Text("取消") } })
}

/** 默认按歌单顺序混排播放，离线入口只取已发布的下载和仍获授权的本机原件。 */
@Composable
internal fun PlaylistScreen(shell: Shell, id: String) {
    val state = shell.vm.playlists
    val items by state.items.collectAsStateWithLifecycle()
    val offline by shell.vm.offline.collectAsStateWithLifecycle()
    val item = items.find { it.id == id }
    var query by rememberSaveable(id) { mutableStateOf("") }
    val pendingIndex = shell.device == null && item?.paths?.any(::isDeviceId) == true
    val entries = remember(item, shell.device) {
        if (pendingIndex) emptyList() else item?.paths.orEmpty().mapNotNull(shell::resolve)
    }
    val rows = remember(entries, query) { LibraryMedia.ALL.applyTo(entries, query) }
    val local = remember(rows, offline) { offlinePlaylist(rows, offline.keys) }
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf<Job?>(null) }
    fun play(row: MediaEntry, all: Boolean = false) {
        opening?.cancel()
        opening = scope.launch {
            try {
                // 播放全部只跳过明确下架的前导项。网络失败或受限时仍走原有提示和验证。
                for ((index, candidate) in (if (all) rows else listOf(row)).withIndex()) {
                    val checked = state.resolve(candidate)
                    ensureActive()
                    if (all && checked.unavailable) continue
                    shell.start(checked, rows.drop(index).map { if (it.path == candidate.path) checked else it })
                    return@launch
                }
                shell.ui.message("歌单内的作品均已失效")
            } catch (e: Exception) { ensureActive(); shell.ui.message(describe(e)) }
        }
    }
    PageList(shell, item?.name ?: "歌单", back = true, actions = {
        if (rows.isNotEmpty()) Glyph(Icons.Rounded.PlayArrow, "播放全部") { play(rows.first(), all = true) }
        val localLabel = if (local.any { it.origin == MediaOrigin.DEVICE }) "仅播本机" else "仅播已下载"
        if (local.isNotEmpty()) Glyph(Icons.Rounded.DownloadDone, localLabel) {
            opening?.cancel()
            shell.local(local.first(), local)
        }
    }) {
        item { LocalSearch(shell, query, "搜索歌单内的作品") { query = it } }
        if (pendingIndex) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (rows.isEmpty() && query.isNotBlank()) item { Label("没有匹配的作品") }
        else if (rows.isEmpty()) item {
            Label(if (item == null) "正在读取歌单" else "打开作品的更多菜单，选择「加入歌单」",
                Modifier.padding(16.dp), lines = 3)
        }
        itemsIndexed(rows, key = { _, row -> row.path }) { index, row ->
            val active = shell.playback.path == row.path
            Row(Modifier.animateItem().fillMaxWidth().resourceGroup(index, rows.size)
                .clickable { play(row) }.heightIn(min = 68.dp).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MoonArt(row, Modifier.size(46.dp), cachedOnly = true)
                Column(Modifier.weight(1f)) {
                    NameText(row.title, color = if (active) colors.primary else colors.onSurface)
                    when {
                        row.unavailable -> Label("资源已失效")
                        row.device != null -> Label(row.device.artist ?: "本地媒体",
                            Modifier.textAction("所在目录") { shell.locate(row) })
                        else -> authorOf(row)?.let { author ->
                            Label(author.name, Modifier.textAction("作者主页") { shell.locate(row, author) })
                        }
                    }
                }
                if (active) Icon(Icons.Rounded.GraphicEq, "当前作品", tint = colors.primary)
                else if (row.path in offline) Icon(Icons.Rounded.DownloadDone, "已下载", tint = colors.primary)
                var open by remember { mutableStateOf(false) }
                fun move(target: Int) = state.move(id, row.path, rows[target].path) {
                    if (it.isNotEmpty()) shell.ui.message(it)
                }
                Box {
                    Glyph(Icons.Rounded.MoreVert, "作品操作") { open = true }
                    DropdownMenu(open, { open = false }) {
                        DropdownMenuItem({ Text("详情") }, { open = false; shell.details(row, rows) })
                        if (!row.unavailable) DropdownMenuItem({ Text("所在目录") }, {
                            open = false
                            shell.locate(row)
                        })
                        if (row.unavailable && shell.device?.containsKey(row.path) == true) {
                            DropdownMenuItem({ Text("重新定位") }, { open = false; shell.ui.relinkRequest = row })
                        }
                        if (query.isBlank()) {
                            if (index > 0) DropdownMenuItem({ Text("上移") }, { open = false; move(index - 1) })
                            if (index < rows.lastIndex) DropdownMenuItem({ Text("下移") }, { open = false; move(index + 1) })
                            if (index > 1) DropdownMenuItem({ Text("置顶") }, { open = false; move(0) })
                        }
                        DropdownMenuItem({ Text("从歌单移除", color = colors.error) }, {
                            open = false
                            state.remove(id, row.path, shell.ui.message)
                        })
                    }
                }
            }
        }
    }
}
