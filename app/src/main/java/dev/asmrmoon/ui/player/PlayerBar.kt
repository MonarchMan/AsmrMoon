package dev.asmrmoon.ui.player

import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.text.TextAutoSize
import dev.asmrmoon.ui.detail.DetailContent
import dev.asmrmoon.ui.detail.useSplitDetail
import dev.asmrmoon.ui.components.SegmentedPicker
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.playback.PlaybackState
import dev.asmrmoon.playback.SleepTimer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import dev.asmrmoon.ui.components.FavoriteButton
import dev.asmrmoon.ui.components.ResourceMenu
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.artworkPress
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.components.textAction
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.ui.theme.miniSurface
import dev.asmrmoon.util.clock
import kotlinx.coroutines.delay

internal fun speedLabel(value: Float) = value.toString().removeSuffix(".0") + "×"

@Composable
internal fun timerLabel(timer: SleepTimer): String = when (timer) {
    SleepTimer.Off -> "定时"
    SleepTimer.EndOfTrack -> "本首结束"
    is SleepTimer.Deadline -> {
        var now by remember(timer) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(timer) {
            while (true) { now = SystemClock.elapsedRealtime(); delay(1000) }
        }
        clock(timer.remaining(now) + 999)
    }
}

/** 从同一会话读取实际缓冲终点。暂停后仍可能预读，加载停止后只靠事件唤醒。 */
@Composable
private fun position(state: PlaybackState): PlaybackTimeline {
    val player = state.controller ?: return PlaybackTimeline(0, 0, 0)
    val owner = LocalLifecycleOwner.current
    fun read() = if (player.currentMediaItem?.mediaId == state.path)
        PlaybackTimeline(player.currentPosition, player.duration, player.bufferedPosition)
    else PlaybackTimeline(0, 0, 0)
    var time by remember(player, state.path) { mutableStateOf(read()) }
    LaunchedEffect(owner, player, state.path) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) { wake.trySend(Unit) }
            }
            player.addListener(listener)
            try {
                while (true) {
                    time = read()
                    if (player.isPlaying || player.isLoading || player.playbackState == Player.STATE_BUFFERING) {
                        kotlinx.coroutines.withTimeoutOrNull(450) { wake.receive() }
                    } else wake.receive()
                }
            } finally { player.removeListener(listener); wake.close() }
        }
    }
    return time
}

@Composable
private fun ThinProgress(state: PlaybackState, tint: Color) {
    val time = position(state)
    if (time.duration > 0) ProgressTrack(time, time.position, Modifier.fillMaxWidth().height(2.dp))
    else if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = tint)
}

/** 迷你条、播放页与全屏共用三段轨道。拖动只预览定位，不能把回退区间画成已预读。 */
@Composable
private fun ProgressTrack(time: PlaybackTimeline, shown: Long, modifier: Modifier) {
    val played = colors.primary
    val loaded = colors.onSurfaceVariant.copy(alpha = .54f)
    Canvas(modifier.clip(CircleShape).background(colors.outlineVariant)) {
        fun segment(start: Long, end: Long, color: Color) {
            val left = time.fraction(start)
            val right = time.fraction(end)
            if (right <= left) return
            val origin = if (layoutDirection == LayoutDirection.Rtl) 1f - right else left
            drawRect(color, Offset(origin * size.width, 0f), Size((right - left) * size.width, size.height))
        }
        if (time.hasBuffer) segment(time.position, time.buffered, loaded)
        segment(0, shown, played)
    }
}

@Composable
private fun PlayButton(shell: Shell, large: Boolean = false, compact: Boolean = false) {
    val state = shell.playback
    val (icon, label) = when {
        state.error != null -> Icons.Rounded.Refresh to "重试"
        state.wantsPlay -> Icons.Rounded.Pause to "暂停"
        else -> Icons.Rounded.PlayArrow to "播放"
    }
    if (large) {
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed) .96f else 1f, tween(if (pressed) 80 else 130),
            label = "主播放键")
        FilledIconButton(shell::toggle, Modifier.size(if (compact) 54.dp else 68.dp).graphicsLayer { scaleX = scale; scaleY = scale },
            interactionSource = source,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.onBackground, contentColor = colors.background)) {
            Crossfade(icon, animationSpec = tween(120), label = "播放状态") {
                Icon(it, if (it == icon) label else null, Modifier.size(if (compact) 30.dp else 36.dp))
            }
        }
    } else {
        IconButton(onClick = shell::toggle) {
            Box(Modifier.size(36.dp).background(colors.onBackground, CircleShape), Alignment.Center) {
                Crossfade(icon, animationSpec = tween(120), label = "迷你播放状态") {
                    Icon(it, if (it == icon) label else null, Modifier.size(23.dp), tint = colors.background)
                }
            }
        }
    }
}

@Composable
internal fun MiniPlayer(shell: Shell, item: MediaEntry, compact: Boolean = false) {
    val state = shell.playback
    var displacement by remember { mutableFloatStateOf(0f) }
    val translation by animateFloatAsState(displacement,
        if (displacement == 0f) spring(dampingRatio = .84f, stiffness = 460f) else snap(), label = "迷你条回弹")
    val padding = if (compact) PaddingValues(horizontal = 6.dp, vertical = 4.dp)
        else PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)
    Box(Modifier.fillMaxWidth().padding(padding)
        .semantics {
            customActions = buildList {
                if (state.canGoBack) add(CustomAccessibilityAction("上一首") { shell.vm.player.previous(); true })
                if (state.next >= 0) add(CustomAccessibilityAction("下一首") { shell.vm.player.jump(state.next); true })
            }
        }
        .pointerInput(item.path, state.canGoBack, state.next) {
            var distance = Offset.Zero
            var horizontal = false
            try {
                detectDragGestures(onDragStart = { distance = Offset.Zero }, onDragCancel = { displacement = 0f },
                    onDragEnd = {
                        displacement = 0f
                        if (horizontal && kotlin.math.abs(distance.x) >= 44.dp.toPx()) {
                            if (distance.x < 0f) shell.vm.player.jump(state.next)
                            else if (state.canGoBack) shell.vm.player.previous()
                        } else if (!horizontal && distance.y < -36.dp.toPx()) shell.ui.expanded = true
                    }) { change, amount ->
                    if (distance == Offset.Zero) horizontal = kotlin.math.abs(amount.x) > kotlin.math.abs(amount.y)
                    change.consume()
                    distance += amount
                    if (horizontal) {
                        val available = if (distance.x < 0f) state.next >= 0 else state.canGoBack
                        val limit = (if (available) 28.dp else 9.dp).toPx()
                        displacement = limit * kotlin.math.tanh(distance.x / (if (available) 82.dp else 100.dp).toPx())
                    }
                }
            } finally { displacement = 0f }
        }.graphicsLayer { translationX = translation }
        .miniSurface(state.playing)) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 56.dp else 64.dp).padding(start = 10.dp, end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            val press = rememberPress(item.path)
            Row(Modifier.weight(1f).pressClick(press) { shell.ui.expanded = true }.padding(vertical = if (compact) 5.dp else 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Crossfade(item, Modifier.size(if (compact) 40.dp else 44.dp).coverAnchor(mini = true)
                    .artworkPress(press), animationSpec = tween(180), label = "迷你封面") {
                    MoonArt(it.takeUnless { track -> track.kind == MediaType.AUDIO && track.device == null }, Modifier.fillMaxSize(),
                        cachedOnly = shell.vm.player.localOnly(it.path))
                }
                Column(Modifier.weight(1f)) {
                    Crossfade(item.title, animationSpec = tween(160), label = "迷你标题") {
                        NameText(it, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Label(state.error ?: item.device?.artist ?: authorOf(item)?.name ?: "展开播放器")
                }
            }
            FavoriteButton(shell, item)
            PlayButton(shell)
            Glyph(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列") { shell.panel(Panel.Queue) }
        }
        if (!shell.ui.expanded) Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp)) { ThinProgress(state, colors.primary) }
    }
}

/** 窄横屏大字体遇到小时级时长时，优先保留可拖动的轨道宽度。 */
@Composable
private fun InlineClock(value: String, modifier: Modifier) {
    val adaptive = if (LocalDensity.current.fontScale > 1.3f) remember { TextAutoSize.StepBased(8.sp, 12.sp, 1.sp) } else null
    Text(value, modifier, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        maxLines = 1, autoSize = adaptive, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

/** 全屏与横屏详情将时间放在轨道两端，竖屏详情放在下方。两种布局共用拖动预览和定位逻辑。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeekBar(state: PlaybackState, player: Player, inlineTime: Boolean = false, onScrub: (Boolean) -> Unit = {}) {
    val time = position(state)
    val total = time.duration
    var scrub by remember(state.path) { mutableStateOf<Float?>(null) }
    var remaining by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(scrub != null) { onScrub(scrub != null) }
    val shown = scrub?.toLong() ?: time.position
    val focus by animateFloatAsState(if (scrub != null) 1f else 0f, tween(120), label = "拖动进度")
    val track: @Composable (Modifier) -> Unit = { modifier ->
        val interaction = remember(state.path) { androidx.compose.foundation.interaction.MutableInteractionSource() }
        LaunchedEffect(interaction) {
            interaction.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Cancel) scrub = null }
        }
        val slider = remember(state.path, total) {
            SliderState(0f, 0, 0f..total.coerceAtLeast(1).toFloat())
        }
        slider.value = shown.coerceIn(0L, total.coerceAtLeast(0L)).toFloat()
        Slider(state = slider, modifier = modifier, interactionSource = interaction, thumb = {
            // 长视频的一分钟可能只占几像素。静止时使用窄游标，按下时展开，保持原有拖动范围。
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size((4 + 12 * focus).dp, (12 + 4 * focus).dp).clip(CircleShape)
                    .background(if (state.seekable && total > 0) colors.primary else colors.outlineVariant))
            }
        }, track = {
            ProgressTrack(time, shown, Modifier.fillMaxWidth().height(6.dp).graphicsLayer { scaleY = (2f + focus) / 3f })
        },
            enabled = total > 0 && state.seekable, onValueChange = { scrub = it },
            onValueChangeFinished = {
                if (player.currentMediaItem?.mediaId == state.path) scrub?.let { player.seekTo(it.toLong()) }
                scrub = null
            })
    }
    val end = when {
        total <= 0 -> "--:--"
        remaining -> "−" + clock((total - shown).coerceAtLeast(0))
        else -> clock(total)
    }
    val toggleTime = Modifier.textAction { remaining = !remaining }
    if (inlineTime) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val timeWidth = Modifier.widthIn(max = ((maxWidth - 80.dp) / 2).coerceAtLeast(48.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                InlineClock(clock(shown), timeWidth)
                track(Modifier.weight(1f).padding(horizontal = 4.dp))
                Box(toggleTime.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentAlignment = Alignment.CenterEnd) {
                    InlineClock(end, timeWidth)
                }
            }
        }
    } else Column {
        track(Modifier)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label(clock(shown))
            Label(end, toggleTime)
        }
    }
}

/** 播放详情的两个标签共用整张山水底图，只有交互内容避让系统栏。 */
@Composable
internal fun FullPlayer(shell: Shell, item: MediaEntry, progress: State<Float>, dragFraction: MutableFloatState,
    audioOnly: Boolean, detached: Boolean, contentInsets: WindowInsets, setAudioOnly: (Boolean) -> Unit) {
    val openness by progress
    val state = shell.playback
    val player = state.controller ?: return
    val options by shell.vm.player.options.collectAsStateWithLifecycle()
    val timer by shell.vm.player.timer.collectAsStateWithLifecycle()
    val author = authorOf(item)
    val video = item.kind == MediaType.VIDEO || item.kind == MediaType.HLS
    var drag by remember { mutableFloatStateOf(0f) }
    val offset by animateFloatAsState(drag,
        animationSpec = if (drag == 0f) spring(dampingRatio = 1f, stiffness = 520f) else snap(),
        label = "下拉跟手")
    var height by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) {
        snapshotFlow { (offset / height).coerceIn(0f, 1f) }.collect { dragFraction.floatValue = it }
    }
    DisposableEffect(Unit) { onDispose { dragFraction.floatValue = 0f } }
    LaunchedEffect(shell.ui.expanded) { if (shell.ui.expanded) drag = 0f }
    val activity = androidx.activity.compose.LocalActivity.current as dev.asmrmoon.MoonActivity
    var loading by remember(state.path) { mutableStateOf(false) }
    LaunchedEffect(state.loading) { if (state.loading) delay(300); loading = state.loading }
    fun close() { shell.ui.expanded = false }

    val density = LocalDensity.current.density
    fun settle(velocity: Float) {
        if (shouldDismissPlayer(drag / density, velocity / density)) close() else drag = 0f
    }
    // 作品详情和极小窗口中的说明区先回到顶部，再把多余的下拉距离交给播放器。
    val handoff = remember(density) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || drag <= 0f) return Offset.Zero
                val dy = available.y.coerceAtLeast(-drag)
                drag += dy
                return Offset(0f, dy)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                drag += available.y
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (drag <= 0f) return Velocity.Zero
                settle(available.y)
                return Velocity(0f, available.y)
            }
        }
    }
    val cover = LocalCoverMotion.current
    // 收起后释放整页布局引用，下一次展开按新的屏幕尺寸重新定位。
    DisposableEffect(cover) { onDispose { cover?.playerRoot = null } }
    BoxWithConstraints(Modifier.fillMaxSize().onSizeChanged { height = it.height.coerceAtLeast(1) }
        .draggable(rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
            Orientation.Vertical, onDragStopped = { settle(it) })
        .nestedScroll(handoff)
        .graphicsLayer {
            translationY = size.height * (1f - openness) + offset * openness
            // 纵向移动只让上沿浮起，左右和底边始终铺满。避免共用横向页面的描边和下圆角。
            val edge = (translationY / 64.dp.toPx()).coerceIn(0f, 1f)
            shape = RoundedCornerShape(topStart = 24.dp * edge, topEnd = 24.dp * edge)
            clip = true
            shadowElevation = 16.dp.toPx() * edge
        }
        .onPlaced { cover?.playerRoot = it }
        .background(colors.background)
    ) {
        PlayerBackdrop(Modifier.matchParentSize())
        val landscape = useSplitDetail(maxWidth, maxHeight)
        val showVideo = video && !audioOnly && (state.videoReady || state.loading || state.error != null || player.playbackState == Player.STATE_IDLE)
        val frame: @Composable (Modifier) -> Unit = { modifier ->
            Box(if (showVideo) modifier.clip(RoundedCornerShape(22.dp)) else modifier, contentAlignment = Alignment.Center) {
                if (showVideo && !detached) {
                    VideoStage(shell, activity, Modifier.fillMaxSize(), fullscreen = false)
                } else if (!detached) DiscCover(item, state.playing && !state.loading, Modifier.fillMaxSize().coverAnchor(mini = false))
                androidx.compose.animation.AnimatedVisibility(loading && !showVideo, enter = androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.fadeOut()) {
                    Surface(shape = CircleShape, color = Color.Black.copy(alpha = .6f)) {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    }
                }
            }
        }
        val margins = PaddingValues(horizontal = 16.dp)
        Column(Modifier.fillMaxSize().windowInsetsPadding(contentInsets)
            .padding(margins).consumeWindowInsets(margins)) {
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Glyph(Icons.Rounded.KeyboardArrowDown, "收起播放器", action = ::close)
                SegmentedPicker(listOf("作品详情", "正在播放"), shell.ui.playerTabs.currentPage,
                    onSelect = shell.ui.selectPlayerTab, glass = true)
                ResourceMenu(shell, item, remember(state.queue, shell.device) { state.queue.mapNotNull(shell::resolve) }, player = true)
            }
            // 单列两侧都避让。分栏时由文字和控制区局部避让，旋转 180° 不改变左侧画幅和中线。
            HorizontalPager(shell.ui.playerTabs, Modifier.weight(1f).fillMaxWidth()
                .then(if (landscape) Modifier else Modifier.displayCutoutPadding())) { page ->
                if (page == 0) {
                    key(item.path) {
                        DetailContent(item, shell, { shell.locate(item, it) }, comments = { shell.ui.discussion = item.path },
                            inPlayer = true, landscape = landscape)
                    }
                } else {
                    PlayerLayout(landscape, if (showVideo) state.aspect else null, item.path, frame, metadata = {
                        // 未准备时可以预选仅听。轨道就绪后，继续由真实音轨能力决定是否显示开关。
                        val toggle = video && (player.playbackState == Player.STATE_IDLE || state.audioAvailable || audioOnly)
                        if (!landscape && toggle) {
                            VideoToggle(audioOnly) { setAudioOnly(!audioOnly) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                NameText(item.title, Modifier.textAction { shell.ui.selectPlayerTab(0) },
                                    fontSize = if (landscape) 18.sp else 24.sp,
                                    lineHeight = if (landscape) 23.sp else 30.sp,
                                    fontWeight = FontWeight.Bold)
                                val sources by shell.vm.player.openedSources.collectAsStateWithLifecycle()
                                if (sources[item.path] == true && state.error == null)
                                    Text("本地播放", style = MaterialTheme.typography.labelSmall, color = colors.primary)
                                val link = author?.name ?: item.device?.let { it.artist?.takeIf(String::isNotBlank) ?: "本地媒体" }
                                if (link != null) NameText("$link ›", Modifier.textAction { shell.locate(item, author) }.padding(vertical = if (landscape) 2.dp else 6.dp),
                                    fontSize = if (landscape) 13.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                                    lineHeight = if (landscape) 17.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                                    color = colors.onSurfaceVariant)
                            }
                            if (landscape && toggle) Glyph(
                                if (audioOnly) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                                if (audioOnly) "显示画面" else "仅听音频",
                            ) { setAudioOnly(!audioOnly) }
                            FavoriteButton(shell, item)
                        }
                        state.error?.let { Text(it, color = colors.error) }
                    }) { iconsOnly ->
                        if (!detached) SeekBar(state, player, inlineTime = landscape)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Glyph(Icons.Rounded.SkipPrevious, "上一首", state.canGoBack) { shell.vm.player.previous() }
                            if (state.seekable && player.duration > 0) SeekInterval(forward = false) {
                                player.seekTo((player.currentPosition - 15000).coerceAtLeast(0))
                            }
                            PlayButton(shell, true, compact = landscape)
                            if (state.seekable && player.duration > 0) SeekInterval(forward = true) {
                                player.seekTo((player.currentPosition + 15000).coerceAtMost(player.duration.coerceAtLeast(0)))
                            }
                            Glyph(Icons.Rounded.SkipNext, "下一首", state.next >= 0) { shell.vm.player.jump(state.next) }
                        }
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                            .background(Color.White.copy(alpha = .075f)).padding(vertical = if (landscape) 0.dp else 6.dp)) {
                            Tool(options.mode.icon, options.mode.title, iconsOnly) { shell.vm.player.cycleMode() }
                            Tool(Icons.Rounded.Speed, speedLabel(options.speed), iconsOnly) { shell.panel(Panel.Speed) }
                            Tool(Icons.Rounded.Bedtime, timerLabel(timer), iconsOnly, timer != SleepTimer.Off) { shell.panel(Panel.Timer) }
                            Tool(Icons.AutoMirrored.Rounded.QueueMusic, "队列", iconsOnly) { shell.panel(Panel.Queue) }
                        }
                    }
                }
            }
        }
    }
}

/** 慢拖按距离收起，轻扫需先越过最短距离，避免误触。参数单位为 dp 和 dp/s。 */
internal fun shouldDismissPlayer(distance: Float, velocity: Float): Boolean =
    distance >= 64f || (distance >= 18f && velocity >= 600f)

/** 与双击视频相同的十五秒步长。数字和回转箭头组成一个可读屏的按钮。 */
@Composable
private fun SeekInterval(forward: Boolean, seek: () -> Unit) {
    IconButton(onClick = seek, modifier = Modifier.semantics {
        contentDescription = if (forward) "前进 15 秒" else "后退 15 秒"
    }) {
        val tint = LocalContentColor.current
        Box(Modifier.size(30.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val pen = 1.8.dp.toPx()
                val pad = 3.dp.toPx()
                scale(if (forward) 1f else -1f, 1f) {
                    drawArc(tint, -5f, 318f, false, Offset(pad, pad), Size(size.width - 2 * pad, size.height - 2 * pad),
                        style = Stroke(pen, cap = StrokeCap.Round))
                    val tip = Offset(23.dp.toPx(), 6.dp.toPx())
                    drawLine(tint, tip, tip - Offset(5.dp.toPx(), 0f), pen, StrokeCap.Round)
                    drawLine(tint, tip, tip - Offset(0f, 5.dp.toPx()), pen, StrokeCap.Round)
                }
            }
            Text("15", fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun VideoToggle(audioOnly: Boolean, toggle: () -> Unit) {
    TextButton(onClick = toggle) {
        Crossfade(audioOnly, animationSpec = tween(140), label = "画面开关") { hidden ->
            Icon(if (hidden) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff, null, Modifier.size(20.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(if (audioOnly) "显示画面" else "仅听音频")
    }
}

@Composable
private fun RowScope.Tool(icon: ImageVector, name: String, iconsOnly: Boolean, active: Boolean = false, action: () -> Unit) {
    val color = if (active) colors.secondary else colors.onSurface
    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClick = action)
        .heightIn(min = 48.dp).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Crossfade(icon, animationSpec = tween(140), label = "工具状态") { Icon(it, name.takeIf { iconsOnly }, tint = color) }
        if (!iconsOnly) NameText(name, color = color, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoSurface(
    player: Player, modifier: Modifier, crop: Boolean = false, playing: Boolean, fixedRatio: Boolean = false,
) {
    AndroidView(factory = { PlayerView(it).apply { useController = false; isFocusable = false } },
        update = {
            // 指定画幅时外层已计算好 16:9 或 4:3 视口，保留整幅画面，只有主动选择铺满才裁切。
            it.resizeMode = when {
                fixedRatio -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
                crop -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            it.keepScreenOn = playing
            it.player = player
        }, onRelease = { it.keepScreenOn = false; it.player = null }, modifier = modifier)
}
