package dev.asmrmoon.ui.settings

import android.Manifest
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.repository.DownloadSpace
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import kotlinx.coroutines.CancellationException

/** 下载偏好与实际占用共用一个二级页。按组删除前冻结所选文件，后续下载不会被包含。 */
@Composable
internal fun DownloadSettings(shell: Shell) {
    val context = LocalContext.current
    val settings = shell.vm.settings
    val options by settings.downloads.collectAsStateWithLifecycle()
    val files by shell.vm.offline.collectAsStateWithLifecycle()
    val tasks by shell.vm.downloads.collectAsStateWithLifecycle()
    var space by remember { mutableStateOf<DownloadSpace?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var cleaning by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf(emptyList<Offline>()) }
    fun size(n: Long) = Formatter.formatShortFileSize(context, n)
    val groups = remember(files, filter) {
        files.values.groupBy { row ->
            when (filter) {
                0 -> row.entry?.let(::authorOf)?.name ?: "其他"
                1 -> row.path.substringBeforeLast('/').ifEmpty { "/" }
                else -> when (row.entry?.kind) {
                    MediaType.AUDIO -> "音频"
                    MediaType.VIDEO, MediaType.HLS -> "视频"
                    else -> "其他"
                }
            }
        }.entries.sortedByDescending { group -> group.value.sumOf { it.size } }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) settings.changeDownloads { it.copy(notices = true) }
        else shell.ui.message("请在系统设置中允许通知")
    }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose {} }
    LaunchedEffect(refresh, files, tasks) {
        loading = true
        failed = false
        try {
            space = shell.vm.downloadSpace(cleaning)
            if (cleaning) shell.ui.message(if (space?.unused == 0L) "已清理失效文件" else "部分文件未能清理")
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false; cleaning = false }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("清理失效文件？") }, text = { Text("保留已下载作品和所有任务的断点。") },
        confirmButton = { TextButton(onClick = { confirm = false; cleaning = true; refresh++ }) { Text("清理") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    if (deleting.isNotEmpty()) DeleteDownloads(deleting, shell) { deleting = emptyList(); selected = emptySet() }
    PageList(shell, "下载设置与空间", back = true, refreshing = loading, refresh = { refresh++ }) {
        item {
            Section("下载")
            Group {
                val subscriptions by shell.vm.subscriptions.collectAsStateWithLifecycle()
                MenuRow(Icons.Rounded.Subscriptions, "订阅下载", "${subscriptions.size} 个") {
                    shell.nav.navigate("subscriptions")
                }
                GroupDivider()
                SettingsToggle(Icons.Rounded.Wifi, "仅 Wi-Fi 下载", options.wifi,
                    { enabled -> settings.changeDownloads { it.copy(wifi = enabled) } }, "离开 Wi-Fi 后等待，重新连接时继续。")
                GroupDivider()
                SettingsChoice(Icons.Rounded.Speed, "同时下载", listOf(1, 2, 3), options.limit, { "$it 个文件" }) { limit ->
                    settings.changeDownloads { it.copy(limit = limit) }
                }
                GroupDivider()
                SettingsToggle(Icons.Rounded.NotificationsNone, "下载结果通知", options.notices, { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else settings.changeDownloads { it.copy(notices = enabled) }
                }, "完成或失败时通知，传输中的系统通知始终保留。")
            }
        }
        item {
            Section("存储空间")
            Group {
                MenuRow(Icons.Rounded.Download, "已下载", size(files.values.sumOf { it.size })) {
                    shell.nav.navigate("downloads") { launchSingleTop = true }
                }
                if (failed) Label("读取失败，请下拉重试", Modifier.padding(16.dp))
                else space?.let { snapshot ->
                    Label("任务占用 ${size(snapshot.staging)} · 可用 ${size(snapshot.free)}", Modifier.padding(16.dp), lines = 2)
                    GroupDivider()
                    MenuRow(Icons.Rounded.CleaningServices, "清理失效文件", size(snapshot.unused)) {
                        if (snapshot.unused > 0) confirm = true else shell.ui.message("暂无失效文件")
                    }
                }
            }
            Section("按组管理") {
                if (selected.isNotEmpty()) TextButton(onClick = {
                    deleting = groups.filter { it.key in selected }.flatMap { it.value }
                }) { Text("删除所选") }
            }
            SegmentedPicker(listOf("作者", "目录", "类型"), filter) { filter = it; selected = emptySet() }
            if (groups.isEmpty()) Label("暂无下载", Modifier.padding(vertical = 16.dp))
        }
        items(groups, key = { it.key }) { (key, rows) ->
            Row(Modifier.fillMaxWidth().clickable {
                selected = if (key in selected) selected - key else selected + key
            }.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    NameText(key)
                    Label("${rows.size} 个文件 · ${size(rows.sumOf { it.size })}")
                }
                Checkbox(key in selected, null)
            }
        }
    }
}
