package dev.asmrmoon.ui.world

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.selectableResources
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.ResourceSelection
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.launch

/** 确认期间冻结条目、账号和目标位置，避免新到的一页被一同操作。 */
private data class PendingBatch(val items: List<MediaEntry>, val owner: String?, val destination: FavoriteDestination?)

/** 当前筛选范围内的多选。选择按路径保存，执行顺序始终来自最新显示顺序。 */
@Composable
internal fun BatchFrame(shell: Shell, firstSelection: String?, rows: List<MediaEntry>, unlocked: Set<String>,
    more: Boolean, done: () -> Unit, content: @Composable (ResourceSelection?) -> Unit) {
    if (firstSelection == null) {
        content(null)
        return
    }
    val available = remember(rows, unlocked) { selectableResources(rows, unlocked) }
    val paths = remember(available) { available.mapTo(linkedSetOf()) { it.path } }
    // 第一帧即勾选长按项。分页与刷新只能收窄已有选择，不能重新勾选用户取消的条目。
    var selected by remember(firstSelection) { mutableStateOf(setOf(firstSelection)) }
    val chosen = remember(available, selected) { available.filter { it.path in selected } }
    val tracks = remember(chosen) { chosen.filter { it.kind != MediaType.FOLDER } }
    val vm = shell.vm
    val owner by vm.account.username.collectAsStateWithLifecycle()
    val destination by vm.settings.destination.collectAsStateWithLifecycle()
    val processing by vm.batches.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<PendingBatch?>(null) }
    // 下拉刷新时已失效或刚刚失去权限的作品从本轮选择中移除。
    LaunchedEffect(paths) { selected = selected.intersect(paths) }
    fun submit(batch: PendingBatch) {
        confirm = null
        scope.launch {
            val remaining = vm.batches.submit(batch.items, batch.owner, batch.destination)
            if (remaining.isEmpty()) done() else selected = remaining
        }
    }
    confirm?.let { batch ->
        val downloading = batch.destination == null
        FormDialog(onDismissRequest = { confirm = null },
            title = { Text(if (downloading) "下载所选内容？" else "确认收藏") },
            text = {
                Text(if (downloading) "已选 ${batch.items.size} 项。目录包含全部子目录和文件，已有内容会复用。"
                    else "将 ${batch.items.size} 项添加到账号「${batch.owner}」的站点收藏" +
                        (if (batch.destination == FavoriteDestination.BOTH) "和本地收藏" else "") + "，已收藏的内容会保留。")
            },
            confirmButton = { TextButton({ submit(batch) }, enabled = !processing && owner == batch.owner) {
                Text(if (downloading) "下载" else "收藏")
            } },
            dismissButton = { TextButton({ confirm = null }) { Text("取消") } })
    }
    Column(Modifier.fillMaxSize()) {
        Header("已选 ${chosen.size}", done) {
            val all = paths.isNotEmpty() && chosen.size == paths.size
            val canSelect = !processing && paths.isNotEmpty()
            TextButton({ selected = if (all) emptySet() else paths }, enabled = canSelect) {
                Text(if (all) "取消全选" else if (more) "全选已加载" else "全选", maxLines = 1)
            }
            TextButton({ selected = paths - selected }, enabled = canSelect) { Text("反选") }
        }
        if (processing) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f)) {
            content(ResourceSelection(selected, if (processing) emptySet() else paths) { path ->
                selected = if (path in selected) selected - path else selected + path
            })
        }
        val short = isShortLandscape()
        Surface(shape = RoundedCornerShape(18.dp), color = colors.surface,
            modifier = Modifier.padding(vertical = if (short) 4.dp else 6.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = if (short) 0.dp else 4.dp)) {
                val canEdit = !processing && chosen.isNotEmpty()
                val canPlay = canEdit && tracks.isNotEmpty() && shell.playback.controller != null
                BatchButton(Icons.Rounded.PlayArrow, "播放", canPlay) {
                    done()
                    shell.start(tracks.first(), tracks)
                }
                BatchButton(Icons.AutoMirrored.Rounded.PlaylistAdd, "加入队列", canPlay) {
                    val count = vm.player.appendAll(tracks)
                    shell.ui.message(if (count == 0) "所选作品已在队列中" else "已加入队列 $count 首")
                    done()
                }
                BatchButton(Icons.Rounded.FavoriteBorder, "收藏", canEdit) {
                    val batch = PendingBatch(chosen, owner, destination)
                    when {
                        destination == FavoriteDestination.LOCAL -> submit(batch)
                        owner == null -> shell.account()
                        owner == "已保存的账号" -> shell.ui.message("请先联网验证账号")
                        else -> confirm = batch
                    }
                }
                BatchButton(Icons.Rounded.Download, "下载", canEdit) {
                    val batch = PendingBatch(chosen, owner, null)
                    if (tracks.size == chosen.size) submit(batch) else confirm = batch
                }
            }
        }
    }
}

/** 四个等宽入口。矮横屏图文并排，字号较大时允许文字落到图标下方。 */
@Composable
private fun RowScope.BatchButton(icon: ImageVector, label: String, enabled: Boolean, action: () -> Unit) {
    val short = isShortLandscape()
    TextButton(action, Modifier.weight(1f).heightIn(min = if (short) 48.dp else 56.dp), enabled = enabled, contentPadding = PaddingValues(0.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            itemVerticalAlignment = Alignment.CenterVertically, maxItemsInEachRow = if (short) 2 else 1) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
