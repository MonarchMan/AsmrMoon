package dev.asmrmoon.ui.navigation

import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import dev.asmrmoon.ui.theme.colors
import kotlinx.coroutines.CancellationException

internal const val PageMillis = 300

/** 全屏层不属于 NavHost。提交时保留最后的手势进度，取消时回到原位。 */
@Composable
internal fun LayerBackHandler(enabled: Boolean, progress: Animatable<Float, AnimationVector1D>, close: () -> Unit) {
    LaunchedEffect(enabled) { if (enabled) progress.snapTo(0f) }
    PredictiveBackHandler(enabled) { events ->
        try {
            events.collect { progress.snapTo(it.progress) }
            close()
        } catch (cancelled: CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { progress.snapTo(0f) }
            throw cancelled
        }
    }
}

/** 详情正文右滑只关闭当前详情。竖直滚动由正文处理，未越过阈值则回弹。 */
internal fun Modifier.detailSwipe(enabled: Boolean, drag: MutableFloatState, close: () -> Unit): Modifier = composed {
    val density = LocalDensity.current.density
    var width by remember { mutableIntStateOf(1) }
    this.onSizeChanged { width = it.width.coerceAtLeast(1) }
        .draggable(rememberDraggableState { delta ->
            drag.floatValue = (drag.floatValue + delta / width).coerceIn(0f, 1f)
        }, orientation = Orientation.Horizontal, enabled = enabled, onDragStopped = { speed ->
            val distance = drag.floatValue * width / density
            if (distance >= 64 || (distance >= 18 && speed > 600 * density)) close() else drag.floatValue = 0f
        })
}

/** 仅对下层内容施加景深。进度在绘制阶段读取，不逐帧重排列表。 */
internal fun Modifier.pageDepth(hideWhenCovered: Boolean = false, progress: () -> Float) = graphicsLayer {
    val depth = progress().coerceIn(0f, 1f)
    scaleX = 1f - .04f * depth
    scaleY = scaleX
    // 播放器或全屏页完全覆盖后，下层只保留状态，停止绘制和模糊。
    val covered = hideWhenCovered && depth == 1f
    alpha = if (covered) 0f else 1f
    val radius = if (covered) 0f else 12.dp.toPx() * depth
    renderEffect = if (Build.VERSION.SDK_INT >= 31 && radius >= .5f)
        BlurEffect(radius, radius, TileMode.Clamp) else null
}.drawWithContent {
    drawContent()
    val depth = progress().coerceIn(0f, 1f)
    if (depth > 0f) drawRect(Color.Black.copy(alpha = depth * if (Build.VERSION.SDK_INT >= 31) .14f else .21f))
}

/** 竖屏播放器贴顶时只保留下方圆角。下拉时上角随手势恢复，裁剪和描边始终共用轮廓。 */
private fun pageShape(player: Boolean, edge: Float): Shape {
    if (!player && edge == 0f) return RectangleShape
    val top = 24.dp * edge
    val bottom = if (player) 18.dp + 6.dp * edge else top
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** 前景始终为实色。竖屏播放器静止时保留两侧和底部的细描边与投影。 */
@Composable
internal fun Modifier.pageSurface(player: Boolean = false, distance: () -> Float): Modifier {
    val line = colors.onBackground.copy(alpha = .28f)
    return graphicsLayer {
        val edge = (distance() * 6f).coerceIn(0f, 1f)
        shape = pageShape(player, edge)
        clip = player || edge > 0f
        shadowElevation = if (player) (7.dp + 9.dp * edge).toPx() else 16.dp.toPx() * edge
    }.background(colors.background).drawWithContent {
        drawContent()
        val edge = (distance() * 6f).coerceIn(0f, 1f)
        if (player || edge > 0f) {
            val outline = pageShape(player, edge).createOutline(size, layoutDirection, this)
            val width = (if (player) 1.dp else 2.dp).toPx()
            // 顶边贴屏时隐藏描边，避免在透明状态栏最上方画出一条亮线。
            clipRect(top = if (player) width * (1f - edge) else 0f) {
                drawOutline(outline, line, alpha = if (player) .42f + .58f * edge else edge, style = Stroke(width))
            }
        }
    }
}

/** 同一条路由可对应多级目录。按栈条目识别上下层，让系统返回和预测返回使用同一动画时钟。 */
internal fun NavGraphBuilder.moonPage(
    nav: NavHostController, route: String, content: @Composable (NavBackStackEntry) -> Unit,
) {
    composable(route) { entry ->
        val navigator = remember(nav) { nav.navigatorProvider.getNavigator(ComposeNavigator::class.java) }
        val stack by navigator.backStack.collectAsState()
        val visible by nav.visibleEntries.collectAsState()
        // 普通返回时前景已出栈但仍在绘制。预测返回时前景仍在栈顶，取消时进度沿原路归零。
        val beneath = entry in stack && (entry != stack.lastOrNull() || visible.any { it !in stack })
        val distance by transition.animateFloat({ tween(PageMillis, easing = LinearOutSlowInEasing) },
            label = "页面层级") { if (it == EnterExitState.Visible) 0f else 1f }
        // 每层底板都延伸到开孔下方。一级页还要绘制渐变，由 pageLight 在绘制后避让。
        val inset = if (route == "root") Modifier
            else Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
        Box(Modifier.fillMaxSize().pageDepth { if (beneath) distance else 0f }
            .pageSurface { if (beneath) 0f else distance }.then(inset)) {
            content(entry)
        }
    }
}
