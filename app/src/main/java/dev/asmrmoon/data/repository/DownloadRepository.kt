package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.AsmrMoonApi
import androidx.core.net.toUri
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.ListRequest
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import dev.asmrmoon.data.local.DownloadSink
import java.io.File
import java.time.Instant
import java.time.format.DateTimeParseException

/** 可直接呈现给用户的下载错误，不携带地址、票据或签名。 */
internal class ExportProblem(message: String) : IOException(message)

/** 只比较站点提供的有效元数据。统一时区，忽略未知大小和未初始化的日期。 */
internal data class SourceInfo(val size: Long?, val modified: Long?) {
    companion object {
        fun from(size: Long?, modified: String?): SourceInfo {
            val time = try { modified?.let { Instant.parse(it).toEpochMilli() } }
            catch (_: DateTimeParseException) { null }
            catch (_: ArithmeticException) { null }
            return SourceInfo(size?.takeIf { it > 0 }, time?.takeIf { it > 0 })
        }
    }
}

/** 站点只接收逻辑路径和账号凭据；媒体数据始终使用独立的公开 HTTPS 客户端。调用方提供 IO 调度器。 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class DownloadRepository(private val api: AsmrMoonApi, http: OkHttpClient,
    private val blocks: dev.asmrmoon.data.cache.MediaBlocks? = null,
    private val keyFor: (String, SourceInfo) -> String? = { _, _ -> null }
) {
    private val client = http.newBuilder().followSslRedirects(false).build()

    private val segments = Semaphore(2)
    private val budget = PlaybackBandwidth()

    /** 1、按页传递完整路径与站点元数据。未变更文件只用列表响应，不额外申请媒体地址。 */
    suspend fun walk(item: MediaEntry, check: () -> Unit, refresh: Boolean = false,
        visit: suspend (String, Boolean, SourceInfo) -> Unit) {
        if (item.kind != MediaType.FOLDER) return visit(item.path, false, SourceInfo.from(item.bytes, item.modified))
        val pending = ArrayDeque(listOf(item.path))
        while (pending.isNotEmpty()) {
            val parent = pending.removeFirst()
            val seen = hashSetOf<String>()
            var page = 1
            do {
                currentCoroutineContext().ensureActive()
                check()
                val req = ListRequest(parent, page, refresh = refresh)
                val result = retryDownload { check(); api.list(req).checked() }
                check()
                val children = result.content.orEmpty()
                for (child in children) {
                    if (refresh && child.locked != null) continue
                    val name = child.name?.takeIf(::safeDownloadName) ?: throw ExportProblem("目录包含无效文件名")
                    if (!seen.add(name)) throw ExportProblem("目录已变更，请重试")
                    val path = "$parent/$name"
                    visit(path, child.directory, SourceInfo.from(child.size, child.modified))
                    if (child.directory) pending.add(path)
                }
                if (page.toLong() * req.per_page >= result.total) break
                if (children.isEmpty()) throw ExportProblem("目录分页不完整")
                page++
            } while (true)
        }
    }

    /** 2、续传前重新鉴权。只对具有强验证器且范围匹配的响应追加，防止拼接不同版本。 */
    suspend fun transfer(path: String, target: File, checkOwner: () -> Unit,
        sink: DownloadSink = DownloadSink.Private(target), pressure: () -> Int = { 0 },
        awaitTurn: suspend () -> Unit = {},
        progress: (Long, Long?) -> Unit): SourceInfo {
        val context = currentCoroutineContext()
        fun check() { context.ensureActive(); checkOwner() }
        awaitTurn()
        check()
        val remote = api.get(FileRequest(path)).checked()
        val source = SourceInfo.from(remote.size, remote.modified)
        check()
        val url = remote.rawUrl?.toHttpUrlOrNull()?.takeIf { it.isHttps }
            ?: throw ExportProblem("没有可下载的 HTTPS 地址")
        fun fetch(link: HttpUrl, offset: Long = 0, validator: String? = null): Response {
            check()
            val request = Request.Builder().url(link).header("Accept-Encoding", "identity")
            if (offset > 0 && validator != null) request.header("Range", "bytes=$offset-").header("If-Range", validator)
            val response = client.newCall(request.build()).execute()
            if (response.isSuccessful) return response
            response.close()
            throw MediaFailure(response.code)
        }
        var bytes = 0L
        val counter = Any()
        fun advance(n: Long, total: Long?) = synchronized(counter) {
            bytes += n
            progress(bytes, total)
        }
        target.parentFile?.mkdirs()
        // 2.a、在线缓冲时让出带宽，播放时按实际读取量限速，离线播放不参与限速。
        val playlist = path.endsWith(".m3u8", true)
        suspend fun copy(response: Response, output: OutputStream, total: Long?) {
            val buffer = ByteArray(65536)
            val input = response.body.byteStream()
            var written = 0L
            var nextCheck = 0L
            val job = currentCoroutineContext()
            while (true) {
                job.ensureActive()
                if (!playlist) awaitTurn()
                check()
                while (pressure() >= 2) { delay(200); check() }
                if (written >= nextCheck) {
                    requireSpace(target.parentFile!!, 0)
                    nextCheck = written + 4 * 1024 * 1024
                }
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                written += n
                advance(n.toLong(), total)
                if (pressure() == 1) delay(budget.reserve(n))
            }
            check()
            if (written == 0L || response.body.contentLength().let { it >= 0 && it != written })
                throw IOException("文件传输不完整")
        }
        if (path.endsWith(".m3u8", true)) {
            val version = keyFor(path, source)
            HlsArchive(target, source, segments, ::check, { fetch(it) }, part@{ link, out ->
                if (blocks != null && version != null) {
                    var previous = 0L
                    try {
                        cachedTransfer(blocks, dev.asmrmoon.data.cache.segmentKey(version, link), link, null,
                            out, DownloadSink.Private(out), null, pressure, ::check, {}) { count, _ ->
                            advance(count - previous, null)
                            previous = count
                        }
                        return@part
                    } catch (e: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                        throw MediaFailure(e.responseCode)
                    } catch (_: androidx.media3.datasource.cache.Cache.CacheException) {
                        advance(-previous, null)
                    }
                }
                fetch(link).use { part ->
                    if (part.code != 200) throw ExportProblem("分片响应不完整")
                    requireSpace(target.parentFile!!, part.body.contentLength())
                    out.outputStream().use { copy(part, it, null) }
                }
            }, { advance(it, null) }, awaitTurn).write(url, "index.m3u8")
            return source
        }
        val tag = File(target.parentFile, target.name + ".etag")
        val validator = tag.takeIf { it.isFile }?.readText()?.takeIf { it.startsWith('"') && it.endsWith('"') && it.length >= 2 && it.none { ch -> ch.code < 32 } }
        val offset = if (validator == null) 0 else sink.length()
        // 2.b、有强验证器的旧断点继续执行 If-Range。新任务由 Media3 按字节区间补齐播放缓存的空洞。
        val key = keyFor(path, source)
        if (blocks != null && key != null && source.size != null && offset == 0L) {
            try {
                cachedTransfer(blocks, key, url, source.size, target, sink, tag, pressure, ::check, awaitTurn, progress)
                tag.delete()
                verifyHash(sink, remote.hashes, ::check)
                return source
            } catch (e: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                throw MediaFailure(e.responseCode)
            } catch (_: androidx.media3.datasource.cache.Cache.CacheException) {
                // 缓存不可写时沿用原传输链路。不能把已经写入的字节再次追加到同一文件。
                tag.delete()
            } catch (e: ExportProblem) {
                blocks.invalidate(key)
                throw e
            }
        }
        val response = try { fetch(url, offset, validator) }
        catch (e: MediaFailure) {
            if (offset == 0L || e.code != 416) throw e
            fetch(url)
        }
        response.use {
            val range = it.header("Content-Range")
            val append = it.code == 206 && offset > 0 && range?.startsWith("bytes $offset-") == true
            if (it.code == 206 && (!append || (it.header("ETag") ?: validator) != validator)) {
                tag.delete()
                throw IOException("续传范围无效")
            }
            bytes = if (append) offset else 0
            val total = if (append) range.substringAfter('/').toLongOrNull()
                else it.body.contentLength().takeIf { n -> n > 0 }
            if (append && (total == null || range.substringBefore('/') != "bytes $offset-${total - 1}")) {
                tag.delete()
                throw IOException("续传范围无效")
            }
            requireSpace(target.parentFile!!, (total ?: source.size ?: 0) - bytes)
            sink.open(bytes).use { out ->
                if (!append) tag.writeText(it.header("ETag").orEmpty())
                copy(it, out, total)
            }
            if (bytes == 0L || (total != null && total != bytes)) throw IOException("文件传输不完整")
        }
        tag.delete()
        verifyHash(sink, remote.hashes, ::check)
        return source
    }

    /** 3、按文件顺序导出缓存与远端字节。独立落盘后才允许播放器把它当作离线文件。 */
    private suspend fun cachedTransfer(
        cache: dev.asmrmoon.data.cache.MediaBlocks, key: String, url: HttpUrl, length: Long?,
        target: File, sink: DownloadSink, tag: File?, pressure: () -> Int,
        check: () -> Unit, awaitTurn: suspend () -> Unit,
        progress: (Long, Long?) -> Unit
    ) {
        requireSpace(target.parentFile!!, (length ?: 0) - sink.length())
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client).createDataSource()
        val remote = url.toString().toUri()
        val input = cache.reader(http, remote, key)
        try {
            val expected = input.open(androidx.media3.datasource.DataSpec.Builder().setUri(remote).setLength(length ?: -1).build())
            val validator = input.responseHeaders.entries.firstOrNull { it.key.equals("ETag", true) }?.value?.firstOrNull()
            val buffer = ByteArray(65536)
            var bytes = 0L
            var next = 0L
            sink.open(0).use { out ->
                tag?.writeText(validator?.takeIf { it.startsWith('"') && it.endsWith('"') }.orEmpty())
                while (expected < 0 || bytes < expected) {
                    awaitTurn()
                    check()
                    while (pressure() >= 2) { delay(200); check() }
                    if (bytes >= next) {
                        requireSpace(target.parentFile!!, 0)
                        next = bytes + 4 * 1024 * 1024
                    }
                    val count = input.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    bytes += count
                    progress(bytes, length)
                    if (pressure() == 1 && http.uri != null) delay(budget.reserve(count))
                }
                if (bytes == 0L || expected >= 0 && bytes != expected) throw IOException("文件传输不完整")
            }
        } finally { input.close() }
    }
}

/** 所有网络流共享 512 KiB/s 预算。按单调时间累积配额，避免 HLS 并行分片各占一份带宽。 */
internal class PlaybackBandwidth {
    private var until: Long? = null
    @Synchronized fun reserve(bytes: Int, now: Long = System.nanoTime()): Long {
        val backlog = until?.let { (it - now).coerceAtLeast(0L) } ?: 0L
        val wait = backlog + bytes * 1_000_000_000L / 524288L
        until = now + wait
        return (wait + 999_999) / 1_000_000
    }
}

/** 文件名必须只含一个路径分量，归档禁止上级路径、反斜杠与控制字符。 */
internal fun safeDownloadName(value: String) = value.isNotBlank() && value != "." && value != ".." &&
    !Regex("^[A-Za-z]:").containsMatchIn(value) && value.none { it == '/' || it == '\\' || it.code < 32 }
