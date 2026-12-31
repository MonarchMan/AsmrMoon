package dev.asmrmoon.ui.world

import dev.asmrmoon.ui.components.BrowseChrome

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.asmrmoon.domain.DirectorySort
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.filterEntries
import dev.asmrmoon.model.SearchKind
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.DirectorySortButton
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.MoonMenu
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.compactHeader
import dev.asmrmoon.ui.components.compactSearch
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.library.tagPage
import dev.asmrmoon.ui.library.tags
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.pageLight
import dev.asmrmoon.ui.theme.LocalNight
import dev.asmrmoon.ui.components.ResourceMenu
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.components.HeaderInset
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.search.SearchField
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.*

/** 一个目录页持有独立的浏览列表与搜索结果，收起搜索即可恢复浏览位置。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BrowseScreen(shell: Shell, location: Location, entry: androidx.navigation.NavBackStackEntry,
    directory: BrowseViewModel = viewModel(),
    results: BrowseViewModel = viewModel(key = "inline-search")) {
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val busy by shell.vm.account.authBusy.collectAsStateWithLifecycle()
    val root = location.path == "/"
    val folder = MediaEntry(location.path, MediaType.FOLDER)
    val directoryList = rememberLazyListState()
    val resultList = rememberLazyListState()
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    // 导航栈恢复时也按身份隔离输入框，避免把上一个账号的搜索词带回新会话。
    var expanded by key(user) { rememberSaveable { mutableStateOf(false) } }
    var field by key(user) { rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) } }
    var siteWide by rememberSaveable { mutableStateOf(root) }
    var kind by rememberSaveable { mutableStateOf(SearchKind.ALL) }
    var focused by remember(user) { mutableStateOf(false) }
    var requestFocus by remember(user) { mutableStateOf(false) }
    var sort by rememberSaveable(location.path) { mutableStateOf(DirectorySort.ORIGINAL) }
    var directoryFilter by rememberSaveable { mutableIntStateOf(0) }
    var resultFilter by rememberSaveable { mutableIntStateOf(0) }
    var crumbs by remember { mutableStateOf(false) }
    val query = field.text.trim()
    val search = expanded && query.isNotEmpty()
    val target = Location(if (siteWide) "/" else location.path, query, kind)
    val model = if (search) results else directory
    val state = model.state
    val list = if (search) resultList else directoryList
    val filter = if (search) resultFilter else directoryFilter
    // 首选路径只在本轮进入多选时使用。账号、搜索范围、筛选或目录变化后清空。
    var firstSelection by remember(user, location, target, filter) { mutableStateOf<String?>(null) }
    val selecting = firstSelection != null
    if (selecting) DisposableEffect(shell.ui) {
        shell.ui.selectingResources = true
        onDispose { shell.ui.selectingResources = false }
    }
    fun setFilter(value: Int) { if (search) resultFilter = value else directoryFilter = value }
    SideEffect {
        entry.savedStateHandle[dev.asmrmoon.ui.navigation.NavigationCoordinator.FILTERED] = expanded || directoryFilter != 0
    }
    val author = !search && authorOf(folder) == folder
    fun closeSearch() {
        if (!expanded) return
        focus.clearFocus()
        expanded = false
        requestFocus = false
        field = TextFieldValue("")
        resultFilter = 0
        siteWide = root
        kind = SearchKind.ALL
    }

    // 1、目录常驻原栈条目。编辑、取消搜索或切换条件不会替换目录的分页数据。
    LaunchedEffect(location, user, busy) { if (!busy) directory.open(location, user) }
    LaunchedEffect(expanded, requestFocus) {
        if (expanded && requestFocus) { requester.requestFocus(); requestFocus = false }
    }
    val imeVisible = WindowInsets.isImeVisible
    // 搜索框离开当前目录时一并释放标记，避免导航后迷你条一直隐藏。
    if (expanded && focused) DisposableEffect(shell.ui) {
        shell.ui.searchFocused = true
        onDispose { shell.ui.searchFocused = false }
    }
    var hadIme by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible, focused) {
        // 系统可能先把返回手势交给输入法。主动提交会先释放焦点，保留搜索结果。
        if (focused && hadIme && !imeVisible) closeSearch()
        hadIme = focused && imeVisible
    }
    BackHandler((selecting || expanded) && !shell.ui.expanded && shell.ui.panel == null &&
        shell.ui.detail == null && shell.ui.discussion == null) {
        if (selecting) firstSelection = null else closeSearch()
    }

    // 2、输入法组词结束后再查询。作用域或类型发生变化时从第一页开始。
    fun submit(refresh: Boolean = false) {
        if (!busy) model.open(if (search) target else location, user, refresh)
    }
    LaunchedEffect(user, target, expanded, field.composition, busy) {
        if (!search) { results.clear(); return@LaunchedEffect }
        if (busy || field.composition != null) return@LaunchedEffect
        if (results.state.location != target) {
            results.clear()
            resultFilter = 0
            resultList.requestScrollToItem(0)
            delay(350)
        }
        results.open(target, user)
    }
    var labelRefresh by remember { mutableIntStateOf(0) }
    // 根页保留标签区域的高度。按返回恢复到列表末尾时，不因标签尚未重取而跳到上方。
    val tags = if (root) tagPage(shell, null, labelRefresh) else null
    val labels = remember(tags) {
        tags?.labels.orEmpty().filterNot { it.name.isNullOrBlank() }
    }
    // 搜索结果独立滚动，收起搜索时仍沿用世界根目录原来的标题状态。
    val home = root && entry.destination.route == "root"
    val compact = if (home) {
        val directoryCompact by compactHeader(directoryList)
        if (search) compactHeader(resultList).value else directoryCompact
    } else compactHeader(list, collapsible = false).value
    val short = isShortLandscape()
    val openSearch = { expanded = true; requestFocus = true }
    val title = when { root -> "世界"; author -> if (compact) folder.name else ""; else -> folder.name }
    var pageLayout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var inputLayout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var listLayout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val dismissOnBlank = if (!expanded || selecting) Modifier else Modifier.pointerInput(search, list) {
        // 观察子控件处理后的短按。输入、筛选、结果操作、长按和滚动各走自己的手势。
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Final)
            val page = pageLayout ?: return@awaitEachGesture
            val input = inputLayout ?: return@awaitEachGesture
            if (!page.isAttached || !input.isAttached || page.localBoundingBoxOf(input).contains(down.position)) return@awaitEachGesture
            val up = waitForUpOrCancellation(PointerEventPass.Final) ?: return@awaitEachGesture
            if (up.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                (up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
            val viewport = listLayout?.takeIf { it.isAttached && page.isAttached } ?: return@awaitEachGesture
            val bounds = page.localBoundingBoxOf(viewport)
            val layout = list.layoutInfo
            val y = up.position.y - bounds.top + layout.viewportStartOffset
            val onResult = search && bounds.contains(up.position) &&
                layout.visibleItemsInfo.any { y >= it.offset && y < it.offset + it.size }
            if (onResult) focus.clearFocus() else closeSearch()
        }
    }.semantics { dismiss { closeSearch(); true } }
    Box(Modifier.fillMaxSize().onGloballyPositioned { pageLayout = it }.then(dismissOnBlank)) {
        // 返回按钮和标题一起向外移，根页大标题仍和搜索框对齐。正文只让行尾操作靠近边缘。
        val margin = if (root) 19.dp else 16.dp
        val rootEnd = margin - ResourceListStyle.rootMenuOffset
        val header = when {
            home -> Modifier.padding(start = margin, end = rootEnd)
            root -> Modifier.padding(end = rootEnd - HeaderInset)
            else -> Modifier
        }
        val grid by shell.vm.settings.grid.collectAsStateWithLifecycle()
        val showGrid = grid && (!root || search)
        Column(Modifier.fillMaxSize().then(if (root) Modifier.pageLight(PageLight.World, list) else Modifier)) {
            BrowseChrome(!selecting) {
                if (!compactSearch(focused)) Header(title, if (home) null else if (expanded) ::closeSearch else shell::back, header, compact) {
                    if (root && !expanded && short) RootSearchEntry(Modifier.weight(3f).padding(end = 8.dp), true, openSearch)
                    if (!root) {
                        if (!expanded) Glyph(Icons.Rounded.Search, "搜索当前目录", action = openSearch)
                        Box {
                            Glyph(Icons.Rounded.AccountTree, "路径层级") { closeSearch(); crumbs = true }
                            MoonMenu("路径层级", crumbs, { crumbs = false }) {
                                val parts = location.path.trim('/').split('/')
                                for (i in parts.indices) {
                                    DropdownMenuItem(text = { NameText(if (i == 0) "根目录" else parts[i - 1]) },
                                        modifier = Modifier.clip(RoundedCornerShape(12.dp)), onClick = {
                                        crumbs = false
                                        shell.ancestor("/" + parts.take(i).joinToString("/"))
                                    })
                                }
                            }
                        }
                    }
                    if (!expanded) DirectorySortButton(sort) {
                        sort = sort.next()
                        directoryList.requestScrollToItem(0)
                    }
                    if (tags?.error != null && labels.isEmpty()) {
                        TextButton({ focus.clearFocus(); shell.tags() }) { Text("标签") }
                    }
                    if (!root) ResourceMenu(shell, folder, filterEntries(directory.state.entries, directoryFilter), beforeOpen = ::closeSearch)
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = margin).animateContentSize(tween(160))) {
                    if (root && !expanded && !short) RootSearchEntry(Modifier.fillMaxWidth(), false, openSearch)
                    if (expanded) SearchField(field, requester, siteWide, kind, { field = it }, { siteWide = it }, { kind = it },
                        { focused = it }, {
                            focus.clearFocus()
                            if (search && !busy) results.rememberSearch(user, target)
                            submit()
                        }, Modifier.onGloballyPositioned { inputLayout = it }, compactEditing = compactSearch(focused))
                }
            }

            // 3、只遮住空查询下的原目录。输入有效关键词后立即移除遮罩，首击即可操作结果。
            val covered = expanded && !search
            val radius by animateDpAsState(if (covered && focused) 8.dp else 0.dp, tween(140), label = "搜索景深")
            val activeSort = if (search) DirectorySort.ORIGINAL else sort
            Box(Modifier.fillMaxSize().onGloballyPositioned { listLayout = it }) {
                key(search) {
                    val interaction = when {
                        covered -> Modifier.blur(radius).clearAndSetSemantics { }
                        search -> Modifier.pointerInput(user, target, busy) {
                            // 先收起键盘，不消费点击、长按或滚动，保留当前搜索和结果位置。
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                if (focused) focus.clearFocus()
                                // 实时查询不记中间输入。只在有效结果的子控件接管手势时记词。
                                val event = awaitPointerEvent(PointerEventPass.Final)
                                if (!busy && results.state.location == target && results.state.entries.isNotEmpty() &&
                                    event.changes.any { it.isConsumed }) results.rememberSearch(user, target)
                            }
                        }
                        else -> Modifier
                    }
                    BrowseResources(shell, entry, folder, model, list, search, busy || search && state.location != target, filter, ::setFilter,
                        activeSort.field, activeSort.descending, labels, Modifier.fillMaxSize().then(interaction),
                        firstSelection, showGrid, margin, onSelect = { path ->
                            focused = false
                            focus.clearFocus()
                            if (search) results.rememberSearch(user, target)
                            firstSelection = path
                        }, done = { firstSelection = null }) {
                        if (root && !search) labelRefresh++
                        shell.vm.fetchArtwork(true)
                        submit(true)
                    }
                }
                if (covered) Box(Modifier.matchParentSize()
                    .then(if (focused) Modifier.background(colors.background.copy(alpha =
                        if (android.os.Build.VERSION.SDK_INT >= 31) .12f else .56f)) else Modifier)
                    // 遮罩接收命中，防止点到虚化的播放或收藏按钮；由页面统一判断点击落点。
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
                if (covered && !busy && user != "已保存的账号") key(user) {
                    val words by remember(results, user) { results.history(user) }
                        .collectAsStateWithLifecycle(initialValue = emptyList())
                    if (words.isNotEmpty()) Box(Modifier.padding(horizontal = margin)) { SearchHistory(words, { word ->
                        field = TextFieldValue(word, TextRange(word.length))
                        focus.clearFocus()
                        results.rememberSearch(user, target.copy(query = word))
                    }, { results.removeSearch(user, it) }) }
                }
            }
        }
    }
}

/** 根页的搜索入口。矮横屏放在标题和操作之间，保留整行 48 dp 的点击范围。 */
@Composable
private fun RootSearchEntry(modifier: Modifier, compact: Boolean, open: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.clip(shape)
        .background(if (LocalNight.current) colors.onSurface.copy(alpha = .06f) else colors.surface.copy(alpha = .78f))
        .border(.7.dp, colors.onSurface.copy(alpha = .09f), shape)
        .clickable(onClick = open).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Rounded.Search, null, tint = colors.onSurfaceVariant)
        Text("搜索作品或作者", color = colors.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** 搜索框留空时在遮罩之上显示可滚动的记录，选择记录保留当前目录范围与分类。 */
@Composable
private fun SearchHistory(words: List<String>, choose: (String) -> Unit, remove: (String?) -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(18.dp), color = colors.surface) {
        LazyColumn(Modifier.heightIn(max = 320.dp).padding(horizontal = 12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("最近搜索", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    // 先让输入框失焦，避免对话框收起键盘时触发搜索页面的返回手势处理。
                    TextButton({ focus.clearFocus(); confirming = true }) { Text("清空") }
                }
            }
            items(words, key = { it }) { word ->
                Row(Modifier.fillMaxWidth().clickable { choose(word) }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                    NameText(word, Modifier.weight(1f).padding(start = 10.dp))
                    Glyph(Icons.Rounded.Close, "删除搜索记录 $word") { remove(word) }
                }
            }
        }
    }
    if (confirming) FormDialog(onDismissRequest = { confirming = false }, title = { Text("清空搜索历史？") }, text = {},
        confirmButton = { TextButton({ confirming = false; remove(null) }) { Text("清空") } },
        dismissButton = { TextButton({ confirming = false }) { Text("取消") } })
}
