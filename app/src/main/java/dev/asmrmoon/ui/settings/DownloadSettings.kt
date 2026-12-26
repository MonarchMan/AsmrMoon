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
import dev.asmrmoon.data.repository.SpaceGroup
import dev.asmrmoon.data.local.preferences.retentionChoices
import dev.asmrmoon.data.local.preferences.confirmRetentionChange
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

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
    var confirm by remember { mutableStateOf<SpaceGroup?>(null) }
    var shorten by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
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
    // 1、只在页面可见时轮询传输占用，后台刷新不反复播放首屏加载动画。
    LaunchedEffect(refresh, files, tasks, options.retentionDays, cleaning) {
        if (cleaning) return@LaunchedEffect
        loading = true
        failed = false
        try {
            do {
                space = shell.vm.downloadSpace()
                loading = false
                if (tasks.none { it.status == "running" || it.status == "queued" }) break
                delay(5_000L)
            } while (true)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }

    // 2、确认时仅传分类，仓库在调度锁内重新排除已恢复的文件和仍在写入的断点。
    confirm?.let { group ->
        FormDialog(onDismissRequest = { confirm = null },
            title = { Text("清理${group.title()}？") },
            text = { Text(if (group == SpaceGroup.UNUSED) "保留已下载作品和所有有效任务的断点。"
                else "将释放约 ${size(space?.get(group) ?: 0)}。任务和已下载作品保留，继续时需要重新获取未保存的内容。") },
            confirmButton = { TextButton(onClick = {
                confirm = null
                cleaning = true
                scope.launch {
                    try {
                        val result = shell.vm.downloadSpace(group)
                        space = result
                        shell.ui.message(if (result[group] == 0L) "已清理${group.title()}" else "部分文件未能清理")
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { shell.ui.message("清理失败，请稍后再试") }
                    finally { cleaning = false }
                }
            }) { Text("清理") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
    shorten?.let { days ->
        FormDialog(onDismissRequest = { shorten = null },
            title = { Text("缩短断点保留时间？") },
            text = { Text(if (days == 0) "下次冷启动时将清理暂停断点，任务和已下载作品会保留。"
                else "已暂停满 $days 天的断点会立即清理，任务和已下载作品会保留。") },
            confirmButton = { TextButton(onClick = {
                settings.changeDownloads { it.copy(retentionDays = days) }
                shorten = null
            }) { Text("确认") } },
            dismissButton = { TextButton(onClick = { shorten = null }) { Text("取消") } })
    }
    if (deleting.isNotEmpty()) DeleteDownloads(deleting, shell) { deleting = emptyList(); selected = emptySet() }
    PageList(shell, "下载设置与空间", back = true, refreshing = loading || cleaning, refresh = { refresh++ }) {
        item {
            Section("下载")
            Group {
                val subscriptions by shell.vm.subscriptions.collectAsStateWithLifecycle()
                MenuRow(Icons.Rounded.Subscriptions, "订阅下载", "${subscriptions.size} 个") {
                    shell.nav.navigate("subscriptions")
                }
                GroupDivider()
                SettingsToggle(Icons.Rounded.Wifi, "仅 Wi-Fi 下载", options.wifi,
                    { enabled -> settings.changeDownloads { it.copy(wifi = enabled) } })
                GroupDivider()
                SettingsChoice(Icons.Rounded.Speed, "同时下载数量", listOf(1, 2, 3), options.limit, { it.toString() }, compact = true) { limit ->
                    settings.changeDownloads { it.copy(limit = limit) }
                }
                GroupDivider()
                SettingsChoice(Icons.Rounded.Timer, "暂停断点保留", retentionChoices, options.retentionDays,
                    { when (it) { 0 -> "退出后清理"; -1 -> "永久保留"; else -> "$it 天" } }) { days ->
                    val current = options.retentionDays
                    // 空间统计可能未就绪或已过期，不用它决定是否允许跳过确认。
                    if (confirmRetentionChange(current, days)) shorten = days
                    else settings.changeDownloads { stored ->
                        // 偏好尚未回显或另一窗口刚改过策略时，也不能按旧界面跳过确认。
                        if (confirmRetentionChange(stored.retentionDays, days)) stored else stored.copy(retentionDays = days)
                    }
                }
                GroupDivider()
                SettingsToggle(Icons.Rounded.NotificationsNone, "下载结果通知", options.notices, { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else settings.changeDownloads { it.copy(notices = enabled) }
                })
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
                    GroupDivider()
                    MenuRow(Icons.Rounded.Downloading, "进行中", size(snapshot[SpaceGroup.ACTIVE])) {
                        shell.nav.navigate("downloads") { launchSingleTop = true }
                    }
                    for (group in listOf(SpaceGroup.PAUSED, SpaceGroup.FAILED, SpaceGroup.UNUSED)) {
                        GroupDivider()
                        val icon = when (group) {
                            SpaceGroup.PAUSED -> Icons.Rounded.PauseCircleOutline
                            SpaceGroup.FAILED -> Icons.Rounded.ErrorOutline
                            else -> Icons.Rounded.CleaningServices
                        }
                        MenuRow(icon, "清理" + group.title(), size(snapshot[group])) {
                            if (!cleaning && snapshot[group] > 0L) confirm = group
                            else if (!cleaning) shell.ui.message("暂无${group.title()}")
                        }
                    }
                    Label("设备可用 ${size(snapshot.free)}", Modifier.padding(16.dp), lines = 2)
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

/** 分类名称在占用列表和清理确认框中保持一致。 */
private fun SpaceGroup.title() = when (this) {
    SpaceGroup.PAUSED -> "暂停断点"
    SpaceGroup.FAILED -> "失败断点"
    SpaceGroup.UNUSED -> "失效文件"
    SpaceGroup.ACTIVE -> "进行中"
}
