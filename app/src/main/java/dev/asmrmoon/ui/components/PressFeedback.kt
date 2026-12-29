package dev.asmrmoon.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 触控区和反馈图层可以分开。网格复用同一位置时，不能把旧作品的按压状态带给新作品。 */
@Composable
internal fun rememberPress(key: Any? = Unit) = remember(key) { MutableInteractionSource() }

/** 沿用原生点击的滚动判定、键盘焦点和读屏语义，反馈交由实际可见的子项绘制。 */
internal fun Modifier.pressClick(source: MutableInteractionSource, enabled: Boolean = true,
    onClickLabel: String? = null, role: Role? = null, onClick: () -> Unit) =
    clickable(interactionSource = source, indication = null, enabled = enabled,
        onClickLabel = onClickLabel, role = role, onClick = onClick)

/** 只观察原生交互事件，不额外拦截触摸。动画进度在绘制阶段读取。 */
@Composable
private fun pressProgress(source: InteractionSource, releaseMillis: Int = 160): State<Float> {
    val progress = remember(source) { Animatable(0f) }
    LaunchedEffect(source, releaseMillis) {
        var pressed = false
        var focused = false
        var hovered = false
        var motion: Job? = null
        source.interactions.collect { event ->
            // 1、焦点和悬停同样需要可见反馈。滚动取消与正常抬手分开处理。
            when (event) {
                is PressInteraction.Press -> pressed = true
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                is FocusInteraction.Focus -> focused = true
                is FocusInteraction.Unfocus -> focused = false
                is HoverInteraction.Enter -> hovered = true
                is HoverInteraction.Exit -> hovered = false
                else -> return@collect
            }
            val target = when {
                pressed -> 1f
                focused -> .8f
                hovered -> .45f
                else -> 0f
            }
            motion?.cancel()
            motion = launch {
                // 2、滚动容器内轻点时，按下与松开可能在同一帧送达。只给成功轻点补反馈。
                if (event is PressInteraction.Release && progress.value < .5f) {
                    progress.animateTo(.5f, tween(45))
                }
                progress.animateTo(target, tween(if (target > progress.value) 80 else releaseMillis))
            }
        }
    }
    return progress.asState()
}

/** 只缩放图像和它自己的边缘。暗色蒙层贴合图片轮廓，不覆盖标题、阴影或右上角菜单。 */
@Composable
internal fun Modifier.artworkPress(source: InteractionSource, shape: Shape = RoundedCornerShape(12.dp)): Modifier {
    val amount by pressProgress(source)
    val shrink = if (shape == CircleShape) .05f else .04f
    return graphicsLayer {
        scaleX = 1f - shrink * amount
        scaleY = scaleX
    }.drawWithContent {
        drawContent()
        if (amount > 0f) drawOutline(shape.createOutline(size, layoutDirection, this),
            Color.Black, alpha = .07f * amount)
    }
}

/** 图标在绘制层同步缩放与淡化，保留键盘焦点和滚动取消时的反馈。 */
@Composable
internal fun Modifier.iconPress(source: InteractionSource): Modifier {
    val amount by pressProgress(source, releaseMillis = 150)
    return graphicsLayer {
        scaleX = 1f - .12f * amount
        scaleY = scaleX
        alpha = 1f - .20f * amount
    }
}

/** 独立卡片连同底板一起轻压，热区保留原大小。 */
@Composable
internal fun Modifier.cardPress(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = rememberPress()
    val amount by pressProgress(source)
    return pressClick(source, enabled, onClick = onClick).graphicsLayer {
        scaleX = 1f - .015f * amount
        scaleY = scaleX
    }
}

/** 只用于无分组底板的列表行。单选、开关等保留各自的原生角色和按压反馈。 */
internal fun Modifier.rowContour() = clip(RoundedCornerShape(14.dp))

/** 普通列表行沿用原生底色反馈，边缘跟随行圆角。已分组的行沿用分组轮廓。 */
internal fun Modifier.rowPress(enabled: Boolean = true, onClickLabel: String? = null, onClick: () -> Unit) =
    rowContour().clickable(enabled = enabled, onClickLabel = onClickLabel, onClick = onClick)

/** 文字可以和整段共用触控区，只改变可操作文字的透明度。 */
@Composable
internal fun Modifier.textPress(source: InteractionSource): Modifier {
    val amount by pressProgress(source)
    return graphicsLayer { alpha = 1f - .35f * amount }
}

/** 独立文字入口保留原有操作标签。 */
@Composable
internal fun Modifier.textAction(onClickLabel: String? = null, role: Role? = null, onClick: () -> Unit): Modifier {
    val source = rememberPress()
    return pressClick(source, onClickLabel = onClickLabel, role = role, onClick = onClick).textPress(source)
}
