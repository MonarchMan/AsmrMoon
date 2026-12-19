package dev.asmrmoon.ui.detail

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import dev.asmrmoon.domain.resourceFromLink
import dev.asmrmoon.domain.resourceUrl
import dev.asmrmoon.ui.navigation.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** 仅使用站点页面链接。系统分享面板由用户选择目标。 */
internal fun shareResource(context: android.content.Context, path: String, commentId: Long? = null) {
    val url = (if (commentId == null) resourceUrl(path) else dev.asmrmoon.domain.commentUrl(path, commentId)) ?: return
    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url) }
    context.startActivity(Intent.createChooser(send, if (commentId == null) "分享资源" else "分享评论"))
}

/** 相对路径基于当前作品的父目录或目录本身，拒绝脚本和带身份信息的外链。 */
internal fun contentUrl(path: String, value: String): HttpUrl? {
    val base = resourceUrl(path) ?: return null
    val url = (base + if (path.endsWith('/')) "/" else "").toHttpUrl().resolve(value.trim()) ?: return null
    return url.takeIf { it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() }
}

private val image = Regex("""!\[([^\]\n]*)]\(([^)\n]+)\)|<img\b[^>]*?\bsrc\s*=\s*["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
private val inline = Regex("""\*\*([^*\n]+)\*\*|__([^_\n]+)__|\x60([^\x60\n]+)\x60|\*([^*\n]+)\*|\[([^\]\n]+)]\(([^)\n]+)\)|(https://[^\s<]+)""")
private val heading = Regex("""^(#{1,6})\s+""")
private val bullet = Regex("""^[-*+]\s+""")

/** 不创建 WebView。解析站点常见的 Markdown 和 HTML 片段，图片独立布局。 */
internal class ContentBlock(val text: String, val source: String? = null)
internal fun contentBlocks(raw: String): List<ContentBlock> = buildList {
    val text = raw.take(64000)
        .replace(Regex("""(?is)<(script|style)\b[^>]*>.*?</\1>"""), "")
        .replace(Regex("""(?i)<(?:br\s*/?|/p|/div|/li|/h[1-6])>"""), "\n")
        .replace(Regex("""(?i)<h[1-6]>"""), "\n## ")
        .replace(Regex("""(?i)</?(?:b|strong)>"""), "**")
        .replace(Regex("""(?i)<a\s+[^>]*href=["']([^"']+)["'][^>]*>([^<]+)</a>"""), "[$2]($1)")
    fun paragraph(part: String) {
        part.replace(Regex("""</?[a-zA-Z][^>\n]*>"""), "").replace("&amp;", "&").replace("&nbsp;", " ")
            .lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { add(ContentBlock(it)) }
    }
    var cursor = 0
    for (match in image.findAll(text).take(24)) {
        paragraph(text.substring(cursor, match.range.first))
        add(ContentBlock(match.groupValues[1], match.groupValues[2].ifBlank { match.groupValues[3] }))
        cursor = match.range.last + 1
    }
    paragraph(text.substring(cursor))
}.take(400)

/** 内联样式仅作用于匹配的文本，未知语法按原文显示。 */
private fun annotated(line: String, color: Color, open: (String) -> Unit) = buildAnnotatedString {
    var cursor = 0
    for (match in inline.findAll(line)) {
        append(line.substring(cursor, match.range.first))
        val groups = match.groupValues
        when {
            groups[1].isNotEmpty() || groups[2].isNotEmpty() ->
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(groups[1] + groups[2]) }
            groups[3].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(groups[3]) }
            groups[4].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(groups[4]) }
            else -> {
                val link = groups[6].ifBlank { groups[7] }
                withLink(LinkAnnotation.Clickable(link, TextLinkStyles(SpanStyle(color = color))) { open(link) }) {
                    append(groups[5].ifBlank { link })
                }
            }
        }
        cursor = match.range.last + 1
    }
    append(line.substring(cursor))
}

/** 内站链接交给导航处理，外部域名先确认。仅自动加载本站托管的图片。 */
@Composable
internal fun RichContent(raw: String, path: String, shell: Shell) {
    val blocks by produceState(emptyList<ContentBlock>(), raw) {
        value = withContext(Dispatchers.Default) { contentBlocks(raw) }
    }
    val context = LocalContext.current
    var external by remember { mutableStateOf<HttpUrl?>(null) }
    fun open(rawUrl: String) {
        val url = contentUrl(path, rawUrl)
        when {
            url == null -> shell.ui.message("不支持此链接")
            resourceFromLink(url.toString()) != null -> shell.vm.receiveLink(url.toString())
            url.host != "asmrmoon.com" -> external = url
            else -> shell.ui.message("此链接不是作品或目录")
        }
    }
    external?.let { url ->
        AlertDialog(onDismissRequest = { external = null }, title = { Text("在浏览器中打开？") },
            text = { Text(url.host) }, confirmButton = { TextButton({
                external = null
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toString().toUri())) }
                    .onFailure { shell.ui.message("未找到浏览器") }
            }) { Text("打开") } }, dismissButton = { TextButton({ external = null }) { Text("取消") } })
    }
    for (block in blocks) {
        if (block.source != null) {
            val url = contentUrl(path, block.source) ?: continue
            if (url.host == "asmrmoon.com" || url.host.endsWith(".asmrmoon.com")) {
                AsyncImage(url.toString(), block.text.ifBlank { "作品图片" },
                    Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(MaterialTheme.shapes.large))
            } else TextButton({ open(block.source) }) { Text(block.text.ifBlank { "查看图片 · " + url.host }) }
        } else {
            val header = heading.containsMatchIn(block.text)
            val line = block.text.replace(heading, "").replace(bullet, "• ")
            val color = MaterialTheme.colorScheme.primary
            Text(remember(line, color, path) { annotated(line, color, ::open) },
                style = if (header) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge)
        }
    }
}
