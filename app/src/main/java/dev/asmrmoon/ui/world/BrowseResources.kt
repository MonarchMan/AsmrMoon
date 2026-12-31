package dev.asmrmoon.ui.world

import dev.asmrmoon.ui.components.BrowseChrome
import dev.asmrmoon.ui.components.BatchFrame
import dev.asmrmoon.ui.components.selectionList

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.asmrmoon.data.remote.dto.SiteLabel
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.library.tags
import dev.asmrmoon.ui.components.HeaderInset
import dev.asmrmoon.ui.theme.colors
import androidx.compose.material3.*
import dev.asmrmoon.ui.components.RefreshArea
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import dev.asmrmoon.domain.DirectoryOrder
import dev.asmrmoon.domain.orderDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.canSelect
import dev.asmrmoon.domain.filterEntries
import dev.asmrmoon.domain.mediaFilters
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.author.AuthorHeader
import dev.asmrmoon.ui.components.RememberGridAnchor
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.Section
import dev.asmrmoon.ui.components.SegmentedPicker
import dev.asmrmoon.ui.components.gridColumns
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.components.resources
import dev.asmrmoon.ui.navigation.Shell

/** 浏览和搜索复用资源列表，两种模式各自提供分页模型、媒体筛选与滚动锚点。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowseResources(
    shell: Shell, entry: androidx.navigation.NavBackStackEntry, folder: MediaEntry, model: BrowseViewModel, browseList: LazyListState,
    search: Boolean, pending: Boolean, filter: Int, setFilter: (Int) -> Unit,
    order: DirectoryOrder, descending: Boolean, labels: List<SiteLabel>, modifier: Modifier,
    firstSelection: String?, showGrid: Boolean, margin: Dp, onSelect: (String) -> Unit, done: () -> Unit, refresh: () -> Unit,
) {
    val state = model.state
    val unlocked by shell.vm.unlocked.collectAsStateWithLifecycle()
    val selecting = firstSelection != null
    // 旧搜索结果、失效作品和未解锁的目录都不能启动一轮空选择。
    fun beginSelection(entry: MediaEntry) {
        if (pending || selecting) return
        if (entry.canSelect(unlocked)) onSelect(entry.path)
        else shell.ui.message(entry.restriction?.message() ?: "资源已失效")
    }
    val root = !search && folder.path == "/"
    // 作者主页和各级子目录都不重复列出作者，只有主页展示头图。搜索结果仍保留来源路径。
    val directoryAuthor = if (search) null else authorOf(folder)
    val author = directoryAuthor == folder
    LaunchedEffect(state.page) { if (state.page > 0) shell.vm.fetchArtwork() }
    val filters = remember(state.entries) { mediaFilters(state.entries) }
    LaunchedEffect(model, filters, state.page) {
        if (state.page > 0 && filter !in filters) setFilter(0)
    }
    // 主动排序时顺次补齐当前目录；保留原始缓存，以便恢复站点顺序。
    val sorted = if (order == DirectoryOrder.ORIGINAL) state.entries else {
        val sortedRows by produceState(state.entries, state.entries, order, descending) {
            value = withContext(Dispatchers.Default) { orderDirectory(state.entries, order, descending) }
        }
        sortedRows
    }
    val rows = remember(sorted, filter) { filterEntries(sorted, filter) }
    val mediaHeader = filter != 0 || state.entries.any { it.kind != MediaType.FOLDER }
    val headers = (if (author) 1 else 0) + (if (mediaHeader || root && rows.isNotEmpty()) 1 else 0)
    // 页头原位收起，索引不变。多选从相同的行和像素偏移开始，退出时恢复浏览位置。
    val list = selectionList(browseList, selecting)
    LaunchedEffect(list) { shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
    val nearEnd by remember(list) {
        derivedStateOf {
            val layout = list.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 0 && last >= layout.totalItemsCount - 5
        }
    }
    LaunchedEffect(model, nearEnd, state.page, state.loading, filter, order) {
        if (order == DirectoryOrder.ORIGINAL && filter != 0 && rows.isEmpty()) return@LaunchedEffect
        if ((nearEnd || order != DirectoryOrder.ORIGINAL) && state.page > 0 && state.error == null && state.hasMore && !state.loading) model.load()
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
    val page = if (state.hasMore && state.page > 0) with(state.location) {
        dev.asmrmoon.playback.QueuePage(state.page + 1L, filter, path, query, kind, sort = order, descending = descending)
    } else null
    CompositionLocalProvider(dev.asmrmoon.ui.components.LocalQueuePage provides page) {
        BoxWithConstraints(modifier) {
            val width = maxWidth - margin * 2
            val columns = if (showGrid) gridColumns(width.value.toInt()) else 1
            // 横幅、播放按钮和筛选栏沿用正文边距，不随目录行尾的「更多」外移。
            val end = if (root || showGrid || selecting) margin else HeaderInset
            val header = Modifier.padding(end = margin - end)
            val short = isShortLandscape()
            val inline = short && width >= 420.dp * LocalDensity.current.fontScale && filters.isNotEmpty()
            RememberGridAnchor(browseList, columns, headers, rows.size)
            if (selecting) RememberGridAnchor(list, columns, headers, rows.size)
            val highlight = dev.asmrmoon.ui.components.rememberDirectoryHighlight(
                entry, list, rows, columns, headers, ready = !pending && !search && !selecting &&
                    state.page > 0 && !state.loading && state.error == null && state.location.path == folder.path &&
                    sorted.size == state.entries.size,
                more = state.hasMore, load = model::load,
            ) { shell.ui.message("当前目录中未找到这条作品") }
            BatchFrame(shell, firstSelection, rows, unlocked, done, bodyPadding = PaddingValues(start = margin, end = end)) { selection ->
                RefreshArea(state.refreshing || pending, refresh) {
                    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = if (short) 4.dp else 12.dp, bottom = 20.dp)) {
                        if (author) item { BrowseChrome(!selecting, header) { AuthorHeader(folder) { shell.details(folder, rows) } } }
                        if (mediaHeader) item { BrowseChrome(!selecting, header) {
                            val picker: @Composable () -> Unit = {
                                val options = filters.map { listOf("全部", "音频", "视频")[it] }
                                SegmentedPicker(options, filters.indexOf(filter).coerceAtLeast(0)) { setFilter(filters[it]) }
                            }
                            Section(if (search) "搜索结果" else if (state.hasMore) "已加载内容" else "作品") {
                                if (inline) picker()
                                val first = rows.firstOrNull { it.kind != MediaType.FOLDER &&
                                    (it.restriction == null || (it.restriction.reason == "password" && it.path in unlocked)) }
                                if (inline && first != null) Spacer(Modifier.width(12.dp))
                                if (first != null) FilledTonalButton({ shell.start(first, rows, page = page) }) {
                                    Icon(Icons.Rounded.PlayArrow, null); Text("播放全部")
                                }
                            }
                            if (!inline && filters.isNotEmpty()) picker()
                        } } else if (root && rows.isNotEmpty()) item { BrowseChrome(!selecting) { Section("资源目录") } }
                        resources(rows, shell, columns, showAuthor = directoryAuthor == null, grouped = root, world = true,
                            selection = selection, highlight = highlight, onSelect = ::beginSelection) { row ->
                            if (search) row.path.substringBeforeLast('/') else null
                        }
                        item {
                            when {
                                state.refreshing || pending -> Unit
                                state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                                state.passwordRequired -> {
                                    Text("此目录需要访问密码")
                                    TextButton({
                                        val locked = folder.copy(path = state.location.path, restriction = dev.asmrmoon.model.Restriction("password"))
                                        shell.access(locked, refresh)
                                    }) { Text("输入密码") }
                                }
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
                                    if (filter != 0) TextButton({ setFilter(0) }) { Text("清除筛选") }
                                }
                            }
                        }
                        if (!selecting && root && labels.isNotEmpty() && !state.hasMore) item("site-labels") {
                            Section("标签") {
                                TextButton({ shell.tags() }) { Text("全部 ›") }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                labels.take(4).forEach { label ->
                                    TextButton({ shell.tags(label) },
                                        shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 12.dp),
                                        colors = ButtonDefaults.textButtonColors(containerColor = colors.surface)) {
                                        Icon(Icons.Rounded.Tag, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        NameText(label.name.orEmpty(), Modifier.widthIn(max = 132.dp), color = colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
