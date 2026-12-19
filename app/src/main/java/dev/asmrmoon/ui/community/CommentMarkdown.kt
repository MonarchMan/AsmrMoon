package dev.asmrmoon.ui.community

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 与站点撰写工具一致。只修改当前选区和光标，不发送草稿，也不展开外部链接。 */
internal enum class CommentFormat(val title: String) {
    BOLD("粗体"), ITALIC("斜体"), STRIKE("删除线"), CODE("代码"), LINK("链接"), QUOTE("引用"), LIST("列表")
}

/** 1、行内格式包裹选区，未选中文字时把光标放在标记内。多行代码独占围栏。 */
internal fun TextFieldValue.formatComment(tool: CommentFormat): TextFieldValue {
    val start = selection.min
    val end = selection.max
    val selected = text.substring(start, end)
    fun wrap(left: String, right: String = left, content: String = selected): TextFieldValue {
        val offset = start + left.length
        return TextFieldValue(text.replaceRange(start, end, left + content + right),
            TextRange(offset, offset + content.length))
    }
    return when (tool) {
        CommentFormat.BOLD -> wrap("**")
        CommentFormat.ITALIC -> wrap("*")
        CommentFormat.STRIKE -> wrap("~~")
        CommentFormat.CODE -> if ('\n' in selected) {
            val before = if (start > 0 && text[start - 1] != '\n') "\n" else ""
            val after = if (end < text.length && text[end] != '\n') "\n" else ""
            wrap(before + "```\n", "\n```" + after)
        } else wrap("`")
        CommentFormat.LINK -> {
            val url = selected.toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.username.isEmpty() && it.password.isEmpty() && selected.none(Char::isWhitespace)
            }
            if (url != null) wrap("[", "](" + url.toString().replace("(", "%28").replace(")", "%29") + ")", "链接文字")
            else wrap("[" + selected.ifBlank { "链接文字" } + "](", ")", "https://")
        }
        // 2、整行操作向前找到行首，不吞掉选区之后的文本，也不标记紧邻的下一行。
        CommentFormat.QUOTE, CommentFormat.LIST -> {
            val from = text.lastIndexOf('\n', start - 1) + 1
            val until = if (selected.endsWith('\n')) end - 1 else end
            val prefix = if (tool == CommentFormat.QUOTE) "> " else "- "
            val marked = text.substring(from, until).lines().joinToString("\n") { prefix + it }
            val tail = from + marked.length
            val range = if (selection.collapsed) TextRange(tail) else TextRange(start + prefix.length, tail)
            TextFieldValue(text.replaceRange(from, until, marked), range)
        }
    }
}

private val inlineMarkup = Regex("""`([^`\n]+)`|\*\*([^*\n]+)\*\*|\*([^*\n]+)\*|~~([^~\n]+)~~|(!?)\[([^\[\]\n]*)]\(([^()\n]+)\)""")

/** 仅解析编辑器能插入的样式。文字交给 Compose 排版，不执行 HTML，也不为链接添加点击行为。 */
private fun AnnotatedString.Builder.inlinePreview(line: String) {
    var cursor = 0
    for (match in inlineMarkup.findAll(line)) {
        append(line.substring(cursor, match.range.first))
        val groups = match.groupValues
        when {
            groups[1].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(groups[1]) }
            groups[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(groups[2]) }
            groups[3].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(groups[3]) }
            groups[4].isNotEmpty() -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(groups[4]) }
            groups[5] == "!" -> append("［图片］")
            else -> withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(groups[6].ifBlank { "链接" }) }
        }
        cursor = match.range.last + 1
    }
    append(line.substring(cursor))
}

/** 本机只预览有限长度的 Markdown 子集。原始 HTML 按文本显示，远程图片一律用占位标记。 */
internal fun previewComment(text: String): AnnotatedString = buildAnnotatedString {
    var fenced = false
    val input = text.take(12_000)
    for (line in input.lineSequence()) {
        if (line.trim() == "```") {
            fenced = !fenced
            continue
        }
        if (length > 0) append("\n")
        when {
            fenced -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(line) }
            line.startsWith("> ") -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append("│ ")
                inlinePreview(line.drop(2))
            }
            line.startsWith("- ") -> { append("• "); inlinePreview(line.drop(2)) }
            else -> inlinePreview(line)
        }
    }
    if (input.length != text.length) append("\n…")
}
