package dev.asmrmoon.data.repository

import okhttp3.HttpUrl
import okhttp3.Response
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 把点播 HLS 的清单和媒体引用改为归档内的相对路径，保留多码率、独立音轨、初始化段与字节范围。 */
internal class HlsArchive(
    private val zip: ZipOutputStream,
    private val fetch: (HttpUrl) -> Response,
    private val copy: (HttpUrl, ZipOutputStream) -> Unit,
) {
    private data class Asset(val url: HttpUrl, val entry: String, val playlist: Boolean)
    private val uri = Regex("""\bURI="([^"]+)"""")

    /** 每个作品使用独立的资源目录。同一清单多次引用的文件仅写入一次。 */
    fun write(source: HttpUrl, entry: String) {
        val directory = entry.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val assets = "hls-" + UUID.randomUUID().toString()
        val root = Asset(source, entry, true)
        val queue = ArrayDeque(listOf(root))
        val known = mutableMapOf((source to true) to root)
        while (queue.isNotEmpty()) {
            val asset = queue.removeFirst()
            if (!asset.playlist) {
                zip.putNextEntry(ZipEntry(asset.entry))
                copy(asset.url, zip)
                zip.closeEntry()
                continue
            }
            val (base, body) = fetch(asset.url).use {
                val input = it.body.source()
                if (input.request(2L * 1024 * 1024 + 1)) throw ExportProblem("HLS 清单过大")
                it.request.url to input.readUtf8().removePrefix("\uFEFF")
            }
            val lines = body.lineSequence().map(String::trim).toList()
            if (lines.firstOrNull() != "#EXTM3U") throw ExportProblem("无效的 HLS 清单")
            if (lines.none { it.startsWith("#EXT-X-STREAM-INF:") || it == "#EXT-X-ENDLIST" })
                throw ExportProblem("直播流暂不支持离线下载")
            fun local(value: String, playlist: Boolean): String {
                val url = base.resolve(value)?.takeIf { it.isHttps && !value.contains("{$") }
                    ?: throw ExportProblem("无法导出此 HLS 引用")
                val child = known.getOrPut(url to playlist) {
                    val extension = if (playlist) "m3u8" else url.pathSegments.last().substringAfterLast('.', "")
                        .takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) } ?: "bin"
                    Asset(url, directory + assets + "/" + known.size + "." + extension, playlist).also(queue::add)
                }
                if (child == root) throw ExportProblem("HLS 清单包含循环引用")
                return if (asset == root) child.entry.removePrefix(directory) else child.entry.substringAfterLast('/')
            }
            var variant = false
            val output = lines.map { line ->
                when {
                    line.startsWith("#EXT-X-KEY:") || line.startsWith("#EXT-X-SESSION-KEY:") -> {
                        if (line != "#EXT-X-KEY:METHOD=NONE") throw ExportProblem("此加密流不支持导出")
                        line
                    }
                    line.startsWith("#EXT-X-DEFINE:") || line.startsWith("#EXT-X-CONTENT-STEERING:") ->
                        throw ExportProblem("此清单使用暂不支持的动态引用")
                    line.startsWith("#EXT-X-STREAM-INF:") -> { variant = true; line }
                    line.startsWith("#") -> {
                        val nested = line.startsWith("#EXT-X-MEDIA:") || line.startsWith("#EXT-X-I-FRAME-STREAM-INF:") ||
                            line.startsWith("#EXT-X-RENDITION-REPORT:") || line.startsWith("#EXT-X-IMAGE-STREAM-INF:")
                        // 自定义注释不能把临时远端地址写入归档。
                        val rewritten = uri.replace(line) { match -> "URI=\"" + local(match.groupValues[1], nested) + "\"" }
                        if (rewritten.contains("://")) throw ExportProblem("清单含有无法离线保存的外部引用")
                        rewritten
                    }
                    line.isEmpty() -> line
                    else -> local(line, variant).also { variant = false }
                }
            }
            zip.putNextEntry(ZipEntry(asset.entry))
            zip.write(output.joinToString("\n").toByteArray())
            zip.closeEntry()
        }
    }
}
