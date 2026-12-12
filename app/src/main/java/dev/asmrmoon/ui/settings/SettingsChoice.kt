package dev.asmrmoon.ui.settings

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.asmrmoon.ui.components.MenuRow
import dev.asmrmoon.ui.components.MenuRowInset
import dev.asmrmoon.ui.theme.colors

/** 整行可点击，菜单始终与当前值的末端对齐，打开和收起均不改变列表高度。 */
@Composable
internal fun <T> SettingsChoice(
    icon: ImageVector, title: String, choices: List<T>, value: T, label: (T) -> String, select: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        MenuRow(icon, title, label(value)) { expanded = true }
        // 以当前值和箭头所在的内容区域为锚点，整行的不同点击位置共用同一个菜单。
        Box(Modifier.matchParentSize().padding(horizontal = MenuRowInset)) {
            ChoiceMenu(title, expanded, onDismiss = { expanded = false }) {
                choices.forEach { option ->
                    val chosen = option == value
                    DropdownMenuItem(
                        text = { Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp) },
                        leadingIcon = {
                            if (chosen) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = colors.primary)
                        },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { selected = chosen },
                        onClick = {
                            expanded = false
                            if (!chosen) select(option)
                        },
                    )
                }
            }
        }
    }
}

/** 缩放中心随菜单上下位置变化，退出动画结束后再撤下窗口。 */
@Composable
private fun ChoiceMenu(title: String, expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val transition = updateTransition(expanded, label = "设置选项")
    val progress by transition.animateFloat({ tween(if (targetState) 180 else 140) },
        label = "淡入与缩放") { if (it) 1f else 0f }
    if (!transition.currentState && !transition.targetState) return

    val density = LocalDensity.current
    val end = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else 0f
    val safe = WindowInsets.safeDrawing
    val margin = with(density) { 12.dp.roundToPx() }
    val top = safe.getTop(density) + margin
    val bottom = safe.getBottom(density) + margin
    val window = LocalWindowInfo.current.containerSize
    val maxHeight = with(density) { (window.height - top - bottom).coerceAtLeast(1).toDp() }
    val position = remember(top, bottom, margin) { ChoicePosition(top, bottom, margin) }

    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(end, if (position.above) 1f else 0f)
            scaleX = .94f + .06f * progress
            scaleY = scaleX
            alpha = progress
        }, color = colors.surface, shape = RoundedCornerShape(16.dp), shadowElevation = 6.dp) {
            Column(
                modifier = Modifier.widthIn(120.dp, 180.dp).width(IntrinsicSize.Max).heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()).padding(vertical = 6.dp).semantics { paneTitle = title },
                content = content,
            )
        }
    }
}

/** 优先从当前值下方向下展开。两边均放不下时选较宽裕的一侧，菜单限制在安全区域内。 */
private class ChoicePosition(val top: Int, val bottom: Int, val margin: Int) : PopupPositionProvider {
    var above by mutableStateOf(false)
        private set

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val (width, height) = popupContentSize
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - width else anchorBounds.left
        val belowSpace = windowSize.height - bottom - anchorBounds.bottom
        above = belowSpace < height && anchorBounds.top - top > belowSpace
        val y = if (above) anchorBounds.top - height else anchorBounds.bottom
        return IntOffset(
            x.coerceIn(margin, (windowSize.width - margin - width).coerceAtLeast(margin)),
            y.coerceIn(top, (windowSize.height - bottom - height).coerceAtLeast(top)),
        )
    }
}
