package dev.asmrmoon.ui.listen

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import dev.asmrmoon.ui.components.compactHeader
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.pageLight
import dev.asmrmoon.ui.theme.colors
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.Section
import dev.asmrmoon.ui.components.TrackRow
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.util.clock
import dev.asmrmoon.util.media

@Composable
internal fun ListenScreen(shell: Shell, favorites: List<MediaEntry>, explore: () -> Unit) {
    val vm = shell.vm
    val history by vm.library.recent.collectAsStateWithLifecycle()
    val recent = remember(history) { history.mapNotNull(::media) }
    val active = shell.playback.path?.let(::media)
    val authors = remember(recent, active) {
        (recent + listOfNotNull(active)).mapNotNull(::authorOf).distinctBy { it.path }
    }
    val list = rememberLazyListState()
    val compact by compactHeader(list)
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    Column(Modifier.fillMaxSize().pageLight(PageLight.Listen, list).padding(horizontal = 19.dp)) {
        Header("听听", compact = compact) {
            Box(contentAlignment = Alignment.Center) {
                Box(Modifier.size(40.dp).background(colors.surface.copy(alpha = .76f), CircleShape))
                CompositionLocalProvider(LocalContentColor provides colors.primary) {
                    Glyph(Icons.Rounded.Bedtime, "睡眠定时") { shell.panel(Panel.Timer) }
                }
            }
        }
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (authors.isNotEmpty()) item("authors") {
                Section(if (recent.isEmpty()) "当前作者" else "最近听过的作者")
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val capacity = authorCapacity(maxWidth.value.toInt())
                    val tileWidth = (maxWidth - 10.dp * (capacity - 1)) / capacity
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        authors.take(capacity).forEach { entry ->
                            Column(Modifier.width(tileWidth)
                                .clickable { shell.folder(entry) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                MoonArt(entry, Modifier.size(64.dp).shadow(2.dp, CircleShape)
                                    .border(1.5.dp, colors.surface.copy(alpha = .68f), CircleShape), true)
                                NameText(entry.name, Modifier.padding(top = 6.dp), fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            val queuePreview = recent.isEmpty() && shell.playback.queue.size > 1
            val tiles = if (queuePreview) shell.playback.queue.asSequence().filter { it != active?.path }
                .mapNotNull(::media).take(5).toList() else recent.take(5)
            if (tiles.isNotEmpty()) item {
                Section(if (queuePreview) "播放队列" else "最近播放") {
                    TextButton({
                        if (queuePreview) shell.panel(Panel.Queue) else shell.nav.navigate("library/history")
                    }) { Text("全部 ›") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val tileSize = ((maxWidth - 24.dp) / 3).coerceIn(82.dp, 124.dp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(tiles, key = { it.path }) { entry ->
                            Column(Modifier.width(tileSize).clickable {
                                if (queuePreview) {
                                    vm.player.jump(shell.playback.queue.indexOf(entry.path))
                                    shell.ui.expanded = true
                                } else if (entry.path == active?.path) {
                                    // 打开当前作品时保留原队列和进度。
                                    shell.ui.expanded = true
                                } else shell.start(entry, recent)
                            }) {
                                MoonArt(entry, Modifier.size(tileSize).clip(RoundedCornerShape(15.dp)))
                                Spacer(Modifier.height(7.dp))
                                NameText(entry.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Label(authorOf(entry)?.name ?: entry.name.substringAfterLast('.'))
                                val ms = vm.library.resumeAt(entry.path)
                                if (ms > 0) Label("已听 " + clock(ms))
                            }
                        }
                    }
                }
            }
            if (active == null && recent.isEmpty()) item {
                Box(Modifier.fillMaxWidth().height(196.dp).clip(RoundedCornerShape(22.dp))) {
                    MoonArt(null, Modifier.matchParentSize())
                    Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                        Text("今晚想听点什么？", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Spacer(Modifier.height(10.dp))
                        FilledTonalButton(explore) { Text("去世界逛逛") }
                    }
                }
            }
            if (favorites.isNotEmpty()) {
                item { Section("本地收藏") { TextButton({ shell.nav.navigate("library/local") }) { Text("全部 ›") } } }
                itemsIndexed(favorites.take(3), key = { _, item -> item.path }) { index, item ->
                    TrackRow(item, shell, favorites, groupIndex = index, preview = true)
                }
            }
        }
    }
}

// Each author needs a 64 dp avatar and a 10 dp gap between adjacent tiles.
internal fun authorCapacity(widthDp: Int) = ((widthDp + 10) / 74).coerceAtLeast(1)
