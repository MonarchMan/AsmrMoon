package dev.asmrmoon.ui.community

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.asmrmoon.ui.components.pressClick
import dev.asmrmoon.ui.components.rememberPress
import dev.asmrmoon.ui.components.textAction
import dev.asmrmoon.ui.components.textPress
import dev.asmrmoon.ui.theme.colors

/** 按实际宽度与字号决定折叠。操作栏使用同一次测量结果，首帧就给可点击的全文留出独立热区。 */
@Composable
internal fun ThreadBody(html: String?, reply: Boolean, expanded: Boolean, toggle: () -> Unit,
    actions: @Composable (interactive: Boolean) -> Unit) {
    val source = html.orEmpty().take(32_000)
    val summary = remember(source) { plain(source.replace(imageTag, "［图片］")) }
    val lines = if (reply) 4 else 5
    val measure = rememberTextMeasurer()
    val style = LocalTextStyle.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val bounds = Constraints(maxWidth = constraints.maxWidth)
        val preview = measure.measure(summary, style, maxLines = lines, constraints = bounds)
        // 1、纯图片的首帧也隔开作者与操作热区。全文状态继续按原顺序加载图片。
        Column(Modifier.fillMaxWidth()) {
            if (!preview.hasVisualOverflow) {
                Column(Modifier.heightIn(min = 22.dp)) { CommentBody(source) }
            } else if (expanded) {
                // 收起文字只占一行，48 dp 热区向上延伸至非交互正文，底部与日期栏相接。
                val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
                Box {
                    Column(Modifier.padding(bottom = lineHeight)) { CommentBody(source) }
                    Text("收起全文", Modifier.align(Alignment.BottomStart).textAction(role = Role.Button, onClick = toggle)
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp).wrapContentSize(Alignment.BottomStart),
                        color = colors.primary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                }
            } else {
                // 2、前几行遵循原文断行。最后一行先给入口留位，剩余部分交给排版引擎省略，
                // 避免按字符数截断表情，也避免换行符把入口挤到下一行。
                val last = preview.lineCount - 1
                val start = preview.getLineStart(last)
                val tail = summary.substring(start, preview.getLineEnd(last, visibleEnd = true)).trimEnd()
                // 首行隔开作者栏。末尾三行共同响应点击，末行文字放大时无需精准点中四个字。
                val actionStart = (last - 2).coerceAtLeast(0)
                val from = preview.getLineStart(actionStart)
                if (from > 0) Text(summary.substring(0, from).removeSuffix("\n"), maxLines = actionStart)
                val press = rememberPress(source)
                Column(Modifier.pressClick(press, role = Role.Button, onClickLabel = "展开全文", onClick = toggle)) {
                    if (last > actionStart) Text(summary.substring(from, start).removeSuffix("\n"),
                        maxLines = last - actionStart)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("$tail…", Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("展开全文", Modifier.padding(start = 4.dp).textPress(press), color = colors.primary,
                            fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }
                }
            }
            actions(preview.hasVisualOverflow)
        }
    }
}
