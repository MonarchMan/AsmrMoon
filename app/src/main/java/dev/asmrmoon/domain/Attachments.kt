package dev.asmrmoon.domain

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** 只有可作为静态图片或纯文本读取的类型才能在应用内打开。字节上限也适用于缺失长度的响应。 */
internal enum class AttachmentKind(val limit: Int) {
    IMAGE(8 * 1024 * 1024), TEXT(1024 * 1024), SUBTITLE(1024 * 1024)
}

/** 文件名取自当前目录，查询参数、可执行脚本和富文档均不作为预览输入。 */
internal fun attachmentKind(path: String): AttachmentKind? =
    when (path.substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg", "webp", "png", "bmp", "gif" -> AttachmentKind.IMAGE
        "txt", "md", "nfo", "json", "lrc", "csv", "log" -> AttachmentKind.TEXT
        "vtt", "srt", "ass" -> AttachmentKind.SUBTITLE
        else -> null
    }

/** 必须同目录同名，可附加点分隔语言或版本标记。不能把第 10 集当成第 1 集。 */
internal fun subtitleFor(video: String, path: String): Boolean {
    if (!video.startsWith('/') || video.substringBeforeLast('/') != path.substringBeforeLast('/') ||
        attachmentKind(path) != AttachmentKind.SUBTITLE) return false
    val stem = video.substringAfterLast('/').substringBeforeLast('.')
    val title = path.substringAfterLast('/').substringBeforeLast('.')
    return stem.isNotBlank() && (title.equals(stem, true) ||
        title.startsWith("$stem.", true) && title.length > stem.length + 1)
}

/** 优先识别 BOM 和严格 UTF-8，再兼容老式中文文本。禁止把二进制附件渲染成大量空字符。 */
internal fun attachmentText(bytes: ByteArray): String {
    val bom = bytes.size >= 2 && ((bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) ||
        (bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()))
    val text = if (bom) bytes.toString(Charsets.UTF_16) else try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    }
    require('\u0000' !in text)
    return text.removePrefix("\uFEFF")
}

/** 大段文字按换行和长度分块。避免把 UTF-16 代理对拆成两个乱码，也限制连续空行造成的单项高度。 */
internal fun textSections(text: String): List<String> = buildList {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    var start = 0
    while (start < normalized.length) {
        var stop = minOf(start + 1536, normalized.length)
        var lines = 0
        var lastBreak = -1
        for (index in start until stop) {
            if (normalized[index] != '\n') continue
            lastBreak = index
            if (++lines >= 48) break
        }
        if (lastBreak >= start && (lines >= 48 || stop < normalized.length)) {
            add(normalized.substring(start, lastBreak))
            start = lastBreak + 1
        } else {
            if (stop < normalized.length && normalized[stop - 1].isHighSurrogate()) stop--
            add(normalized.substring(start, stop))
            start = stop
        }
    }
}
