package dev.asmrmoon.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.ui.components.NameText
import dev.asmrmoon.ui.components.ResourceByline
import dev.asmrmoon.ui.components.resourceSize
import dev.asmrmoon.ui.components.textAction
import dev.asmrmoon.ui.theme.colors
import dev.asmrmoon.util.clock

/** 站点作者可以打开目录。本机艺术家只作署名，不能凭同名跳到其他人的站点主页。 */
internal data class HistoryByline(val name: String?, val author: MediaEntry?, val progress: String?)

/** 有效断点独立于作者信息。没有署名时不回退到扩展名、文件名或本机 ID。 */
internal fun historyByline(entry: MediaEntry, positionMs: Long): HistoryByline {
    val author = authorOf(entry)
    val name = (entry.device?.artist ?: author?.name)?.trim()?.ifEmpty { null }
    val progress = positionMs.takeIf { it > 0 }?.let { "已听 " + clock(it) }
    return HistoryByline(name, author?.takeUnless { entry.unavailable }, progress)
}

/** 按实际可用宽度排版，作者名可长按查看全文。进度与空白保持整项的续播手势。 */
@Composable
internal fun HistorySubtitle(entry: MediaEntry, positionMs: Long, grid: Boolean, selecting: Boolean = false, open: (MediaEntry) -> Unit) {
    val line = historyByline(entry, positionMs)
    val progress = line.progress
    val name = line.name
    val target = line.author
    val link = if (target == null || selecting) Modifier else Modifier.textAction("查看作者主页") { open(target) }
    // 1、列表只用一行，先保留已听位置。本机文件即使带有大小也不再增加第三行。
    if (!grid) {
        ResourceByline(name, link, time = progress, size = resourceSize(entry.bytes), previewOnHold = selecting)
        return
    }
    // 2、网格仍按原字号预留进度宽度，署名不够 48 dp 时只显示进度。
    val style = MaterialTheme.typography.bodySmall.copy(color = colors.onSurfaceVariant)
    val align = TextAlign.Center
    if (name == null) {
        if (progress != null) Text(progress, style = style, textAlign = align)
        return
    }
    @Composable fun Creator(modifier: Modifier = Modifier) {
        NameText(name, modifier.then(link), textAlign = align, previewOnHold = selecting)
    }
    ProvideTextStyle(style) {
        if (progress == null) Creator()
        else BoxWithConstraints {
            val measure = rememberTextMeasurer()
            val tail = measure.measure(" · $progress", style).size.width
            val minimum = with(LocalDensity.current) { 48.dp.roundToPx() }
            if (constraints.maxWidth - tail >= minimum) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Creator(Modifier.weight(1f, fill = false))
                    Text(" · ")
                    Text(progress)
                }
            } else Text(progress, textAlign = align)
        }
    }
}
