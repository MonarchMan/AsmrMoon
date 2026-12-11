package dev.asmrmoon.ui.world

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.filterEntries
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.author.AuthorHeader
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.RememberGridAnchor
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.Section
import dev.asmrmoon.ui.components.columnsFor
import dev.asmrmoon.ui.components.resources
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.search.SearchField
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowseScreen(shell: Shell, location: Location, search: Boolean = false, model: BrowseViewModel = viewModel()) {
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val busy by shell.vm.account.authBusy.collectAsStateWithLifecycle()
    val state = model.state
    val root = location.path == "/" && !search
    val folder = MediaEntry(location.path, MediaType.FOLDER)
    val author = !search && authorOf(folder) == folder
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var crumbs by remember { mutableStateOf(false) }
    var labels by remember { mutableStateOf(false) }
    val query = field.text.trim()
    val target = location.copy(query = query)
    fun submit(refresh: Boolean = false) {
        if (search && query.isEmpty()) model.clear() else model.open(target, user, refresh)
    }
    LaunchedEffect(user, query, field.composition, location, busy) {
        if (busy) return@LaunchedEffect
        if (search && field.composition != null) return@LaunchedEffect
        if (search && query != state.location.query) {
            model.clear()
            filter = 0
            list.scrollToItem(0)
            if (query.isNotEmpty()) delay(350)
        }
        submit()
    }
    var labelRefresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(labelRefresh) {
        if (search && query.isEmpty()) requester.requestFocus()
        if (root) try { labels = shell.vm.catalog.labels(labelRefresh > 0).isNotEmpty() }
        catch (e: CancellationException) { throw e } catch (_: Exception) { labels = true }
    }
    LaunchedEffect(state.page) { if (state.page > 0) shell.vm.fetchArtwork() }
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    val rows = remember(state.entries, filter) { filterEntries(state.entries, filter) }
    val nearEnd by remember {
        derivedStateOf {
            val layout = list.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 0 && last >= layout.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, state.page, state.loading, filter) {
        if (filter != 0 && rows.isEmpty()) return@LaunchedEffect
        if (nearEnd && state.page > 0 && state.error == null && state.hasMore && !state.loading) model.load()
    }
    LaunchedEffect(list) {
        snapshotFlow { nearEnd }.collect { bottom ->
            val current = model.state
            if (bottom && current.error != null && current.page > 0 && current.hasMore) model.load()
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null && state.entries.isNotEmpty()) shell.ui.message("更新失败，已保留原内容。下拉重试")
    }
    val compact by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 90 } }
    val title = when { root -> "世界"; search -> "搜索"; author -> "作者主页"; else -> folder.name }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Header(title, if (root) null else shell::back, compact) {
            if (root && labels) TextButton({ shell.ui.libraryPanel = "标签" }) { Text("标签") }
            if (!search && !root) {
                Box {
                    Glyph(Icons.Rounded.AccountTree, "路径层级") { crumbs = true }
                    DropdownMenu(crumbs, { crumbs = false }) {
                        val parts = location.path.trim('/').split('/')
                        for (i in parts.indices) {
                            DropdownMenuItem(text = { Text(if (i == 0) "根目录" else parts[i - 1]) }, onClick = {
                                crumbs = false
                                shell.ancestor("/" + parts.take(i).joinToString("/"))
                            })
                        }
                    }
                }
                Glyph(Icons.Rounded.MoreVert, "查看介绍") { shell.details(folder, rows) }
            }

        }
        if (root) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant)
            .clickable { shell.nav.navigate("search") }.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.Search, null, tint = colors.onSurfaceVariant)
            Text("搜索作品或作者", color = colors.onSurfaceVariant)
        }
        if (search) SearchField(field, requester, { field = it }) { focus.clearFocus(); submit() }
        if (search && query.isEmpty()) { Label("输入作品名或作者名，搜索全站资源", Modifier.padding(vertical = 20.dp)); return@Column }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = if (root) 1 else columnsFor(shell, rows, maxWidth.value.toInt())
            val headers = (if (author) 1 else 0) + (if (root || filter != 0 || state.entries.any { it.kind != MediaType.FOLDER }) 1 else 0)
            RememberGridAnchor(list, columns, headers, rows.size)
            PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = {
                if (root) labelRefresh++
                shell.vm.fetchArtwork(true)
                submit(true)
            }) {
                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp)) {
                    if (author) item { AuthorHeader(folder) { shell.details(folder, rows) } }
                    if (filter != 0 || state.entries.any { it.kind != MediaType.FOLDER }) item {
                        Section(if (state.hasMore) "已加载内容" else "作品") {
                            val first = rows.firstOrNull { it.kind != MediaType.FOLDER }
                            if (first != null) FilledTonalButton({ shell.start(first, rows) }) {
                                Icon(Icons.Rounded.PlayArrow, null); Text(if (state.hasMore) "播放已加载" else "播放全部")
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("全部", "音频", "视频").forEachIndexed { index, name ->
                                FilterChip(filter == index, { filter = index }, { Text(name) })
                            }
                        }
                    } else if (root && rows.isNotEmpty()) item { Section("分类") }
                    resources(rows, shell, columns) { row -> if (search) row.path.substringBeforeLast('/') else null }
                    item {
                        when {
                            state.loading -> if (state.page > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                            state.error != null -> {
                                RetryHint(state.error)
                            }
                            state.hasMore && filter != 0 && rows.isEmpty() -> {
                                Text("已加载的内容中没有匹配的作品", Modifier.padding(top = 16.dp))
                                TextButton({ model.load() }) { Text("加载下一页") }
                            }
                            state.hasMore -> Unit
                            rows.isEmpty() -> {
                                Text(if (search) "没有找到相关作品" else "暂无可播放的作品", Modifier.padding(vertical = 20.dp))
                                if (filter != 0) TextButton({ filter = 0 }) { Text("清除筛选") }
                            }
                        }
                    }
                }
            }
        }
    }
}
