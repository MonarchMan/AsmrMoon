package dev.asmrmoon.ui.player

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import dev.asmrmoon.MoonActivity
import dev.asmrmoon.playback.ExternalSubtitles
import dev.asmrmoon.ui.components.FormDialog
import dev.asmrmoon.ui.components.Glyph
import androidx.compose.ui.layout.ContentScale
import dev.asmrmoon.ui.components.Cover
import dev.asmrmoon.util.media
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.theme.nightColors
import kotlinx.coroutines.delay

/** 详情与横竖全屏共用视频控制层。小窗只附着画面，由系统提供操作。 */
@Composable
internal fun VideoStage(shell: Shell, activity: MoonActivity, modifier: Modifier, fullscreen: Boolean) {
    val state = shell.playback
    val player = state.controller ?: return
    var shown by remember(state.path, fullscreen) { mutableStateOf(true) }
    var scrub by remember(state.path) { mutableStateOf(false) }
    var frame by rememberSaveable(state.path, fullscreen) { mutableStateOf(VideoFrame.FIT) }
    var locked by rememberSaveable(fullscreen) { mutableStateOf(false) }
    var boosting by remember(state.path, fullscreen) { mutableStateOf(false) }
    var boostSpeed by remember { mutableFloatStateOf(2f) }
    var skip by remember(state.path) { mutableStateOf<String?>(null) }
    var interaction by remember { mutableIntStateOf(0) }
    val manager = remember(activity) { activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }
    var exploring by remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { exploring = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    var speedMenu by remember(state.path, fullscreen) { mutableStateOf(false) }
    var queueMenu by remember(state.path, fullscreen) { mutableStateOf(false) }
    var ratioMenu by remember(state.path, fullscreen) { mutableStateOf(false) }
    var moreMenu by remember(state.path, fullscreen) { mutableStateOf(false) }
    val pinned = exploring || scrub || speedMenu || queueMenu || ratioMenu || moreMenu
    BackHandler(locked) { locked = false; shown = true; interaction++ }
    // 长按只对本次手势生效。释放、取消、切歌或退出视频层时全部走同一条恢复路径。
    if (boosting) DisposableEffect(player, state.path) {
        val saved = player.playbackParameters
        boostSpeed = (saved.speed * 2f).coerceIn(2f, 4f)
        player.setPlaybackSpeed(boostSpeed)
        onDispose {
            if (player.playbackParameters.speed == boostSpeed) player.playbackParameters = saved
        }
    }
    LaunchedEffect(state.wantsPlay, locked) {
        if (!state.wantsPlay || locked) boosting = false
    }
    val toggleIcon = when {
        state.error != null -> Icons.Rounded.Refresh
        state.wantsPlay -> Icons.Rounded.Pause
        else -> Icons.Rounded.PlayArrow
    }
    val toggleLabel = when {
        state.error != null -> "重试视频"
        state.wantsPlay -> "暂停视频"
        else -> "播放视频"
    }
    // 暂停或播放失败时提示一次，之后仍允许单击隐藏。缓冲变化不覆盖用户选择。
    LaunchedEffect(state.wantsPlay, state.error) {
        if (!state.wantsPlay || state.error != null) shown = true
    }
    LaunchedEffect(state.path, state.playing, pinned, shown, interaction) {
        if (state.playing && !pinned && shown) {
            delay(3200)
            shown = false
        }
    }
    LaunchedEffect(skip, interaction) { if (skip != null) { delay(750); skip = null } }
    fun seek(forward: Boolean) {
        if (!state.seekable) return
        val delta = if (forward) 15_000L else -15_000L
        player.seekTo((player.currentPosition + delta).coerceIn(0, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
        skip = if (forward) "+15 秒" else "−15 秒"
        interaction++
    }
    val videoColors = remember { darkColorScheme(primary = Color(0xffddd5ff), secondary = Color(0xff8cdbca), onSurfaceVariant = Color.White,
        outlineVariant = Color.White.copy(alpha = .28f)) }
    BoxWithConstraints(modifier.background(Color.Black).videoBounds(shell.ui)) {
        // 1、使用实际底栏高度，包括系统手势区、倍速和错误提示。通常仍居中，空间不足才向上避让。
        val density = LocalDensity.current
        val controls = (shown || pinned) && !locked && !boosting
        val active by shell.vm.attachments.subtitles.collectAsStateWithLifecycle()
        val subtitles = active?.takeIf { it.video == state.path }
        var footerHeight by remember { mutableIntStateOf(0) }
        val footer = if (fullscreen) with(density) { footerHeight.toDp().coerceAtLeast(104.dp) } else 0.dp
        val captionSpace = if (subtitles != null) with(density) {
            MaterialTheme.typography.titleMedium.lineHeight.toDp() + 10.dp
        } else 0.dp
        val lift = if (fullscreen) fullscreenControlLift(maxHeight, footer + captionSpace) else 0.dp
        // 2、很窄的内嵌横向视频把两个角标分开，避免画中画与中间的播放键重叠。
        val splitActions = !fullscreen && maxWidth < 254.dp && maxHeight < 146.dp
        val ratio = frame.ratio
        val viewport = when {
            ratio != null -> Modifier.align(Alignment.Center).aspectRatio(ratio)
            frame == VideoFrame.NATIVE && player.videoSize.width > 0 -> {
                val size = player.videoSize
                val width = with(LocalDensity.current) { (size.width * size.pixelWidthHeightRatio).toDp() }
                Modifier.align(Alignment.Center).widthIn(max = width).aspectRatio(state.aspect)
            }
            else -> Modifier.matchParentSize()
        }
        VideoSurface(player, viewport, crop = frame == VideoFrame.ZOOM, playing = state.playing,
            fixedRatio = frame.ratio != null)
        // 暂停恢复时封面沿用视频的等比适应方式，竖向内容保留上下边缘，详情与全屏不再各自裁切。
        if (player.playbackState == Player.STATE_IDLE && !state.wantsPlay) {
            state.path?.let { path ->
                val item = shell.ui.thumbnail?.takeIf { it.path == path } ?: media(path)
                if (item != null) Cover(item, viewport, when {
                    frame == VideoFrame.ZOOM -> ContentScale.Crop
                    frame.ratio != null -> ContentScale.FillBounds
                    else -> ContentScale.Fit
                })
            }
        }
        if (subtitles != null) VideoSubtitles(subtitles, player, fullscreen,
            bottom = if (fullscreen && controls) footer + 4.dp else 14.dp)
        Box(Modifier.matchParentSize().pointerInput(player, state.path, state.seekable, locked) {
            detectTapGestures(onTap = { shown = !shown; interaction++ },
                onDoubleTap = if (locked) null else { point -> seek(point.x >= size.width / 2f) },
                onLongPress = if (locked) null else { _ ->
                    if (player.isPlaying && player.playbackParameters.speed < 4f) boosting = true
                },
                onPress = {
                    try { tryAwaitRelease() } finally { boosting = false }
                })
        }.semantics {
            onClick(if (shown) "隐藏视频控件" else "显示视频控件") { shown = !shown; interaction++; true }
        })
        MaterialTheme(colorScheme = videoColors) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                if (!locked) AnimatedVisibility((shown || pinned) && !boosting,
                    enter = fadeIn(tween(140)), exit = fadeOut(tween(180))) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                        Color.Black.copy(alpha = .68f), Color.Transparent, Color.Black.copy(alpha = .72f))))) {
                        // 内嵌视频的操作位于分栏中线，外层已处理避让；全屏才直接使用窗口开孔。
                        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            .then(if (fullscreen) Modifier.displayCutoutPadding() else Modifier)
                            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (fullscreen) {
                                Glyph(Icons.Rounded.FullscreenExit, "退出全屏") { shell.ui.fullscreenVideo = false }
                                Text(state.path.orEmpty().substringAfterLast('/'), Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Glyph(Icons.Rounded.LockOpen, "锁定画面") {
                                    locked = true
                                    shown = true
                                    interaction++
                                }
                                Box {
                                    Glyph(Icons.Rounded.AspectRatio, "画面比例") { ratioMenu = true }
                                    DropdownMenu(ratioMenu, onDismissRequest = { ratioMenu = false }) {
                                        VideoFrame.entries.forEach { choice ->
                                            val active = frame == choice
                                            DropdownMenuItem(text = { Text(choice.label) },
                                                trailingIcon = { if (active) Icon(Icons.Rounded.Check, null) },
                                                modifier = Modifier.semantics { selected = active },
                                                onClick = { frame = choice; ratioMenu = false; interaction++ })
                                        }
                                    }
                                }
                            } else if (!splitActions) Spacer(Modifier.weight(1f))
                            if (state.videoReady && activity.supportsPip) Glyph(Icons.Rounded.PictureInPictureAlt, "小窗播放") {
                                if (!activity.enterVideoWindow(state.aspect, shell.ui.videoBounds)) {
                                    shell.ui.message("请在系统设置中允许画中画")
                                }
                            }
                            if (splitActions) Spacer(Modifier.weight(1f))
                            if (!fullscreen) Glyph(Icons.Rounded.Fullscreen, "全屏") { shell.ui.fullscreenVideo = true }
                            else VideoOptions(shell, activity, moreMenu) { moreMenu = it }
                        }
                        Row(Modifier.align(Alignment.Center).offset(y = -lift), horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (fullscreen && state.seekable) Glyph(Icons.Rounded.FastRewind, "快退15秒") { seek(false) }
                            FilledIconButton(shell::toggle, modifier = Modifier.size(if (fullscreen) 60.dp else 50.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = .62f),
                                    contentColor = Color.White)) {
                                Icon(toggleIcon, toggleLabel, Modifier.size(30.dp))
                            }
                            if (fullscreen && state.seekable) Glyph(Icons.Rounded.FastForward, "快进15秒") { seek(true) }
                        }
                        if (fullscreen) Column(Modifier.align(Alignment.BottomCenter).onSizeChanged { footerHeight = it.height }
                            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                            .windowInsetsPadding(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))
                            .fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Column(Modifier.widthIn(max = 820.dp).padding(horizontal = 8.dp)) {
                                state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                SeekBar(state, player, inlineTime = true) { scrub = it }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Glyph(toggleIcon, toggleLabel, action = shell::toggle)
                                Glyph(Icons.Rounded.SkipNext, "下一个", state.next >= 0) {
                                    interaction++
                                    shell.vm.player.jump(state.next)
                                }
                                Spacer(Modifier.weight(1f))
                                FullscreenSpeed(shell, speedMenu) { speedMenu = it }
                                Box {
                                    Glyph(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列") { queueMenu = !queueMenu }
                                    if (queueMenu) FullscreenQueue(shell) { queueMenu = false }
                                }
                            }
                        }
                    }
                }
                if (locked && (shown || exploring)) {
                    Surface(Modifier.align(Alignment.CenterStart).displayCutoutPadding().padding(start = 12.dp),
                        shape = CircleShape, color = Color.Black.copy(alpha = .62f), contentColor = Color.White) {
                        Glyph(Icons.Rounded.Lock, "解除锁定") { locked = false; shown = true; interaction++ }
                    }
                }
                if (boosting) {
                    Surface(Modifier.align(Alignment.TopCenter).displayCutoutPadding().padding(top = 16.dp),
                        shape = CircleShape, color = Color.Black.copy(alpha = .72f), contentColor = Color.White) {
                        Text(speedLabel(boostSpeed) + " 快进中", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                }
                skip?.let {
                    Surface(Modifier.align(if (it.startsWith("+")) Alignment.CenterEnd else Alignment.CenterStart)
                        .padding(horizontal = 12.dp), shape = CircleShape, color = Color.Black.copy(alpha = .72f)) {
                        Text(it, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White)
                    }
                }
                var buffering by remember(state.path) { mutableStateOf(false) }
                LaunchedEffect(state.loading) { if (state.loading) delay(300); buffering = state.loading }
                if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center).offset(y = if (controls) -lift else 0.dp)
                    .size(if (fullscreen) 64.dp else 54.dp), color = Color.White, strokeWidth = 2.dp)
            }
        }
    }
}

/** 画面比例只影响当前全屏视频，切歌和画中画继续按实际媒体尺寸决定方向。 */
private enum class VideoFrame(val label: String, val ratio: Float? = null) {
    FIT("适应画面"), NATIVE("原始尺寸"), ZOOM("铺满画面"), WIDE("16:9", 16f / 9), CLASSIC("4:3", 4f / 3),
}

/** 只在视频层可见且已选字幕时采样。手动进度跳转和倍速直接跟随同一播放器。 */
@Composable
private fun BoxScope.VideoSubtitles(track: ExternalSubtitles, player: Player, fullscreen: Boolean, bottom: Dp) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var line by remember(track) { mutableStateOf("") }
    LaunchedEffect(track, player, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                line = track.textAt(player.currentPosition)
                delay(100)
            }
        }
    }
    if (line.isNotBlank()) Text(line, Modifier.align(Alignment.BottomCenter)
        .then(if (fullscreen) Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)) else Modifier)
        .padding(horizontal = 12.dp).padding(bottom = bottom)
        .background(Color.Black.copy(alpha = .68f), RoundedCornerShape(6.dp))
        .padding(horizontal = 8.dp, vertical = 3.dp), color = Color.White,
        style = if (fullscreen) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** 连播、字幕和启动外部播放器共用一个锚点，不占用底部进度区。 */
@Composable
private fun VideoOptions(shell: Shell, activity: MoonActivity, expanded: Boolean, change: (Boolean) -> Unit) {
    val player = shell.vm.player
    val autoNext by player.videoAutoNext.collectAsStateWithLifecycle()
    val path = shell.playback.path
    var confirm by remember(path) { mutableStateOf(false) }
    var subtitles by remember(path) { mutableStateOf(false) }
    fun close() { confirm = false; subtitles = false; change(false) }
    if (subtitles && path != null) dev.asmrmoon.ui.detail.SubtitleDialog(shell, path, ::close)
    if (confirm && path != null) {
        FormDialog(onDismissRequest = ::close,
            title = { Text("用其他播放器打开？") },
            text = { Text("将向你选择的应用提供本地文件读取权限或临时播放地址。请只使用可信播放器。") },
            confirmButton = {
                TextButton({
                    close()
                    player.openExternal(activity, path) { shell.ui.message(it) }
                }) { Text("继续") }
            },
            dismissButton = { TextButton(::close) { Text("取消") } })
    }
    Box {
        Glyph(Icons.Rounded.MoreHoriz, "更多播放选项") { change(true) }
        DropdownMenu(expanded && !confirm && !subtitles, onDismissRequest = { change(false) }) {
            DropdownMenuItem(text = { Text("自动连播") },
                trailingIcon = { if (autoNext) Icon(Icons.Rounded.Check, null) },
                modifier = Modifier.semantics { selected = autoNext },
                onClick = { player.setVideoAutoNext(!autoNext); change(false) })
            if (path?.startsWith('/') == true) DropdownMenuItem(text = { Text("字幕") },
                trailingIcon = { Icon(Icons.Rounded.Subtitles, null) }, onClick = { subtitles = true })
            DropdownMenuItem(text = { Text("用其他播放器打开") }, enabled = path != null,
                trailingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                onClick = { confirm = true })
        }
    }
}

/** 以队列按钮右下角为锚点向上展开。限制小窗高度，让列表独立滚动并保留视频画面。 */
@Composable
private fun FullscreenQueue(shell: Shell, close: () -> Unit) {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val width = with(density) { (size.width.toDp() - 32.dp).coerceIn(0.dp, 292.dp) }
    val cutout = WindowInsets.displayCutout
    val bottom = maxOf(cutout.getBottom(density), WindowInsets.mandatorySystemGestures.getBottom(density))
    val height = with(density) { fullscreenQueueHeight(size.height.toDp(), cutout.getTop(density).toDp(), bottom.toDp()) }
    Popup(alignment = Alignment.BottomEnd, offset = IntOffset(0, with(density) { -52.dp.roundToPx() }),
        onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        Surface(Modifier.width(width).heightIn(max = height), shape = RoundedCornerShape(18.dp),
            color = nightColors.surface.copy(alpha = .65f), contentColor = Color.White, shadowElevation = 8.dp,
            border = BorderStroke(1.dp, Color.White.copy(alpha = .12f))) {
            Column(Modifier.padding(horizontal = 6.dp).padding(bottom = 6.dp)) {
                QueueContent(shell, compact = true, close = close)
            }
        }
    }
}

/** 倍速菜单锚定在当前数值上，展开时由控制层暂停自动隐藏计时。 */
@Composable
private fun FullscreenSpeed(shell: Shell, expanded: Boolean, onExpanded: (Boolean) -> Unit) {
    val options by shell.vm.player.options.collectAsStateWithLifecycle()
    Box {
        TextButton(onClick = { onExpanded(true) }, modifier = Modifier.semantics {
            contentDescription = "播放倍速"
        }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
            Text(speedLabel(options.speed), maxLines = 1)
        }
        DropdownMenu(expanded, onDismissRequest = { onExpanded(false) }) {
            playbackSpeeds.forEach { speed ->
                val current = speed == options.speed
                DropdownMenuItem(text = { Text(speedLabel(speed)) },
                    modifier = Modifier.semantics { selected = current },
                    trailingIcon = { if (current) Icon(Icons.Rounded.Check, null) },
                    onClick = {
                        onExpanded(false)
                        if (!current) shell.vm.player.configure(options.copy(speed = speed))
                    })
            }
        }
    }
}
