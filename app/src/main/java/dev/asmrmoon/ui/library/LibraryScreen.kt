package dev.asmrmoon.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.LibrarySection
import dev.asmrmoon.ui.components.LocalLibrarySection
import dev.asmrmoon.domain.DirectoryOrder
import dev.asmrmoon.domain.orderDirectory
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.ui.components.PageList
import dev.asmrmoon.ui.components.RememberGridAnchor
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.columnsFor
import dev.asmrmoon.ui.components.resources
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.util.clock
import dev.asmrmoon.util.media
import dev.asmrmoon.data.remote.dto.FavoriteAuthor
import dev.asmrmoon.ui.components.SegmentedPicker
import dev.asmrmoon.ui.components.compactSearch
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.components.describe
import kotlinx.coroutines.CancellationException

/** 用外壳实际分配的宽度分列，横屏开孔和分屏都会缩小这个宽度。 */
@Composable
internal fun LibraryScreen(shell: Shell, type: String, favorites: List<MediaEntry>) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LibraryContent(shell, type, favorites, (maxWidth - 32.dp).value.toInt())
    }
}

/** 收藏和历史复用搜索与网格，切换列数保留第一个可见作品。 */
@Composable
private fun LibraryContent(shell: Shell, type: String, favorites: List<MediaEntry>, width: Int) {
    val vm = shell.vm
    val user by vm.account.username.collectAsStateWithLifecycle()
    val history by vm.library.recent.collectAsStateWithLifecycle()
    val site by vm.library.site.list.collectAsStateWithLifecycle()
    val localHistory = remember(history) { history.mapNotNull(::media) }
    // 游客登录成功后同一栈条目的来源会从 local 变为 site。只重置来源标签，保留本地搜索和排序。
    var online by key(type) { rememberSaveable { mutableStateOf(type == "site") } }
    var confirm by remember { mutableStateOf(false) }
    val cloud = online && user != null
    var authors by rememberSaveable(cloud) { mutableStateOf(false) }
    // 站点与本地分别记忆类型，切到作者时暂时隐藏筛选，不改动作品视图的选择。
    var localMedia by rememberSaveable { mutableStateOf(LibraryMedia.ALL) }
    var siteMedia by rememberSaveable { mutableStateOf(LibraryMedia.ALL) }
    val media = if (online) siteMedia else localMedia
    fun select(value: LibraryMedia) { if (online) siteMedia = value else localMedia = value }
    val unfiltered = media == LibraryMedia.ALL
    val canOrder = media.canOrderSite(cloud, authors, vm.library.site.author)
    var ordering by remember(cloud, authors, vm.library.site.author, media) { mutableStateOf(false) }
    var people by remember(user) { mutableStateOf<List<FavoriteAuthor>?>(null) }
    var loadingPeople by remember { mutableStateOf(false) }
    var peopleError by remember { mutableStateOf<String?>(null) }
    var updatePeople by remember { mutableIntStateOf(0) }
    LaunchedEffect(user, authors, updatePeople) {
        if (!authors || !cloud) return@LaunchedEffect
        loadingPeople = true
        peopleError = null
        try { people = vm.catalog.authors() }
        catch (e: Exception) { if (e is CancellationException) throw e; peopleError = describe(e) }
        finally { loadingPeople = false }
    }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val local = remember(favorites, sort) {
        when (sort) {
            1 -> orderDirectory(favorites, DirectoryOrder.NAME, false)
            2 -> favorites.sortedBy { authorOf(it)?.name.orEmpty().lowercase() }
            else -> favorites
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val source = when { type == "history" -> localHistory; cloud -> site.entries; online -> emptyList(); else -> local }
    val keyword = if (online) "" else query
    val rows = remember(source, media, keyword) { media.applyTo(source, keyword) }
    LaunchedEffect(cloud, user) { if (cloud) vm.library.site.enter() }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空本机播放历史？") },
        text = { Text("仅移除本机播放记录，保留收藏和断点。") },
        confirmButton = { TextButton({ vm.library.clearRecent(); confirm = false }) { Text("清空") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    val list = rememberLazyListState()
    val columns = if (ordering) 1 else columnsFor(shell, width)
    val drag = remember(ordering, rows) { FavoriteDrag() }
    FollowDrag(drag, list)
    if (!authors) RememberGridAnchor(list, columns, if (online || type == "history") 1 else 2, rows.size)
    val selection = "$online/$authors/$sort/$media/${vm.library.site.author}"
    val opacity = remember { Animatable(1f) }
    var previous by rememberSaveable { mutableStateOf(selection) }
    LaunchedEffect(selection) {
        if (previous != selection) {
            previous = selection
            opacity.snapTo(.35f)
            list.scrollToItem(0)
            opacity.animateTo(1f, tween(160))
        }
    }
    androidx.activity.compose.BackHandler(ordering) { ordering = false }
    val section = when {
        type == "history" -> LibrarySection.HISTORY
        !online -> LibrarySection.FAVORITES
        canOrder -> LibrarySection.SITE_UNFILTERED
        else -> null
    }
    CompositionLocalProvider(LocalLibrarySection provides section) {
        PageList(shell, if (type == "history") "播放历史" else "我的收藏", true, {
            if (type == "history" && unfiltered && rows.isNotEmpty() && query.isBlank()) TextButton({ confirm = true }) { Text("清空") }
            if (canOrder && (ordering || rows.size > 1))
                TextButton({ ordering = !ordering }, enabled = !site.loading) { Text(if (ordering) "完成" else "排序") }
        }, list = list, refreshing = cloud && (if (authors) loadingPeople else site.loading && !site.paging), refresh = when {
            !cloud || ordering -> null
            authors -> ({ updatePeople++ })
            else -> ({ vm.library.site.load(true) })
        }) {
            if (type != "history") item {
                // 保留表头位置，输入时不让上一个标签的残边压在键盘与搜索框之间。
                if (compactSearch(shell.ui.searchFocused)) return@item
                FlowRow(maxItemsInEachRow = if (isShortLandscape()) 3 else 1,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SegmentedPicker(listOf("本地收藏", "站点收藏"), if (online) 1 else 0) {
                        if (it == 1 && user == null) shell.account(true) else online = it == 1
                    }
                    if (cloud) Row(verticalAlignment = Alignment.CenterVertically) {
                        SegmentedPicker(listOf("作品", "作者"), if (authors) 1 else 0) { authors = it == 1 }
                        if (!authors && vm.library.site.author != null)
                            TextButton({ vm.library.site.filter(null) }) {
                                Text("清除 · ${vm.library.site.author}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                    }
                    if (ordering) Label("拖动左侧手柄调整顺序，点右侧箭头置顶", lines = 2)
                    else if (cloud && !authors) MediaPicker(media, ::select)
                }
            }
            if (!online) item {
                LibraryFilters(shell, width, type == "history", query, { query = it }, media, ::select,
                    sort.takeIf { type != "history" && favorites.size > 1 }) { sort = it }
            }
            if (cloud && authors) {
                items(people.orEmpty()) { person ->
                    TextButton({
                        vm.library.site.filter(person.author)
                        authors = false
                    }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Text(person.author.orEmpty().ifBlank { "未知作者" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Label("${person.count} 个作品")
                    }
                }
                item {
                    if (peopleError != null) RetryHint(peopleError.orEmpty())
                    else if (!loadingPeople && people?.isEmpty() == true) Label("暂无收藏作者")
                }
            } else {
                if (ordering) orderRows(rows, list, vm.library.site, drag)
                // 历史只显示有效断点。没有断点时也关闭列表行默认的作者副标题。
                else resources(rows, shell, columns, cloud, showAuthor = type != "history",
                    rowModifier = Modifier.graphicsLayer { alpha = opacity.value }) { row ->
                    if (type == "history") vm.library.resumeAt(row.path).takeIf { it > 0 }?.let { "已听 " + clock(it) }
                    else if (cloud && row.kind == dev.asmrmoon.model.MediaType.FOLDER) "系列" else null
                }
                item {
                    when {
                        online && user == null -> TextButton({ shell.account() }) { Text("登录查看站点收藏") }
                        cloud && site.loading -> if (site.paging) LinearProgressIndicator(Modifier.fillMaxWidth())
                        cloud && site.error != null -> RetryHint(site.error.orEmpty())
                        cloud && site.cursor != null -> {
                            if (rows.isEmpty() && !unfiltered) Label("已加载的收藏中没有${media.label}")
                            TextButton({ vm.library.site.load() }) { Text("加载更多") }
                        }
                        rows.isEmpty() -> {
                            Label(when {
                                keyword.isNotBlank() -> "没有匹配的作品"
                                !unfiltered -> "暂无${media.label}"
                                type == "history" -> "暂无播放历史"
                                else -> "暂无收藏"
                            })
                            if (!unfiltered || keyword.isNotBlank()) TextButton({
                                focus.clearFocus()
                                if (!online) query = ""
                                select(LibraryMedia.ALL)
                            }) { Text("显示全部") }
                        }
                    }
                }
            }
        }
    }
}
