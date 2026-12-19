package dev.asmrmoon.ui.player

import android.os.SystemClock
import androidx.compose.foundation.*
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
import dev.asmrmoon.ui.theme.selectedSurface
import androidx.compose.ui.graphics.vector.ImageVector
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
import dev.asmrmoon.playback.sleepMinutes
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.settings.CachePanel
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.media

/** 全屏快捷菜单和常规倍速面板共用同一组选项。 */
internal val playbackSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)

@Composable
private fun Choice(title: String, selected: Boolean, icon: ImageVector? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 54.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = if (selected) colors.primary else colors.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
        }
        Text(title, Modifier.weight(1f), color = if (selected) colors.primary else colors.onSurface)
        if (selected) Icon(Icons.Rounded.Check, "已选择", tint = colors.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSheet(shell: Shell, panel: Panel) {
    val vm = shell.vm
    val state = shell.playback
    val options by vm.player.options.collectAsStateWithLifecycle()
    val timer by vm.player.timer.collectAsStateWithLifecycle()
    fun close() { shell.ui.panel = null }
    fun setTimer(value: SleepTimer, label: String) {
        vm.player.setTimer(value)
        close()
        shell.ui.message(label)
    }
    ModalBottomSheet(onDismissRequest = ::close, sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        scrimColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = .32f),
        containerColor = colors.surface, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(panel.title + if (panel == Panel.Queue) " · " + state.queue.size else "",
                    Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold)
                if (panel == Panel.Queue && state.queue.isNotEmpty()) {
                    var selection by remember { mutableStateOf<List<String>?>(null) }
                    Glyph(Icons.Rounded.LibraryAdd, "保存到歌单") { selection = state.queue }
                    selection?.let { paths ->
                        dev.asmrmoon.ui.library.AddToPlaylist(shell, paths) { selection = null }
                    }
                }
                Glyph(Icons.Rounded.Close, "关闭", action = ::close)
            }
            if (panel == Panel.Queue) QueueContent(shell, close = ::close)
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                when (panel) {
                    Panel.ModePicker -> Mode.entries.forEach { value ->
                        Choice(value.title, options.mode == value, value.icon) { vm.player.configure(options.copy(mode = value)); close() }
                    }
                    Panel.Speed -> playbackSpeeds.forEach { speed ->
                        Choice(speedLabel(speed), options.speed == speed) { vm.player.configure(options.copy(speed = speed)); close() }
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
                        Label(if (timer == SleepTimer.Off) "到时暂停，保留播放进度" else "当前定时 · " + timerLabel(timer))
                        Row(Modifier.fillMaxWidth().toggleable(fade, role = Role.Switch, onValueChange = vm.player::setSleepFade)
                            .heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("最后 30 秒渐弱", Modifier.weight(1f))
                            Switch(checked = fade, onCheckedChange = null)
                        }
                        if (timer != SleepTimer.Off) Choice("关闭定时", false) { setTimer(SleepTimer.Off, "已关闭定时") }
                        Choice("本首结束", timer == SleepTimer.EndOfTrack) { setTimer(SleepTimer.EndOfTrack, "播完当前作品后暂停") }
                        Choice("自定义时长", false) { custom = true }
                        if (custom) CustomSleepDialog({ custom = false }, ::start)
                        listOf(1, 15, 30, 45, 60, 90, 120).forEach { minutes ->
                            Choice("$minutes 分钟", false) { start(minutes) }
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
    AlertDialog(onDismissRequest = dismiss, title = { Text("自定义时长") },
        text = {
            OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("分钟") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = input.isNotEmpty() && minutes == null, supportingText = { Text("1 至 1440 分钟") })
        },
        confirmButton = {
            TextButton({ minutes?.let(start) }, enabled = minutes != null) { Text("开始定时") }
        },
        dismissButton = { TextButton(dismiss) { Text("取消") } })
}

/** 全屏小窗与常规面板共享选曲、移除和撤销逻辑。小窗省略封面，保留当前项和曲序。 */
@Composable
internal fun QueueContent(shell: Shell, compact: Boolean = false, close: () -> Unit) {
    val state = shell.playback
    if (state.controller == null) return
    val player = shell.vm.player
    val options by player.options.collectAsStateWithLifecycle()
    val list = rememberLazyListState(state.index.coerceAtLeast(0))
    val drag = rememberQueueDrag(list, state.queue)
    var removed by remember { mutableStateOf<Pair<Int, String>?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (compact) {
            Text("播放队列 · ${state.queue.size}", Modifier.weight(1f).padding(start = 10.dp),
                style = MaterialTheme.typography.titleSmall, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Glyph(options.mode.icon, options.mode.title) { shell.vm.player.cycleMode() }
        } else TextButton({ shell.panel(Panel.ModePicker) }) {
            Icon(options.mode.icon, null)
            Spacer(Modifier.width(6.dp))
            Text(options.mode.title)
        }
        if (!compact) Spacer(Modifier.weight(1f))
        removed?.let { (index, path) ->
            val undo = {
                if (path !in state.queue) player.restore(path, index)
                removed = null
            }
            if (compact) Glyph(Icons.AutoMirrored.Rounded.Undo, "撤销移除", action = undo)
            else TextButton(undo) { Text("撤销移除") }
        }
        if (compact) Glyph(Icons.Rounded.Close, "关闭队列", action = close)
    }
    LazyColumn(state = list, modifier = Modifier.heightIn(max = 460.dp)) {
        itemsIndexed(drag.preview, key = { _, path -> path }) { index, path ->
            val entry = media(path) ?: return@itemsIndexed
            // 播放器保留自己的时间线下标。预览、随机与顺序队列都按路径高亮当前项。
            val current = path == state.path
            val moving = path == drag.active
            val motion = if (moving) with(drag) { Modifier.floating(path) } else Modifier.animateItem()
            Row(Modifier.queueReorder(drag, path, index, player).then(motion).fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(when {
                moving -> Modifier.background(colors.surfaceVariant)
                current -> Modifier.background(selectedSurface(colors.surface))
                else -> Modifier
            }), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(enabled = drag.active == null) { player.jump(index); close() }
                    .heightIn(min = if (compact) 48.dp else 64.dp).padding(start = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!compact) MoonArt(entry, Modifier.size(44.dp))
                    Column(Modifier.weight(1f)) {
                        NameText(entry.title, color = if (current) colors.primary else colors.onSurface,
                            dragging = moving)
                        if (!compact) Label(listOfNotNull(if (current) "当前作品" else (index + 1).toString(),
                            authorOf(entry)?.name).joinToString(" · "))
                    }
                }
                if (current) Icon(Icons.Rounded.GraphicEq, "当前作品",
                    Modifier.padding(horizontal = 12.dp), tint = colors.primary)
                else Glyph(Icons.Rounded.Close, "移出队列", enabled = drag.active == null) {
                    removed = index to path
                    player.remove(path)
                }
            }
        }
    }
}
