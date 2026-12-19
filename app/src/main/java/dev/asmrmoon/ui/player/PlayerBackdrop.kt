package dev.asmrmoon.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.components.drawSunset
import dev.asmrmoon.ui.theme.LocalNight
import androidx.compose.ui.geometry.Offset
import kotlin.math.roundToInt

/** 只对静态山水层柔焦。唱片旋转、进度刷新和横向翻页共用底图，文字与视频保持清晰。 */
@Composable
internal fun PlayerBackdrop(modifier: Modifier) {
    val night = LocalNight.current
    Box(modifier.blur(7.dp).drawWithCache {
        // 1、按窗口大小缓存低分辨率山水。旧系统没有 RenderEffect，也能通过双线性放大柔化山脊。
        val scale = 6.dp.toPx()
        val width = (size.width / scale).roundToInt().coerceAtLeast(1)
        val height = (size.height / scale).roundToInt().coerceAtLeast(1)
        val sunset = ImageBitmap(width, height)
        CanvasDrawScope().draw(this, layoutDirection, Canvas(sunset), Size(width.toFloat(), height.toFloat())) {
            drawSunset()
        }
        // 2、状态栏与顶栏共用连续渐变，顶部压暗以衬托白色图标，向下逐渐显出落日光晕。
        val base = if (night) Color(0xff10111e) else Color(0xff211a32)
        val glow = if (night) Color(0xffbe9cf5) else Color(0xffffbb98)
        val veil = Brush.verticalGradient(0f to base.copy(alpha = .82f), .12f to base.copy(alpha = .60f),
            .30f to base.copy(alpha = .24f),
            .50f to base.copy(alpha = .70f), .72f to base.copy(alpha = .96f), 1f to base)
        val halo = Brush.radialGradient(listOf(glow.copy(alpha = .38f), glow.copy(alpha = 0f)),
            center = Offset(size.width * .78f, size.height * .24f), radius = size.minDimension * .78f)
        val bounds = IntSize(size.width.roundToInt(), size.height.roundToInt())
        onDrawBehind {
            drawImage(sunset, dstSize = bounds, filterQuality = FilterQuality.Low)
            drawRect(halo)
            drawRect(veil)
        }
    })
}
