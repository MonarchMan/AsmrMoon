package dev.asmrmoon.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.theme.ResourceListStyle
import dev.asmrmoon.ui.theme.colors

/** 文件名与目录名共享单行省略规则。多选、拖动期间由调用方决定长按手势归属。 */
@Composable
internal fun ResourceTitle(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    previewOnHold: Boolean = true) {
    val style = ResourceListStyle.title
    NameText(text, modifier, color, fontSize = style.fontSize, lineHeight = style.lineHeight,
        fontWeight = style.fontWeight, previewOnHold = previewOnHold)
}

/** 作者、大小和进度都在标题下方。需要多行的错误说明可单独放宽行数。 */
@Composable
internal fun ResourceLabel(text: String, modifier: Modifier = Modifier, lines: Int = 1,
    color: Color = colors.onSurfaceVariant) {
    Text(text, modifier, color = color, style = ResourceListStyle.caption,
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

/** 保留封面来源、离线约束和头像裁切，只在列表指定缩略图的外形与占位比例。 */
@Composable
internal fun ResourceArt(entry: MediaEntry?, modifier: Modifier = Modifier, round: Boolean = false,
    showCover: Boolean = true, cachedOnly: Boolean = false, size: Dp = ResourceListStyle.cover) {
    MoonArt(entry, modifier.size(size), round, showCover, cachedOnly,
        radius = ResourceListStyle.radius, iconSize = ResourceListStyle.placeholderSize(size))
}

/** 无封面的目录、歌单和附件与相邻的作品封面等宽。 */
@Composable
internal fun ResourcePlaceholder(icon: ImageVector, tint: Color = colors.primary, size: Dp = ResourceListStyle.cover) {
    Box(Modifier.size(size).background(colors.surfaceVariant, RoundedCornerShape(ResourceListStyle.radius)),
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(ResourceListStyle.placeholderSize(size)), tint = tint)
    }
}

/** 按钮只缩小内部图标，继续使用通用按压反馈和最小触控区。 */
@Composable
internal fun ResourceGlyph(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) {
    Glyph(icon, label, enabled, ResourceListStyle.button, action)
}
