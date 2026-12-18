package dev.asmrmoon.ui.player

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import dev.asmrmoon.MoonActivity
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
    var crop by rememberSaveable { mutableStateOf(false) }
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
    val pinned = exploring || scrub || speedMenu || queueMenu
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
    Box(modifier.background(Color.Black).videoBounds(shell.ui)) {
        VideoSurface(player, Modifier.matchParentSize(), crop = fullscreen && crop, playing = state.playing)
        // 暂停恢复时封面沿用视频的等比适应方式，竖向内容保留上下边缘，详情与全屏不再各自裁切。
        if (player.playbackState == Player.STATE_IDLE && !state.wantsPlay) {
            state.path?.let { path ->
                val item = shell.ui.thumbnail?.takeIf { it.path == path } ?: media(path)
                if (item != null) Cover(item, Modifier.matchParentSize(), ContentScale.Fit)
            }
        }
        Box(Modifier.matchParentSize().pointerInput(state.path, state.seekable) {
            detectTapGestures(onTap = { shown = !shown; interaction++ },
                onDoubleTap = { seek(it.x >= size.width / 2f) })
        }.semantics {
            onClick(if (shown) "隐藏视频控件" else "显示视频控件") { shown = !shown; interaction++; true }
        })
        MaterialTheme(colorScheme = videoColors) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                AnimatedVisibility(shown || pinned, enter = fadeIn(tween(140)), exit = fadeOut(tween(180))) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                        Color.Black.copy(alpha = .68f), Color.Transparent, Color.Black.copy(alpha = .72f))))) {
                        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().displayCutoutPadding()
                            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (fullscreen) {
                                Glyph(Icons.Rounded.FullscreenExit, "退出全屏") { shell.ui.fullscreenVideo = false }
                                Text(state.path.orEmpty().substringAfterLast('/'), Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Glyph(if (crop) Icons.Rounded.FitScreen else Icons.Rounded.CropFree,
                                    if (crop) "适应画面" else "铺满画面") { crop = !crop; interaction++ }
                            } else Spacer(Modifier.weight(1f))
                            if (state.videoReady && activity.supportsPip) Glyph(Icons.Rounded.PictureInPictureAlt, "小窗播放") {
                                if (!activity.enterVideoWindow(state.aspect, shell.ui.videoBounds)) {
                                    shell.ui.message("请在系统设置中允许画中画")
                                }
                            }
                            if (!fullscreen) Glyph(Icons.Rounded.Fullscreen, "全屏") { shell.ui.fullscreenVideo = true }
                        }
                        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (fullscreen && state.seekable) Glyph(Icons.Rounded.FastRewind, "快退15秒") { seek(false) }
                            FilledIconButton(shell::toggle, modifier = Modifier.size(if (fullscreen) 60.dp else 50.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = .62f),
                                    contentColor = Color.White)) {
                                Icon(toggleIcon, toggleLabel, Modifier.size(30.dp))
                            }
                            if (fullscreen && state.seekable) Glyph(Icons.Rounded.FastForward, "快进15秒") { seek(true) }
                        }
                        if (fullscreen) Column(Modifier.align(Alignment.BottomCenter).displayCutoutPadding()
                            .windowInsetsPadding(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))
                            .fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Column(Modifier.widthIn(max = 820.dp).padding(horizontal = 8.dp)) {
                                state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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
                                    Glyph(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列") { queueMenu = true }
                                    if (queueMenu) FullscreenQueue(shell) { queueMenu = false }
                                }
                            }
                        }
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
                if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center)
                    .size(if (fullscreen) 64.dp else 54.dp), color = Color.White, strokeWidth = 2.dp)
            }
        }
    }
}

/** 以队列按钮右下角为锚点向上展开。限制小窗高度，让列表独立滚动并保留视频画面。 */
@Composable
private fun FullscreenQueue(shell: Shell, close: () -> Unit) {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val width = with(density) { (size.width.toDp() - 32.dp).coerceIn(0.dp, 292.dp) }
    val height = with(density) { (size.height.toDp() * .64f).coerceAtMost(308.dp) }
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
