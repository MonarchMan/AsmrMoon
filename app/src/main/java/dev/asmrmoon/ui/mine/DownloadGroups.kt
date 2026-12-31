package dev.asmrmoon.ui.mine

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.ResourceListStyle

/** 设置只读展示占用，下载页可批量选择。两处使用同样的分组和统计口径。 */
internal val downloadGroupLabels = listOf("作者", "目录", "类型")
internal data class DownloadGroup(val title: String, val files: List<Offline>, val bytes: Long)

/** 同一文件只计入当前维度的一个分组，合计大小仅计算一次。 */
internal fun groupDownloads(files: Collection<Offline>, filter: Int): List<DownloadGroup> =
    files.groupBy { row ->
        when (filter) {
            0 -> row.entry?.let(::authorOf)?.name ?: "其他"
            1 -> row.path.substringBeforeLast('/').ifEmpty { "/" }
            else -> when (row.entry?.kind) {
                MediaType.AUDIO -> "音频"
                MediaType.VIDEO, MediaType.HLS -> "视频"
                else -> "其他"
            }
        }
    }.map { (name, rows) -> DownloadGroup(name, rows, rows.sumOf { it.size }) }.sortedByDescending { it.bytes }

/** 只在本地下载页选择文件。确认时冻结实际文件列表，后续下载不会自动并入删除范围。 */
@Composable
internal fun DownloadGroupsScreen(shell: Shell) {
    val files by shell.vm.downloadIndex.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf(emptyList<Offline>()) }
    val groups = remember(files, filter) { groupDownloads(files.values, filter) }
    val chosen = remember(files, selected) { selected.mapNotNull(files::get) }
    if (deleting.isNotEmpty()) DeleteDownloads(deleting, shell) { deleting = emptyList(); selected = emptySet() }
    PageList(shell, "按组管理", back = true, actions = {
        DeleteSelectedDownloads(chosen.isNotEmpty()) { deleting = chosen }
    }) {
        item {
            SegmentedPicker(downloadGroupLabels, filter) { filter = it; selected = emptySet() }
            if (groups.isEmpty()) Label("暂无下载", Modifier.padding(vertical = 16.dp))
        }
        items(groups, key = { it.title }) { group ->
            val checked = group.files.all { it.path in selected }
            DownloadGroupRow(group, checked) {
                val paths = group.files.map { it.path }
                selected = if (checked) selected - paths.toSet() else selected + paths
            }
        }
    }
}

/** 可选分组与下载列表共用字级。只读分组沿用设置页字号，不提供点击效果和复选框。 */
@Composable
internal fun DownloadGroupRow(group: DownloadGroup, checked: Boolean = false, toggle: (() -> Unit)? = null) {
    val size = Formatter.formatShortFileSize(LocalContext.current, group.bytes)
    val summary = "${group.files.size} 个文件 · $size"
    val action = if (toggle == null) Modifier else Modifier.rowPress(onClick = toggle)
    Row(Modifier.fillMaxWidth().then(action).heightIn(min = ResourceListStyle.rowHeight),
        verticalAlignment = Alignment.CenterVertically) {
        if (toggle == null) Column(Modifier.weight(1f)) {
            NameText(group.title)
            Label(summary)
        } else {
            Column(Modifier.weight(1f).padding(vertical = ResourceListStyle.textPadding)) {
                ResourceTitle(group.title)
                ResourceLabel(summary)
            }
            DownloadCheckbox(checked)
        }
    }
}

/** 工具栏和各类下载行共享相同端距的 48 dp 操作列，空心框和垃圾桶的中心始终在同一竖线上。 */
@Composable
private fun DownloadSelectionSlot(content: @Composable () -> Unit) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { content() }
}

/** 行本身处理整行点击，内部复选框不占用第二个手势入口。 */
@Composable
internal fun DownloadCheckbox(checked: Boolean) = DownloadSelectionSlot { Checkbox(checked, null) }

@Composable
internal fun DeleteSelectedDownloads(enabled: Boolean, action: () -> Unit) = DownloadSelectionSlot {
    Glyph(Icons.Rounded.DeleteOutline, "删除所选", enabled, action = action)
}

/** 用户确认后只删除下载文件，收藏、历史、播放进度保持不变。 */
@Composable
internal fun DeleteDownloads(rows: List<Offline>, shell: Shell, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("删除 ${rows.size} 个本地文件？") },
        text = { Text("仅移除所选下载，保留收藏、历史与播放进度。") },
        confirmButton = { TextButton(onClick = { shell.vm.deleteDownloads(rows); close() }) { Text("删除") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
