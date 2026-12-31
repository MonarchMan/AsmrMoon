package dev.asmrmoon.ui.library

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
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.*

/** 复用现有默认排序图标。字段排序只生成视图，永远不改写自定义顺序。 */
@Composable
private fun PlaylistSort(sort: Int, detail: Boolean, select: (Int) -> Unit) {
    val labels = if (detail) listOf("自定义", "名称", "加入时间", "作者") else listOf("自定义", "名称", "创建时间")
    var open by remember { mutableStateOf(false) }
    Box {
        SortButton("歌单排序", SortSymbol.DEFAULT, labels[sort]) { open = true }
        ChoiceMenu("歌单排序", open, labels.indices.toList(), sort, { labels[it] }, { open = false }, select = select)
    }
}

/** 行和菜单分开接收长按，只有自定义顺序且未搜索时才能从更多按钮拖动。 */
@Composable
private fun PlaylistHandle(shell: Shell, drag: ListReorder, id: String?, key: String, keys: List<String>,
    open: () -> Unit) {
    val handle = Modifier.reorderHandle(drag, key, keys) { moved, target ->
        shell.vm.playlists.move(id, moved, target) { error ->
            if (error.isNotEmpty()) {
                drag.reject()
                shell.ui.message(error)
            }
        }
    }
    MoonIconButton(open, handle) {
        Icon(Icons.Rounded.MoreVert, if (id == null) "管理歌单" else "作品操作", Modifier.size(ResourceListStyle.action))
    }
}

/** 只展示用户创建的歌单，搜索、多选与拖动共用同一组歌单标识。 */
@Composable
internal fun PlaylistsScreen(shell: Shell) {
    val state = shell.vm.playlists
    val items by state.items.collectAsStateWithLifecycle()
    val error by state.error.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var first by remember(query, sort) { mutableStateOf<String?>(null) }
    val selecting = first != null
    val list = selectionList(rememberLazyListState(), selecting)
    val visible = remember(items, query, shell.device, sort) {
        val term = query.trim()
        val result = if (term.isEmpty()) items else items.filter { playlist ->
            playlist.name.contains(term, true) || playlist.paths.any { shell.resolve(it)?.matchesLibrary(term) == true }
        }
        when (sort) {
            1 -> result.sortedBy { it.name.lowercase() }
            2 -> result.sortedByDescending { it.creationIndex }
            else -> result
        }.associateBy { it.id }
    }
    val keys = remember(visible, items, sort) { visible.keys.toList() }
    val drag = rememberListReorder(list, keys, sort)
    val handles = if (sort == 0 && query.isBlank()) keys else emptyList()
    SelectionMode(shell, selecting) { first = null }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        BrowseChrome(!selecting && !compactSearch(shell.ui.searchFocused)) {
            Header("我的歌单", shell::back) {
                PlaylistSort(sort, false) { sort = it }
                Glyph(Icons.Rounded.Add, "新建歌单") { creating = true }
            }
        }
        SelectionFrame(first, visible.keys, false, { first = null }, actions = { selected, _ ->
            var deleting by remember { mutableStateOf<Set<String>?>(null) }
            BatchButton(Icons.Rounded.DeleteOutline, "删除", selected.isNotEmpty()) { deleting = selected }
            deleting?.let { ids ->
                DeletePlaylists(shell, ids, { deleting = null }) { first = null }
            }
        }) { selection ->
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
                item {
                    if (!selecting) LocalSearch(shell, query, "搜索歌单或作品") { query = it }
                    if (error != null) Label(error.orEmpty())
                    else if (query.isNotBlank() && visible.isEmpty()) Label("没有匹配的歌单")
                    else if (items.isEmpty() && query.isBlank()) Label("点右上角新建歌单，也可以从播放队列保存", Modifier.padding(16.dp), lines = 3)
                }
                itemsIndexed(drag.order(keys), key = { _, key -> key }) { index, key ->
                    val item = visible.getValue(key)
                    Row(Modifier.reorderMotion(this, drag, key).fillMaxWidth().resourceGroup(index, visible.size)
                        .resourceTarget(key, selection, { first = key }, { shell.mine("playlists/" + key) })
                        .heightIn(min = ResourceListStyle.rowHeight).padding(start = ResourceListStyle.groupInset, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap)) {
                        val cover = item.paths.firstNotNullOfOrNull { path -> shell.resolve(path)?.takeUnless { it.unavailable } }
                        if (cover == null) ResourcePlaceholder(Icons.AutoMirrored.Rounded.QueueMusic)
                        else ResourceArt(cover, cachedOnly = true)
                        Column(Modifier.weight(1f).padding(vertical = ResourceListStyle.textPadding)) {
                            ResourceTitle(item.name, previewOnHold = selection != null)
                            ResourceLabel("${item.paths.size} 个作品")
                        }
                        if (selection == null) PlaylistMenu(shell, item, drag, handles)
                        else selection.Mark(key, Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
    if (creating) PlaylistName(shell) { creating = false }
}

/** 同名检查提供即时反馈，仓库提交时还会在原子更新中按最新歌单复核。 */
@Composable
internal fun PlaylistName(shell: Shell, editing: Playlist? = null, stage: ((String) -> Unit)? = null, close: () -> Unit) {
    val state = shell.vm.playlists
    val items by state.items.collectAsStateWithLifecycle()
    var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    val value = name.trim()
    val duplicate = (value == "我的收藏" && editing?.name != value) || items.any { it.id != editing?.id && it.name.equals(value, ignoreCase = true) }
    FormDialog(onDismissRequest = close, singleField = true, title = { Text(if (editing == null) "新建歌单" else "重命名歌单") },
        text = {
            OutlinedTextField(value = name, onValueChange = { if (it.length <= 60) name = it },
                singleLine = true, label = { Text("歌单名称") }, isError = duplicate,
                supportingText = if (duplicate) ({ Text("歌单名称已存在") }) else null)
        }, dismissButton = { TextButton(close) { Text("取消") } },
        confirmButton = {
            TextButton({
                if (stage != null) stage(value)
                else if (editing == null) state.create(value, emptyList(), shell.ui.message)
                else state.rename(editing.id, value, shell.ui.message)
                close()
            }, enabled = !duplicate && value.isNotBlank() && value != editing?.name) {
                Text(if (editing == null) "创建" else "保存")
            }
        })
}

@Composable
private fun PlaylistMenu(shell: Shell, item: Playlist, drag: ListReorder, keys: List<String>) {
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Box {
        PlaylistHandle(shell, drag, null, item.id, keys) { expanded = true }
        MoonMenu("管理歌单", expanded, { expanded = false }) {
            ActionItem(Icons.Rounded.Edit, "重命名") { expanded = false; editing = true }
            ActionItem(Icons.Rounded.DeleteOutline, "删除歌单", destructive = true) { expanded = false; deleting = true }
        }
    }
    if (editing) PlaylistName(shell, item) { editing = false }
    if (deleting) DeletePlaylists(shell, setOf(item.id), { deleting = false }) {}
}

/** 确认后仅删除当时勾选的用户歌单，内置收藏没有可删除的 ID。 */
@Composable
private fun DeletePlaylists(shell: Shell, ids: Set<String>, close: () -> Unit, done: () -> Unit) {
    FormDialog(onDismissRequest = close, title = { Text("删除 ${ids.size} 张歌单？") },
        text = { Text("仅移除歌单，保留下载、收藏与当前队列。") },
        confirmButton = { TextButton({
            close()
            shell.vm.playlists.delete(ids, shell.ui.message, done)
        }) { Text("删除", color = colors.error) } },
        dismissButton = { TextButton(close) { Text("取消") } })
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
    var sort by rememberSaveable(id) { mutableIntStateOf(0) }
    var first by remember(id, query, sort) { mutableStateOf<String?>(null) }
    val selecting = first != null
    val list = selectionList(rememberLazyListState(), selecting)
    val rows = remember(entries, query, sort, item) {
        val filtered = LibraryMedia.ALL.applyTo(entries, query)
        when (sort) {
            1 -> filtered.sortedBy { it.title.lowercase() }
            2 -> {
                val byPath = filtered.associateBy { it.path }
                item?.added.orEmpty().asReversed().mapNotNull(byPath::get)
            }
            3 -> filtered.sortedBy { (it.device?.artist ?: authorOf(it)?.name).orEmpty().lowercase() }
            else -> filtered
        }
    }
    val byPath = remember(rows) { rows.associateBy { it.path } }
    val keys = remember(rows) { rows.map { it.path } }
    val handles = if (sort == 0 && query.isBlank()) keys else emptyList()
    val drag = rememberListReorder(list, keys, sort)
    SelectionMode(shell, selecting) { first = null }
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
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        BrowseChrome(!selecting && !compactSearch(shell.ui.searchFocused)) {
            Header(item?.name ?: "歌单", shell::back) {
                if (rows.isNotEmpty()) Glyph(Icons.Rounded.PlayArrow, "播放全部") { play(rows.first(), all = true) }
                val localLabel = if (local.any { it.origin == MediaOrigin.DEVICE }) "仅播本机" else "仅播已下载"
                if (local.isNotEmpty()) Glyph(Icons.Rounded.DownloadDone, localLabel) {
                    opening?.cancel()
                    shell.local(local.first(), local)
                }
            }
        }
        BatchFrame(shell, first, rows, emptySet(), { first = null }, removal = Removal.PLAYLIST, playlistId = id) { selection ->
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
                item {
                    if (!selecting) Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { LocalSearch(shell, query, "搜索歌单内的作品") { query = it } }
                        PlaylistSort(sort, true) { sort = it }
                    }
                    if (pendingIndex) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else if (rows.isEmpty() && query.isNotBlank()) Label("没有匹配的作品")
                    else if (rows.isEmpty()) Label(if (item == null) "正在读取歌单" else "打开作品的更多菜单，选择「加入歌单」",
                        Modifier.padding(16.dp), lines = 3)
                }
                itemsIndexed(drag.order(keys), key = { _, path -> path }) { index, path ->
                    val row = byPath.getValue(path)
                    val active = shell.playback.path == path
                    Row(Modifier.reorderMotion(this, drag, path).fillMaxWidth().resourceGroup(index, rows.size)
                        .resourceTarget(path, selection, { opening?.cancel(); first = path }, { play(row) })
                        .heightIn(min = ResourceListStyle.rowHeight).padding(start = ResourceListStyle.groupInset, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap)) {
                        ResourceArt(row, cachedOnly = true)
                        Column(Modifier.weight(1f).padding(vertical = ResourceListStyle.textPadding)) {
                            ResourceTitle(row.title, color = if (active) colors.primary else colors.onSurface,
                                previewOnHold = selection != null)
                            when {
                                row.unavailable -> ResourceLabel("资源已失效")
                                row.device != null -> ResourceLabel(row.device.artist ?: "本地媒体",
                                    if (selection != null) Modifier else Modifier.textAction("所在目录") { shell.locate(row) })
                                else -> authorOf(row)?.let { author ->
                                    ResourceLabel(author.name, if (selection != null) Modifier else
                                        Modifier.textAction("作者主页") { shell.locate(row, author) })
                                }
                            }
                        }
                        if (selection != null) selection.Mark(path, Modifier.padding(12.dp))
                        else {
                            if (active) Icon(Icons.Rounded.GraphicEq, "当前作品", Modifier.size(ResourceListStyle.action), tint = colors.primary)
                            else if (path in offline) Icon(Icons.Rounded.DownloadDone, "已下载", Modifier.size(ResourceListStyle.action), tint = colors.primary)
                            PlaylistTrackMenu(shell, id, row, rows, handles, drag)
                        }
                    }
                }
            }
        }
    }
}

/** 单曲菜单只保留常用操作。上下移动也可通过更多按钮的读屏动作执行。 */
@Composable
private fun PlaylistTrackMenu(shell: Shell, id: String, row: MediaEntry, rows: List<MediaEntry>,
    handles: List<String>, drag: ListReorder) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    if (adding) AddToPlaylist(shell, listOf(row)) { adding = false }
    Box {
        PlaylistHandle(shell, drag, id, row.path, handles) { open = true }
        MoonMenu("作品操作", open, { open = false }) {
            ActionItem(Icons.Rounded.Info, "详情") { open = false; shell.details(row, rows) }
            if (!row.unavailable) ActionItem(Icons.Rounded.LibraryAdd, "加入歌单") { open = false; adding = true }
            if (row.unavailable && shell.device?.containsKey(row.path) == true) {
                ActionItem(Icons.Rounded.FindInPage, "重新定位") { open = false; shell.ui.relinkRequest = row }
            }
            ActionItem(Icons.Rounded.RemoveCircleOutline, "从歌单移除", destructive = true) {
                open = false
                shell.vm.playlists.remove(id, row.path, shell.ui.message)
            }
        }
    }
}
