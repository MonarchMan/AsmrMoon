package dev.asmrmoon.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 只改变按钮内部图形的大小和位置，触控范围由按钮自身决定。 */
internal data class GlyphStyle(val size: Dp, val x: Dp = 0.dp, val y: Dp = 0.dp)

/** 只约束纵向资源列表。网格、播放器主界面、设置菜单和正文沿用各自的排版。 */
internal object ResourceListStyle {
    val textPadding = 4.dp
    val cover = 44.dp
    val compactCover = 40.dp
    val rowHeight = rowHeightFor(cover)

    /** 预览封面缩小时同步收紧行高，保证相邻封面之间仍留 12 dp。 */
    fun rowHeightFor(coverSize: Dp) = coverSize + 12.dp

    val radius = 10.dp
    val placeholder = 27.dp
    val gap = 10.dp
    val groupInset = 12.dp
    val action = 20.dp

    // 两个 48 dp 热区各自不动，图形相向靠近，中心距由 48 dp 收到 36 dp。
    val button = GlyphStyle(action)
    val actionInset = 6.dp
    val favorite = button.copy(x = actionInset)
    val more = button.copy(x = -actionInset)
    // 根目录分组保留完整的 48 dp 点击范围，只将更多图形向外移，与顶栏排序图标对齐。
    val rootMenuOffset = 12.dp
    val directoryFavorite = favorite.copy(x = favorite.x + actionInset)
    // 图标组中心距右边界 42 dp。日期过宽时只向左扩展，避免末位被列表边缘裁掉。
    val directoryDateWidth = (48.dp - actionInset) * 2
    // 常规字号下日期借用按钮上缘的留白。大字号或只显示一个按钮时，日期独占一行。
    const val compactDateMaxScale = 1.3f
    val dateInset = 10.dp

    /** 20 dp 图形在按钮内原有 14 dp 顶部留白，调整后紧凑日期下留 6 dp，独立日期下留 10 dp。 */
    fun dated(icon: GlyphStyle, compact: Boolean) = icon.copy(y = if (compact) 2.dp else (-4).dp)

    /** 封面从 44 dp 缩为 40 dp 时，占位图形保持同一比例。 */
    fun placeholderSize(size: Dp) = placeholder * (size / cover)

    val title @Composable get() = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val caption @Composable get() = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp)
    val date @Composable get() = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.sp)
}
