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
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.pageLight
import dev.asmrmoon.ui.theme.colors
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.ResourceHierarchy
import dev.asmrmoon.ui.components.ResourceGroups
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.LibrarySection
import dev.asmrmoon.ui.components.LocalLibrarySection
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.Section
import dev.asmrmoon.ui.components.TrackRow
import dev.asmrmoon.ui.components.artworkPress
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.util.clock

private const val RECENT_LIMIT = 15
private const val FAVORITE_PREVIEW_LIMIT = 10

/** 两行各取最近 15 项。作者先按目录去重，避免连续收听同一作者时漏掉更早的作者。 */
internal fun recentAuthors(recent: List<MediaEntry>, active: MediaEntry?): List<MediaEntry> =
    (recent.asSequence() + listOfNotNull(active)).mapNotNull(::authorOf)
        .distinctBy { it.path }.take(RECENT_LIMIT).toList()

/** 首帧不能用仅含站点作品的半份历史替换原队列。无历史时同样等待本机队列预览。 */
internal fun pendingListenIndex(history: List<String>, queue: List<String>, device: Map<String, MediaEntry>?) =
    device == null && (history.any(::isDeviceId) || history.isEmpty() && queue.any(::isDeviceId))

@Composable
internal fun ListenScreen(shell: Shell, favorites: List<MediaEntry>, explore: () -> Unit) {
    val vm = shell.vm
    val history by vm.library.recent.collectAsStateWithLifecycle()
    // 最近播放只给出可以直接收听的作品，已移除和失效的记录仍可在历史中管理。
    val pending = pendingListenIndex(history, shell.playback.queue, shell.device)
    val recent = remember(history, shell.device, pending) {
        if (pending) emptyList() else history.mapNotNull(shell::resolve).filterNot { it.unavailable }
    }
    val hierarchy = remember(favorites) { ResourceHierarchy(favorites) }
    val roots = hierarchy.childrenOf()
    // 先归组再截取。预览行数只控制首页展示，点播和打开子目录仍使用完整收藏。
    val favoritePreview = remember(hierarchy) { roots.take(FAVORITE_PREVIEW_LIMIT) }
    val groups = ResourceGroups(hierarchy) { folder ->
        shell.mine("library/local/" + android.net.Uri.encode(folder.path))
    }
    val active = shell.playback.path?.let(shell::resolve)?.takeUnless { it.unavailable }
    val authors = remember(recent, active) { recentAuthors(recent, active) }
    // 首页只截取展示内容。点播历史单项不改变待播来源。
    val recentTiles = remember(recent) { recent.take(RECENT_LIMIT) }
    val list = rememberLazyListState()
    val compact by compactHeader(list)
    val short = isShortLandscape()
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
            if (pending) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (!pending && authors.isNotEmpty()) item("authors") {
                val title = if (recent.isEmpty()) "当前作者" else "最近听过的作者"
                if (short) Text(title, Modifier.padding(vertical = 6.dp), fontWeight = FontWeight.SemiBold)
                else Section(title)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // 留出名字宽度，避免短横屏一味增加列数而令大部分作者只剩两个字。
                    val capacity = if (short) ((maxWidth.value + 10) / 88).toInt().coerceAtLeast(1)
                        else authorCapacity(maxWidth.value.toInt())
                    val tileWidth = (maxWidth - 10.dp * (capacity - 1)) / capacity
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(authors, key = { it.path }) { entry ->
                            val press = rememberPress(entry.path)
                            Column(Modifier.width(tileWidth)
                                .pressClick(press) { shell.folder(entry) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                MoonArt(entry, Modifier.size(if (short) 52.dp else 64.dp)
                                    .artworkPress(press, CircleShape).shadow(2.dp, CircleShape)
                                    .border(1.5.dp, colors.surface.copy(alpha = .68f), CircleShape), true)
                                NameText(entry.name, Modifier.padding(top = 6.dp), fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            val queuePreview = !pending && recent.isEmpty() && shell.playback.queue.size > 1
            val tiles = if (queuePreview) shell.playback.queue.asSequence().filter { it != active?.path }
                .mapNotNull(shell::resolve).filterNot { it.unavailable }.take(5).toList() else recentTiles
            if (tiles.isNotEmpty()) item(if (queuePreview) "queuePreview" else "recent") {
                Section(if (queuePreview) "播放队列" else "最近播放") {
                    TextButton({
                        if (queuePreview) shell.panel(Panel.Queue) else shell.mine("library/history")
                    }) { Text("全部 ›") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val tileSize = if (short) 64.dp else ((maxWidth - 24.dp) / 3).coerceIn(82.dp, 124.dp)
                    val columns = ((maxWidth.value + 12) / 206).toInt().coerceAtLeast(1)
                    val tileWidth = if (short) ((maxWidth + 12.dp) / columns - 12.dp).coerceAtMost(256.dp) else tileSize
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(tiles, key = { it.path }) { entry ->
                            val press = rememberPress(entry.path)
                            val open = Modifier.width(tileWidth).pressClick(press) {
                                if (queuePreview) {
                                    vm.player.jump(shell.playback.queue.indexOf(entry.path))
                                    shell.ui.expanded = true
                                } else if (entry.path == active?.path) {
                                    // 打开当前作品时保留原队列和进度。
                                    shell.ui.expanded = true
                                } else shell.start(entry, listOf(entry), single = true)
                            }
                            val info: @Composable () -> Unit = {
                                NameText(entry.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Label(entry.device?.let { it.artist ?: "本地媒体" } ?: authorOf(entry)?.name ?: entry.name.substringAfterLast('.'))
                                val ms = vm.library.resumeAt(entry.path)
                                if (ms > 0) Label("已听 " + clock(ms))
                            }
                            val shape = RoundedCornerShape(15.dp)
                            val art = Modifier.size(tileSize).artworkPress(press, shape).clip(shape)
                            if (short) Row(open, verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MoonArt(entry, art)
                                Column(Modifier.weight(1f)) { info() }
                            } else Column(open) {
                                MoonArt(entry, art)
                                Spacer(Modifier.height(7.dp))
                                info()
                            }
                        }
                    }
                }
            }
            if (!pending && active == null && recent.isEmpty() && tiles.isEmpty()) item {
                Box(Modifier.fillMaxWidth().height(196.dp).clip(RoundedCornerShape(22.dp))) {
                    MoonArt(null, Modifier.matchParentSize())
                    Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                        Text("今晚想听点什么？", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Spacer(Modifier.height(10.dp))
                        FilledTonalButton(explore) { Text("去世界逛逛") }
                    }
                }
            }
            item("updates") {
                Section("最近更新")
                UpdateShortcuts { category -> shell.nav.navigate("updates/" + category.name) { launchSingleTop = true } }
            }
            if (favoritePreview.isNotEmpty()) {
                item { Section("本地收藏") { TextButton({ shell.mine("library/local") }) { Text("全部 ›") } } }
                itemsIndexed(favoritePreview, key = { _, item -> item.path }) { index, item ->
                    CompositionLocalProvider(LocalLibrarySection provides LibrarySection.FAVORITES) {
                        TrackRow(item, shell, roots, subtitle = item.device?.let { it.artist ?: "本地媒体" },
                            groupIndex = index, previewCount = favoritePreview.size, groups = groups)
                    }
                }
            }
        }
    }
}

/** 每个头像占 64 dp，相邻间距 10 dp。容量只决定可见宽度，不截断横向列表。 */
internal fun authorCapacity(widthDp: Int) = ((widthDp + 10) / 74).coerceAtLeast(1)
