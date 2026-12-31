package dev.asmrmoon.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** 一级页共用同一明度范围，左上和右上的光色分别随页面变化。 */
internal enum class PageLight(val day: Color, val dayEdge: Color, val night: Color, val nightEdge: Color) {
    Listen(Color(0xffe6e1fa), Color(0xfffff0e4), Color(0xff28233f), Color(0xff49303f)),
    World(Color(0xffe2eafa), Color(0xffefebff), Color(0xff1e2b42), Color(0xff312c50)),
    Mine(Color(0xffe4ddfa), Color(0xffd7f1f9), Color(0xff2b2243), Color(0xff223846)),
}

/** 只在绘制阶段取首行偏移。按宽高缓存两层渐变，向下浏览时自然过渡到纯色底。 */
@Composable
internal fun Modifier.pageLight(page: PageLight, list: LazyListState): Modifier {
    val night = LocalNight.current
    val sky = animateColorAsState(if (night) page.night else page.day, tween(300), label = "页首光色")
    val edge = animateColorAsState(if (night) page.nightEdge else page.dayEdge, tween(300), label = "页首侧光")
    // 渐变画满窗口。正文原有的 19 dp 侧边距计入开孔避让，额外留出 7 dp 间隙。
    return drawWithCache {
        val h = 260.dp.toPx()
        val fade = 160.dp.toPx()
        val skyBrush = Brush.verticalGradient(
            0f to sky.value.copy(alpha = 0f), .13f to sky.value, 1f to sky.value.copy(alpha = 0f), endY = h,
        )
        val side = Brush.radialGradient(listOf(edge.value, edge.value.copy(alpha = 0f)),
            center = Offset(size.width * .94f, h * .46f), radius = h * .46f)
        onDrawBehind {
            val y = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else fade
            val intensity = .84f * (1f - y / fade).coerceIn(0f, 1f)
            if (intensity > 0f) {
                drawRect(skyBrush, size = Size(size.width, h), alpha = intensity)
                drawRect(side, size = Size(size.width, h), alpha = intensity * .76f)
            }
        }
    }.consumeWindowInsets(PaddingValues(horizontal = 12.dp))
        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
}

/** 选中和未读都混合到实际底板，避免透明层叠加后遮住文字。 */
@Composable
internal fun selectedSurface(base: Color = colors.background) =
    colors.primary.copy(alpha = if (base.luminance() < .2f) .14f else .09f).compositeOver(base)

/** 收藏和云端入口只为图标着色，错误提示仍独占错误色。 */
internal val roseTint @Composable get() =
    if (colors.background.luminance() < .2f) Color(0xffff9bb7) else Color(0xffce4e73)
internal val skyTint @Composable get() =
    if (colors.background.luminance() < .2f) Color(0xff94bfff) else Color(0xff4071bb)

/** 底部留白沿用导航渐变的末色。先绘制底色再避让手势区，渐变高度仍由迷你条和导航内容决定。 */
@Composable
internal fun Modifier.navigationSurface(bottomInset: WindowInsets): Modifier {
    val base = colors.background
    val bottom = if (LocalNight.current) Color(0xff171923) else Color(0xfffbfaff)
    return background(bottom).windowInsetsPadding(bottomInset)
        .background(Brush.verticalGradient(listOf(base, bottom, bottom)))
}

/** 仅在迷你条内部模拟磨砂和高光，确保列表滚动时无需采样下层画面。 */
@Composable
internal fun Modifier.miniSurface(playing: Boolean): Modifier {
    val night = LocalNight.current
    val body = if (night) Color(0xff292b3d) else Color(0xffeeedfa)
    val light = if (night) Color(0xff403956) else Color(0xffdfdaf6)
    val level = animateFloatAsState(if (playing) 1f else .65f, tween(280), label = "迷你条光晕")
    val shape = RoundedCornerShape(17.dp)
    return shadow(4.dp, shape, clip = false, ambientColor = Color(0x44272250), spotColor = Color(0x44272250))
        .clip(shape).background(body).drawWithCache {
            val halo = Brush.radialGradient(listOf(light, light.copy(alpha = 0f)),
                Offset(0f, size.height * .4f), size.width * .66f)
            onDrawBehind {
                drawRect(halo, alpha = level.value)
                drawLine(Color.White.copy(alpha = if (night) .10f else .64f), Offset.Zero,
                    Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
            }
        }
}
