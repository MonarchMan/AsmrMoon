package dev.asmrmoon.ui.mine

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.TransferFile
import dev.asmrmoon.data.repository.TransferProgress
import dev.asmrmoon.data.repository.WorkKey
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell

/** 目录按文件数统计完成度，字节进度只属于具体文件。 */
@Composable
internal fun TransferRow(task: Transfer, rows: List<TransferFile>, shell: Shell, open: Boolean, expand: () -> Unit) {
    val progress by shell.vm.progress.collectAsStateWithLifecycle()
    val waiting by shell.vm.downloadWaiting.collectAsStateWithLifecycle()
    val wifi by shell.vm.downloadWifi.collectAsStateWithLifecycle()
    val active = progress.filterKeys { it.id == task.id }
    val directory = task.kind == MediaType.FOLDER
    val current = active.values.firstOrNull()
    val counts = remember(rows) { rows.groupingBy { it.status }.eachCount() }
    val label = when (task.status) {
        "failed" -> task.error ?: "下载失败"
        "paused" -> "已暂停"
        else -> waiting ?: when {
            task.subscriptionId != null && !wifi -> "等待 Wi-Fi"
            active.isEmpty() -> "等待下载"
            WorkKey(task.id) in active -> "正在检查目录"
            directory -> "${active.size} 个下载中"
            else -> current?.message ?: "正在下载"
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 52.dp).clickable(enabled = directory, onClick = expand),
                verticalAlignment = Alignment.CenterVertically) {
                if (directory) Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (open) "收起明细" else "展开明细")
                Column(Modifier.weight(1f)) {
                    NameText(task.path.substringAfterLast('/'))
                    Label(if (task.subscriptionId != null) "订阅 · $label" else label, lines = 2)
                }
            }
            Controls(shell, task.id, task.status, null, active.isEmpty(), task.priority > 0)
        }
        if (directory && rows.isNotEmpty()) {
            val done = counts["done"] ?: 0
            val kept = counts["reused"] ?: 0
            val total = rows.size - (counts["cancelled"] ?: 0)
            val fraction = (done + kept).toFloat() / total.coerceAtLeast(1)
            val queued = ((counts["queued"] ?: 0) - active.size).coerceAtLeast(0)
            val speed = active.values.sumOf { it.speed }
            val rate = if (speed > 0) " · " + Formatter.formatShortFileSize(LocalContext.current, speed) + "/s" else ""
            Label("${(fraction * 100).toInt()}% · 共 $total 个 · 下载 $done · 复用 $kept$rate", lines = 2)
            Label("等待 $queued · 失败 ${counts["failed"] ?: 0} · 暂停 ${counts["paused"] ?: 0}")
            LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
        } else if (!directory) {
            if (current != null) ProgressLine(current)
            PlayTransfer(shell, task, task.path)
        }
    }
}

/** 展开的子项保留相对路径，避免多级目录中的同名文件混淆。 */
@Composable
internal fun TransferChild(task: Transfer, row: TransferFile, shell: Shell) {
    val progress by shell.vm.progress.collectAsStateWithLifecycle()
    val current = progress[WorkKey(task.id, row.path)]
    val label = when (row.status) {
        "failed" -> row.error ?: "失败"
        "paused" -> "已暂停"
        "cancelled" -> "已取消"
        "done" -> "已完成"
        "reused" -> "已复用"
        else -> current?.message ?: if (current != null) "下载中" else "等待下载"
    }
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                NameText(row.path.removePrefix(task.path + "/"))
                Label(label, lines = 2)
            }
            if (row.status in listOf("failed", "paused", "queued"))
                Controls(shell, task.id, row.status, row.path, current == null, row.priority > 0)
        }
        if (current != null) ProgressLine(current)
        if (row.status in listOf("queued", "paused", "failed")) PlayTransfer(shell, task, row.path)
    }
}

/** 待完成作品从在线入口播放，跳过缺失区间需要联网。已发布作品继续使用本地入口。 */
@Composable
private fun PlayTransfer(shell: Shell, task: Transfer, path: String) {
    val item = dev.asmrmoon.util.media(path) ?: return
    val account by shell.vm.account.username.collectAsStateWithLifecycle()
    if (account != task.owner) return
    TextButton(onClick = { shell.start(item, listOf(item)) }, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Rounded.PlayArrow, null)
        Text("边下边播")
    }
}

@Composable
private fun Controls(shell: Shell, id: String, status: String, path: String?, queued: Boolean, top: Boolean) {
    val running = status == "running" || status == "queued"
    if (running && queued) Glyph(if (top) Icons.Rounded.PushPin else Icons.Rounded.VerticalAlignTop, "置顶") {
        shell.vm.changeDownload(id, "top", path)
    }
    Glyph(when { running -> Icons.Rounded.Pause; status == "failed" -> Icons.Rounded.Refresh; else -> Icons.Rounded.PlayArrow },
        when { running -> "暂停"; status == "failed" -> "重试"; else -> "继续" }) {
        shell.vm.changeDownload(id, if (running) "paused" else "queued", path)
    }
    Glyph(Icons.Rounded.Close, "取消任务") { shell.vm.changeDownload(id, "cancel", path) }
}

/** 速率稳定且总长已知时才估算剩余时间，分片流只显示字节和速率。 */
@Composable
private fun ProgressLine(state: TransferProgress) {
    val context = LocalContext.current
    fun size(n: Long) = Formatter.formatShortFileSize(context, n)
    val total = state.total?.takeIf { it > 0 }
    val fraction = total?.let { (state.bytes.toFloat() / it).coerceIn(0f, 1f) }
    val speed = if (state.speed > 0) " · ${size(state.speed)}/s" else ""
    val eta = if (state.speed > 0 && total != null && total > state.bytes) {
        val seconds = (total - state.bytes) / state.speed + 1
        if (seconds >= 60) " · 约 ${(seconds + 59) / 60} 分钟" else " · 约 $seconds 秒"
    } else ""
    val percent = fraction?.let { "${(it * 100).toInt()}% · " }.orEmpty()
    Label(percent + size(state.bytes) + (total?.let { " / " + size(it) } ?: "") + speed + eta, lines = 2)
    if (fraction != null) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
    else LinearProgressIndicator(Modifier.fillMaxWidth())
}
