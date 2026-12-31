package dev.asmrmoon.ui.mine

import androidx.compose.foundation.background
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.childFolder
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle
import kotlinx.coroutines.CancellationException

private const val TAB_REQUEST = "downloadTabRequest"

/** 从下载首页进入设置时只退一步，其他入口保留设置和来源页。不要跨过中间条目复用更早的下载页。 */
internal fun Shell.showDownloadTab(tasks: Boolean) {
    if (nav.currentDestination?.route != "downloadSettings") return
    if (nav.previousBackStackEntry?.destination?.route == "downloads") back() else mine("downloads")
    nav.currentBackStackEntry?.takeIf { it.destination.route == "downloads" }
        ?.savedStateHandle?.set(TAB_REQUEST, if (tasks) 1 else 0)
}

/** 目录只显示直接子项，音频与视频筛选可跨层检索。进入子目录时保留上级滚动位置。 */
@Composable
internal fun DownloadsScreen(shell: Shell, folder: String = "", entry: NavBackStackEntry? = null) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        DownloadsContent(shell, folder, columnsFor(shell, (maxWidth - 32.dp).value.toInt()), entry)
    }
}

/** 用列表实际宽度决定横屏列数，并保持目录、媒体和附件的顺序。 */
@Composable
private fun DownloadsContent(shell: Shell, folder: String, columns: Int, backStackEntry: NavBackStackEntry?) {
    val vm = shell.vm
    val context = LocalContext.current
    val files by vm.downloadIndex.collectAsStateWithLifecycle()
    val damage by vm.damagedDownloads.collectAsStateWithLifecycle()
    // 1、同一地址可能刚发布新副本。校验结果只对原版本有效。
    val damaged = remember(files, damage) { damage.filter { (path, row) -> row.sameFile(files[path]) }.keys }
    var preview by rememberSaveable(folder) { mutableStateOf<String?>(null) }
    preview?.let { path ->
        if (path in damaged) LaunchedEffect(path) { preview = null }
        else if (path in files) dev.asmrmoon.ui.detail.AttachmentPreview(shell, path, true) { preview = null }
    }
    val tasks by vm.downloads.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(if (folder.isEmpty() && tasks.isNotEmpty()) 1 else 0) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableStateOf(DownloadOrder.NEWEST) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<List<Offline>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf(false) }
    val list = selectionList(androidx.compose.foundation.lazy.rememberLazyListState(), selecting)
    var query by rememberSaveable(folder) { mutableStateOf("") }
    val source = remember(files, folder, sort) {
        val rows = files.values.filter { folder.isEmpty() || it.folder.isNotEmpty() && it.path.startsWith("$folder/") }
        sort.files(rows)
    }
    // 1.a、搜索范围限定于当前子树，所有批量操作与播放仅使用匹配项。
    val searching = query.isNotBlank()
    val all = remember(source, query) {
        if (!searching) source else source.filter { it.path.contains(query.trim(), ignoreCase = true) }
    }
    val folders = remember(all, folder) {
        all.groupBy { it.childFolder(folder).orEmpty() }.filterKeys { it.isNotEmpty() }
    }
    val folderPaths = remember(folders, sort) { sort.folders(folders) }
    val names = remember(folders) { folders.keys.groupingBy { it.substringAfterLast('/') }.eachCount() }
    val rows = remember(all, folder, filter, searching) { all.filter { row ->
        when (filter) {
            1 -> row.entry?.kind == MediaType.AUDIO
            2 -> row.entry?.kind in setOf(MediaType.VIDEO, MediaType.HLS)
            3 -> false
            else -> searching || row.childFolder(folder) == null
        }
    } }
    // 1.b、保留完整分组和删除范围。损坏项独占一行，不能进入点播队列、附件预览或分享菜单。
    val (repairs, usable) = remember(rows, damaged) { rows.partition { it.path in damaged } }
    val playable = remember(usable) { usable.mapNotNull { it.entry } }
    val count = columns
    val groups = remember(usable, count) {
        usable.filter { it.entry != null }.chunked(count) + usable.filter { it.entry == null }.map { listOf(it) }
    }
    val showFolders = (filter == 0 && !searching) || filter == 3
    if (tab == 0) {
        val headers = 1 + (if (folder.isEmpty()) 1 else 0) + (if (showFolders) folders.size else 0)
        RememberGridAnchor(list, count, headers + repairs.size, playable.size)
    }
    // 文件夹按屏幕上的顺序展开；附属文件仍可勾选删除，但不能进入播放队列。
    val choices = remember(showFolders, folderPaths, folders, rows) {
        if (showFolders) folderPaths.flatMap { folders.getValue(it) } + rows else rows
    }
    val available = remember(choices, damaged) {
        choices.mapNotNull { if (it.path in damaged) null else it.entry }
    }
    fun reset() { selected = emptySet(); selecting = false }
    // 1.c、设置中的「已下载」「进行中」指定标签。普通返回和旋转不覆盖用户当前标签。
    LaunchedEffect(backStackEntry) {
        val state = backStackEntry?.savedStateHandle ?: return@LaunchedEffect
        state.getStateFlow<Int?>(TAB_REQUEST, null).collect { requested ->
            if (requested != null) {
                state.set<Int?>(TAB_REQUEST, null)
                tab = requested
                reset()
            }
        }
    }
    fun toggle(group: List<Offline>) {
        if (vm.batches.busy.value) return
        val paths = group.map { it.path }
        selected = if (selected.containsAll(paths)) selected - paths.toSet() else selected + paths
    }
    SelectionMode(shell, selecting, ::reset)
    val busy by vm.batches.busy.collectAsStateWithLifecycle()
    val choicePaths = remember(choices) { choices.mapTo(linkedSetOf()) { it.path } }
    LaunchedEffect(choicePaths) { selected = selected.intersect(choicePaths) }
    fun start(group: List<Offline>) {
        if (selecting) return
        selecting = true
        selected = group.mapTo(linkedSetOf()) { it.path }
    }
    if (deleting.isNotEmpty()) DeleteDownloads(deleting, shell) { deleting = emptyList(); reset() }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("取消全部下载任务？") }, text = { Text("未完成的传输会被清除，已下载的文件会保留。") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            tasks.forEach { vm.changeDownload(it.id, "cancel") }
        }) { Text("全部取消") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("返回") } })

    // 2、系统外部修改文件后，恢复前台或下拉时重新对账。
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose {} }
    LaunchedEffect(refresh) {
        if (refresh == 0) return@LaunchedEffect
        loading = true
        failed = false
        try { vm.refreshDownloads() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    // 任务页才订阅聚合计数。只有展开的目录需要完整明细和播放队列。
    val summaries = if (tab == 1) vm.transferSummaries.collectAsStateWithLifecycle(emptyMap()).value else emptyMap()
    val details = expanded?.takeIf { id -> tab == 1 && tasks.any { it.id == id } }?.let { id ->
        key(id) { remember(id) { vm.transferFiles(id) }.collectAsStateWithLifecycle(emptyList()).value }
    }.orEmpty()
    val detailQueue = remember(details) { details.mapNotNull { dev.asmrmoon.util.media(it.path) } }
    Column(Modifier.fillMaxSize()) {
        if (selecting) Box(Modifier.padding(horizontal = 16.dp)) {
            BatchHeader(selected.size, choices.isNotEmpty() && selected.containsAll(choicePaths),
                !busy && choices.isNotEmpty(), ::reset) { toggle(choices) }
        }
        Box(Modifier.weight(1f)) {
            PageList(shell, folder.substringAfterLast('/').ifEmpty { "本地下载" }, back = true, list = list, showHeader = !selecting,
                refreshing = loading, refresh = if (selecting) null else ({ refresh++ }), actions = {
                    if (folder.isEmpty()) {
                        Glyph(Icons.Rounded.Subscriptions, "订阅下载") { shell.nav.navigate("subscriptions") }
                        Glyph(Icons.Rounded.Tune, "下载设置与空间") { shell.mine("downloadSettings") }
                    }
                    if (folder.isNotEmpty()) {
                        val checking = tasks.any { it.path == folder && it.status in setOf("queued", "running") }
                        val wait by vm.downloadWaiting.collectAsStateWithLifecycle()
                        TextButton(onClick = { vm.download(MediaEntry(folder, MediaType.FOLDER), announce = false) },
                            enabled = !checking,
                            modifier = Modifier.heightIn(min = 48.dp)) {
                            if (checking && wait == null) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (checking) wait ?: "检查中" else "检查更新")
                        }
                    }
                    if (tab == 0 && all.isNotEmpty()) Glyph(Icons.Rounded.Checklist, "批量选择") {
                        selecting = true
                    }
                }) {
                if (folder.isEmpty()) item {
                    if (!selecting && !compactSearch(shell.ui.searchFocused)) {
                        SegmentedPicker(listOf("已下载", "下载任务 · ${tasks.size}"), tab) { tab = it; reset() }
                    }
                }
                if (tab == 1) {
                    item {
                        Section(if (tasks.isEmpty()) "暂无任务" else "下载任务") {
                            if (tasks.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text("全部取消") }
                        }
                    }
                    for (task in tasks) {
                        val open = expanded == task.id
                        item(key = task.id) {
                            TransferRow(task, summaries[task.id], shell, open) { expanded = if (open) null else task.id }
                        }
                        if (open) {
                            items(details, key = { task.id + it.path }) { TransferChild(task, it, detailQueue, shell) }
                        }
                    }
                    return@PageList
                }
                item {
                    if (failed) Label("无法读取下载目录，请下拉重试")
                    if (!selecting) LocalSearch(shell, query, "搜索本地下载") { query = it }
                    if (all.isEmpty() && !loading && !failed) Label(if (searching) "没有匹配的下载" else "暂无下载，点作品旁的「更多」即可下载。", lines = 3)
                    if (all.isNotEmpty() && !selecting) {
                        val total = "${all.size} 个文件 · " + Formatter.formatShortFileSize(context, all.sumOf { it.size })
                        val filters: @Composable () -> Unit = {
                            SegmentedPicker(listOf("全部", "音频", "视频", "目录"), filter) { filter = it; reset() }
                        }
                        val actions: @Composable RowScope.() -> Unit = {
                            MoonIconLabel(onClick = { shell.local(available.first(), available) }, enabled = available.isNotEmpty()) {
                                Icon(Icons.Rounded.PlayArrow, null); Text("全部播放")
                            }
                            Spacer(Modifier.weight(1f))
                            if (folder.isEmpty() && !searching) Glyph(Icons.Rounded.FolderCopy, "按组管理") {
                                shell.mine("downloadGroups")
                            }
                            SortButton("下载排序", sort.symbol, sort.label, sort.next().label) {
                                sort = sort.next()
                                list.requestScrollToItem(0)
                            }
                        }
                        // 短横屏把筛选和操作放到同一行。大字或窄窗口放不下就回到分行。
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val font = androidx.compose.ui.platform.LocalDensity.current.fontScale
                            if (isShortLandscape() && maxWidth >= 520.dp * font.coerceAtLeast(1f)) Column {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    filters()
                                    actions()
                                }
                                Label(total, Modifier.padding(vertical = 4.dp))
                            } else Column {
                                Label(total, Modifier.padding(vertical = 10.dp))
                                filters()
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = actions)
                            }
                        }
                        if (choices.isEmpty()) Label("此分类暂无内容")
                    }
                }
                // 3、列表与网格使用相同的离线队列，分片、附属文档和压缩包不加入播放。
                if (showFolders) items(folderPaths, key = { "folder:$it" }) { path ->
                    val children = folders.getValue(path)
                    val name = path.substringAfterLast('/')
                    Row(Modifier.fillMaxWidth().selectionClick(path, { start(children) }, {
                        if (selecting) toggle(children) else shell.mine("downloads/" + Uri.encode(path))
                    }).heightIn(min = ResourceListStyle.rowHeight), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap)) {
                        DownloadArt(shell, MediaEntry(path, MediaType.FOLDER))
                        Column(Modifier.weight(1f).padding(vertical = ResourceListStyle.textPadding)) {
                            ResourceTitle(name, previewOnHold = selecting)
                            val parent = if (names.getValue(name) > 1) path.substringBeforeLast('/').ifEmpty { "/" } else null
                            val broken = children.count { it.path in damaged }
                            // 同名目录的上级路径和统计共用第二行，损坏数量优先于占用空间。
                            val summary = if (broken > 0) "${children.size} 个作品 · $broken 个损坏"
                                else "${children.size} 个作品 · " + Formatter.formatShortFileSize(context, children.sumOf { it.size })
                            ResourceByline(parent, size = summary, previewOnHold = selecting)
                        }
                        if (selecting) DownloadCheckbox(children.all { it.path in selected })
                        else Box(Modifier.size(48.dp), Alignment.Center) {
                            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(ResourceListStyle.action),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                items(repairs, key = { it.path }) { file ->
                    DamagedDownload(shell, file, tasks.firstOrNull { it.path == file.path },
                        (file.path in selected).takeIf { selecting }, { toggle(listOf(file)) }, { deleting = listOf(file) })
                }
                items(groups, key = { it.first().path }) { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (file in group) {
                            val entry = file.entry
                            val grid = count > 1 && entry != null
                            val open = {
                                when {
                                    selecting -> toggle(listOf(file))
                                    entry != null -> shell.local(entry, playable)
                                    dev.asmrmoon.domain.attachmentKind(file.path) != null -> preview = file.path
                                    else -> shareDownload(context, file)
                                }
                            }
                            val size = Formatter.formatShortFileSize(context, file.size)
                            if (grid) {
                                val press = rememberPress(file.path)
                                Column(Modifier.weight(1f).selectionClick(file.path, { start(listOf(file)) }, open, source = press).padding(vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                                        MoonArt(entry, Modifier.fillMaxSize().artworkPress(press), cachedOnly = true)
                                        if (selecting) Box(Modifier.align(Alignment.TopEnd).padding(3.dp)
                                            .background(MaterialTheme.colorScheme.surface.copy(alpha = .94f),
                                                androidx.compose.foundation.shape.RoundedCornerShape(7.dp)).padding(2.dp)) {
                                            Checkbox(file.path in selected, null)
                                        }
                                        else Box(Modifier.align(Alignment.TopEnd)) {
                                            ResourceMenu(shell, entry, playable, placement = MenuPlacement.CORNER, localOnly = true, onSelect = { start(listOf(file)) },
                                                onDeleteDownload = { deleting = listOf(file) })
                                        }
                                    }
                                    NameText(file.name, previewOnHold = selecting)
                                    Label(size)
                                }
                            } else {
                                Row(Modifier.weight(1f).selectionClick(file.path, { start(listOf(file)) }, open)
                                    .heightIn(min = ResourceListStyle.rowHeight), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(ResourceListStyle.gap)) {
                                    DownloadArt(shell, entry)
                                    Column(Modifier.weight(1f).padding(vertical = ResourceListStyle.textPadding)) {
                                        ResourceTitle(file.name, previewOnHold = selecting)
                                        ResourceLabel(size)
                                    }
                                    if (selecting) DownloadCheckbox(file.path in selected)
                                    else if (entry != null) ResourceMenu(shell, entry, playable, localOnly = true,
                                        buttonIcon = ResourceListStyle.button,
                                        onDeleteDownload = { deleting = listOf(file) })
                                    else ResourceGlyph(Icons.Rounded.Share, "分享文件") { shareDownload(context, file) }
                                }
                            }
                        }
                        if (group.first().entry != null) repeat(count - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (selecting) Box(Modifier.padding(horizontal = 16.dp)) {
            val tracks = remember(available, selected) { available.filter { it.path in selected } }
            BatchBar {
                MediaBatchButtons(shell, tracks, busy, ::reset, { pending ->
                    if (pending.isEmpty()) reset() else selected = pending
                }, localOnly = true)
                BatchButton(Icons.Rounded.DeleteOutline, "删除", selected.isNotEmpty() && !busy) {
                    deleting = choices.filter { it.path in selected }
                }
            }
        }
    }
}
