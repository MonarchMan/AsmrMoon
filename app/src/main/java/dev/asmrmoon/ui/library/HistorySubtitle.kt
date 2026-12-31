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
    val style = MaterialTheme.typography.bodySmall.copy(color = colors.onSurfaceVariant)
    val align = if (grid) TextAlign.Center else TextAlign.Start
    val progress = line.progress
    val name = line.name
    if (name == null) {
        if (progress != null) Text(progress, style = style, textAlign = align)
        return
    }
    @Composable fun Creator(modifier: Modifier = Modifier) {
        val target = line.author
        val link = if (target == null || selecting) modifier else modifier.textAction("查看作者主页") { open(target) }
        NameText(name, link, textAlign = align, previewOnHold = selecting)
    }
    ProvideTextStyle(style) {
        if (progress == null) Creator()
        else BoxWithConstraints {
            // 1、先为完整的时间和分隔点留宽。长署名只用剩余空间，短署名后不补空白。
            val measure = rememberTextMeasurer()
            val tail = measure.measure(" · $progress", style).size.width
            val minimum = with(LocalDensity.current) { 48.dp.roundToPx() }
            if (constraints.maxWidth - tail >= minimum) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Creator(Modifier.weight(1f, fill = false))
                    Text(" · ")
                    Text(progress)
                }
            } else if (grid) {
                // 2、窄网格优先给进度。窄列表和大字号允许另起一行，不截断时长。
                Text(progress, textAlign = align)
            } else Column {
                Creator()
                Text(progress)
            }
        }
    }
}
