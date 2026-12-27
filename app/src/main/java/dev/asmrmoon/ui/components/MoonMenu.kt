package dev.asmrmoon.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.ui.theme.nightColors

/** 单选项共用文字和勾选列。紧凑型用于数字和倍速，可在指定选项前分隔不同权限的入口。 */
@Composable
internal fun <T> ChoiceMenu(title: String, expanded: Boolean, choices: List<T>, value: T, label: (T) -> String,
    onDismiss: () -> Unit, compact: Boolean = false, video: Boolean = false, dividerBefore: T? = null,
    select: (T) -> Unit) {
    MoonMenu(title, expanded, onDismiss, video = video, minWidth = if (compact) 80.dp else 120.dp,
        maxWidth = if (compact) 144.dp else 200.dp, singleChoice = true) {
        choices.forEach { option ->
            if (dividerBefore != null && option == dividerBefore) {
                HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    color = colors.onSurface.copy(alpha = .10f))
            }
            ChoiceRow(label(option), option == value, compact) {
                if (expanded) {
                    onDismiss()
                    if (option != value) select(option)
                }
            }
        }
    }
}

/** 操作项保留系统菜单的触控高度、键盘导航和禁用状态，按压反馈限制在行内圆角。 */
@Composable
internal fun ActionItem(icon: ImageVector, label: String, enabled: Boolean = true,
    destructive: Boolean = false, action: () -> Unit) {
    val danger = enabled && destructive
    DropdownMenuItem(
        text = {
            Text(label, color = if (danger) colors.error else Color.Unspecified,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingIcon = { Icon(icon, null, tint = if (danger) colors.error else LocalContentColor.current) },
        modifier = Modifier.clip(RoundedCornerShape(12.dp)), enabled = enabled, onClick = action
    )
}

/** 预留勾选列，切换时文字不位移。只缩放绘制层，整行触控高度至少 48 dp。 */
@Composable
private fun ChoiceRow(label: String, chosen: Boolean, compact: Boolean, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .97f else 1f, tween(if (pressed) 65 else 130), label = "选项按压")
    val tint = colors.primary
    val dark = colors.surface.luminance() < .2f
    val fill by animateColorAsState(tint.copy(alpha = when {
        pressed -> if (dark) .22f else .14f
        chosen -> if (dark) .14f else .08f
        else -> 0f
    }), tween(100), label = "选项底色")
    val reveal = remember { BringIntoViewRequester() }
    // 横屏可用高度不足时，展开即露出当前值；滚动寻找其他选项时不强行拉回。
    LaunchedEffect(Unit) { if (chosen) reveal.bringIntoView() }
    Row(Modifier.fillMaxWidth().bringIntoViewRequester(reveal)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(RoundedCornerShape(12.dp)).background(fill)
        .selectable(chosen, interactionSource = source, indication = null, role = Role.RadioButton, onClick = click)
        .heightIn(min = 48.dp).padding(horizontal = if (compact) 8.dp else 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontSize = 15.sp,
            color = if (chosen) tint else colors.onSurface, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedVisibility(chosen, enter = scaleIn(spring(.65f, 950f), initialScale = .6f) + fadeIn(tween(85)),
                exit = fadeOut(tween(70))) {
                Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = tint)
            }
        }
    }
}

/** 锚点由调用方的 Box 提供。单选菜单和操作菜单共享底板、边界与开合动画，保留各自的交互语义。 */
@Composable
internal fun MoonMenu(title: String, expanded: Boolean, onDismiss: () -> Unit, video: Boolean = false,
    minWidth: Dp = 120.dp, maxWidth: Dp = 260.dp, singleChoice: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    // 列表每行都可能有更多按钮，只给正在显示或退场的菜单建立动画、测量安全区。
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = expanded
    if (!expanded && visible.isIdle) return
    val transition = rememberTransition(visible, label = "浮动菜单")
    val progress by transition.animateFloat({ tween(if (targetState) 200 else 150) },
        label = "淡入与缩放") { if (it) 1f else 0f }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing
    val margin = with(density) { 12.dp.roundToPx() }
    val insets = IntRect(safe.getLeft(density, direction) + margin, safe.getTop(density) + margin,
        safe.getRight(density, direction) + margin, safe.getBottom(density) + margin)
    val window = LocalWindowInfo.current.containerSize
    val position = remember(insets) { MenuPosition(insets) }
    val maxHeight = with(density) { (window.height - insets.top - insets.bottom).coerceAtLeast(1).toDp() }
    val width = with(density) { (window.width - insets.left - insets.right).coerceAtLeast(1).toDp() }.coerceAtMost(maxWidth)
    val palette = if (video) nightColors else colors
    val dark = palette.surface.luminance() < .2f
    val surface = if (video) palette.surface.copy(alpha = .84f)
        else palette.primary.copy(alpha = if (dark) .025f else .015f).compositeOver(palette.surface)
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(Modifier.graphicsLayer {
            transformOrigin = position.origin
            scaleX = .92f + .08f * progress
            scaleY = scaleX
            alpha = progress
        }, color = surface, contentColor = palette.onSurface, shape = RoundedCornerShape(20.dp),
            border = BorderStroke(.5.dp, palette.onSurface.copy(alpha = if (dark) .13f else .07f)),
            shadowElevation = 8.dp) {
            Column(Modifier.widthIn(minOf(minWidth, width), width).width(IntrinsicSize.Max)
                .heightIn(max = maxHeight).padding(6.dp).verticalScroll(rememberScrollState())
                .then(if (singleChoice) Modifier.selectableGroup() else Modifier)
                .semantics { paneTitle = title }, content = content)
        }
    }
}

/** 末端对齐，优先向下展开。避开系统栏、开孔与键盘，贴边后缩放原点仍指向触发位置。 */
internal class MenuPosition(private val insets: IntRect) : PopupPositionProvider {
    var origin by mutableStateOf(TransformOrigin.Center)
        private set

    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val (width, height) = popupContentSize
        val ltr = layoutDirection == LayoutDirection.Ltr
        val end = if (ltr) anchorBounds.right else anchorBounds.left
        val left = if (ltr) end - width else end
        val below = windowSize.height - insets.bottom - anchorBounds.bottom
        val above = below < height && anchorBounds.top - insets.top > below
        val top = if (above) anchorBounds.top - height else anchorBounds.bottom
        val x = left.coerceIn(insets.left, maxOf(insets.left, windowSize.width - insets.right - width))
        val y = top.coerceIn(insets.top, maxOf(insets.top, windowSize.height - insets.bottom - height))
        origin = TransformOrigin(((end - x).toFloat() / width.coerceAtLeast(1)).coerceIn(0f, 1f), if (above) 1f else 0f)
        return IntOffset(x, y)
    }
}
