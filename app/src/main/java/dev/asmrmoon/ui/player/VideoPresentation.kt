package dev.asmrmoon.ui.player

import android.content.pm.ActivityInfo
import android.graphics.Rect
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import dev.asmrmoon.MainActivity
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.components.Cover
import dev.asmrmoon.ui.components.MoonArt
import dev.asmrmoon.ui.navigation.Shell
import dev.asmrmoon.ui.navigation.ShellState
import kotlin.math.roundToInt

/** 提供系统进入小窗动画的起始矩形。 */
internal fun Modifier.videoBounds(ui: ShellState) = onGloballyPositioned {
    val box = it.boundsInWindow()
    val rect = Rect(box.left.roundToInt(), box.top.roundToInt(), box.right.roundToInt(), box.bottom.roundToInt())
    if (!rect.isEmpty) ui.videoBounds = rect
}

/** 两种视频窗口共享播放会话，系统栏与方向由全屏层的生命周期管理。 */
@Composable
internal fun VideoTheatre(activity: MainActivity, shell: Shell, pip: Boolean) {
    DisposableEffect(activity, pip) {
        val old = activity.requestedOrientation
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        val behavior = bars.systemBarsBehavior
        if (!pip) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (!pip) {
                bars.show(WindowInsetsCompat.Type.systemBars())
                bars.systemBarsBehavior = behavior
                activity.requestedOrientation = old
            }
        }
    }
    BackHandler(!pip) { shell.ui.wideVideo = false }
    val player = shell.playback.controller ?: return
    if (pip) VideoSurface(player, Modifier.fillMaxSize().background(Color.Black), playing = shell.playback.playing)
    else VideoStage(shell, activity, Modifier.fillMaxSize(), fullscreen = true)
}

/** 小窗内自动切至音频时保留曲名与静态封面，系统媒体会话继续提供播放操作。 */
@Composable
internal fun AudioWindow(item: MediaEntry) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.BottomStart) {
        MoonArt(null, Modifier.matchParentSize())
        Text(item.title, Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .58f)).padding(8.dp),
            color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** 只在收听且窗口可见时旋转，暂停后从当前角度续转。 */
@Composable
internal fun DiscCover(item: MediaEntry, playing: Boolean, modifier: Modifier) {
    val angle = remember(item.path) { Animatable(0f) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(item.path, playing, lifecycle) {
        if (playing) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            if (coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f) return@repeatOnLifecycle
            while (true) {
                angle.animateTo(360f, tween(((360f - angle.value) * 100).toInt().coerceAtLeast(1), easing = LinearEasing))
                angle.snapTo(0f)
            }
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(1f).graphicsLayer { rotationZ = angle.value }.clip(CircleShape)) {
            MoonArt(null, Modifier.matchParentSize(), round = true)
            Cover(item, Modifier.matchParentSize())
        }
    }
}
