package dev.asmrmoon.ui.world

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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.asmrmoon.domain.DirectorySort
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.domain.filterEntries
import dev.asmrmoon.model.SearchKind
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.compactHeader
import dev.asmrmoon.ui.library.LibraryTarget
import dev.asmrmoon.data.remote.dto.SiteLabel
import dev.asmrmoon.ui.theme.PageLight
import dev.asmrmoon.ui.theme.pageLight
import dev.asmrmoon.ui.theme.LocalNight
import dev.asmrmoon.ui.components.ResourceMenu
import dev.asmrmoon.ui.components.Header
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.search.SearchField
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.*

/** 一个目录页持有独立的浏览列表与搜索结果，收起搜索即可恢复浏览位置。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BrowseScreen(shell: Shell, location: Location, directory: BrowseViewModel = viewModel(),
    results: BrowseViewModel = viewModel(key = "inline-search")) {
    val user by shell.vm.account.username.collectAsStateWithLifecycle()
    val busy by shell.vm.account.authBusy.collectAsStateWithLifecycle()
    val root = location.path == "/"
    val folder = MediaEntry(location.path, MediaType.FOLDER)
    val directoryList = rememberLazyListState()
    val resultList = rememberLazyListState()
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var siteWide by rememberSaveable { mutableStateOf(root) }
    var kind by rememberSaveable { mutableStateOf(SearchKind.ALL) }
    var focused by remember { mutableStateOf(false) }
    var requestFocus by remember { mutableStateOf(false) }
    var sort by rememberSaveable(location.path) { mutableStateOf(DirectorySort.ORIGINAL) }
    var directoryFilter by rememberSaveable { mutableIntStateOf(0) }
    var resultFilter by rememberSaveable { mutableIntStateOf(0) }
    var crumbs by remember { mutableStateOf(false) }
    var labels by remember(user) { mutableStateOf<List<SiteLabel>?>(emptyList()) }
    val query = field.text.trim()
    val search = expanded && query.isNotEmpty()
    val target = Location(if (siteWide) "/" else location.path, query, kind)
    val model = if (search) results else directory
    val state = model.state
    val list = if (search) resultList else directoryList
    val filter = if (search) resultFilter else directoryFilter
    // 身份、搜索词、筛选和目录边界变化后不复用上一次选择。
    var selecting by remember(user, location, target, filter) { mutableStateOf(false) }
    if (selecting) DisposableEffect(shell.ui) {
        shell.ui.selectingResources = true
        onDispose { shell.ui.selectingResources = false }
    }
    fun setFilter(value: Int) { if (search) resultFilter = value else directoryFilter = value }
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
        shell.ui.detail == null && shell.ui.discussion == null && shell.ui.libraryPanel == null) {
        if (selecting) selecting = false else closeSearch()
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
    LaunchedEffect(user, root, labelRefresh) {
        // 读取失败时保留已有标签；首屏没有缓存则留下可进入的重试入口。
        if (root) try {
            labels = shell.vm.catalog.labels(labelRefresh > 0).filterNot { it.name.isNullOrBlank() }
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            if (labels.isNullOrEmpty()) labels = null
        }
    }
    val compact by compactHeader(list)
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
        Column(Modifier.fillMaxSize().then(if (root) Modifier.pageLight(PageLight.World, list) else Modifier)
            .padding(horizontal = if (root) 19.dp else 16.dp)) {
            if (!selecting) Header(title, if (root) null else if (expanded) ::closeSearch else shell::back, compact) {
                if ((!expanded || search) && state.entries.isNotEmpty()) {
                    Glyph(Icons.Rounded.Checklist, "多选", !busy && (!search || state.location == target)) {
                        focused = false
                        focus.clearFocus()
                        selecting = true
                    }
                }
                if (!expanded) DirectorySortButton(sort) {
                    sort = sort.next()
                    directoryList.requestScrollToItem(0)
                }
                if (root && labels == null) TextButton({ closeSearch(); shell.ui.libraryPanel = LibraryTarget("标签") }) { Text("标签") }
                if (!root) {
                    if (!expanded) Glyph(Icons.Rounded.Search, "搜索当前目录") { expanded = true; requestFocus = true }
                    Box {
                        Glyph(Icons.Rounded.AccountTree, "路径层级") { closeSearch(); crumbs = true }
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
                    ResourceMenu(shell, folder, filterEntries(directory.state.entries, directoryFilter), beforeOpen = ::closeSearch)
                }
            }
            if (!selecting) Column(Modifier.fillMaxWidth().animateContentSize(tween(160))) {
                if (root && !expanded) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(if (LocalNight.current) colors.onSurface.copy(alpha = .06f) else colors.surface.copy(alpha = .78f))
                    .border(.7.dp, colors.onSurface.copy(alpha = .09f), RoundedCornerShape(16.dp))
                    .clickable { expanded = true; requestFocus = true }.padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Search, null, tint = colors.onSurfaceVariant)
                    Text("搜索作品或作者", color = colors.onSurfaceVariant)
                }
                if (expanded) SearchField(field, requester, siteWide, kind, { field = it }, { siteWide = it }, { kind = it },
                    { focused = it }, { focus.clearFocus(); submit() }, Modifier.onGloballyPositioned { inputLayout = it })
            }

            // 3、只遮住空查询下的原目录。输入有效关键词后立即移除遮罩，首击即可操作结果。
            val covered = expanded && !search
            val radius by animateDpAsState(if (covered && focused) 8.dp else 0.dp, tween(140), label = "搜索景深")
            val activeSort = if (search) DirectorySort.ORIGINAL else sort
            Box(Modifier.fillMaxSize().onGloballyPositioned { listLayout = it }) {
                key(search) {
                    val interaction = when {
                        covered -> Modifier.blur(radius).clearAndSetSemantics { }
                        search -> Modifier.pointerInput(Unit) {
                            // 先收起键盘，不消费点击、长按或滚动，保留当前搜索和结果位置。
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                if (focused) focus.clearFocus()
                            }
                        }
                        else -> Modifier
                    }
                    BrowseResources(shell, folder, model, list, search, busy || search && state.location != target, filter, ::setFilter,
                        activeSort.field, activeSort.descending, labels.orEmpty(), Modifier.fillMaxSize().then(interaction),
                        selecting, { selecting = false }) {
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
            }
        }
    }
}
