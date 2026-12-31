package dev.asmrmoon.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import dev.asmrmoon.ui.community.InboxScreen
import dev.asmrmoon.ui.community.InboxSession
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.DeviceReference
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.playback.PlaybackState
import dev.asmrmoon.ui.account.LoginScreen
import dev.asmrmoon.ui.account.ProfileScreen
import dev.asmrmoon.ui.community.Comments
import dev.asmrmoon.ui.community.Community
import dev.asmrmoon.ui.detail.Details
import dev.asmrmoon.ui.library.LibraryPanel
import dev.asmrmoon.ui.library.LibraryScreen
import dev.asmrmoon.ui.library.SiteConfirmation
import dev.asmrmoon.ui.listen.ListenScreen
import dev.asmrmoon.ui.mine.MineScreen
import dev.asmrmoon.ui.player.FullPlayer
import dev.asmrmoon.ui.components.LibrarySection
import dev.asmrmoon.ui.components.isShortLandscape
import dev.asmrmoon.ui.player.PlayerSheet
import dev.asmrmoon.ui.player.CoverMotion
import dev.asmrmoon.ui.player.LocalCoverMotion
import dev.asmrmoon.ui.player.MovingDisc
import dev.asmrmoon.ui.player.VideoOrientation
import dev.asmrmoon.ui.player.playerStatusBarCoverage
import androidx.compose.ui.layout.onPlaced
import dev.asmrmoon.ui.player.rememberVideoPresentation
import dev.asmrmoon.ui.theme.PlayerTheme
import dev.asmrmoon.ui.theme.LocalNight
import dev.asmrmoon.ui.theme.SystemBarAppearance
import dev.asmrmoon.ui.theme.nightColors
import dev.asmrmoon.ui.theme.navigationSurface
import dev.asmrmoon.ui.settings.SettingsScreen
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.ui.world.BrowseScreen
import dev.asmrmoon.ui.world.Location
import dev.asmrmoon.util.media
import dev.asmrmoon.model.title
import kotlinx.coroutines.launch

internal enum class Panel(val title: String) {
    Queue("播放队列"), ModePicker("播放模式"), Speed("播放倍速"), Timer("睡眠定时"),
    Cache("缓存管理"), Help("网络帮助"), About("关于")
}

/** 详情在独立图层展开。保留入口及原始顺序，收藏状态仍由实时列表提供。 */
internal data class DetailSource(val entry: MediaEntry, val rows: List<MediaEntry>, val section: LibrarySection?,
    val localOnly: Boolean, val page: dev.asmrmoon.playback.QueuePage?) {
    val cloud get() = section?.destination == FavoriteDestination.SITE
}
/** 索引尚未就绪时等待。移除后仅收藏保留类型，历史和歌单的占位不能作为音频参与筛选。 */
internal fun resolveMedia(path: String, device: Map<String, MediaEntry>?, savedKind: MediaType? = null): MediaEntry? {
    if (!isDeviceId(path)) return media(path)
    if (device == null) return null
    device[path]?.let { return it }
    val reference = if (savedKind == null) DeviceReference.REMOVED else DeviceReference.REMOVED_WITH_TYPE
    return MediaEntry(path, savedKind ?: MediaType.AUDIO, unavailable = true,
        device = DeviceMetadata("本地文件已移除", reference = reference))
}

internal class Shell(val vm: MoonViewModel, val nav: NavHostController, val playback: PlaybackState,
                     val liked: Set<String>, val ui: ShellState, val home: Int,
                     val device: Map<String, MediaEntry>?) {
    /** 列表与播放界面始终读取同一版可见元数据。 */
    fun resolve(path: String) = resolveMedia(path, device)
    /** 已主动移除的索引和暂时失效的文件提供不同的恢复提示。 */
    fun unavailable(entry: MediaEntry) = ui.message(when {
        entry.origin != MediaOrigin.DEVICE -> "资源已失效，请刷新收藏"
        entry.path !in device.orEmpty() -> "文件已从本地媒体移除"
        else -> "文件不可用，请刷新本地媒体或重新定位"
    })

    /** 需要密码时只挂起本次操作。验证通过后继续，取消不改变导航栈。 */
    fun access(entry: MediaEntry, proceed: () -> Unit) {
        if (entry.unavailable) return unavailable(entry)
        val lock = entry.restriction
        if (lock == null || (lock.reason == "password" && entry.path in vm.unlocked.value)) proceed()
        else ui.accessRequest = AccessRequest(entry, proceed)
    }
    /** 所有资源入口先检查权限，确认可进入后再交给当前访问路径。 */
    fun folder(entry: MediaEntry) = locate(entry)
    fun locate(entry: MediaEntry, author: MediaEntry? = null) = access(author ?: entry) {
        val target = directoryTarget(entry, author) ?: return@access unavailable(entry)
        ui.navigation.open(target, this)
    }
    fun mine(route: String) = ui.navigation.open(NavigationTarget.Mine(route), this)
    fun ancestor(path: String) {
        // 面包屑只回溯本段真实父目录。标签、搜索、播放器入口及无关目录都是边界。
        val directories = nav.pages().map { entry ->
            if (entry.hasReturnLayers() || entry.savedStateHandle.get<Boolean>(NavigationCoordinator.FILTERED) == true) null
            else when (entry.destination.route) {
                "root" -> "/".takeIf { home == 1 }
                "folder/{path}" -> entry.arguments?.getString("path")
                else -> null
            }
        }
        val keep = ancestorDepth(directories, path)
        if (keep != null) nav.retainPages(keep) else folder(MediaEntry(path, MediaType.FOLDER))
    }
    /** 1、入口优先使用原来源，通用入口读取偏好。2、按画出的爱心决定操作，添加到站点才确认。 */
    fun favorite(entry: MediaEntry, saved: Boolean, target: FavoriteDestination?) {
        val local = entry.path in liked
        if (entry.origin == MediaOrigin.DEVICE) return vm.library.favorite(entry, !saved)
        when (val destination = target ?: vm.settings.destination.value) {
            FavoriteDestination.LOCAL -> vm.library.favorite(entry, !saved)
            else -> if (vm.account.username.value == null) account()
                else vm.library.site.toggle(entry, saved,
                    local.takeIf { destination == FavoriteDestination.BOTH })
        }
    }
    fun details(entry: MediaEntry, rows: List<MediaEntry>, section: LibrarySection? = null, localOnly: Boolean = false,
        page: dev.asmrmoon.playback.QueuePage? = null) {
        ui.detail = DetailSource(entry, rows, section, localOnly, page)
    }
    fun start(entry: MediaEntry, rows: List<MediaEntry>, fromStart: Boolean = false, single: Boolean = false,
        page: dev.asmrmoon.playback.QueuePage? = null) = access(entry) {
        if (playback.controller == null) { ui.message("正在连接播放服务"); return@access }
        ui.thumbnail = entry
        vm.player.play(entry, if (single) listOf(entry) else rows.filter { it.restriction == null || (it.restriction.reason == "password" && it.path in vm.unlocked.value) },
            fromStart = fromStart, single = single, page = page)
        ui.presentPlayer()
    }
    /** 本地入口仅构建离线队列，失效后也不自动消耗流量。 */
    fun local(entry: MediaEntry, rows: List<MediaEntry>) {
        if (playback.controller == null) { ui.message("正在连接播放服务"); return }
        ui.thumbnail = entry
        vm.player.play(entry, rows, localOnly = true)
        ui.presentPlayer()
    }
    fun toggle() {
        val p = playback.controller ?: return
        if (playback.wantsPlay) p.pause() else vm.player.jump(playback.index)
    }
    fun back() { nav.popBackStack() }
    fun panel(value: Panel) { ui.panel = value }
    fun account(site: Boolean = false) {
        vm.account.authNotice.value = null
        parkLayers()
        val route = if (vm.account.username.value != null) "profile" else if (site) "login/site" else "login/back"
        nav.navigate(route) { launchSingleTop = true }
    }
}

internal class ShellState(val playerTabs: PagerState, expandedState: MutableState<Boolean>,
    val selectPlayerTab: (Int) -> Unit, val message: (String) -> Unit) {
    val navigation = NavigationCoordinator()
    var accessRequest by mutableStateOf<AccessRequest?>(null)
    var relinkRequest by mutableStateOf<MediaEntry?>(null)
    var actions by mutableStateOf<Any?>(null)
    var fullscreenVideo by mutableStateOf(false)
    var searchFocused by mutableStateOf(false)
    var selectingResources by mutableStateOf(false)
    var videoBounds by mutableStateOf<android.graphics.Rect?>(null)
    var expanded by expandedState
    var playerSource by mutableStateOf<ContentSource?>(null)
    var thumbnail by mutableStateOf<MediaEntry?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var detail by mutableStateOf<DetailSource?>(null)
    var share by mutableStateOf<dev.asmrmoon.domain.ShareLink?>(null)
    /** 路径与定位编号必须一起切换。普通入口只赋路径时，不能继承上一条消息的编号。 */
    private data class DiscussionTarget(val path: String, val id: Long?)
    private var target by mutableStateOf<DiscussionTarget?>(null)
    var discussion: String?
        get() = target?.path
        set(value) { target = value?.let { DiscussionTarget(it, null) } }

    fun openComments(path: String, id: Long?) { target = DiscussionTarget(path, id) }
    fun focusFor(path: String): Long? = target?.takeIf { it.path == path }?.id

    /** 退场中的旧页面不能消费新页面或同一页面的新定位请求。 */
    fun consumeFocus(path: String, id: Long?) {
        if (id != null && focusFor(path) == id) discussion = path
    }

    var community by mutableStateOf(false)
    var session: InboxSession? = null
    var inbox by mutableStateOf(false)
    val scrollToTop = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppShell(vm: MoonViewModel, expandRequest: Boolean, inboxRequest: Boolean, consumed: () -> Unit) {
    val live by vm.player.playback.collectAsStateWithLifecycle()
    val favoriteSnapshot by vm.library.favorites.collectAsStateWithLifecycle()
    val favorites = favoriteSnapshot.orEmpty()
    val username by vm.account.username.collectAsStateWithLifecycle()
    val authBusy by vm.account.authBusy.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, username, authBusy) {
        val user = username ?: return@LaunchedEffect
        if (!authBusy && user != "已保存的账号") lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { vm.inbox.refresh(user); delay(60_000) }
        }
    }
    val notices = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val playerTabs = rememberPagerState(initialPage = 1) { 2 }
    // 展开与重建读取同一个状态。消费通知后不能从异步保存的旧值再次展开播放器。
    val expandedState = rememberSaveable { mutableStateOf(false) }
    val ui = remember { ShellState(playerTabs, expandedState, { page -> scope.launch { playerTabs.animateScrollToPage(page) } }) { scope.launch {
        if (notices.currentSnackbarData?.visuals?.message != it) {
            notices.currentSnackbarData?.dismiss()
            notices.showSnackbar(it)
        }
    } } }
    val device by vm.device.index.collectAsStateWithLifecycle()
    val current = live.path?.let { path ->
        if (isDeviceId(path)) resolveMedia(path, device)
        else ui.thumbnail?.takeIf { it.path == path } ?: media(path)
    }
    val path = current?.path
    val full = ui.expanded && current != null
    var preferAudio by remember(path) { mutableStateOf(path?.let(vm.player::audioOnly) ?: false) }
    // 已换成无声视频的同路径文件仍展示画面，避免旧偏好遮住唯一可用轨道。
    val audioOnly = preferAudio && (!live.videoReady || live.audioAvailable)
    val playback = rememberVideoPresentation(vm.player, live, current, username,
        visible = full && !audioOnly && playerTabs.currentPage == 1 && !authBusy)
    LaunchedEffect(playback.controller, expandRequest) {
        if (playback.controller != null && expandRequest) {
            if (playback.path != null && ui.share == null) ui.presentPlayer()
            consumed()
        }
    }
    LaunchedEffect(playback.controller, playback.path, playback.queue.isEmpty()) {
        // 清空队列时恢复被通知覆盖的内容，后续新队列不能自行重开旧播放器。
        if (playback.controller != null && playback.path == null && playback.queue.isEmpty() && ui.expanded) {
            ui.dismissPlayer()
        }
    }
    // 仅首次启动选择外部入口的默认上级。热启动收到同一请求时，保留实际浏览中的控制器。
    var tab by rememberSaveable {
        mutableIntStateOf(when {
            inboxRequest -> 2
            vm.link.value?.item != null -> 1
            else -> 0
        })
    }
    // 消息页被讨论或详情覆盖时保留状态。关闭消息页或切换账号即释放原会话。
    val inbox = if (ui.inbox || ui.community) username?.let { user ->
        remember(user) { ui.session?.takeIf { it.user == user } ?: InboxSession(user) }
    } else null
    SideEffect { ui.session = inbox }
    LaunchedEffect(inboxRequest, authBusy, username) {
        if (inboxRequest && !authBusy) {
            if (username == null) ui.message("请先登录后查看消息")
            else {
                ui.share = null
                ui.actions = null
                ui.panel = null
                ui.detail = null
                ui.discussion = null
                ui.fullscreenVideo = false
                // 从系统提醒再次进入时有新消息，主动刷新。普通返回不触发这个分支。
                inbox?.pages?.refresh()
                if (ui.community) inbox?.requestInbox = true else ui.inbox = true
            }
            consumed()
        }
    }
    val controllers = listOf(rememberNavController(), rememberNavController(), rememberNavController())
    val nav = controllers[tab]
    var switched by remember { mutableStateOf(false) }
    val pageAlpha = remember(tab) { Animatable(if (switched) .55f else 1f) }
    LaunchedEffect(tab) {
        if (switched) pageAlpha.animateTo(1f, tween(220))
    }
    val entry by key(nav) { nav.currentBackStackEntryAsState() }
    val root = entry?.destination?.route == "root"
    // tab 只选常驻控制器与状态容器，高亮独立跟随其栈顶页面。
    val selected = pageTab(entry?.destination?.route, tab)
    val focus = LocalFocusManager.current
    val holder = rememberSaveableStateHolder()
    val liked = remember(favorites) { favorites.mapTo(hashSetOf()) { it.path } }
    val shell = remember(vm, nav, playback, liked, ui, device) {
        Shell(vm, nav, playback, liked, ui, home = tab, device = device)
    }
    val latest by rememberUpdatedState(shell)
    val latestFavorites by rememberUpdatedState(favoriteSnapshot)
    // 完成返回时才会更换当前条目。预测手势中途取消不会触发恢复。
    LaunchedEffect(entry, authBusy, playback.controller, current?.path, device == null) {
        val source = entry ?: return@LaunchedEffect
        if (!authBusy && source === nav.currentBackStackEntry) latest.restoreLayers(source)
    }
    fun switch(index: Int) {
        focus.clearFocus()
        val selection = selectTab(tab, nav.pages().map { pageTab(it.destination.route, tab) }, index)
        if (selection.scroll) { ui.scrollToTop.tryEmit(Unit); return }
        nav.retainPages(selection.keep)
        nav.currentBackStackEntry?.forgetLayers()
        if (selection.reset) controllers[selection.host].retainPages(1)
        if (tab != selection.host) {
            switched = true
            tab = selection.host
        }
    }
    LaunchedEffect(vm) { vm.downloadNotices.collect { ui.message(it) } }
    LaunchedEffect(vm) { vm.device.messages.collect { ui.message(it) } }
    dev.asmrmoon.ui.library.DeviceRelinkPicker(ui, vm.device)
    LaunchedEffect(vm) { vm.account.accountMessage.collect { ui.message(it) } }
    val link by vm.link.collectAsStateWithLifecycle()
    LaunchedEffect(link, tab, entry, authBusy) {
        val request = link ?: return@LaunchedEffect
        if (entry == null || (request.share == null && authBusy)) return@LaunchedEffect
        val item = request.item
        if (item == null && request.share == null) {
            ui.message("未识别到可打开的 ASMR Moon 资源链接")
            vm.link.compareAndSet(request, null)
            return@LaunchedEffect
        }
        if (!vm.link.compareAndSet(request, null)) return@LaunchedEffect
        focus.clearFocus()
        ui.actions = null
        ui.share = request.share
        ui.fullscreenVideo = false
        ui.panel = null
        ui.accessRequest = null
        if (item == null) return@LaunchedEffect
        // 讨论和详情复用原底页，目录沿用普通站内访问。关闭公开分享仍由分享会话恢复队列。
        if (request.commentId != null) {
            ui.openComments(item.path, request.commentId)
        } else if (item.kind == MediaType.FOLDER) shell.folder(item)
        else {
            ui.discussion = null
            shell.details(item, listOf(item))
        }
    }
    val error by vm.library.site.notice.collectAsStateWithLifecycle()
    LaunchedEffect(error) { error?.let { ui.message(it); vm.library.site.notice.value = null } }
    LaunchedEffect(playback.error) { playback.error?.let(ui.message) }
    var signedIn by remember { mutableStateOf(username != null) }
    LaunchedEffect(username) {
        ui.accessRequest = null
        ui.playerSource = null
        if (username == null) {
            if (signedIn) {
                ui.expanded = false
                ui.panel = null
                // 退出账号同时清除根条目暂存的详情和消息会话，不能在下次登录后自动恢复。
                ui.actions = null
                ui.share = null
                ui.session = null
                controllers.forEach {
                    it.retainPages(1)
                    it.currentBackStackEntry?.forgetLayers()
                }
                tab = 2
                ui.discussion = null
                vm.account.authNotice.value?.message?.let(ui.message)
            }
            ui.community = false
            ui.inbox = false
            if (signedIn || ui.detail?.cloud == true) ui.detail = null
        }
        signedIn = username != null
    }
    LaunchedEffect(full) {
        // 从搜索结果或通知直接展开播放器时，也要结束输入。
        if (full) focus.clearFocus() else playerTabs.scrollToPage(1)
    }
    val playerMotion = updateTransition(full, label = "播放层")
    val playerOpen = playerMotion.animateFloat({
        if (targetState) tween(320, easing = LinearOutSlowInEasing) else tween(260, easing = FastOutLinearInEasing)
    }, label = "播放器展开") { if (it) 1f else 0f }
    // 社区、详情、讨论各自保留内容。打开讨论时详情仍拥有原请求和滚动容器。
    val community = inbox?.let { if (ui.community) Overlay.Community(it) else Overlay.Inbox(it) }
    val detail = ui.detail?.let(Overlay::Detail)
    val foreground = ui.share?.let(Overlay::Share) ?: ui.discussion?.let(Overlay::Discussion)
    val overlay = foreground ?: detail ?: community
    val activity = androidx.activity.compose.LocalActivity.current as dev.asmrmoon.MoonActivity
    val pip by activity.smallWindow
    val visibleVideo = full && playerTabs.currentPage == 1 && ui.actions == null && overlay == null && ui.panel == null && playback.videoReady && !audioOnly
    val videoItem = current?.kind == MediaType.VIDEO || current?.kind == MediaType.HLS
    val theatre = full && videoItem && !audioOnly && overlay == null && ui.fullscreenVideo
    LaunchedEffect(activity, visibleVideo, current?.title, pip) {
        if (!pip) activity.prepareTaskPreview(current?.title?.takeIf { visibleVideo })
    }
    LaunchedEffect(full, videoItem, audioOnly) { if (!full || !videoItem || audioOnly) ui.fullscreenVideo = false }
    // 通知只改变层级，保持下层的 Compose 实例，收起时仍在原段落和回复位置。
    val source = ui.playerSource
    val underCommunity = source?.session?.takeIf { it.user == username }?.let {
        if (source.community) Overlay.Community(it) else Overlay.Inbox(it)
    }
    val underDetail = source?.detail?.let(Overlay::Detail)
    val underDiscussion = source?.discussion?.let(Overlay::Discussion)
    val communityPages = updateTransition<Overlay?>(community ?: underCommunity, label = "社区页面")
    val communityDepth by communityPages.animateFloat({ tween(PageMillis, easing = LinearOutSlowInEasing) },
        label = "社区景深") { if (it == null) 0f else 1f }
    val details = updateTransition<Overlay?>(detail ?: underDetail, label = "独立详情")
    val detailDepth by details.animateFloat({ tween(PageMillis, easing = LinearOutSlowInEasing) },
        label = "详情景深") { if (it == null) 0f else 1f }
    val pages = updateTransition<Overlay?>(foreground ?: underDiscussion, label = "全屏页面")
    val topDepth by pages.animateFloat({ tween(PageMillis, easing = LinearOutSlowInEasing) },
        label = "全屏景深") { if (it == null) 0f else 1f }
    val topVisible = foreground != null || pages.currentState != null && underDiscussion == null
    val detailVisible = detail != null || details.currentState != null && underDetail == null
    val pageVisible = topVisible || detailVisible
    val communityVisible = community != null || communityPages.currentState != null && underCommunity == null
    val activeTop = if (topVisible) topDepth else 0f
    val activeDetail = if (detailVisible) detailDepth else 0f
    val activeCommunity = if (communityVisible) communityDepth else 0f
    val depth = maxOf(activeTop, activeDetail, activeCommunity)
    // NavHost 使用独立的返回分发器。详情可见或正在退场时，禁止下层目录消费同一次手势。
    val browsing = !full && !playerMotion.currentState && !pageVisible && !communityVisible &&
        ui.actions == null && ui.panel == null
    // 最先注册兜底回调，让目录、弹层和播放器优先处理自己的返回。
    RootExitHandler(browsing && tab == 0 && root && !pip && ui.accessRequest == null, notices) {
        activity.moveTaskToBack(true)
    }
    val browseBack = rememberNavigationEventDispatcherOwner(enabled = browsing)
    BackHandler(browsing && tab != 0 && root) { switch(0) }
    BackHandler((!full && playerMotion.currentState || foreground == null && topVisible || detail == null && detailVisible ||
        community == null && communityVisible) && ui.panel == null) { }
    val playerBack = remember { mutableFloatStateOf(0f) }
    val communityBack = remember { Animatable(0f) }
    val overlayBack = remember { Animatable(0f) }
    val detailBack = remember { Animatable(0f) }
    val detailDrag = remember { mutableFloatStateOf(0f) }
    val manualBack = androidx.compose.animation.core.animateFloatAsState(detailDrag.floatValue,
        if (detailDrag.floatValue == 0f) tween(150) else androidx.compose.animation.core.snap(), label = "详情返回")
    LaunchedEffect(detail, detailVisible) {
        if (detail != null || !detailVisible) {
            detailDrag.floatValue = 0f
            detailBack.snapTo(0f)
        }
    }
    LaunchedEffect(topVisible) { if (!topVisible) overlayBack.snapTo(0f) }
    LaunchedEffect(communityVisible) { if (!communityVisible) communityBack.snapTo(0f) }
    // 手势中只降低紧邻上层的遮挡，避免返回讨论时提前露出详情下方的列表。
    fun detailProgress() = maxOf(detailBack.value, manualBack.value)
    fun pageCover() = maxOf(detailDepth * (1f - detailProgress()), topDepth * (1f - overlayBack.value))
    val playerGesture = remember { Animatable(0f) }
    val openness = remember(playerOpen) { derivedStateOf { playerOpen.value * (1f - playerGesture.value) } }
    val playerDepth = remember(openness) { derivedStateOf { openness.value * (1f - playerBack.floatValue) } }
    // 底页、通知来源、播放器、当前前景由下而上排列。被覆盖的页面不开放触摸或读屏操作。
    fun Modifier.underPlayer(covered: Boolean) = if (!covered) this else zIndex(-2f)
        .clearAndSetSemantics { }.pageDepth(hideWhenCovered = true, shrink = false) { playerDepth.value }
    val cover = remember(path, playerDepth) { CoverMotion { playerDepth.value } }
        .takeIf { current?.kind == MediaType.AUDIO && playerTabs.currentPage == 1 && !pip && source == null }
    val window = LocalWindowInfo.current.containerSize
    val wide = window.width > window.height
    val short = isShortLandscape()
    // 各层在自己的背景内避让状态栏，开合播放器时不移动底页和唱片转场的坐标原点。
    val contentInsets = if (wide) WindowInsets.systemBars.union(WindowInsets.ime).union(WindowInsets.waterfall)
        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Vertical))
    else WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    val portraitInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    // 下拉和预测返回共用实际露出距离。播放器离开状态栏后，底页立即接管底色和图标。
    val density = LocalDensity.current
    val barHeight = WindowInsets.statusBars.getTop(density)
    val playerHeight = window.height
    val coverage by remember(playerDepth, playerHeight, barHeight) {
        derivedStateOf { playerStatusBarCoverage(playerDepth.value, playerHeight, barHeight) }
    }
    val backdrop = if (coverage == 0f) colors.background
        else lerp(colors.background, nightColors.background, coverage * (1f - depth))
    val dark = backdrop.luminance() < .45f
    val playerAtBottom by remember(playerDepth) { derivedStateOf { playerDepth.value > .015f } }
    SystemBarAppearance(dark, wide, fullscreen = theatre, pip = pip, darkNavigation = dark || playerAtBottom && overlay == null)
    VideoOrientation(activity, theatre, pip, playback.videoAspect)
    val showNavigation = !WindowInsets.isImeVisible && !ui.selectingResources
    val topAndSides = contentInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    // 播放器底图覆盖整个窗口。普通页面仍在原来的安全区内布局，避免底栏和唱片转场的坐标跳变。
    val pageInsets = if (wide || theatre || pip) Modifier else Modifier.windowInsetsPadding(portraitInsets)
    // 月夜竖屏把底部安全区交给导航绘制。键盘、多选和独立覆盖页仍由原页面避让。
    val extendNavigation = showNavigation && LocalNight.current && !wide && !theatre && !pip
    val baseInsets = if (extendNavigation) Modifier.windowInsetsPadding(portraitInsets.only(WindowInsetsSides.Horizontal)) else pageInsets
    Box(Modifier.fillMaxSize().background(backdrop).clipToBounds()) {
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, LocalCoverMotion provides cover) {
            Box(Modifier.fillMaxSize().zIndex(-3f).pageDepth(hideWhenCovered = true) {
                maxOf(communityDepth * (1f - communityBack.value), pageCover())
            }.then(if (pageVisible || communityVisible) Modifier.clearAndSetSemantics { } else Modifier)) {
                Column(Modifier.fillMaxSize().pageDepth(hideWhenCovered = true, shrink = false) { playerDepth.value }
                    .onPlaced { cover?.miniRoot = it }
                    .then(baseInsets)
                    .windowInsetsPadding(if (showNavigation) topAndSides else contentInsets)
                    .imePadding().then(if (full) Modifier.clearAndSetSemantics { } else Modifier)) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides browseBack) {
                            holder.SaveableStateProvider(tab) {
                                NavHost(nav, "root", Modifier.widthIn(max = if (short) 960.dp else 760.dp).fillMaxSize().clipToBounds()
                                    // 居中栏已有的侧边空隙计入避让距离，宽屏不会重复缩进。
                                    .then(if (wide) Modifier.recalculateWindowInsets() else Modifier)
                                    .graphicsLayer { alpha = pageAlpha.value },
                                    enterTransition = { slideInHorizontally(tween(PageMillis, easing = LinearOutSlowInEasing)) { it } },
                                    exitTransition = { ExitTransition.None },
                                    popEnterTransition = { EnterTransition.None },
                                    popExitTransition = { slideOutHorizontally(tween(PageMillis, easing = LinearOutSlowInEasing)) { it } },
                                    predictivePopEnterTransition = { EnterTransition.None },
                                    predictivePopExitTransition = { slideOutHorizontally(tween(PageMillis, easing = LinearEasing)) { it } }
                                ) {
                                    moonPage(nav, "root") { e ->
                                        when (tab) {
                                            0 -> ListenScreen(latest, latestFavorites.orEmpty()) { switch(1) }
                                            1 -> BrowseScreen(latest, Location(), e)
                                            else -> MineScreen(latest)
                                        }
                                    }
                                    moonPage(nav, "updates/{category}") { e ->
                                        val category = dev.asmrmoon.domain.UpdateCategory.entries.firstOrNull {
                                            it.name == e.arguments?.getString("category")
                                        }
                                        if (category != null) dev.asmrmoon.ui.listen.UpdatesScreen(latest, category)
                                    }
                                    moonPage(nav, "tags") { LibraryPanel(latest) }
                                    moonPage(nav, "tag/{id}/{name}") { e ->
                                        val id = e.arguments?.getString("id")?.toLongOrNull()
                                        val name = e.arguments?.getString("name")
                                        LibraryPanel(latest, id?.let { dev.asmrmoon.data.remote.dto.SiteLabel(it, name) })
                                    }
                                    moonPage(nav, "attachments/{path}") { e ->
                                        dev.asmrmoon.ui.detail.AttachmentScreen(latest, e.arguments?.getString("path").orEmpty())
                                    }
                                    moonPage(nav, "folder/{path}") { e ->
                                        BrowseScreen(latest, Location(e.arguments?.getString("path") ?: "/"), e)
                                    }
                                    moonPage(nav, "settings") { SettingsScreen(latest) }
                                    moonPage(nav, "device") { e -> dev.asmrmoon.ui.library.DeviceMediaScreen(latest, e) }
                                    moonPage(nav, "device/{folder}") { e ->
                                        dev.asmrmoon.ui.library.DeviceMediaScreen(latest, e, e.arguments?.getString("folder"))
                                    }
                                    moonPage(nav, "downloads") { e -> dev.asmrmoon.ui.mine.DownloadsScreen(latest, entry = e) }
                                    moonPage(nav, "downloadGroups") { dev.asmrmoon.ui.mine.DownloadGroupsScreen(latest) }
                                    moonPage(nav, "downloadSettings") { dev.asmrmoon.ui.settings.DownloadSettings(latest) }
                                    moonPage(nav, "subscriptions") { dev.asmrmoon.ui.settings.SubscriptionScreen(latest) }
                                    moonPage(nav, "downloads/{folder}") { e ->
                                        dev.asmrmoon.ui.mine.DownloadsScreen(latest, e.arguments?.getString("folder").orEmpty())
                                    }
                                    moonPage(nav, "profile") { ProfileScreen(latest) }
                                    moonPage(nav, "security") { dev.asmrmoon.ui.account.SecurityScreen(latest) }
                                    moonPage(nav, "register") { dev.asmrmoon.ui.account.EmailScreen(latest, false) }
                                    moonPage(nav, "recover") { dev.asmrmoon.ui.account.EmailScreen(latest, true) }
                                    moonPage(nav, "devices") { dev.asmrmoon.ui.account.DeviceScreen(latest) }
                                    moonPage(nav, "login/{target}") { e ->
                                        LoginScreen(latest, e.arguments?.getString("target") == "site")
                                    }
                                    moonPage(nav, "playlists") { dev.asmrmoon.ui.library.PlaylistsScreen(latest) }
                                    moonPage(nav, "playlists/{id}") { e ->
                                        dev.asmrmoon.ui.library.PlaylistScreen(latest, e.arguments?.getString("id").orEmpty())
                                    }
                                    moonPage(nav, "library/{type}") { e ->
                                        LibraryScreen(latest, e.arguments?.getString("type").orEmpty(), latestFavorites)
                                    }
                                    moonPage(nav, "library/local/{group}") { e ->
                                        LibraryScreen(latest, "local", latestFavorites, e.arguments?.getString("group"))
                                    }
                                }
                            }
                        }
                    }
                    // 搜索聚焦早于键盘弹出，失焦也可能早于键盘收起。两者都结束后再恢复播放入口。
                    // 多选自带操作栏，横屏时保留足够的列表高度供滑动和连续勾选。
                    if (showNavigation) {
                        val navigationInsets = if (extendNavigation) portraitInsets else contentInsets
                        Column(Modifier.fillMaxWidth().navigationSurface(navigationInsets.only(WindowInsetsSides.Bottom)),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            PlaybackNavigation(shell, current?.takeUnless { ui.searchFocused }, selected, short, ::switch)
                        }
                    }
                }
            }
            Box(Modifier.fillMaxSize().zIndex(-1f).pageDepth(hideWhenCovered = true) {
                if (!full && !playerMotion.currentState) 0f else maxOf(
                    activeCommunity * (1f - communityBack.value),
                    activeDetail * (1f - detailProgress()), activeTop * (1f - overlayBack.value))
            }.then(if (pageVisible || communityVisible) Modifier.clearAndSetSemantics { } else Modifier)) {
                playerMotion.AnimatedVisibility(visible = { it }, enter = EnterTransition.None, exit = ExitTransition.None) {
                    if (current != null) PlayerTheme {
                        FullPlayer(shell, current, openness, playerBack, audioOnly, theatre || pip,
                            if (wide) contentInsets else WindowInsets.safeDrawing) { enabled ->
                            vm.player.setAudioOnly(current.path, enabled)
                            preferAudio = enabled
                        }
                    }
                }
                if (current != null && cover != null) MovingDisc(current, cover)
                LayerBackHandler(full && !pageVisible && !communityVisible && !theatre && !pip && ui.panel == null && ui.actions == null, playerGesture, ui::dismissPlayer)

                ui.panel?.let { panel ->
                    if (full) PlayerTheme { PlayerSheet(shell, panel) } else PlayerSheet(shell, panel)
                }
            }
            // 返回进度仅作用于手势开始时的那一层。前景完全退场后，社区才重新接管返回。
            LayerBackHandler(community != null && !pageVisible && ui.actions == null, communityBack) {
                ui.community = false
                ui.inbox = false
            }
            if (communityVisible || underCommunity != null) Box(Modifier.fillMaxSize().underPlayer(!communityVisible)
                .pageDepth(hideWhenCovered = true, progress = ::pageCover)
                .then(if (pageVisible) Modifier.clearAndSetSemantics { } else Modifier)) {
                communityPages.OverlayLayer(shell, username, community.takeUnless { pageVisible }, pageInsets,
                    contentInsets, detailDrag) { communityBack.value }
            }
            LayerBackHandler(detail != null && !topVisible && ui.actions == null, detailBack) { ui.detail = null }
            if (detailVisible || underDetail != null) Box(Modifier.fillMaxSize().underPlayer(!detailVisible).pageDepth(hideWhenCovered = true) {
                topDepth * (1f - overlayBack.value)
            }.then(if (topVisible) Modifier.clearAndSetSemantics { } else Modifier)) {
                details.OverlayLayer(shell, username, detail.takeUnless { topVisible }, pageInsets,
                    contentInsets, detailDrag, ::detailProgress)
            }
            LayerBackHandler(foreground != null && ui.actions == null, overlayBack) {
                when (foreground) {
                    is Overlay.Share -> ui.share = null
                    is Overlay.Discussion -> ui.discussion = null
                    else -> Unit
                }
            }
            Box(Modifier.underPlayer(!topVisible && underDiscussion != null)) {
                pages.OverlayLayer(shell, username, foreground, pageInsets, contentInsets, detailDrag) { overlayBack.value }
            }
            val videoPlayer = playback.controller
            if ((theatre || pip) && videoPlayer != null) {
                if (pip && (!videoItem || audioOnly) && current != null) {
                    dev.asmrmoon.ui.player.AudioWindow(current)
                } else dev.asmrmoon.ui.player.VideoTheatre(activity, shell, pip)
            }
            if (!pip) TopNotice(notices, Modifier.align(Alignment.TopCenter).windowInsetsPadding(topAndSides))
            val action by vm.library.site.action.collectAsStateWithLifecycle()
            action?.let { SiteConfirmation(it, vm.library.site, username) }
            ui.accessRequest?.let { key(it) { AccessDialog(shell, it) } }
        }
    }
}

private sealed interface Overlay {
    data class Inbox(val session: InboxSession) : Overlay
    data class Community(val session: InboxSession) : Overlay
    data class Discussion(val path: String) : Overlay
    data class Detail(val source: DetailSource) : Overlay
    data class Share(val link: dev.asmrmoon.domain.ShareLink) : Overlay
}

/** 各层独立维护位移和退场动画，只有最上层可见页面可以响应操作。 */
@Composable
private fun Transition<Overlay?>.OverlayLayer(shell: Shell, username: String?, current: Overlay?,
    modifier: Modifier, contentInsets: WindowInsets, detailDrag: MutableFloatState, progress: () -> Float) {
    AnimatedContent(transitionSpec = {
        val enter = if (targetState == null) EnterTransition.None else
            slideInHorizontally(tween(PageMillis, easing = LinearOutSlowInEasing)) { it }
        (enter togetherWith ExitTransition.None).using(null)
    }) { page ->
        if (page != null) {
            val distance by transition.animateFloat({ tween(PageMillis, easing = LinearOutSlowInEasing) },
                label = "全屏边界") { if (it == EnterExitState.Visible) 0f else 1f }
            val exiting = transition.targetState == EnterExitState.PostExit
            Box(modifier.fillMaxSize()
                .detailSwipe(page is Overlay.Detail && page == current, detailDrag) { shell.ui.detail = null }
                .graphicsLayer {
                    val back = progress()
                    translationX = size.width * (back + (1f - back) * if (exiting) distance else 0f)
                }.pageSurface { maxOf(distance, progress()) }
                .windowInsetsPadding(contentInsets).imePadding()
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
                OverlayContent(page, shell, username, active = page == current)
                // 透明或正在退场的页面仍可命中手指，额外挡住露出区域里的次级操作。
                if (page != current) Spacer(Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent() }
                })
            }
        }
    }
}

@Composable
private fun OverlayContent(page: Overlay, shell: Shell, username: String?, active: Boolean) {
    val vm = shell.vm
    val ui = shell.ui
    when (page) {
        is Overlay.Share -> key(page.link) {
            dev.asmrmoon.ui.share.ShareScreen(shell, page.link) { if (ui.share == page.link) ui.share = null }
        }
        is Overlay.Community -> if (page.session.user == username) key(page.session) {
            Community(shell, page.session, active, ui::openComments) { if (active) ui.community = false }
        }
        is Overlay.Inbox -> if (page.session.user == username) key(page.session) {
            InboxScreen(shell, page.session, visible = active)
        }
        is Overlay.Discussion -> key(page.path, username) {
            val focusId = if (active) ui.focusFor(page.path) else null
            Comments(vm.chat, page.path, username != null, focusId, vm::commentImage, ui.message,
                onContextClosed = { ui.consumeFocus(page.path, focusId) }) {
                if (active && ui.discussion == page.path) ui.discussion = null
            }
        }
        is Overlay.Detail -> {
            val (item, rows, section, localOnly) = page.source
            val site by vm.library.site.list.collectAsStateWithLifecycle()
            // 取消收藏后详情仍打开，请求期间爱心为空心，失败后恢复。
            val removing = vm.library.site.removing
            val knownSite = page.source.cloud && item.path !in removing && remember(site.entries, item.path) {
                site.entries.any { it.path == item.path }
            }
            fun close() { ui.detail = null }
            Details(item, shell, ::close, { shell.locate(item, it) }, {
                close()
                if (localOnly) shell.local(item, rows) else shell.start(item, rows,
                    single = section == LibrarySection.HISTORY, page = page.source.page)
            }, { ui.discussion = item.path },
                if (removing.isEmpty() && section == LibrarySection.SITE_UNFILTERED && site.canReorder(rows, vm.library.site.author)) ({ step ->
                    close(); vm.library.site.move(item, step, rows)
                }) else null, rows.firstOrNull() != item,
                rows.lastOrNull() != item && !(site.cursor != null && rows.getOrNull(rows.lastIndex - 1) == item), localOnly,
                section?.destination, knownSite)
        }
    }
}
