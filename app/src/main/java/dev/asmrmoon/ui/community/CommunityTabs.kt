package dev.asmrmoon.ui.community

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.components.textPress
import dev.asmrmoon.ui.theme.colors

/** 两侧等宽，整格可点。社区设置不占用主标签，返回任一标签时恢复指示线。 */
@Composable
internal fun CommunityTabs(pager: PagerState, settings: Boolean, enabled: Boolean, unread: Int?, select: (Int) -> Unit) {
    val tint = colors.primary
    val widths = remember { List(2) { mutableIntStateOf(0) } }
    Row(Modifier.fillMaxWidth().selectableGroup().drawBehind {
        if (settings) return@drawBehind
        // 仅绘制阶段读取偏移。指示线跟随手指，往返拖动或取消时不另启计时动画。
        val position = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
        val slot = if (layoutDirection == LayoutDirection.Ltr) position else 1f - position
        val center = size.width * (.25f + .5f * slot)
        // 只测量标题本身，角标和热区不计入线宽。两端宽度随字号和字重重新测量。
        val width = lerp(widths[0].intValue.toFloat(), widths[1].intValue.toFloat(), position)
        if (width <= 0f) return@drawBehind
        val height = 3.dp.toPx()
        drawRoundRect(tint, Offset(center - width / 2, size.height - height),
            Size(width, height), CornerRadius(height / 2))
    }, verticalAlignment = Alignment.CenterVertically) {
        listOf("我的评论", "消息通知").forEachIndexed { index, label ->
            val chosen = !settings && pager.currentPage == index
            val source = rememberPress()
            val color by animateColorAsState(if (chosen) tint else colors.onSurfaceVariant,
                tween(160), label = "社区标签颜色")
            Box(Modifier.weight(1f).selectable(chosen, interactionSource = source, indication = null,
                enabled = enabled, role = Role.Tab) { select(index) }
                .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 10.dp).textPress(source),
                contentAlignment = Alignment.Center) {
                // 角标不参与标题测宽，未读数变化时两侧文字仍分别在各自中心。
                BadgedBox(badge = {
                    if (index == 1 && unread != null && unread > 0) {
                        Badge { Text(if (unread > 99) "99+" else unread.toString()) }
                    }
                }) {
                    Text(label, Modifier.onSizeChanged { widths[index].intValue = it.width },
                        color = color, style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
