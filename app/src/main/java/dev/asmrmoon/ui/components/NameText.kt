package dev.asmrmoon.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** 仅截断的名称响应长按。短按和滚动继续由外层资源项处理。 */
@Composable
internal fun NameText(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified, lineHeight: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null, textAlign: TextAlign? = null,
    dragging: Boolean = false,
    maxLines: Int = 1,
) {
    var clipped by remember(text) { mutableStateOf(false) }
    var shown by remember(text) { mutableStateOf(false) }
    Box(modifier, contentAlignment = if (textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart) {
        Text(text, Modifier.pointerInput(text, clipped, dragging) {
            if (!clipped || dragging) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                try {
                    shown = true
                    // 消费松手事件，避免同时播放、打开目录或跳转详情。
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                } finally {
                    shown = false
                }
            }
        }, color = color, fontSize = fontSize, lineHeight = lineHeight, fontWeight = fontWeight,
            textAlign = textAlign, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { clipped = it.hasVisualOverflow })
        if (shown) Popup(popupPositionProvider = NamePosition,
            properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) {
            Surface(Modifier.padding(8.dp).widthIn(max = 320.dp), shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** 优先在手指上方展示，靠近屏幕顶端时改放在名称下方。 */
private object NamePosition : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.center.x - popupContentSize.width / 2
        val top = anchorBounds.top - popupContentSize.height
        val y = if (top >= 0) top else anchorBounds.bottom
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}
