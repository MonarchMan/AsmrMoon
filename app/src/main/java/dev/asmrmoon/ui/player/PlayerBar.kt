package dev.asmrmoon.ui.player

import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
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
import dev.asmrmoon.ui.detail.DetailContent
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import dev.asmrmoon.ui.components.FavoriteButton
import dev.asmrmoon.ui.components.ResourceMenu
import dev.asmrmoon.ui.components.Glyph
import dev.asmrmoon.ui.components.Label
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.navigation.Panel
import dev.asmrmoon.ui.navigation.pageSurface
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.clock
import dev.asmrmoon.util.media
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

/** 暂停时依靠会话事件更新进度；只有播放或缓冲期间才定期采样。 */
private data class Timeline(val position: Long, val duration: Long, val buffered: Long)

@Composable
private fun position(state: PlaybackState): Timeline {
    val player = state.controller ?: return Timeline(0, 0, 0)
    val owner = LocalLifecycleOwner.current
    fun read() = Timeline(player.currentPosition.coerceAtLeast(0), player.duration.coerceAtLeast(0),
        player.bufferedPosition.coerceAtLeast(0))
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
                    if (player.isPlaying || player.playbackState == Player.STATE_BUFFERING) {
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
    val (pos, total) = position(state)
    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = tint)
    else if (total > 0) Box(Modifier.fillMaxWidth().height(2.dp).background(tint.copy(alpha = .2f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth((pos.toFloat() / total).coerceIn(0f, 1f)).background(tint))
    }
}

@Composable
private fun PlayButton(shell: Shell, large: Boolean = false) {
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
        FilledIconButton(shell::toggle, Modifier.size(68.dp).graphicsLayer { scaleX = scale; scaleY = scale },
            interactionSource = source,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.onBackground, contentColor = colors.background)) {
            Crossfade(icon, animationSpec = tween(120), label = "播放状态") {
                Icon(it, if (it == icon) label else null, Modifier.size(36.dp))
            }
        }
    } else Glyph(icon, label, action = shell::toggle)
}

@Composable
internal fun MiniPlayer(shell: Shell, item: MediaEntry) {
    val state = shell.playback
    var displacement by remember { mutableFloatStateOf(0f) }
    val translation by animateFloatAsState(displacement,
        if (displacement == 0f) spring(dampingRatio = .84f, stiffness = 460f) else snap(), label = "迷你条回弹")
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        .semantics {
            customActions = buildList {
                if (state.previous >= 0) add(CustomAccessibilityAction("上一首") { shell.vm.player.jump(state.previous); true })
                if (state.next >= 0) add(CustomAccessibilityAction("下一首") { shell.vm.player.jump(state.next); true })
            }
        }
        .pointerInput(item.path, state.previous, state.next) {
            var distance = Offset.Zero
            var horizontal = false
            try {
                detectDragGestures(onDragStart = { distance = Offset.Zero }, onDragCancel = { displacement = 0f },
                    onDragEnd = {
                        displacement = 0f
                        if (horizontal && kotlin.math.abs(distance.x) >= 44.dp.toPx()) {
                            val target = if (distance.x < 0f) state.next else state.previous
                            if (target >= 0) shell.vm.player.jump(target)
                        } else if (!horizontal && distance.y < -36.dp.toPx()) shell.ui.expanded = true
                    }) { change, amount ->
                    if (distance == Offset.Zero) horizontal = kotlin.math.abs(amount.x) > kotlin.math.abs(amount.y)
                    change.consume()
                    distance += amount
                    if (horizontal) {
                        val available = (if (distance.x < 0f) state.next else state.previous) >= 0
                        val limit = (if (available) 28.dp else 9.dp).toPx()
                        displacement = limit * kotlin.math.tanh(distance.x / (if (available) 82.dp else 100.dp).toPx())
                    }
                }
            } finally { displacement = 0f }
        }.graphicsLayer { translationX = translation }
        .clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable { shell.ui.expanded = true }.padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Crossfade(item, Modifier.size(44.dp), animationSpec = tween(180), label = "迷你封面") {
                    MoonArt(it, Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f)) {
                    Crossfade(item.title, animationSpec = tween(160), label = "迷你标题") {
                        NameText(it, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Label(state.error ?: authorOf(item)?.name ?: "展开播放器")
                }
            }
            FavoriteButton(shell, item)
            PlayButton(shell)
            Glyph(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列") { shell.panel(Panel.Queue) }
        }
        if (!shell.ui.expanded) Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp)) { ThinProgress(state, colors.primary) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeekBar(state: PlaybackState, player: Player, onScrub: (Boolean) -> Unit = {}) {
    val (pos, total, buffered) = position(state)
    var scrub by remember(state.path) { mutableStateOf<Float?>(null) }
    var remaining by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(scrub != null) { onScrub(scrub != null) }
    val shown = scrub?.toLong() ?: pos
    val focus by animateFloatAsState(if (scrub != null) 1f else 0f, tween(120), label = "拖动进度")
    Column {
        val interaction = remember(state.path) { androidx.compose.foundation.interaction.MutableInteractionSource() }
        LaunchedEffect(interaction) {
            interaction.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Cancel) scrub = null }
        }
        val slider = remember(state.path, total) {
            SliderState(0f, 0, 0f..total.coerceAtLeast(1).toFloat())
        }
        slider.value = shown.coerceIn(0L, total.coerceAtLeast(0L)).toFloat()
        Slider(state = slider, interactionSource = interaction, thumb = {
            Box(Modifier.size(16.dp).graphicsLayer { scaleX = .75f + .25f * focus; scaleY = scaleX }.clip(CircleShape)
                .background(if (state.seekable && total > 0) colors.primary else colors.outlineVariant))
        }, track = {
            Box(Modifier.fillMaxWidth().height(6.dp).graphicsLayer { scaleY = (2f + focus) / 3f }
                .clip(CircleShape).background(colors.outlineVariant)) {
                if (total > 0) Box(Modifier.fillMaxHeight().fillMaxWidth((buffered.toFloat() / total).coerceIn(0f, 1f))
                    .background(colors.primary.copy(alpha = .28f)))
                if (total > 0) Box(Modifier.fillMaxHeight().fillMaxWidth((shown.toFloat() / total).coerceIn(0f, 1f))
                    .background(colors.primary))
            }
        },
            enabled = total > 0 && state.seekable, onValueChange = { scrub = it },
            onValueChangeFinished = {
                if (player.currentMediaItem?.mediaId == state.path) scrub?.let { player.seekTo(it.toLong()) }
                scrub = null
            })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label(clock(shown))
            Label(when { total <= 0 -> "--:--"; remaining -> "−" + clock((total - shown).coerceAtLeast(0)); else -> clock(total) },
                Modifier.clickable { remaining = !remaining })
        }
    }
}

@Composable
internal fun FullPlayer(shell: Shell, item: MediaEntry, progress: State<Float>, dragFraction: MutableFloatState,
    audioOnly: Boolean, detached: Boolean, setAudioOnly: (Boolean) -> Unit) {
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
    val activity = androidx.activity.compose.LocalActivity.current as dev.asmrmoon.MainActivity
    var loading by remember(state.path) { mutableStateOf(false) }
    LaunchedEffect(state.loading) { if (state.loading) delay(300); loading = state.loading }
    fun close() { shell.ui.expanded = false }

    val density = LocalDensity.current.density
    val scroll = rememberScrollState()
    fun settle(velocity: Float) {
        if (shouldDismissPlayer(drag / density, velocity / density)) close() else drag = 0f
    }
    // 内容可滚动时，先回到顶部，再把剩余的下拉距离交给播放器。
    val handoff = remember(scroll, density) {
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
    BoxWithConstraints(Modifier.fillMaxSize().onSizeChanged { height = it.height.coerceAtLeast(1) }
        .draggable(rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
            Orientation.Vertical, onDragStopped = { settle(it) })
        .nestedScroll(handoff)
        .graphicsLayer {
            translationY = size.height * (1f - openness) + offset * openness
        }
        .padding(horizontal = 5.dp, vertical = 4.dp)
        .pageSurface(player = true) { 1f - openness + offset / (320f * density) }
        .background(Brush.verticalGradient(listOf(colors.primary.copy(alpha = .14f), Color.Transparent)))
    ) {
        val landscape = maxWidth > maxHeight && maxWidth >= 600.dp
        val artSize = minOf(400.dp, maxWidth - 56.dp, (maxHeight - if (video && state.videoReady) 435.dp else 378.dp).coerceAtLeast(148.dp))
        val showVideo = video && !audioOnly && (state.videoReady || state.loading || state.error != null || player.playbackState == Player.STATE_IDLE)
        val videoHeight = ((maxWidth - 44.dp) / state.aspect.coerceIn(.4f, 3f))
            .coerceIn(150.dp, (maxHeight * .46f).coerceAtLeast(150.dp))
        val frame: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier.clip(RoundedCornerShape(22.dp)), contentAlignment = Alignment.Center) {
                if (showVideo && !detached) {
                    VideoStage(shell, activity, Modifier.fillMaxSize(), fullscreen = false)
                } else if (!detached) DiscCover(item, state.playing && !state.loading, Modifier.fillMaxSize())
                androidx.compose.animation.AnimatedVisibility(loading && !showVideo, enter = androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.fadeOut()) {
                    Surface(shape = CircleShape, color = Color.Black.copy(alpha = .6f)) {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), color = Color.White, strokeWidth = 2.dp)
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Glyph(Icons.Rounded.KeyboardArrowDown, "收起播放器", action = ::close)
                SegmentedPicker(listOf("作品详情", "正在播放"), shell.ui.playerTabs.currentPage, shell.ui.selectPlayerTab)
                ResourceMenu(shell, item, state.queue.mapNotNull(::media), player = true)
            }
            HorizontalPager(shell.ui.playerTabs, Modifier.weight(1f).fillMaxWidth()) { page ->
                if (page == 0) {
                    key(item.path) {
                        DetailContent(item, shell, shell::folder, comments = { shell.ui.discussion = item.path })
                    }
                } else Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    if (landscape) frame(Modifier.weight(1f).padding(end = 12.dp).aspectRatio(if (showVideo) state.aspect.coerceIn(.4f, 3f) else 1f))
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(horizontal = 6.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!landscape) frame(if (showVideo) Modifier.fillMaxWidth().height(videoHeight) else Modifier.size(artSize))
                        if (video && (state.videoReady && state.audioAvailable || audioOnly)) VideoToggle(audioOnly) { setAudioOnly(!audioOnly) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                NameText(item.title, Modifier.clickable { shell.ui.selectPlayerTab(0) },
                                    fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                                if (author != null) Text(author.name + " ›", Modifier.clickable { shell.folder(author) }.padding(vertical = 6.dp),
                                    color = colors.onSurfaceVariant)
                            }
                            FavoriteButton(shell, item)
                        }
                        state.error?.let { Text(it, color = colors.error) }
                        if (!detached) SeekBar(state, player)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Glyph(Icons.Rounded.SkipPrevious, "上一首", state.previous >= 0) { shell.vm.player.jump(state.previous) }
                            if (state.seekable && player.duration > 0) TextButton(modifier = Modifier.width(48.dp), contentPadding = PaddingValues(0.dp), onClick = {
                                player.seekTo((player.currentPosition - 15000).coerceAtLeast(0))
                            }) { Text("−15") }
                            PlayButton(shell, true)
                            if (state.seekable && player.duration > 0) TextButton(modifier = Modifier.width(48.dp), contentPadding = PaddingValues(0.dp), onClick = {
                                player.seekTo((player.currentPosition + 15000).coerceAtMost(player.duration.coerceAtLeast(0)))
                            }) { Text("+15") }
                            Glyph(Icons.Rounded.SkipNext, "下一首", state.next >= 0) { shell.vm.player.jump(state.next) }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Tool(options.mode.icon, options.mode.title) { shell.vm.player.cycleMode() }
                            Tool(Icons.Rounded.Speed, speedLabel(options.speed)) { shell.panel(Panel.Speed) }
                            Tool(Icons.Rounded.Bedtime, timerLabel(timer), timer != SleepTimer.Off) { shell.panel(Panel.Timer) }
                            Tool(Icons.AutoMirrored.Rounded.QueueMusic, "队列") { shell.panel(Panel.Queue) }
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
private fun RowScope.Tool(icon: ImageVector, name: String, active: Boolean = false, action: () -> Unit) {
    val color = if (active) colors.secondary else colors.onSurfaceVariant
    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClick = action)
        .heightIn(min = 48.dp).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Crossfade(icon, animationSpec = tween(140), label = "工具状态") { Icon(it, null, tint = color) }
        Text(name, color = color, fontSize = 12.sp)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoSurface(player: Player, modifier: Modifier, crop: Boolean = false, playing: Boolean) {
    AndroidView(factory = { PlayerView(it).apply { useController = false; isFocusable = false } },
        update = {
            it.resizeMode = if (crop) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            it.keepScreenOn = playing
            it.player = player
        }, onRelease = { it.keepScreenOn = false; it.player = null }, modifier = modifier)
}
