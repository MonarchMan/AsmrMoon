package dev.asmrmoon.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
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
import dev.asmrmoon.ui.library.AddToPlaylist
import dev.asmrmoon.ui.library.Removal
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.launch

/** 退场中的按钮只能观看，不能触发播放、导航或批量操作。 */
private fun Modifier.blockExiting(visible: Boolean) = if (visible) this else
    clearAndSetSemantics { }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

/** 原页头与批量工具栏同步改变高度，始终只保留一个资源列表。 */
@Composable
internal fun BrowseChrome(visible: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(visible, modifier.blockExiting(visible),
        enter = expandVertically(tween(240), expandFrom = Alignment.Top) + fadeIn(tween(180)),
        exit = shrinkVertically(tween(240), shrinkTowards = Alignment.Top) + fadeOut(tween(180))) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

/** 只滚动数字，读屏始终读出完整的新数量，避免同时播报进场和退场的数字。 */
@Composable
internal fun BatchHeader(count: Int, all: Boolean, enabled: Boolean, done: () -> Unit, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = HeaderInset).heightIn(min = if (isShortLandscape()) 48.dp else 52.dp),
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

/** 选择期间隐藏全局播放条与导航，返回优先结束选择。 */
@Composable
internal fun SelectionMode(shell: Shell, selecting: Boolean, done: () -> Unit) {
    if (selecting) DisposableEffect(shell.ui) {
        shell.ui.selectingResources = true
        onDispose { shell.ui.selectingResources = false }
    }
    androidx.activity.compose.BackHandler(selecting && shell.ui.panel == null && !shell.ui.expanded && shell.ui.detail == null, done)
}

/** 仅在选择期间复制浏览位置，退出时仍使用原来的列表。 */
@Composable
internal fun selectionList(browse: LazyListState, selecting: Boolean) =
    if (!selecting) browse else remember(browse) {
        LazyListState(browse.firstVisibleItemIndex, browse.firstVisibleItemScrollOffset)
    }

/** 歌单 ID 和作品路径共用选择交互。分页只收窄已有选择，不能自动勾选新条目。 */
@Composable
internal fun SelectionFrame(first: String?, paths: Set<String>, processing: Boolean, done: () -> Unit,
    bodyPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    actions: @Composable RowScope.(Set<String>, (Set<String>) -> Unit) -> Unit,
    content: @Composable (ResourceSelection?) -> Unit) {
    val selecting = first != null
    val transition = updateTransition(selecting, label = "多选模式")
    val progress = transition.animateFloat({ tween(180) }, label = "勾选框") { if (it) 1f else 0f }
    val active = selecting || transition.currentState
    var selected by remember(active) { mutableStateOf(setOfNotNull(first)) }
    val chosen = remember(selected, paths) { selected.intersect(paths) }
    if (selecting) LaunchedEffect(paths) { selected = selected.intersect(paths) }
    Column(Modifier.fillMaxSize()) {
        BrowseChrome(selecting) {
            val all = paths.isNotEmpty() && chosen.size == paths.size
            BatchHeader(chosen.size, all, !processing && paths.isNotEmpty(), done) {
                selected = if (all) emptySet() else paths
            }
            if (processing) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Box(Modifier.weight(1f).padding(bodyPadding)) {
            content(if (!active) null else ResourceSelection(selected, if (processing || !selecting) emptySet() else paths, progress) { path ->
                selected = if (path in selected) selected - path else selected + path
            })
        }
        AnimatedVisibility(selecting, Modifier.blockExiting(selecting),
            enter = expandVertically(tween(240), expandFrom = Alignment.Top) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(240), shrinkTowards = Alignment.Top) + fadeOut(tween(180))) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                BatchBar { actions(chosen) { remaining -> if (remaining.isEmpty()) done() else selected = remaining } }
            }
        }
    }
}

/** 作品操作按显示顺序执行。已失效或受限的记录只允许从所属列表移除。 */
@Composable
internal fun BatchFrame(shell: Shell, firstSelection: String?, rows: List<MediaEntry>, unlocked: Set<String>,
    done: () -> Unit, device: Boolean = false, removal: Removal? = null, playlistId: String? = null,
    bodyPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    content: @Composable (ResourceSelection?) -> Unit) {
    val selecting = firstSelection != null
    val available = remember(selecting, rows, unlocked) { if (selecting) selectableResources(rows, unlocked) else emptyList() }
    val paths = remember(selecting, available, rows, removal) {
        if (!selecting) emptySet() else (if (removal == null) available else rows).mapTo(linkedSetOf()) { it.path }
    }
    val vm = shell.vm
    val owner by vm.account.username.collectAsStateWithLifecycle()
    val processing by vm.batches.busy.collectAsStateWithLifecycle()
    SelectionFrame(firstSelection, paths, processing, done, bodyPadding, actions = { selected, complete ->
        val chosen = remember(available, selected) { available.filter { it.path in selected } }
        val scope = rememberCoroutineScope()
        var confirm by remember { mutableStateOf<List<MediaEntry>?>(null) }
        val label = when (removal) {
            Removal.LOCAL, Removal.SITE -> "取消收藏"
            Removal.HISTORY -> "删除"
            Removal.PLAYLIST -> "移除"
            null -> "下载"
        }
        fun submit(items: List<MediaEntry>) {
            confirm = null
            scope.launch {
                complete(if (removal == null) vm.batches.download(items, owner)
                    else vm.batches.remove(items, owner, removal, playlistId))
            }
        }
        confirm?.let { items ->
            val hint = when (removal) {
                Removal.LOCAL -> "只从本地收藏移除所选条目，保留单独收藏的子项。"
                Removal.SITE -> "只从账号「$owner」的站点收藏移除所选条目。"
                Removal.HISTORY -> "只删除播放历史，保留收藏和播放断点。"
                Removal.PLAYLIST -> "只从当前歌单移除，保留下载和收藏。"
                null -> "目录包含全部子目录和文件，已有内容会复用。"
            }
            FormDialog({ confirm = null }, title = { Text("$label ${items.size} 项？") }, text = { Text(hint) },
                confirmButton = { TextButton({ submit(items) }, enabled = !processing) { Text(label) } },
                dismissButton = { TextButton({ confirm = null }) { Text("取消") } })
        }
        MediaBatchButtons(shell, chosen, processing, done, complete)
        if (!device) {
            val icon = when (removal) {
                Removal.LOCAL, Removal.SITE -> Icons.Rounded.FavoriteBorder
                Removal.HISTORY -> Icons.Rounded.DeleteOutline
                Removal.PLAYLIST -> Icons.Rounded.RemoveCircleOutline
                null -> Icons.Rounded.Download
            }
            BatchButton(icon, label, !processing && selected.isNotEmpty()) {
                if (removal != null) confirm = rows.filter { it.path in selected }
                else if (chosen.any { it.kind == MediaType.FOLDER }) confirm = chosen
                else submit(chosen)
            }
        }
    }, content = content)
}

/** 下载页的播放与追加始终使用离线队列。只有收藏目标接收目录。 */
@Composable
internal fun RowScope.MediaBatchButtons(shell: Shell, chosen: List<MediaEntry>, processing: Boolean,
    done: () -> Unit, complete: (Set<String>) -> Unit, localOnly: Boolean = false) {
    val tracks = remember(chosen) { chosen.filter { it.kind != MediaType.FOLDER } }
    val canPlay = !processing && tracks.isNotEmpty() && shell.playback.controller != null
    var adding by remember { mutableStateOf<List<MediaEntry>?>(null) }
    adding?.let { items -> AddToPlaylist(shell, items, complete) { adding = null } }
    BatchButton(Icons.Rounded.PlayArrow, "播放", canPlay) {
        done()
        if (localOnly) shell.local(tracks.first(), tracks) else shell.start(tracks.first(), tracks)
    }
    BatchButton(Icons.AutoMirrored.Rounded.PlaylistAdd, "加入队列", canPlay) {
        shell.ui.message(shell.vm.player.appendAll(tracks, localOnly).message(batch = true))
        done()
    }
    BatchButton(Icons.Rounded.LibraryAdd, "加入歌单", !processing && chosen.isNotEmpty()) { adding = chosen }
}

/** 矮横屏减少上下边距，所有页面共享相同的操作栏尺寸。 */
@Composable
internal fun BatchBar(actions: @Composable RowScope.() -> Unit) {
    val short = isShortLandscape()
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surface,
        modifier = Modifier.padding(vertical = if (short) 4.dp else 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = if (short) 0.dp else 4.dp), content = actions)
    }
}

/** 最多四个等宽入口。矮横屏图文并排，字号较大时允许文字落到图标下方。 */
@Composable
internal fun RowScope.BatchButton(icon: ImageVector, label: String, enabled: Boolean, action: () -> Unit) {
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
