package dev.asmrmoon.ui.world

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.selectableResources
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.BackChevron
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.MoonIconButton
import dev.asmrmoon.ui.components.ResourceSelection
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.launch

/** 确认期间冻结条目、账号和目标位置，避免新到的一页被一同操作。 */
private data class PendingBatch(val items: List<MediaEntry>, val owner: String?, val destination: FavoriteDestination?)

/** 退场中的按钮只能观看，不能触发播放、导航或批量操作。 */
private fun Modifier.blockExiting(visible: Boolean) = if (visible) this else
    clearAndSetSemantics { }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

/** 原页头与批量工具栏同步改变高度，始终只保留一个资源列表。 */
@Composable
internal fun BrowseChrome(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(visible, Modifier.blockExiting(visible),
        enter = expandVertically(tween(240), expandFrom = Alignment.Top) + fadeIn(tween(180)),
        exit = shrinkVertically(tween(240), shrinkTowards = Alignment.Top) + fadeOut(tween(180))) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

/** 只滚动数字，读屏始终读出完整的新数量，避免同时播报进场和退场的数字。 */
@Composable
private fun BatchHeader(count: Int, all: Boolean, enabled: Boolean, done: () -> Unit, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (isShortLandscape()) 48.dp else 52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BackChevron(done)
        Row(Modifier.weight(1f).clearAndSetSemantics { contentDescription = "已选 $count" },
            verticalAlignment = Alignment.CenterVertically) {
            val title = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            Text("已选 ", style = title, maxLines = 1)
            AnimatedContent(count, transitionSpec = {
                val sign = if (targetState > initialState) 1 else -1
                (slideInVertically(tween(150)) { sign * it } + fadeIn(tween(140))) togetherWith
                    (slideOutVertically(tween(150)) { -sign * it } + fadeOut(tween(110)))
            }, label = "多选数量") {
                Text(it.toString(), style = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        TextButton(toggle, enabled = enabled) {
            Text(if (all) "取消全选" else "全选", maxLines = 1)
        }
    }
}

/** 当前筛选范围内的多选。选择按路径保存，执行顺序始终来自最新显示顺序。 */
@Composable
internal fun BatchFrame(shell: Shell, firstSelection: String?, rows: List<MediaEntry>, unlocked: Set<String>,
    done: () -> Unit, device: Boolean = false, content: @Composable (ResourceSelection?) -> Unit) {
    val selecting = firstSelection != null
    val transition = updateTransition(selecting, label = "多选模式")
    val progress = transition.animateFloat({ tween(180) }, label = "勾选框") { if (it) 1f else 0f }
    // 退场沿用最后一帧的勾选状态，动画结束后释放路径集合。普通浏览不扫描可选项。
    val active = selecting || transition.currentState
    val available = remember(active, rows, unlocked) { if (active) selectableResources(rows, unlocked) else emptyList() }
    val paths = remember(available) { available.mapTo(linkedSetOf()) { it.path } }
    // 第一帧即勾选长按项。分页与刷新只能收窄已有选择，不能重新勾选用户取消的条目。
    var selected by remember(active) { mutableStateOf(setOfNotNull(firstSelection)) }
    val chosen = remember(available, selected) { available.filter { it.path in selected } }
    val tracks = remember(chosen) { chosen.filter { it.kind != MediaType.FOLDER } }
    val vm = shell.vm
    val owner by vm.account.username.collectAsStateWithLifecycle()
    val preference by vm.settings.destination.collectAsStateWithLifecycle()
    // 本机多选始终在本地写入，站点收藏偏好不适用于用户设备里的文件。
    val destination = if (device) FavoriteDestination.LOCAL else preference
    var playlist by remember(firstSelection) { mutableStateOf<List<String>?>(null) }
    playlist?.let { paths -> dev.asmrmoon.ui.library.AddToPlaylist(shell, paths) { playlist = null } }
    val processing by vm.batches.busy.collectAsStateWithLifecycle()
    val scope = if (selecting) rememberCoroutineScope() else null
    var confirm by remember(firstSelection) { mutableStateOf<PendingBatch?>(null) }
    // 下拉刷新时已失效或刚刚失去权限的作品从本轮选择中移除。
    if (selecting) LaunchedEffect(paths) { selected = selected.intersect(paths) }
    fun submit(batch: PendingBatch) {
        confirm = null
        scope?.launch {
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
        BrowseChrome(selecting) {
            val all = paths.isNotEmpty() && chosen.size == paths.size
            BatchHeader(chosen.size, all, !processing && paths.isNotEmpty(), done) {
                selected = if (all) emptySet() else paths
            }
            if (processing) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Box(Modifier.weight(1f)) {
            content(if (!active) null else ResourceSelection(selected, if (processing || !selecting) emptySet() else paths, progress) { path ->
                selected = if (path in selected) selected - path else selected + path
            })
        }
        AnimatedVisibility(selecting, Modifier.blockExiting(selecting),
            enter = expandVertically(tween(240), expandFrom = Alignment.Top) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(240), shrinkTowards = Alignment.Top) + fadeOut(tween(180))) {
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
                        shell.ui.message(vm.player.appendAll(tracks).message(batch = true))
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
                    if (device) BatchButton(Icons.Rounded.LibraryAdd, "加入歌单", canEdit) {
                        playlist = tracks.map { it.path }
                    } else BatchButton(Icons.Rounded.Download, "下载", canEdit) {
                        val batch = PendingBatch(chosen, owner, null)
                        if (tracks.size == chosen.size) submit(batch) else confirm = batch
                    }
                }
            }
        }
    }
}

/** 四个等宽入口。矮横屏图文并排，字号较大时允许文字落到图标下方。 */
@Composable
private fun RowScope.BatchButton(icon: ImageVector, label: String, enabled: Boolean, action: () -> Unit) {
    val short = isShortLandscape()
    MoonIconButton(action, Modifier.weight(1f).heightIn(min = if (short) 48.dp else 56.dp), enabled = enabled,
        contentColor = if (enabled) colors.primary else colors.onSurface) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            itemVerticalAlignment = Alignment.CenterVertically, maxItemsInEachRow = if (short) 2 else 1) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
