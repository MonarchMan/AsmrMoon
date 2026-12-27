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
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.LibrarySection
import dev.asmrmoon.ui.components.LocalLibrarySection
import dev.asmrmoon.domain.DirectoryOrder
import dev.asmrmoon.domain.ResourceHierarchy
import dev.asmrmoon.ui.components.ResourceGroups
import dev.asmrmoon.ui.components.resourceOpen
import dev.asmrmoon.domain.orderDirectory
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.ui.components.PageList
import dev.asmrmoon.ui.components.RetryHint
import dev.asmrmoon.ui.components.columnsFor
import dev.asmrmoon.ui.components.resources
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.data.remote.dto.FavoriteAuthor
import dev.asmrmoon.ui.components.SegmentedPicker
import dev.asmrmoon.ui.components.compactSearch
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.components.describe
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.textPress
import kotlinx.coroutines.CancellationException

/** 用外壳实际分配的宽度分列，横屏开孔和分屏都会缩小这个宽度。 */
@Composable
internal fun LibraryScreen(shell: Shell, type: String, favorites: List<MediaEntry>?, initialGroup: String? = null) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (type == "local" && favorites == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@BoxWithConstraints
        }
        LibraryContent(shell, type, favorites.orEmpty(), (maxWidth - 32.dp).value.toInt(), initialGroup)
    }
}

/** 收藏和历史复用搜索与网格，切换列数保留第一个可见作品。 */
@Composable
private fun LibraryContent(shell: Shell, type: String, favorites: List<MediaEntry>, width: Int, initialGroup: String?) {
    val vm = shell.vm
    val user by vm.account.username.collectAsStateWithLifecycle()
    val history by vm.library.recent.collectAsStateWithLifecycle()
    val site by vm.library.site.list.collectAsStateWithLifecycle()
    // 历史保留失效记录供清理，索引首帧前不展示残缺的混合队列。
    if (type == "history" && shell.device == null && history.any(::isDeviceId)) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val localHistory = remember(history, shell.device) { history.mapNotNull(shell::resolve) }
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
            2 -> favorites.sortedBy { (it.device?.artist ?: authorOf(it)?.name).orEmpty().lowercase() }
            else -> favorites
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val source = when { type == "history" -> localHistory; cloud -> site.entries; online -> emptyList(); else -> local }
    val keyword = if (online) "" else query
    // 1、两种来源只共享归组规则，绝不共享路径集合。站点分页追加时重新计算最近上级。
    val tree = remember(source, type) { if (type == "history") null else ResourceHierarchy(source) }
    var localPath by rememberSaveable { mutableStateOf(initialGroup) }
    var sitePath by rememberSaveable(user, vm.library.site.author) { mutableStateOf<String?>(null) }
    val path = if (online) sitePath else localPath
    fun showGroup(folder: MediaEntry?) {
        focus.clearFocus()
        if (online) sitePath = folder?.path else localPath = folder?.path
    }
    val resolved = tree?.groupFor(path)
    // 2、切换筛选或搜索不丢失原层级。真实移除父目录或最后一个子项后才修正路径。
    LaunchedEffect(path, resolved?.path, online, cloud, site.cursor, site.loading, site.error) {
        if (path != null && path != resolved?.path && (!online || cloud && !site.loading && site.error == null)) {
            // 恢复导航栈时可能只有首屏。尚未加载的分组不能被当作用户已取消的收藏。
            if (online && site.cursor != null) {
                vm.library.site.load(group = path)
                return@LaunchedEffect
            }
            if (online) sitePath = resolved?.path else localPath = resolved?.path
        }
    }
    val grouped = tree != null && !authors && unfiltered && keyword.isBlank() && !ordering
    val folder = resolved.takeIf { grouped }
    val canOrder = media.canOrderSite(cloud, authors, vm.library.site.author) && folder == null
    // 3、搜索、媒体筛选和站点拖动排序始终从完整快照取数。播放则只交付屏幕上的同级条目。
    val rows = remember(source, media, keyword, grouped, folder) {
        if (grouped) checkNotNull(tree).childrenOf(folder?.path) else media.applyTo(source, keyword)
    }
    LaunchedEffect(cloud, user) { if (cloud) vm.library.site.enter(sitePath) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空本机播放历史？") },
        text = { Text("仅移除本机播放记录，保留收藏和断点。") },
        confirmButton = { TextButton({ vm.library.clearRecent(); confirm = false }) { Text("清空") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    val columns = if (ordering || authors) 1 else columnsFor(shell, width)
    val author = vm.library.site.author
    val selection = when {
        authors -> "authors"
        online -> "site/$ordering/$media/${author?.length}/$author/${folder?.path}"
        else -> "local/$sort/$media/${folder?.path}"
    }
    val paths = remember(rows, authors, people) {
        if (authors) people.orEmpty().map { it.author.orEmpty() } else rows.map { it.path }
    }
    // 输入内容不参与位置记忆，清空后回到原列表。尚未找到站点分组时不覆盖根层的位置。
    val ready = when {
        authors -> people != null
        online -> site.pages > 0 && (!grouped || folder?.path == sitePath)
        else -> keyword.isBlank()
    }
    val list = rememberLibraryList(user, selection.takeIf { ready }, paths,
        if (online || type == "history") 1 else 2, columns)
    val drag = remember(ordering, rows) { FavoriteDrag() }
    FollowDrag(drag, list)
    val groups = if (tree != null && grouped) ResourceGroups(tree, ::showGroup) else null
    val opacity = remember { Animatable(1f) }
    var previous by rememberSaveable { mutableStateOf(selection) }
    LaunchedEffect(selection) {
        if (previous != selection) {
            previous = selection
            opacity.snapTo(.35f)
            opacity.animateTo(1f, tween(160))
        }
    }
    // 4、标题和系统返回共用路径。听听快捷入口打开的首个分组返回「我的」原页面。
    val nested = folder != null && (online || folder.path != initialGroup)
    fun back() {
        when {
            ordering -> ordering = false
            nested -> showGroup(tree?.parentOf(checkNotNull(folder).path))
            else -> shell.back()
        }
    }
    androidx.activity.compose.BackHandler(ordering || nested) { back() }
    val section = when {
        type == "history" -> LibrarySection.HISTORY
        !online -> LibrarySection.FAVORITES
        canOrder && rows.size == source.size -> LibrarySection.SITE_UNFILTERED
        cloud -> LibrarySection.SITE
        else -> null
    }
    val page = remember(cloud, site.cursor, media, folder, grouped, source, author) {
        site.cursor?.takeIf { cloud }?.let { cursor ->
            dev.asmrmoon.playback.QueuePage(cursor, media.filter, folder?.path ?: "/", favorites = true,
                author = author, folders = if (!grouped) null else source.filter { it.kind == MediaType.FOLDER }.map { it.path })
        }
    }
    CompositionLocalProvider(LocalLibrarySection provides section, dev.asmrmoon.ui.components.LocalQueuePage provides page) {
        PageList(shell, folder?.name ?: if (type == "history") "播放历史" else "我的收藏", true, {
            if (type == "history" && unfiltered && rows.isNotEmpty() && query.isBlank()) TextButton({ confirm = true }) { Text("清空") }
            if (folder != null) {
                val open = resourceOpen(folder, shell, source, cloud)
                TextButton(open) { Text("查看目录") }
            }
            if (canOrder && (ordering || source.size > 1)) {
                val press = rememberPress()
                Box(Modifier.sizeIn(minWidth = 58.dp, minHeight = 48.dp)
                    .pressClick(press, enabled = !site.loading, role = androidx.compose.ui.semantics.Role.Button) {
                        ordering = !ordering
                    }, contentAlignment = Alignment.Center) {
                    Text(if (ordering) "完成" else "排序", Modifier.textPress(press),
                        style = MaterialTheme.typography.labelLarge, color = if (site.loading)
                            MaterialTheme.colorScheme.onSurface.copy(alpha = .38f) else MaterialTheme.colorScheme.primary)
                }
            }
        }, list = list, onBack = ::back, refreshing = cloud && (if (authors) loadingPeople else site.loading && !site.paging), refresh = when {
            !cloud -> null
            authors -> ({ updatePeople++ })
            ordering && site.error == null && !site.loading -> null
            else -> ({ vm.library.site.retryOrRefresh(sitePath) })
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
                    if (ordering) Label(if (site.error != null) "顺序待确认，请下拉重试" else
                        "拖动左侧手柄调整顺序，点右侧箭头置顶", lines = 2)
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
                val rowModifier = Modifier.graphicsLayer { alpha = opacity.value }
                if (ordering) orderRows(rows, list, vm.library.site, drag, !site.loading && site.error == null)
                // 历史进度沿用整行的续播操作，只有站点作者名独立导航。
                else if (type == "history") resources(rows, shell, columns, rowModifier = rowModifier,
                    subtitleContent = { row ->
                        HistorySubtitle(row, vm.library.resumeAt(row.path), grid = columns > 1) { shell.locate(row, it) }
                    })
                else resources(rows, shell, columns, cloud, groups = groups, rowModifier = rowModifier) { row ->
                    if (cloud && row.kind == MediaType.FOLDER) "系列"
                    else row.device?.let { it.artist ?: "本地媒体" }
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
