package dev.asmrmoon.ui.library

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.DirectorySort
import dev.asmrmoon.domain.deviceRows
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.navigation.ShellState
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 仅本机目录的菜单有索引管理操作，队列和播放器的菜单不会误移除文件。 */
internal class DeviceActions(val roots: Set<String>, val remove: (MediaEntry) -> Unit)
internal val LocalDeviceActions = compositionLocalOf<DeviceActions?> { null }

/** 多个页面共用一个系统选择器。选择期间只保存待修复的 ID，不把授权地址带进导航状态。 */
@Composable
internal fun DeviceRelinkPicker(ui: ShellState, state: DeviceMediaState) {
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = pending
        pending = null
        if (id != null && uri != null) state.relink(id, uri)
    }
    val request = ui.relinkRequest
    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        ui.relinkRequest = null
        if (state.busy.value) {
            ui.message("本地媒体更新中，请稍后重试")
            return@LaunchedEffect
        }
        pending = request.path
        try {
            picker.launch(arrayOf(if (request.kind == MediaType.VIDEO) "video/*" else "audio/*"))
        } catch (_: ActivityNotFoundException) {
            pending = null
            ui.message("未找到系统文件选择器")
        }
    }
}

/** 每一层独立保存搜索、排序与滚动位置。文件夹始终从系统选择，不能由站点路径打开。 */
@Composable
internal fun DeviceMediaScreen(shell: Shell, entry: androidx.navigation.NavBackStackEntry, parent: String? = null) {
    val state = shell.vm.device
    val index by state.index.collectAsStateWithLifecycle()
    val folders by state.folders.collectAsStateWithLifecycle()
    val busy by state.busy.collectAsStateWithLifecycle()
    val scope = folders?.find { it.id == parent }
    val browse = rememberLazyListState()
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LibraryMedia.ALL) }
    var sort by rememberSaveable { mutableStateOf(DirectorySort.ORIGINAL) }
    var first by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<MediaEntry?>(null) }
    val selecting = first != null
    val list = selectionList(browse, selecting)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), state::importFiles)
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), state::addFolder)
    fun choose(folder: Boolean) {
        menu = false
        try {
            if (folder) tree.launch(null) else picker.launch(arrayOf("audio/*", "video/*"))
        } catch (_: ActivityNotFoundException) { shell.ui.message("未找到系统文件选择器") }
    }
    // 1、过滤与自然排序在后台执行。导入或回填封面时保留原来的列表和滚动锚点。
    val rows by produceState<List<MediaEntry>?>(null, folders, index, query, filter, sort, parent) {
        val files = index ?: return@produceState
        val dirs = folders ?: return@produceState
        val kind = when (filter) {
            LibraryMedia.AUDIO -> MediaType.AUDIO
            LibraryMedia.VIDEO -> MediaType.VIDEO
            LibraryMedia.ALL -> null
        }
        value = withContext(Dispatchers.Default) { deviceRows(dirs, files.values, parent, query, kind, sort) }
    }
    val items = rows.orEmpty()
    val roots = remember(folders) { folders.orEmpty().filter { it.root }.mapTo(hashSetOf()) { it.id } }
    val actions = remember(roots) { DeviceActions(roots) { removing = it } }
    val empty = folders?.isEmpty() == true && index?.isEmpty() == true
    val constrained = query.isNotBlank() || filter != LibraryMedia.ALL
    SideEffect { entry.savedStateHandle[dev.asmrmoon.ui.navigation.NavigationCoordinator.FILTERED] = constrained }
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    SelectionMode(shell, selecting) { first = null }
    removing?.let { item ->
        val message = when {
            item.kind == MediaType.FOLDER -> "只移除该目录的索引，保留原文件、单独导入的文件和独立添加的子目录。"
            item.device?.folderId != null -> "保留原文件。刷新所属文件夹时会重新收录。"
            else -> "仅从本地媒体移除，保留手机中的原文件。"
        }
        FormDialog({ removing = null }, title = { Text("移除「${item.name}」？", maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }, text = {
            Text(message + "移除后，收藏、歌单和历史中的相关记录将保留为不可用。")
        },
            confirmButton = { TextButton({ removing = null; state.remove(item) }, enabled = !busy) { Text("移除") } },
            dismissButton = { TextButton({ removing = null }) { Text("取消") } })
    }
    // 2、复用资料库的搜索、网格与长按多选，批量操作仅接收当前可见的可读媒体。
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = (maxWidth - 32.dp).value.toInt()
        val columns = columnsFor(shell, width)
        val tracks = remember(items) { items.filter { it.kind != MediaType.FOLDER } }
        RememberGridAnchor(list, columns, 0, items.size)
        val highlight = rememberDirectoryHighlight(entry, list, items, columns, 0,
            ready = rows != null && !busy && !selecting) { shell.ui.message("未找到这条作品，请刷新本地媒体") }
        Column {
            BrowseChrome(!selecting) {
                if (!compactSearch(shell.ui.searchFocused)) Header(scope?.name ?: "本地媒体", shell::back) {
                    if (!empty) DirectorySortButton(sort, "导入顺序") { sort = sort.next(); list.requestScrollToItem(0) }
                    if (parent == null) Box {
                        Glyph(Icons.Rounded.Add, "添加媒体", !busy) { menu = true }
                        MoonMenu("添加媒体", menu, { menu = false }) {
                            ActionItem(Icons.Rounded.AudioFile, "导入文件") { choose(false) }
                            ActionItem(Icons.Rounded.CreateNewFolder, "添加文件夹") { choose(true) }
                        }
                    }
                }
                if (!empty) Box(Modifier.padding(horizontal = 16.dp)) {
                    LibraryFilters(shell, width, false, query,
                        { query = it; list.requestScrollToItem(0) }, filter, {
                            filter = it; list.requestScrollToItem(0)
                        }, null, hint = if (parent == null) "搜索本地媒体" else "搜索此文件夹") {}
                }
            }
            BatchFrame(shell, first, tracks, emptySet(), { first = null }, device = true) { selection ->
                RefreshArea(rows == null || busy, state::refresh) {
                    CompositionLocalProvider(LocalDeviceActions provides actions) {
                        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
                            if (items.isEmpty() && rows != null && !busy) item {
                                Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(46.dp), tint = colors.primary)
                                    Text(when {
                                        empty -> "还没有本地媒体"
                                        constrained -> "没有匹配的媒体"
                                        else -> "文件夹中没有音视频"
                                    }, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                                    if (empty) {
                                        Label("只记录文件位置，保留原文件", Modifier.padding(vertical = 8.dp))
                                        FilledTonalButton({ choose(false) }, Modifier.heightIn(min = 48.dp)) { Text("选择音视频") }
                                        TextButton({ choose(true) }) { Text("添加文件夹") }
                                    } else if (constrained) TextButton({
                                        query = ""; filter = LibraryMedia.ALL; focus.clearFocus()
                                    }) { Text("显示全部") }
                                }
                            }
                            resources(items, shell, columns, grouped = true, selection = selection, highlight = highlight,
                                onSelect = { entry ->
                                    if (entry.kind != MediaType.FOLDER && !entry.unavailable) {
                                        focus.clearFocus()
                                        first = entry.path
                                    }
                                }, subtitleContent = if (columns != 1) null else { entry ->
                                    val info = entry.device
                                    val duration = info?.durationMs?.let(::clock)
                                    val credit = info?.artist ?: entry.name.substringAfterLast('.', "")
                                        .takeIf { it.isNotBlank() && duration == null && entry.kind != MediaType.FOLDER }?.uppercase()
                                    ResourceByline(credit, time = duration,
                                        size = resourceSize(entry.bytes), previewOnHold = selection != null)
                                }) { entry ->
                                // 网格只传原有的时长，大小仍由网格元数据组件显示。
                                entry.device?.durationMs?.let(::clock)
                            }
                        }
                    }
                }
            }
        }
    }
}
