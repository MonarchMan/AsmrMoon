package dev.asmrmoon.ui.mine

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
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
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.childFolder
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.skyTint
import kotlinx.coroutines.CancellationException

/** 目录只显示直接子项，音频与视频筛选可跨层检索。进入子目录时保留上级滚动位置。 */
@Composable
internal fun DownloadsScreen(shell: Shell, folder: String = "") {
    val vm = shell.vm
    val context = LocalContext.current
    val files by vm.offline.collectAsStateWithLifecycle()
    val tasks by vm.downloads.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(if (folder.isEmpty() && tasks.isNotEmpty()) 1 else 0) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<List<Offline>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val width = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    val columns = columnsFor(shell, with(androidx.compose.ui.platform.LocalDensity.current) { width.toDp().value.toInt() } - 32)
    val all = remember(files, folder, sort) {
        val rows = files.values.filter { folder.isEmpty() || it.folder.isNotEmpty() && it.path.startsWith("$folder/") }
        when (sort) {
            1 -> rows.sortedBy { it.name.lowercase() }
            2 -> rows.sortedByDescending { it.size }
            else -> rows.sortedByDescending { it.date }
        }
    }
    // 1、导航、选择与统计共用完整路径，只在显示时截取目录名。
    val folders = remember(all, folder) {
        all.groupBy { it.childFolder(folder).orEmpty() }.filterKeys { it.isNotEmpty() }
    }
    val names = remember(folders) { folders.keys.groupingBy { it.substringAfterLast('/') }.eachCount() }
    val rows = remember(all, folder, filter) { all.filter { row ->
        when (filter) {
            1 -> row.entry?.kind == MediaType.AUDIO
            2 -> row.entry?.kind in setOf(MediaType.VIDEO, MediaType.HLS)
            3 -> false
            else -> row.childFolder(folder) == null
        }
    } }
    val playable = remember(rows) { rows.mapNotNull { it.entry } }
    val count = if (selecting) 1 else columns
    val groups = remember(rows, count) {
        rows.filter { it.entry != null }.chunked(count) + rows.filter { it.entry == null }.map { listOf(it) }
    }
    val available = if (filter == 0 || filter == 3) all.mapNotNull { it.entry } else playable
    val choices = if (filter == 0) all else if (filter == 3) folders.values.flatten() else rows
    fun reset() { selected = emptySet(); selecting = false }
    fun toggle(group: List<Offline>) {
        val paths = group.map { it.path }
        selected = if (selected.containsAll(paths)) selected - paths.toSet() else selected + paths
    }
    androidx.activity.compose.BackHandler(selecting) { reset() }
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
    PageList(shell, folder.substringAfterLast('/').ifEmpty { "本地下载" }, back = true, list = list,
        refreshing = loading, refresh = { refresh++ }, actions = {
            if (folder.isNotEmpty() && !selecting) {
                TextButton(onClick = { vm.download(MediaEntry(folder, MediaType.FOLDER)) },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("增量下载") }
            }
            if (tab == 0 && all.isNotEmpty()) Glyph(if (selecting) Icons.Rounded.Close else Icons.Rounded.Checklist,
                if (selecting) "结束选择" else "批量选择") { if (selecting) reset() else selecting = true }
        }) {
        if (folder.isEmpty()) item {
            SegmentedPicker(listOf("已下载", "下载任务 · ${tasks.size}"), tab) { tab = it; reset() }
        }
        if (tab == 1) {
            item {
                Section(if (tasks.isEmpty()) "暂无任务" else "下载任务") {
                    if (tasks.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text("全部取消") }
                }
            }
            items(tasks, key = { it.id }) { TransferRow(it, shell) }
            return@PageList
        }
        item {
            if (failed) Label("无法读取下载目录，请下拉重试")
            if (all.isEmpty() && !loading && !failed) Label("暂无下载，点作品旁的「更多」即可下载。", lines = 3)
            if (all.isNotEmpty()) {
                Label("${all.size} 个文件 · " + Formatter.formatShortFileSize(context, all.sumOf { it.size }), Modifier.padding(vertical = 10.dp))
                SegmentedPicker(listOf("全部", "音频", "视频", "目录"), filter) { filter = it; reset() }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (selecting) {
                        TextButton(onClick = { toggle(choices) }) { Text("全选") }
                        Label("已选 ${selected.size}", Modifier.weight(1f))
                        Glyph(Icons.Rounded.DeleteOutline, "删除所选", selected.isNotEmpty()) { deleting = selected.mapNotNull(files::get) }
                    } else {
                        TextButton(onClick = { shell.local(available.first(), available) }, enabled = available.isNotEmpty()) {
                            Icon(Icons.Rounded.PlayArrow, null); Text("全部播放")
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { sort = (sort + 1) % 3 }) {
                            Icon(Icons.AutoMirrored.Rounded.Sort, null)
                            Text(listOf("下载时间", "名称", "大小")[sort])
                        }
                    }
                }
                if (choices.isEmpty()) Label("此分类暂无内容")
            }
        }
        // 3、列表与网格使用相同的离线队列，分片、附属文档和压缩包不加入播放。
        if (filter == 0 || filter == 3) items(folders.keys.toList(), key = { "folder:$it" }) { path ->
            val children = folders.getValue(path)
            val name = path.substringAfterLast('/')
            Row(Modifier.fillMaxWidth().clickable {
                if (selecting) toggle(children) else shell.nav.navigate("downloads/" + Uri.encode(path))
            }.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MenuIcon(Icons.Rounded.Folder, skyTint)
                Column(Modifier.weight(1f)) {
                    NameText(name)
                    if (names.getValue(name) > 1) Label(path.substringBeforeLast('/').ifEmpty { "/" })
                    Label("${children.size} 个文件 · " + Formatter.formatShortFileSize(context, children.sumOf { it.size }))
                }
                if (selecting) Checkbox(children.all { it.path in selected }, null)
            }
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
                            else -> shareDownload(context, file)
                        }
                    }
                    val size = Formatter.formatShortFileSize(context, file.size)
                    if (grid) {
                        Column(Modifier.weight(1f).clickable { open() }.padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                                MoonArt(entry, Modifier.fillMaxSize())
                                Box(Modifier.align(Alignment.TopEnd)) {
                                    ResourceMenu(shell, entry, playable, placement = MenuPlacement.CORNER)
                                }
                            }
                            NameText(file.name)
                            Label(size)
                        }
                    } else {
                        Row(Modifier.weight(1f).clickable { open() }.heightIn(min = 66.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (entry == null) MenuIcon(Icons.Rounded.Description, skyTint) else MoonArt(entry, Modifier.size(46.dp))
                            Column(Modifier.weight(1f)) {
                                NameText(file.name)
                                Label(size)
                            }
                            if (selecting) Checkbox(file.path in selected, null)
                            else if (entry != null) ResourceMenu(shell, entry, playable)
                            else Glyph(Icons.Rounded.Share, "分享文件") { shareDownload(context, file) }
                        }
                    }
                }
                if (group.first().entry != null) repeat(count - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 未知长度用动态进度条，断点不支持时由传输层安全地从头重试。 */
@Composable
private fun TransferRow(task: Transfer, shell: Shell) {
    val context = LocalContext.current
    val progress by shell.vm.progress.collectAsStateWithLifecycle()
    val current = progress?.takeIf { it.id == task.id }
    val running = task.status == "running" || task.status == "queued"
    val label = when (task.status) {
        "failed" -> task.error ?: "下载失败"
        "paused" -> "已暂停"
        "queued" -> "等待下载"
        else -> "正在下载"
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                NameText(task.path.substringAfterLast('/'))
                Label(label, lines = 2)
            }
            Glyph(if (running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (running) "暂停" else "继续或重试") { shell.vm.changeDownload(task.id, if (running) "paused" else "queued") }
            Glyph(Icons.Rounded.Close, "取消任务") { shell.vm.changeDownload(task.id, "cancel") }
        }
        if (current != null && running) {
            val total = current.total
            val fraction = total?.takeIf { it > 0 }?.let { (current.bytes.toFloat() / it).coerceIn(0f, 1f) }
            val percent = fraction?.let { "${(it * 100).toInt()}% · " }.orEmpty()
            val speed = if (current.speed > 0) " · " + Formatter.formatShortFileSize(context, current.speed) + "/s" else ""
            Label(percent + Formatter.formatShortFileSize(context, current.bytes) +
                (total?.let { " / " + Formatter.formatShortFileSize(context, it) } ?: "") + speed)
            if (fraction != null) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (task.status == "running") LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
