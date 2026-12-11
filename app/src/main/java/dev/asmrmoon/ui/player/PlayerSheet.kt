package dev.asmrmoon.ui.player

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.Appearance
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.title
import dev.asmrmoon.playback.SleepTimer
import dev.asmrmoon.playback.queueItem
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.settings.CachePanel
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.media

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
internal fun PlayerSheet(shell: Shell, panel: Panel, item: MediaEntry?) {
    val vm = shell.vm
    val state = shell.playback
    val options by vm.player.options.collectAsStateWithLifecycle()
    val appearance by vm.settings.appearance.collectAsStateWithLifecycle()
    val timer by vm.player.timer.collectAsStateWithLifecycle()
    val user by vm.account.username.collectAsStateWithLifecycle()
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
                Glyph(Icons.Rounded.Close, "关闭", action = ::close)
            }
            if (panel == Panel.Queue) QueueContent(shell, ::close)
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                when (panel) {
                    Panel.Theme -> Appearance.entries.forEach { value ->
                        Choice(value.title, appearance == value) { vm.settings.changeAppearance(value); close() }
                    }
                    Panel.ModePicker -> Mode.entries.forEach { value ->
                        Choice(value.title, options.mode == value, value.icon) { vm.player.configure(options.copy(mode = value)); close() }
                    }
                    Panel.Speed -> listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                        Choice(speedLabel(speed), options.speed == speed) { vm.player.configure(options.copy(speed = speed)); close() }
                    }
                    Panel.Timer -> {
                        Label(if (timer == SleepTimer.Off) "到时暂停，保留播放进度" else "当前定时 · " + timerLabel(timer))
                        listOf(1, 15, 30, 45, 60).forEach { minutes ->
                            Choice("$minutes 分钟", false) {
                                val ms = minutes * 60000L
                                val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                                    .format(java.util.Date(System.currentTimeMillis() + ms))
                                setTimer(SleepTimer.Deadline(SystemClock.elapsedRealtime() + ms), "将在 $time 暂停")
                            }
                        }
                        Choice("本首结束", timer == SleepTimer.EndOfTrack) { setTimer(SleepTimer.EndOfTrack, "播完当前作品后暂停") }
                        if (timer != SleepTimer.Off) Choice("关闭定时", false) { setTimer(SleepTimer.Off, "已关闭定时") }
                    }
                    Panel.More -> if (item != null) {
                        MenuRow(Icons.Rounded.Info, "作品详情") { close(); shell.details(item, state.queue.mapNotNull(::media)) }
                        authorOf(item)?.let { author ->
                            MenuRow(Icons.Rounded.Person, "作者主页", author.name) { close(); shell.folder(author) }
                        }
                        MenuRow(Icons.Rounded.BookmarkBorder, "管理站点收藏") {
                            close()
                            if (user == null) shell.account() else vm.library.site.inspect(item, false)
                        }
                        MenuRow(Icons.Rounded.Forum, "评论区") { close(); shell.ui.discussion = item.path }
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

@Composable
private fun QueueContent(shell: Shell, close: () -> Unit) {
    val state = shell.playback
    val player = state.controller ?: return
    val options by shell.vm.player.options.collectAsStateWithLifecycle()
    val list = rememberLazyListState(state.index.coerceAtLeast(0))
    var removed by remember { mutableStateOf<Pair<Int, String>?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ shell.panel(Panel.ModePicker) }) {
            Icon(options.mode.icon, null)
            Spacer(Modifier.width(6.dp))
            Text(if (options.mode == Mode.RANDOM) "随机播放 · 原列表" else options.mode.title)
        }
        Spacer(Modifier.weight(1f))
        removed?.let { (index, path) ->
            TextButton({
                if (path !in state.queue) player.addMediaItem(index.coerceAtMost(player.mediaItemCount), queueItem(path))
                removed = null
            }) { Text("撤销移除") }
        }
    }
    LazyColumn(state = list, modifier = Modifier.heightIn(max = 460.dp)) {
        itemsIndexed(state.queue, key = { _, path -> path }) { index, path ->
            val entry = media(path) ?: return@itemsIndexed
            val current = index == state.index
            Row(Modifier.fillMaxWidth().clickable { shell.vm.player.jump(index); close() }.heightIn(min = 64.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MoonArt(entry, Modifier.size(44.dp))
                Column(Modifier.weight(1f)) {
                    NameText(entry.title,
                        color = if (current) colors.primary else colors.onSurface)
                    Label(listOfNotNull(if (current) "当前作品" else (index + 1).toString(), authorOf(entry)?.name).joinToString(" · "))
                }
                if (current) Icon(Icons.Rounded.GraphicEq, "当前作品", tint = colors.primary)
                else Glyph(Icons.Rounded.Close, "移出队列") {
                    if (index != player.currentMediaItemIndex && index < player.mediaItemCount && player.getMediaItemAt(index).mediaId == path) {
                        removed = index to path
                        player.removeMediaItem(index)
                    }
                }
            }
        }
    }
}
