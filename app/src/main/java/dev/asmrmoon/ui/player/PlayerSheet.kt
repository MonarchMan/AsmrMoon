package dev.asmrmoon.ui.player

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import dev.asmrmoon.ui.theme.selectedSurface
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.title
import dev.asmrmoon.playback.SleepTimer
import dev.asmrmoon.playback.queueWindow
import dev.asmrmoon.playback.sleepMinutes
import dev.asmrmoon.ui.components.rememberListReorder
import dev.asmrmoon.ui.components.reorderHandle
import dev.asmrmoon.ui.components.reorderMotion
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MoonIconLabel
import dev.asmrmoon.ui.components.ResourceArt
import dev.asmrmoon.ui.components.ResourceGlyph
import dev.asmrmoon.ui.components.ResourceLabel
import dev.asmrmoon.ui.components.ResourceTitle
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.components.rowContour
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.settings.CachePanel
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors

/** 全屏快捷菜单和常规倍速面板共用同一组选项。 */
internal val playbackSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)

/** 分列的选项把勾放在同一格内紧邻名称的位置，避免被误读为下一项的标记。 */
@Composable
private fun Choice(title: String, selected: Boolean, icon: ImageVector? = null, cell: Boolean = false, action: () -> Unit) {
    val tile = if (!cell) Modifier.rowContour() else Modifier.clip(RoundedCornerShape(12.dp))
        .then(if (selected) Modifier.background(selectedSurface(colors.surface)) else Modifier)
    Row(Modifier.fillMaxWidth().then(tile).clickable(onClick = action).heightIn(min = if (cell) 48.dp else 54.dp),
        horizontalArrangement = if (cell) Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally) else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = if (selected) colors.primary else colors.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
        }
        Text(title, if (cell) Modifier.weight(1f, fill = false) else Modifier.weight(1f),
            color = if (selected) colors.primary else colors.onSurface)
        if (selected) Icon(Icons.Rounded.Check, "已选择", tint = colors.primary)
    }
}

/** 短横屏按面板实际宽度并排同类数值，给选中勾和放大后的数字留足空间。 */
@Composable
private fun NumberChoices(labels: List<String>, selected: Int = -1, choose: (Int) -> Unit) {
    val short = isShortLandscape()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (!short) 1 else (maxWidth / (40.dp + 64.dp * scale)).toInt().coerceIn(1, 4)
        Column {
            for (first in labels.indices step columns) Row(Modifier.fillMaxWidth()) {
                repeat(columns) { offset ->
                    val index = first + offset
                    Box(Modifier.weight(1f).padding(horizontal = if (columns > 1) 6.dp else 0.dp)) {
                        if (index < labels.size) Choice(labels[index], selected == index, cell = columns > 1) { choose(index) }
                    }
                }
            }
        }
    }
}

/** 常规面板的标题行，队列额外提供保存歌单入口。 */
@Composable
private fun PanelTitle(title: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        action?.invoke()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSheet(shell: Shell, panel: Panel) {
    val vm = shell.vm
    val state = shell.playback
    val options by vm.player.options.collectAsStateWithLifecycle()
    val timer by vm.player.timer.collectAsStateWithLifecycle()
    val short = isShortLandscape()
    // 保存点击瞬间的队列，旋转切换标题布局时继续保留歌单选择框。
    var selection by remember(panel) { mutableStateOf<List<String>?>(null) }
    val saveQueue: @Composable () -> Unit = {
        if (state.queue.isNotEmpty()) Glyph(Icons.Rounded.LibraryAdd, "保存到歌单") { selection = vm.player.playlist(state.queue) }
    }
    fun close() { shell.ui.panel = null }
    fun setTimer(value: SleepTimer, label: String) {
        vm.player.setTimer(value)
        close()
        shell.ui.message(label)
    }
    // 1、先给面板本身留出状态栏和圆角间距。仅给内容加内边距会让长队列的底板伸到系统图标后面。
    val sheetBounds = if (short) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
        .padding(top = 12.dp) else Modifier
    ModalBottomSheet(onDismissRequest = ::close, modifier = sheetBounds, sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        dragHandle = if (short) null else ({ BottomSheetDefaults.DragHandle() }),
        scrimColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = .32f),
        containerColor = colors.surface, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = if (short) 8.dp else 16.dp)) {
            // 2、所有面板通过下拉、点按外部或返回收起。保留标题高度，避免正文紧贴标题。
            if (short) Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 2.dp)
                .size(32.dp, 4.dp).background(colors.onSurfaceVariant.copy(alpha = .65f), RoundedCornerShape(2.dp)))
            if (panel != Panel.Queue) PanelTitle(panel.title)
            selection?.let { paths -> dev.asmrmoon.ui.library.AddToPlaylist(shell, paths.mapNotNull(shell::resolve)) { selection = null } }
            if (panel == Panel.Queue) QueueContent(shell, save = saveQueue, close = ::close)
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                when (panel) {
                    Panel.ModePicker -> Mode.entries.forEach { value ->
                        Choice(value.title, options.mode == value, value.icon) { vm.player.configure(options.copy(mode = value)); close() }
                    }
                    Panel.Speed -> NumberChoices(playbackSpeeds.map(::speedLabel), playbackSpeeds.indexOf(options.speed)) { index ->
                        vm.player.configure(options.copy(speed = playbackSpeeds[index]))
                        close()
                    }
                    Panel.Timer -> {
                        val fade by vm.player.sleepFade.collectAsStateWithLifecycle()
                        var custom by rememberSaveable { mutableStateOf(false) }
                        fun start(minutes: Int) {
                            val ms = minutes * 60_000L
                            val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                                .format(java.util.Date(System.currentTimeMillis() + ms))
                            setTimer(SleepTimer.Deadline(SystemClock.elapsedRealtime() + ms), "将在 $time 暂停")
                        }
                        val actions: @Composable () -> Unit = {
                            Label(if (timer == SleepTimer.Off) "到时暂停，保留播放进度" else "当前定时 · " + timerLabel(timer))
                            Row(Modifier.fillMaxWidth().rowContour().toggleable(fade, role = Role.Switch, onValueChange = vm.player::setSleepFade)
                                .heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("最后 30 秒渐弱", Modifier.weight(1f))
                                Switch(checked = fade, onCheckedChange = null)
                            }
                            if (timer != SleepTimer.Off) Choice("关闭定时", false) { setTimer(SleepTimer.Off, "已关闭定时") }
                            Choice("本首结束", timer == SleepTimer.EndOfTrack) { setTimer(SleepTimer.EndOfTrack, "播完当前作品后暂停") }
                            Choice("自定义时长", false) { custom = true }
                        }
                        if (custom) CustomSleepDialog({ custom = false }, ::start)
                        val presets = listOf(1, 15, 30, 45, 60, 90, 120)
                        val choices: @Composable () -> Unit = {
                            NumberChoices(presets.map { "$it 分钟" }) { start(presets[it]) }
                        }
                        // 宽度足够时，左侧切换定时方式，右侧直接挑选时长。放大字体后仍可整页滚动。
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            if (isShortLandscape() && maxWidth >= 480.dp) {
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Column(Modifier.weight(.4f)) { actions() }
                                    Column(Modifier.weight(.6f)) { choices() }
                                }
                            } else Column {
                                actions()
                                choices()
                            }
                        }
                    }
                    Panel.Cache -> CachePanel(vm)
                    Panel.Help -> Text("若浏览器可访问而应用超时，请检查系统网络、DNS 和分应用代理是否允许 AsmrMoon 联网，然后返回世界刷新。")
                    Panel.About -> Text("AsmrMoon · Moonlight\n音视频来自 ASMR Moon。收藏与播放记录保存在本机，站点收藏需要登录。")
                    Panel.Queue -> Unit
                }
            }
        }
    }
}

/** 输入有效分钟数并确认后才替换原定时，取消保留原倒计时。 */
@Composable
private fun CustomSleepDialog(dismiss: () -> Unit, start: (Int) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val minutes = sleepMinutes(input)
    val short = isShortLandscape()
    FormDialog(onDismissRequest = dismiss, singleField = true, title = { Text("自定义时长") },
        text = {
            OutlinedTextField(input, { input = it }, singleLine = true,
                label = { Text(if (short) "分钟（1–1440）" else "分钟") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = input.isNotEmpty() && minutes == null,
                supportingText = if (short) null else ({ Text("1 至 1440 分钟") }))
        },
        confirmButton = {
            TextButton({ minutes?.let(start) }, enabled = minutes != null) { Text("开始定时") }
        },
        dismissButton = { TextButton(dismiss) { Text("取消") } })
}

/** 全屏小窗与常规面板共用连续列表和窗口计数。保存歌单取当前和待播作品。 */
@Composable
internal fun QueueContent(shell: Shell, compact: Boolean = false, save: (@Composable () -> Unit)? = null, close: () -> Unit) {
    val state = shell.playback
    if (state.controller == null) return
    val player = shell.vm.player
    val options by player.options.collectAsStateWithLifecycle()
    // 1、队列按照播放位置排列，回退和跳选不受历史置顶、删除或未起播的影响。
    val window = remember(state.queue, state.index, state.before) {
        queueWindow(state.queue, state.index, state.before)
    }
    val merged = compact || isShortLandscape()
    val priorRows = if (merged) 1 else 2
    val start = (window.history.size - priorRows).coerceAtLeast(0)
    val list = rememberLazyListState(start)
    val drag = rememberListReorder(list, window.upcoming, state.path)
    val scrolling by list.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(scrolling, drag.active) { if (scrolling || drag.active != null) browsing = true }
    // 2、只在高亮行不可见时跟随，已部分露出时只滚动被挡住的距离。用户主动浏览后不抢位置。
    LaunchedEffect(state.path, window.history.size) {
        if (browsing || list.isScrollInProgress) return@LaunchedEffect
        withFrameNanos { }
        if (browsing || list.isScrollInProgress) return@LaunchedEffect
        val layout = list.layoutInfo
        val row = layout.visibleItemsInfo.firstOrNull { it.key == state.path }
        when {
            row == null -> list.requestScrollToItem(start)
            row.offset < layout.viewportStartOffset -> list.animateScrollBy((row.offset - layout.viewportStartOffset).toFloat())
            row.offset + row.size > layout.viewportEndOffset ->
                list.animateScrollBy((row.offset + row.size - layout.viewportEndOffset).toFloat())
        }
    }
    var removed by remember(state.path) { mutableStateOf<String?>(null) }
    val title = "${Panel.Queue.title} · ${window.size}"
    if (!merged) PanelTitle(title, save)
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 横屏面板把工具入口并入标题行，给列表多留一行；全屏小窗仍然点图标直接切换。
        if (merged) {
            Text(title, Modifier.weight(1f).padding(start = 10.dp),
                style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Glyph(options.mode.icon, options.mode.title) {
                if (compact) shell.vm.player.cycleMode() else shell.panel(Panel.ModePicker)
            }
        } else MoonIconLabel({ shell.panel(Panel.ModePicker) }) {
            Icon(options.mode.icon, null)
            Spacer(Modifier.width(6.dp))
            Text(options.mode.title)
        }
        if (!merged) Spacer(Modifier.weight(1f))
        removed?.let { path ->
            val undo = {
                if (path !in state.queue) player.restore(path)
                removed = null
            }
            if (merged) Glyph(Icons.AutoMirrored.Rounded.Undo, "撤销移除", action = undo)
            else TextButton(undo) { Text("撤销移除") }
        }
        if (merged) save?.invoke()
    }
    // 3、全屏小窗只显示标题，普通面板保留小封面和作者。两个入口共用标题与操作图标尺寸。
    val rowHeight = if (compact) 48.dp else ResourceListStyle.rowHeight
    val gap = ResourceListStyle.gap
    val cover = ResourceListStyle.compactCover
    // 3.a、同一窗口的路径唯一。切换前后沿用同一行键，保留滚动锚点。
    LazyColumn(state = list, modifier = Modifier.heightIn(max = 460.dp)) {
        items(window.history, key = { it }) { path ->
            val entry = shell.resolve(path) ?: return@items
            Row(Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .clickable { shell.access(entry) { player.select(path); close() } }
                .heightIn(min = rowHeight).padding(horizontal = gap),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                if (!compact) ResourceArt(entry, Modifier.alpha(.7f), cachedOnly = true, size = cover)
                Column(Modifier.weight(1f)) {
                    ResourceTitle(entry.title, color = colors.onSurfaceVariant)
                    if (!compact) (entry.device?.artist ?: authorOf(entry)?.name)?.let { ResourceLabel(it) }
                }
            }
        }
        window.current?.let { path ->
            item(key = path) {
                val entry = shell.resolve(path) ?: return@item
                // 声波与待播行的移除图标对齐，点按声波仍由整行处理。
                val endInset = (48.dp - ResourceListStyle.action) / 2
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(selectedSurface(colors.surface))
                    .clickable { player.select(path); close() }.heightIn(min = rowHeight)
                    .padding(start = gap, end = endInset), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(gap)) {
                    if (!compact) ResourceArt(entry, cachedOnly = player.localOnly(path), size = cover)
                    Column(Modifier.weight(1f)) {
                        ResourceTitle(entry.title, color = colors.primary)
                        if (!compact) ResourceLabel(listOfNotNull("当前作品", entry.device?.artist ?: authorOf(entry)?.name).joinToString(" · "))
                    }
                    Icon(Icons.Rounded.GraphicEq, "当前作品", Modifier.size(ResourceListStyle.action), tint = colors.primary)
                }
            }
        }
        itemsIndexed(drag.order(window.upcoming), key = { _, path -> path }) { _, path ->
            val entry = shell.resolve(path) ?: return@itemsIndexed
            val moving = path == drag.active
            val handle = Modifier.reorderHandle(drag, path, window.upcoming) { id, anchor ->
                player.move(state.path, id, anchor, window.upcoming.indexOf(anchor) > window.upcoming.indexOf(id))
            }
            Row(Modifier.reorderMotion(this, drag, path).then(handle).fillMaxWidth().clip(RoundedCornerShape(14.dp)),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(enabled = drag.active == null) { player.select(path); close() }
                    .heightIn(min = rowHeight).padding(start = gap),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    if (!compact) ResourceArt(entry, cachedOnly = player.localOnly(path), size = cover)
                    Column(Modifier.weight(1f)) {
                        ResourceTitle(entry.title, previewOnHold = !moving)
                        if (!compact) (entry.device?.artist ?: authorOf(entry)?.name)?.let { ResourceLabel(it) }
                    }
                }
                ResourceGlyph(Icons.Rounded.Close, "移出队列", enabled = drag.active == null) {
                    // 撤销由服务校验原窗口，界面仅需保留作品标识。
                    removed = path
                    player.remove(path)
                }
            }
        }
    }
}
