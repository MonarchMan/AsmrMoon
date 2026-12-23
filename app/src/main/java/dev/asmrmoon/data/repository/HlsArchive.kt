package dev.asmrmoon.data.repository

import okhttp3.HttpUrl
import okhttp3.Response
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 把点播 HLS 的清单和媒体引用改为归档内的相对路径，保留多码率、独立音轨、初始化段与字节范围。 */
internal class HlsArchive(
    private val folder: File,
    private val sourceInfo: SourceInfo,
    private val slots: Semaphore,
    private val check: () -> Unit,
    private val fetch: (HttpUrl) -> Response,
    private val copy: suspend (HttpUrl, File) -> Unit,
    private val reused: (Long) -> Unit,
    private val awaitTurn: suspend () -> Unit = {},
) {
    private data class Asset(val url: HttpUrl, val entry: String, val playlist: Boolean)
    private val uri = Regex("""\bURI="([^"]+)"""")

    /** 每个作品使用独立的资源目录。同一清单多次引用的文件仅写入一次。 */
    suspend fun write(source: HttpUrl, entry: String) {
        // 1、每次重新鉴权并遍历清单。磁盘只记录摘要，已过期的签名不写入清单或断点。
        val manifests = linkedMapOf<String, String>()
        val parts = mutableListOf<Asset>()
        val directory = entry.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val assets = "hls-0"
        val root = Asset(source, entry, true)
        val queue = ArrayDeque(listOf(root))
        val known = mutableMapOf((source to true) to root)
        while (queue.isNotEmpty()) {
            val asset = queue.removeFirst()
            if (!asset.playlist) {
                parts.add(asset)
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
            manifests[asset.entry] = output.joinToString("\n")
        }
        // 2、保留影响资源定位的查询参数。清单结构、版本或任一引用变化时整包重新下载。
        val fingerprint = MessageDigest.getInstance("SHA-256")
        fun include(text: String) {
            fingerprint.update(text.toByteArray())
            fingerprint.update(0)
        }
        include(sourceInfo.toString())
        manifests.values.forEach(::include)
        for (asset in known.values) {
            val url = asset.url
            val builder = url.newBuilder()
            url.queryParameterNames.filter { it.lowercase() in setOf("sign", "signature", "expires", "token") }
                .forEach { builder.removeAllQueryParameters(it) }
            include(builder.build().toString())
        }
        val record = File(folder.parentFile, folder.name + ".segments")
        val marker = File(record, "plan")
        val key = fingerprint.digest()
        if (!marker.isFile || !marker.readBytes().contentEquals(key)) {
            if (!record.deleteRecursively() || !folder.deleteRecursively()) throw ExportProblem("无法重建分片目录")
            record.mkdirs()
            marker.writeBytes(key)
        }
        for ((name, body) in manifests) {
            val out = File(folder, name)
            out.parentFile?.mkdirs()
            out.writeText(body)
        }
        // 3、只为两个消费者创建协程，所有作品共用分片名额。写完才原子改名，并保存长度用于下次验证。
        val index = java.util.concurrent.atomic.AtomicInteger()
        coroutineScope {
            repeat(minOf(2, parts.size)) {
                launch(Dispatchers.IO) {
                    while (true) {
                        ensureActive()
                        check()
                        val part = parts.getOrNull(index.getAndIncrement()) ?: break
                        val file = File(folder, part.entry)
                        val stamp = File(record, file.name)
                        if (file.length() > 0 && stamp.isFile && stamp.readText().toLongOrNull() == file.length()) {
                            reused(file.length())
                            continue
                        }
                        // 等待时不持有共享许可，避免两个暂停的分片阻塞仍可运行的作品。
                        awaitTurn()
                        slots.withPermit {
                            file.parentFile?.mkdirs()
                            val temp = File(file.parentFile, file.name + ".part")
                            stamp.delete()
                            copy(part.url, temp)
                            ensureActive()
                            if (temp.length() <= 0 || !temp.renameTo(file)) throw ExportProblem("无法保存分片")
                            stamp.writeText(file.length().toString())
                        }
                    }
                }
            }
        }
    }
}
