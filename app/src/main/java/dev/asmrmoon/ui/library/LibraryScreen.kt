package dev.asmrmoon.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.ui.components.BatchFrame
import dev.asmrmoon.ui.components.ResourceSelection
import dev.asmrmoon.ui.components.SelectionMode
import dev.asmrmoon.ui.components.selectionList
import dev.asmrmoon.ui.components.rememberListReorder
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.LibrarySection
import dev.asmrmoon.ui.components.LocalLibrarySection
import dev.asmrmoon.domain.DirectoryOrder
import dev.asmrmoon.domain.ResourceHierarchy
import dev.asmrmoon.ui.components.ResourceGroups
import dev.asmrmoon.ui.components.ResourceLabel
import dev.asmrmoon.ui.components.ResourceTitle
import dev.asmrmoon.ui.components.resourceOpen
import dev.asmrmoon.domain.orderDirectory
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.MoonTabs
import dev.asmrmoon.ui.components.RefreshArea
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
import dev.asmrmoon.ui.theme.ResourceListStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 标题、排序和系统返回跟随已停稳的一页。每个来源拥有独立列表，横滑只移动正文。 */
private class LibraryPane(val ordering: Boolean, val selecting: Boolean, val header: @Composable () -> Unit,
    val body: @Composable () -> Unit)

/** 只有从作者行进入作品才增加一层返回。接口允许作者名为空，不能只用名字判断来源。 */
private enum class FavoriteView { WORKS, AUTHORS, AUTHOR_WORKS }

/** 只记录登录后的目标标签，不传递用户身份或凭据。 */
internal const val SITE_AFTER_LOGIN = "siteFavoritesAfterLogin"

/** 用外壳实际分配的宽度分列，横屏开孔和分屏都会缩小这个宽度。 */
@Composable
internal fun LibraryScreen(shell: Shell, type: String, favorites: List<MediaEntry>?, initialGroup: String? = null) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (type != "history" && favorites == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@BoxWithConstraints
        }
        val width = (maxWidth - 32.dp).value.toInt()
        val typing = compactSearch(shell.ui.searchFocused)
        Column(Modifier.fillMaxSize()) {
            if (type == "history") {
                val history = shell.vm.library.recent.collectAsStateWithLifecycle().value
                // 本机索引尚未送达时，不展示缺少本机文件的历史和播放队列。
                if (shell.device == null && history.any(::isDeviceId)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    return@Column
                }
                val rows = remember(history, shell.device) { history.mapNotNull(shell::resolve) }
                val page = libraryPane(shell, type, rows, width, active = true)
                if (!typing && !page.selecting) page.header()
                page.body()
            } else FavoritePages(shell, type, favorites.orEmpty(), width, initialGroup, typing)
        }
    }
}

/** 点击和横滑共用分页器。游客主动进入站点页才唤起登录，取消后回到原来的本地分组。 */
@Composable
private fun FavoritePages(shell: Shell, type: String, favorites: List<MediaEntry>, width: Int,
    initialGroup: String?, typing: Boolean) {
    val pager = key(type) { rememberPagerState(initialPage = if (type == "site") 1 else 0) { 2 } }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val currentEntry by shell.nav.currentBackStackEntryAsState()
    // 1、返回动画中多个收藏页可同时存在。只消费当前条目的结果，后续旋转或切换账号不会再跳转。
    LaunchedEffect(currentEntry, user) {
        val entry = currentEntry ?: return@LaunchedEffect
        if (entry === owner && user != null && entry.savedStateHandle.remove<Boolean>(SITE_AFTER_LOGIN) == true) {
            pager.requestScrollToPage(1)
        }
    }
    val active = pager.settledPage
    val local = libraryPane(shell, "local", favorites, width, active == 0, initialGroup)
    val site = key(user) { libraryPane(shell, "site", emptyList(), width, active == 1) }
    val current = if (active == 0) local else site
    // 2、游客横滑先恢复原标签再去登录，取消登录无需再次导航。
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.drop(1).collect { page ->
            focus.clearFocus()
            if (page == 1 && shell.nav.currentBackStackEntry === owner && shell.vm.account.username.value == null) {
                pager.requestScrollToPage(0)
                shell.account(true)
            }
        }
    }
    if (!typing && !current.selecting) {
        current.header()
        Box(Modifier.padding(horizontal = 16.dp)) {
            MoonTabs(pager, "本地收藏", "站点收藏", enabled = !current.ordering) { page ->
                focus.clearFocus()
                if (page == 1 && user == null) shell.account(true)
                else scope.launch { pager.animateScrollToPage(page, animationSpec = tween(240)) }
            }
        }
    }
    HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !current.ordering && !current.selecting) { index ->
        Box(Modifier.fillMaxSize().then(if (index == active) Modifier else Modifier.clearAndSetSemantics { })) {
            if (index == 0) local.body() else site.body()
        }
    }
}

/** 收藏和历史复用搜索、分组和网格；切换来源时保留各自的搜索、筛选和位置。 */
@Composable
private fun libraryPane(shell: Shell, type: String, favorites: List<MediaEntry>, width: Int,
    active: Boolean, initialGroup: String? = null): LibraryPane {
    val vm = shell.vm
    val user by vm.account.username.collectAsStateWithLifecycle()
    val online = type == "site"
    val removing = if (online) vm.library.site.removing else emptySet()
    var confirm by remember { mutableStateOf(false) }
    val cloud = online && user != null
    // 作者选择属于当前导航条目。站点快照由多个条目复用，筛选切换期间不展示别页的作品。
    var view by rememberSaveable { mutableStateOf(FavoriteView.WORKS) }
    var author by rememberSaveable { mutableStateOf<String?>(null) }
    val authors = view == FavoriteView.AUTHORS
    val fromAuthor = view == FavoriteView.AUTHOR_WORKS
    val snapshot = if (online) vm.library.site.list.collectAsStateWithLifecycle().value else remember { SiteList() }
    val site = if (snapshot.author == author) snapshot else SiteList(loading = true)
    var mainPath by rememberSaveable { mutableStateOf(initialGroup) }
    var authorPath by rememberSaveable(author, fromAuthor) { mutableStateOf<String?>(null) }
    val path = if (fromAuthor) authorPath else mainPath
    fun changePath(value: String?) {
        if (fromAuthor) authorPath = value else mainPath = value
    }
    fun showAuthors(show: Boolean) {
        author = null
        view = if (show) FavoriteView.AUTHORS else FavoriteView.WORKS
    }
    var media by rememberSaveable { mutableStateOf(LibraryMedia.ALL) }
    fun select(value: LibraryMedia) { media = value }
    val unfiltered = media == LibraryMedia.ALL
    var ordering by remember(cloud, view, author, media) { mutableStateOf(false) }
    var people by remember(user) { mutableStateOf<List<FavoriteAuthor>?>(null) }
    var loadingPeople by remember { mutableStateOf(false) }
    var peopleError by remember { mutableStateOf<String?>(null) }
    var updatePeople by remember { mutableIntStateOf(0) }
    // 路由进出动画可能同时展示两页。只有已停稳的前台条目能接管站点请求。
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = active && lifecycle == Lifecycle.State.RESUMED
    LaunchedEffect(cloud, user, visible, view, author) {
        if (visible && cloud && !authors) vm.library.site.enter(path, author)
    }
    var loadedPeople by remember(user) { mutableIntStateOf(-1) }
    LaunchedEffect(user, authors, updatePeople, visible) {
        if (!authors || !cloud || !visible || loadedPeople == updatePeople) return@LaunchedEffect
        loadingPeople = true
        peopleError = null
        try {
            people = vm.catalog.authors()
            loadedPeople = updatePeople
        }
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
    val source = remember(cloud, site.entries, removing, local) {
        if (!cloud) local else if (removing.isEmpty()) site.entries else site.entries.filterNot { it.path in removing }
    }
    val keyword = if (online) "" else query
    // 1、两种来源只共享归组规则，绝不共享路径集合。站点分页追加时重新计算最近上级。
    val tree = remember(source, type) { if (type == "history") null else ResourceHierarchy(source) }
    fun showGroup(folder: MediaEntry?) {
        focus.clearFocus()
        changePath(folder?.path)
    }
    val resolved = tree?.groupFor(path)
    // 2、切换筛选或搜索不丢失原层级。真实移除父目录或最后一个子项后才修正路径。
    LaunchedEffect(path, resolved?.path, visible, view, removing, cloud, site.cursor, site.loading, site.error) {
        if (!visible || authors || removing.isNotEmpty()) return@LaunchedEffect
        if (path != null && path != resolved?.path && (!online || cloud && !site.loading && site.error == null)) {
            // 恢复导航栈时可能只有首屏。尚未加载的分组不能被当作用户已取消的收藏。
            if (online && site.cursor != null) {
                vm.library.site.load(group = path)
                return@LaunchedEffect
            }
            changePath(resolved?.path)
        }
    }
    val grouped = tree != null && !authors && unfiltered && keyword.isBlank() && !ordering
    val folder = resolved.takeIf { grouped }
    val canOrder = media.canOrderSite(cloud, authors, author) && !fromAuthor && folder == null
    // 3、搜索、媒体筛选和站点拖动排序始终从完整快照取数。播放则只交付屏幕上的同级条目。
    val rows = remember(source, media, keyword, grouped, folder) {
        if (grouped) checkNotNull(tree).childrenOf(folder?.path) else media.applyTo(source, keyword)
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空本机播放历史？") },
        text = { Text("仅移除本机播放记录，保留收藏和断点。") },
        confirmButton = { TextButton({ vm.library.clearRecent(); confirm = false }) { Text("清空") } },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    val columns = if (ordering || authors) 1 else columnsFor(shell, width)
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
        online -> site.pages > 0 && (!grouped || folder?.path == path)
        else -> keyword.isBlank()
    }
    var first by remember(selection, keyword, user) { mutableStateOf<String?>(null) }
    val selecting = first != null
    val unlocked by vm.unlocked.collectAsStateWithLifecycle()
    fun begin(row: MediaEntry) {
        focus.clearFocus()
        first = row.path
    }
    val browse = rememberLibraryList(if (online) user else null, selection.takeIf { ready }, paths, 1, columns)
    val list = selectionList(browse, selecting)
    val drag = rememberListReorder(list, paths, ordering)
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
    // 4、先退出排序或组内层级，再回到作者名单。快捷入口打开的首个分组交给外壳回到来源页。
    val nested = folder != null && (online || folder.path != initialGroup)
    fun back() {
        when {
            ordering -> ordering = false
            nested -> showGroup(tree?.parentOf(checkNotNull(folder).path))
            fromAuthor -> showAuthors(true)
            else -> shell.back()
        }
    }
    androidx.activity.compose.BackHandler(active && (ordering || nested || fromAuthor)) { back() }
    SelectionMode(shell, selecting) { first = null }
    LaunchedEffect(list, active) { if (active) shell.ui.scrollToTop.collect { list.animateScrollToItem(0) } }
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
    val header: @Composable () -> Unit = {
        Header(folder?.name ?: if (type == "history") "播放历史" else "我的收藏", ::back) {
            if (type == "history" && unfiltered && rows.isNotEmpty() && query.isBlank()) TextButton({ confirm = true }) { Text("清空") }
            if (folder != null) {
                val open = resourceOpen(folder, shell, source, cloud)
                TextButton(open) { Text("查看目录") }
            }
            if (canOrder && (ordering || source.size > 1)) {
                val press = rememberPress()
                Box(Modifier.sizeIn(minWidth = 58.dp, minHeight = 48.dp)
                    .pressClick(press, enabled = !site.loading && removing.isEmpty(), role = androidx.compose.ui.semantics.Role.Button) {
                        ordering = !ordering
                    }, contentAlignment = Alignment.Center) {
                    Text(if (ordering) "完成" else "排序", Modifier.textPress(press),
                        style = MaterialTheme.typography.labelLarge, color = if (site.loading)
                            MaterialTheme.colorScheme.onSurface.copy(alpha = .38f) else MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
    val content: @Composable (ResourceSelection?) -> Unit = { selected ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
            if (online) item {
                if (!selecting) FlowRow(maxItemsInEachRow = if (isShortLandscape()) 3 else 1,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (cloud) Row(verticalAlignment = Alignment.CenterVertically) {
                        SegmentedPicker(listOf("作品", "作者"), if (authors) 1 else 0) {
                            if (authors != (it == 1)) showAuthors(it == 1)
                        }
                        if (fromAuthor)
                            TextButton({ showAuthors(false) }) {
                                Text("清除 · ${author.orEmpty().ifBlank { "未知作者" }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                    }
                    if (ordering) Label(if (site.error != null) "顺序待确认，请下拉重试" else
                        "拖动左侧手柄调整顺序，点右侧箭头置顶", lines = 2)
                    else if (cloud && !authors) MediaPicker(media, ::select)
                }
            }
            if (!online) item {
                if (!selecting) LibraryFilters(shell, width, type == "history", query, { query = it }, media, ::select,
                    sort.takeIf { type != "history" && favorites.size > 1 }) { sort = it }
            }
            if (cloud && authors) {
                items(people.orEmpty()) { person ->
                    TextButton({
                        author = person.author
                        view = FavoriteView.AUTHOR_WORKS
                    }, Modifier.fillMaxWidth().heightIn(min = ResourceListStyle.rowHeight)) {
                        ResourceTitle(person.author.orEmpty().ifBlank { "未知作者" }, Modifier.weight(1f))
                        ResourceLabel("${person.count} 个作品")
                    }
                }
                item {
                    if (peopleError != null) RetryHint(peopleError.orEmpty())
                    else if (!loadingPeople && people?.isEmpty() == true) Label("暂无收藏作者")
                }
            } else {
                val rowModifier = Modifier.graphicsLayer { alpha = opacity.value }
                if (ordering) orderRows(rows, vm.library.site, drag, paths, !site.loading && site.error == null)
                // 历史进度沿用整行的续播操作，只有站点作者名独立导航。
                else if (type == "history") resources(rows, shell, columns, selection = selected, onSelect = ::begin, rowModifier = rowModifier,
                    subtitleContent = { row ->
                        HistorySubtitle(row, vm.library.resumeAt(row.path), grid = columns > 1, selecting = selected != null) { shell.locate(row, it) }
                    })
                else resources(rows, shell, columns, cloud, groups = groups, selection = selected, onSelect = ::begin, rowModifier = rowModifier) { row ->
                    if (cloud && row.kind == MediaType.FOLDER) "系列"
                    else row.device?.let { it.artist ?: "本地媒体" }
                }
                item {
                    when {
                        online && user == null -> TextButton({ shell.account(true) }) { Text("登录查看站点收藏") }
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
    return LibraryPane(ordering, selecting, header) {
        CompositionLocalProvider(LocalLibrarySection provides section, dev.asmrmoon.ui.components.LocalQueuePage provides page) {
            val target = when {
                type == "history" -> Removal.HISTORY
                online -> Removal.SITE
                else -> Removal.LOCAL
            }
            BatchFrame(shell, first, rows, unlocked, { first = null }, removal = target) { selected ->
                when {
                    !cloud || selecting -> content(selected)
                    authors -> RefreshArea(loadingPeople, { updatePeople++ }) { content(selected) }
                    ordering && site.error == null -> content(selected)
                    else -> RefreshArea(site.loading && !site.paging, { vm.library.site.retryOrRefresh(path) }) { content(selected) }
                }
            }
        }
    }
}
