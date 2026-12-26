package dev.asmrmoon.ui.community

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** 按实际可用宽度和系统字号判断溢出。折叠时不加载隐藏段落里的图片。 */
@Composable
internal fun ThreadBody(html: String?, reply: Boolean, expanded: Boolean, toggle: () -> Unit) {
    val source = html.orEmpty().take(32_000)
    val summary = remember(source) { plain(source.replace(imageTag, "［图片］")) }
    val lines = if (reply) 4 else 5
    val measure = rememberTextMeasurer()
    val style = LocalTextStyle.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val overflow = measure.measure(summary, style, maxLines = lines,
            constraints = Constraints(maxWidth = constraints.maxWidth)).hasVisualOverflow
        Column {
            if (overflow && !expanded) Text(summary, maxLines = lines, overflow = TextOverflow.Ellipsis)
            else CommentBody(source)
            if (overflow) TextButton(toggle, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text(if (expanded) "收起全文" else "展开全文")
            }
        }
    }
}
