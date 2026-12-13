package dev.asmrmoon.ui.player

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import dev.asmrmoon.MoonActivity
import dev.asmrmoon.ui.components.Glyph
import androidx.compose.ui.layout.ContentScale
import dev.asmrmoon.ui.components.Cover
import dev.asmrmoon.util.media
import dev.asmrmoon.ui.navigation.Shell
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
    val pinned = !state.playing || exploring || scrub
    LaunchedEffect(state.path, pinned, shown, interaction) {
        if (pinned) shown = true else if (shown) { delay(3200); shown = false }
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
                                if (!activity.enterVideoWindow()) shell.ui.message("请在系统设置中允许画中画")
                            }
                            if (!fullscreen) Glyph(Icons.Rounded.Fullscreen, "全屏") { shell.ui.fullscreenVideo = true }
                        }
                        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (fullscreen && state.seekable) Glyph(Icons.Rounded.FastRewind, "快退15秒") { seek(false) }
                            FilledIconButton(shell::toggle, modifier = Modifier.size(if (fullscreen) 60.dp else 50.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = .62f),
                                    contentColor = Color.White)) {
                                Icon(when { state.error != null -> Icons.Rounded.Refresh; state.wantsPlay -> Icons.Rounded.Pause
                                    else -> Icons.Rounded.PlayArrow }, when { state.error != null -> "重试视频"; state.wantsPlay -> "暂停视频"
                                    else -> "播放视频" }, Modifier.size(30.dp))
                            }
                            if (fullscreen && state.seekable) Glyph(Icons.Rounded.FastForward, "快进15秒") { seek(true) }
                        }
                        if (fullscreen) Column(Modifier.align(Alignment.BottomCenter).displayCutoutPadding()
                            .windowInsetsPadding(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))
                            .widthIn(max = 820.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                            state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            SeekBar(state, player) { scrub = it }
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
