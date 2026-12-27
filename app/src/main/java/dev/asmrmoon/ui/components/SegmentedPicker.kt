package dev.asmrmoon.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.theme.colors

/** 共享外轨与滑动选中块。各选项等宽，视觉高度独立于触控区域。 */
@Composable
internal fun SegmentedPicker(labels: List<String>, selected: Int?, glass: Boolean = false,
    enabled: Boolean = true, onSelect: (Int) -> Unit) {
    if (labels.isEmpty()) return
    // 1、筛选项可随目录内容增减。数量变化时直接落在新槽位，避免旧滑块从外轨之外滑回。
    // 社区设置等辅助内容不属于任何主标签，保持两个入口都可点击。
    val current = selected?.coerceIn(labels.indices)
    val position by key(labels.size, current == null) {
        animateFloatAsState((current ?: 0).toFloat(), tween(200), label = "分段选中位置")
    }
    val track = if (glass) Color(0x50130f24) else colors.surfaceVariant
    val thumb = when {
        glass -> Color(0x32ffffff)
        track.luminance() < .2f -> colors.primary.copy(alpha = .20f).compositeOver(track)
        else -> colors.surface
    }
    Row(Modifier.width(IntrinsicSize.Max).selectableGroup().drawBehind {
        val inset = 4.dp.toPx()
        val gap = 3.dp.toPx()
        val height = size.height - 2 * inset
        val radius = CornerRadius(height / 2)
        drawRoundRect(track, Offset(0f, inset), Size(size.width, height), radius)
        if (current == null) return@drawBehind
        val stride = (size.width - 2 * gap) / labels.size
        val slot = if (layoutDirection == LayoutDirection.Rtl) labels.lastIndex - position else position
        drawRoundRect(thumb, Offset(gap + slot * stride, inset + gap), Size(stride, height - 2 * gap), radius)
    }.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { index, label ->
            // 2、整格处理触摸、键盘和读屏。按压只作用于文字，不在高于外轨的热区绘制波纹。
            val chosen = current == index
            val source = rememberPress(label)
            Box(Modifier.weight(1f)
                .selectable(chosen, interactionSource = source, indication = null, enabled = enabled, role = Role.Tab) {
                    if (!chosen) onSelect(index)
                }
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                val tint by animateColorAsState(when {
                    chosen -> colors.onSurface
                    glass -> Color(0xffeeebf9)
                    else -> colors.onSurfaceVariant
                }, tween(160), label = "分段文字颜色")
                Text(label, Modifier.textPress(source), style = MaterialTheme.typography.labelLarge,
                    color = tint, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}
