package dev.asmrmoon.ui.components

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors

/** 只格式化已有文件大小，列表滚动时不补发文件详情请求。 */
@Composable
internal fun resourceSize(bytes: Long?): String? =
    bytes?.let { Formatter.formatShortFileSize(LocalContext.current, it) }

/** 字段按阅读顺序排列，测量时独立决定保留顺序。 */
private enum class BylineField { NAME, TAGS, TIME, SIZE }

/**
 * 资源标题下只排一行。署名或路径保留单独的点击区域，点分隔符、时长和大小仍由整行处理。
 * 按实际文字宽度分配空间，避免大字号下截掉单位、把时间挤到下一行或留下多余的分隔点。
 */
@Composable
internal fun ResourceByline(name: String?, modifier: Modifier = Modifier, time: String? = null,
    size: String? = null, tags: String? = null, previewOnHold: Boolean = true) {
    // 作者目录中大部分文件只有大小，直接排版单个字段，省去多字段测量。
    if (name == null && tags == null && (time == null || size == null)) {
        (time ?: size)?.let { ResourceLabel(it) }
        return
    }
    val style = ResourceListStyle.caption
    val count = listOfNotNull(name, tags, time, size).size
    Layout(content = {
        if (name != null) NameText(name, modifier.layoutId(BylineField.NAME), color = colors.onSurfaceVariant,
            fontSize = style.fontSize, lineHeight = style.lineHeight, previewOnHold = previewOnHold)
        if (tags != null) NameText(tags, Modifier.layoutId(BylineField.TAGS), color = colors.onSurfaceVariant,
            fontSize = style.fontSize, lineHeight = style.lineHeight, previewOnHold = previewOnHold)
        if (time != null) ResourceLabel(time, Modifier.layoutId(BylineField.TIME))
        if (size != null) ResourceLabel(size, Modifier.layoutId(BylineField.SIZE))
        repeat(count - 1) { ResourceLabel(" · ") }
    }) { children, constraints ->
        // 1、时长优先。时长与大小同时存在时，给署名至少留下两个字的位置，否则省去大小。
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val separators = children.drop(count).map { it.measure(loose) }
        val dot = separators.firstOrNull()?.width ?: 0
        val minimum = style.fontSize.roundToPx() * 2
        var remaining = constraints.maxWidth
        fun measure(field: BylineField): Placeable? {
            val child = children.firstOrNull { it.layoutId == field } ?: return null
            val gap = if (remaining == constraints.maxWidth) 0 else dot
            val space = remaining - gap
            if (space <= 0 || gap > 0 && space < minimum) return null
            // 可省略的大小按完整宽度测量，即使没有艺术家也不截断单位。
            val optional = field == BylineField.SIZE && time != null
            val item = child.measure(if (optional) loose else loose.copy(maxWidth = space))
            val reserve = if (name != null) minimum + dot else 0
            if (optional && item.width + reserve > space) return null
            remaining -= item.width + gap
            return item
        }
        val clock = measure(BylineField.TIME)
        val bytes = measure(BylineField.SIZE)
        val lead = measure(BylineField.NAME)
        val labels = measure(BylineField.TAGS)
        // 2、按阅读顺序紧邻排列。被省略的字段不占位置，标签使用署名之后的剩余空间。
        val visible = listOfNotNull(lead, labels, clock, bytes)
        val height = constraints.constrainHeight(visible.maxOfOrNull { it.height } ?: 0)
        layout(constraints.constrainWidth(constraints.maxWidth - remaining), height) {
            var x = 0
            fun place(item: Placeable) {
                item.placeRelative(x, (height - item.height) / 2)
                x += item.width
            }
            visible.forEachIndexed { index, item ->
                if (index > 0) place(separators[index - 1])
                place(item)
            }
        }
    }
}
