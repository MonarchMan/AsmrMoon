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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import dev.asmrmoon.ui.theme.LocalNight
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
import dev.asmrmoon.MoonActivity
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

/** 竖向和方形视频在手机上使用竖屏，横向视频允许左右横转。画幅尚未确定时保持现状。 */
internal fun fullscreenOrientation(aspect: Float?): Int? = when {
    aspect == null -> null
    aspect <= 1f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
}

/** 全屏和小窗共用播放会话，进入小窗或退出全屏时交还系统栏与原有方向。 */
@Composable
internal fun VideoTheatre(activity: MoonActivity, shell: Shell, pip: Boolean) {
    // 1、只在全屏层进入和退出时处理窗口，防止切换视频或清晰度时闪出系统栏。
    DisposableEffect(activity, pip) {
        val old = activity.requestedOrientation
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        val behavior = bars.systemBarsBehavior
        if (!pip) {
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
    // 2、等待真实画幅，连续播放跨方向的视频时原位调整。小窗的方向由系统控制。
    val orientation = fullscreenOrientation(shell.playback.videoAspect)
    LaunchedEffect(activity, pip, orientation) {
        if (!pip && orientation != null && activity.requestedOrientation != orientation) {
            activity.requestedOrientation = orientation
        }
    }
    BackHandler(!pip) { shell.ui.fullscreenVideo = false }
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
                angle.animateTo(360f, tween(((360f - angle.value) * 125).toInt().coerceAtLeast(1), easing = LinearEasing))
                angle.snapTo(0f)
            }
        }
    }
    val warm = !LocalNight.current
    Box(modifier, contentAlignment = Alignment.Center) {
        // 1、边框和中心轴固定在同一光源下，唱片沿用横竖屏共用的正方形区域。
        Box(Modifier.aspectRatio(1f).shadow(16.dp, CircleShape, clip = false)
            .recordRim(warm), contentAlignment = Alignment.Center) {
            // 2、旋转只作用于封面图层，音频复用落日山水，视频仅听时仍可见作品图。
            Box(Modifier.fillMaxSize(.86f).graphicsLayer {
                rotationZ = angle.value
                shape = CircleShape
                clip = true
            }) {
                MoonArt(null, Modifier.matchParentSize(), round = true)
                Cover(item, Modifier.matchParentSize())
            }
        }
    }
}

/** 按实际直径缓存唱片径向纹路和中心金属轴，光晕不参与点击或布局。 */
private fun Modifier.recordRim(warm: Boolean): Modifier = drawWithCache {
    val r = size.minDimension / 2f
    val black = Color(0xff12101d)
    val sheen = Color(0xff40384e)
    val rim = Brush.sweepGradient(listOf(black, sheen, black, Color(0xff252137), black, sheen, black))
    val shine = if (warm) Color(0x4affbb98) else Color(0x48be9cf5)
    val aura = Brush.radialGradient(.76f to shine, 1f to Color.Transparent, radius = r * 1.21f)
    val hub = Brush.linearGradient(listOf(Color(0xfffff9ed), Color(0xff9388a9)),
        start = size.center - Offset(r, r) * .05f,
        end = size.center + Offset(r, r) * .05f)
    val groove = Stroke(width = (r * .006f).coerceAtLeast(1f))
    val edge = Stroke(width = .7.dp.toPx())
    onDrawWithContent {
        drawCircle(aura, r * 1.21f)
        drawCircle(rim, r)
        repeat(8) { drawCircle(Color(0x88100e19), r * (.87f + it * .016f), style = groove) }
        drawCircle(Color(0x4cffffff), r - edge.width / 2f, style = edge)
        drawContent()
        drawCircle(Color(0x37ffffff), r * .86f, style = edge)
        drawCircle(Color(0x48ffffff), r * .085f)
        drawCircle(Color(0x330e0d19), r * .058f)
        drawCircle(hub, r * .05f)
    }
}
