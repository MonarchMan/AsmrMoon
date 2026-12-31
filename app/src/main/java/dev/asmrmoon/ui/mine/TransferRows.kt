package dev.asmrmoon.ui.mine

import android.text.format.Formatter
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
import dev.asmrmoon.data.local.dao.TransferSummary
import dev.asmrmoon.data.repository.TransferProgress
import dev.asmrmoon.data.repository.WorkKey
import dev.asmrmoon.data.repository.savedProgress
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.*
import dev.asmrmoon.ui.navigation.Shell
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import coil.compose.AsyncImage
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.ui.theme.skyTint
import dev.asmrmoon.util.media

/** 作者只用自己的持久头像，子目录不继承头像。未发布的视频仅查已有帧，避免抢占下载带宽。 */
@Composable
internal fun DownloadArt(shell: Shell, entry: MediaEntry?) {
    if (entry == null) {
        ResourcePlaceholder(Icons.Rounded.Description, skyTint)
    } else if (entry.kind != MediaType.FOLDER) {
        ResourceArt(entry, cachedOnly = true)
    } else if (authorOf(entry)?.path == entry.path) {
        val avatars by shell.vm.downloadAvatars.collectAsStateWithLifecycle()
        Box(Modifier.clip(CircleShape)) {
            ResourceArt(entry, round = true, showCover = false)
            avatars[entry.path]?.let { AsyncImage(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
        }
    } else ResourceArt(entry, showCover = false)
}

/** 1、目录按已就绪的作品数计量，单项与展开明细共用文件行。 */
@Composable
internal fun TransferRow(task: Transfer, summary: TransferSummary?, shell: Shell, open: Boolean, expand: () -> Unit) {
    val progress by shell.vm.progress.collectAsStateWithLifecycle()
    val waiting by shell.vm.downloadWaiting.collectAsStateWithLifecycle()
    val wifi by shell.vm.downloadWifi.collectAsStateWithLifecycle()
    val directory = task.kind == MediaType.FOLDER
    // 用户暂停后网络流可能仍在退出，展示立即停止计速，不等待 IO 释放。
    val active = if (task.status == "running") progress.filter { (key, value) ->
        key.id == task.id && !value.held
    } else emptyMap()
    val done = summary?.done ?: 0
    val total = summary?.total ?: 0
    val state = progress[WorkKey(task.id, task.path)] ?: summary?.takeIf { !directory && it.bytes > 0 }
        ?.let { TransferProgress(it.bytes, it.length, held = true) }
    // 1.a、退避已释放并发名额，仍要显示倒计时。目录有其他文件正常传输时仅在明细提示。
    val message = if (directory) {
        progress[WorkKey(task.id)]?.message ?: if (active.isEmpty())
            progress.entries.firstOrNull { it.key.id == task.id && it.value.message != null }?.value?.message
        else null
    } else state?.message
    val warning = when (task.status) {
        "failed" -> task.error ?: "下载失败"
        "paused" -> null
        else -> waiting ?: if (task.subscriptionId != null && !wifi) "等待 Wi-Fi" else message
    }
    val entry = MediaEntry(task.path, task.kind)
    val fraction = if (directory && total > 0) done.toFloat() / total else null
    val details = if (directory) {
        val rate = if (waiting == null) active.values.sumOf { it.speed } else 0L
        if (total == 0) "" else "$done / $total 个作品" +
            if (rate > 0) " · " + Formatter.formatShortFileSize(LocalContext.current, rate) + "/s" else ""
    } else progressText(state, active.isNotEmpty() && warning == null)
    val play = playAction(shell, task, entry, listOf(entry))
    TransferLine(shell, entry, task.path.substringAfterLast('/'), task.status,
        fraction ?: state?.fraction(), active.isNotEmpty() && waiting == null, details, warning,
        if (directory) expand else play, if (directory) open else null) {
        Controls(shell, task.id, task.status, null, active.isEmpty(), task.priority > 0)
    }
}

/** 2、展开后显示相对路径。父任务暂停时冻结子项进度，不改变独立子任务的控制状态。 */
@Composable
internal fun TransferChild(task: Transfer, row: TransferFile, queue: List<MediaEntry>, shell: Shell) {
    val progress by shell.vm.progress.collectAsStateWithLifecycle()
    val waiting by shell.vm.downloadWaiting.collectAsStateWithLifecycle()
    val current = progress[WorkKey(task.id, row.path)] ?: row.savedProgress()
    val complete = row.status == "done" || row.status == "reused"
    val status = if (task.status == "paused" && row.status == "queued") "paused" else row.status
    val entry = media(row.path)
    val action = playAction(shell, task, entry, queue)
    val running = status == "queued" && current?.held == false && waiting == null
    Box(Modifier.padding(start = 16.dp)) {
        TransferLine(shell, entry, row.path.removePrefix(task.path + "/"), status,
            if (complete) 1f else current?.fraction(), running,
            if (complete) "" else progressText(current, running),
            row.error ?: current?.message?.takeIf { status == "queued" && waiting == null }, action) {
            if (!complete) Controls(shell, task.id, status, row.path, current?.held != false, row.priority > 0)
        }
    }
}

/** 本地可播项不依赖在线身份。跨账号不发起网络播放，手动播放不改变下载暂停状态。 */
@Composable
private fun playAction(shell: Shell, task: Transfer, entry: MediaEntry?, queue: List<MediaEntry>): (() -> Unit)? {
    if (entry == null || entry.kind == MediaType.FOLDER) return null
    val account by shell.vm.account.username.collectAsStateWithLifecycle()
    val saved by shell.vm.offline.collectAsStateWithLifecycle()
    if (account != task.owner && entry.path !in saved) return null
    return {
        if (entry.path in saved) shell.local(entry, queue.filter { it.path in saved })
        else shell.start(entry, queue)
    }
}

/** 3、整行含封面、标题和进度都可点击，独立操作按钮优先处理触摸。 */
@Composable
private fun TransferLine(shell: Shell, entry: MediaEntry?, title: String, status: String,
                         fraction: Float?, running: Boolean, details: String, warning: String?,
                         action: (() -> Unit)?, open: Boolean? = null, controls: @Composable RowScope.() -> Unit) {
    val failed = status == "failed"
    val paused = status == "paused"
    val complete = status == "done" || status == "reused"
    val tint = when {
        failed -> colors.error.copy(alpha = .8f)
        paused -> colors.onSurfaceVariant.copy(alpha = .6f)
        else -> colors.primary
    }
    val track = tint.copy(alpha = .14f)
    val description = when {
        failed -> "失败"
        paused -> "已暂停"
        complete -> "已完成"
        running -> "下载中"
        else -> "等待下载"
    }
    val click = if (action == null) Modifier else Modifier.rowPress(
        onClickLabel = when (open) { true -> "收起明细"; false -> "展开明细"; null -> "播放" }, onClick = action)
    // 进度条和传输详情计入整行高度，错误原因按需展开，不受常规行高限制。
    Column(Modifier.fillMaxWidth().then(click).heightIn(min = ResourceListStyle.rowHeight).padding(vertical = 4.dp)) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            DownloadArt(shell, entry)
            Spacer(Modifier.width(ResourceListStyle.gap))
            // 完成和复用只表示文件已就绪，勾紧贴相对路径，不占用右侧操作列。
            if (complete) {
                Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = colors.primary)
                Spacer(Modifier.width(4.dp))
            }
            ResourceTitle(title, Modifier.weight(1f))
            if (open != null) Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null,
                Modifier.size(ResourceListStyle.action))
            controls()
        }
        val bar = Modifier.padding(top = 4.dp).fillMaxWidth().height(4.dp).clip(CircleShape)
            .semantics { stateDescription = description }
        if (running && fraction == null && !paused && !failed && !complete) {
            LinearProgressIndicator(bar, color = tint, trackColor = track)
        } else {
            val amount by animateFloatAsState(fraction ?: 0f, tween(if (paused || failed || complete) 0 else 220),
                label = "下载进度")
            Box(bar.progressSemantics(fraction ?: 0f).background(track)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(amount).clip(CircleShape).background(tint))
            }
        }
        if (details.isNotEmpty()) ResourceLabel(details, Modifier.padding(top = 4.dp))
        if (warning != null) Text(warning, Modifier.padding(top = 4.dp),
            color = if (failed) colors.error else colors.onSurfaceVariant, style = ResourceListStyle.caption)
    }
}

/** 暂停、重试、取消和置顶只发送下载命令，避免冒泡到播放入口。 */
@Composable
private fun Controls(shell: Shell, id: String, status: String, path: String?, queued: Boolean, top: Boolean) {
    val running = status == "running" || status == "queued"
    if (running && queued) ResourceGlyph(if (top) Icons.Rounded.PushPin else Icons.Rounded.VerticalAlignTop, "置顶") {
        shell.vm.changeDownload(id, "top", path)
    }
    ResourceGlyph(when { running -> Icons.Rounded.Pause; status == "failed" -> Icons.Rounded.Refresh; else -> Icons.Rounded.PlayArrow },
        when { running -> "暂停"; status == "failed" -> "重试"; else -> "继续" }) {
        shell.vm.changeDownload(id, if (running) "paused" else "queued", path)
    }
    ResourceGlyph(Icons.Rounded.Close, "取消任务") { shell.vm.changeDownload(id, "cancel", path) }
}

/** 未知总长不猜测百分比，分片传输仅展示已写入量与速度。 */
private fun TransferProgress.fraction() = total?.takeIf { it > 0 }?.let { (bytes.toFloat() / it).coerceIn(0f, 1f) }

/** 速率稳定且总长已知时才估算剩余时间，分片流只显示字节和速率。 */
@Composable
private fun progressText(state: TransferProgress?, running: Boolean): String {
    if (state == null || state.bytes == 0L && state.total == null) return ""
    val context = LocalContext.current
    fun size(n: Long) = Formatter.formatShortFileSize(context, n)
    val total = state.total?.takeIf { it > 0 }
    val speed = if (running && state.speed > 0) " · ${size(state.speed)}/s" else ""
    val eta = if (running && state.speed > 0 && total != null && total > state.bytes) {
        val seconds = (total - state.bytes) / state.speed + 1
        if (seconds >= 60) " · 约 ${(seconds + 59) / 60} 分钟" else " · 约 $seconds 秒"
    } else ""
    return size(state.bytes) + (total?.let { " / " + size(it) } ?: "") + speed + eta
}
