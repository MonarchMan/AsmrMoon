package dev.asmrmoon.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.theme.PlayerTheme

/** 音频转场共用播放器开合进度。两端按各自页面内部坐标测量，排除页面本身的位移与景深。 */
internal class CoverMotion(val progress: () -> Float) {
    var miniRoot by mutableStateOf<LayoutCoordinates?>(null)
    var playerRoot by mutableStateOf<LayoutCoordinates?>(null)
    var start by mutableStateOf<Rect?>(null)
    var end by mutableStateOf<Rect?>(null)
    val moving by derivedStateOf { start != null && end != null && progress() > 0f && progress() < 1f }
}

internal val LocalCoverMotion = staticCompositionLocalOf<CoverMotion?> { null }

/** 只隐藏绘制，仍保留两端布局和语义。某一端缺席时退化为整页过渡。 */
@Composable
internal fun Modifier.coverAnchor(mini: Boolean): Modifier {
    val motion = LocalCoverMotion.current ?: return this
    val root = (if (mini) motion.miniRoot else motion.playerRoot) ?: return this
    DisposableEffect(motion, root, mini) {
        onDispose { if (mini) motion.start = null else motion.end = null }
    }
    return onPlaced { coordinates ->
        if (root.isAttached && coordinates.isAttached) {
            val origin = root.localPositionOf(coordinates, Offset.Zero)
            val side = minOf(coordinates.size.width, coordinates.size.height).toFloat()
            val rect = Rect(origin.x, origin.y, origin.x + side, origin.y + side)
            if (mini) motion.start = rect else motion.end = rect
        }
    }.graphicsLayer { alpha = if (motion.moving) 0f else 1f }
}

/** 只在动画中绘制一次唱片，以图层缩放和位移跟随手势，不逐帧重排内容。 */
@Composable
internal fun MovingDisc(item: MediaEntry, motion: CoverMotion) {
    if (!motion.moving) return
    val start = motion.start ?: return
    val end = motion.end ?: return
    PlayerTheme {
        DiscCover(item, false, Modifier.size(320.dp).graphicsLayer {
            val t = motion.progress().coerceIn(0f, 1f)
            val target = lerp(start, end, t)
            val side = size.minDimension.coerceAtLeast(1f)
            scaleX = target.width / side
            scaleY = scaleX
            translationX = target.center.x - size.width / 2
            translationY = target.center.y - size.height / 2
        })
    }
}
