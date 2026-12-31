package dev.asmrmoon.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors

@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(19.dp)).background(colors.surface), content = content)
}

/** 分隔线从标题左侧开始，首尾不重复描边。 */
@Composable
internal fun GroupDivider() {
    HorizontalDivider(Modifier.padding(start = 58.dp, end = MenuRowInset), thickness = .5.dp,
        color = colors.onSurface.copy(alpha = .10f))
}

/** 虚拟列表仍逐条组合。只有分组首尾带圆角，分隔线与封面后的标题对齐。 */
@Composable
internal fun Modifier.resourceGroup(index: Int, count: Int, coverSize: Dp = ResourceListStyle.cover): Modifier {
    val top = if (index == 0) 19.dp else 0.dp
    val bottom = if (index == count - 1) 19.dp else 0.dp
    val rule = colors.onSurface.copy(alpha = .10f)
    return clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surface).drawBehind {
        if (index > 0) {
            val rtl = layoutDirection == LayoutDirection.Rtl
            val titleInset = ResourceListStyle.groupInset + coverSize + ResourceListStyle.gap
            val start = (if (rtl) 14.dp else titleInset).toPx()
            val end = (if (rtl) titleInset else 14.dp).toPx()
            drawLine(rule, Offset(start, 0f), Offset(size.width - end, 0f), .8.dp.toPx())
        }
    }
}
