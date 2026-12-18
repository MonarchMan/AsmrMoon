package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.AsmrMoonApi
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
internal class DownloadRepository(private val api: AsmrMoonApi, http: OkHttpClient) {
    private val client = http.newBuilder().followSslRedirects(false).build()

    /** 1、按页传递完整路径与站点元数据。未变更文件只用列表响应，不额外申请媒体地址。 */
    suspend fun walk(item: MediaEntry, check: () -> Unit, visit: suspend (String, Boolean, SourceInfo) -> Unit) {
        if (item.kind != MediaType.FOLDER) return visit(item.path, false, SourceInfo.from(item.bytes, item.modified))
        val pending = ArrayDeque(listOf(item.path))
        while (pending.isNotEmpty()) {
            val parent = pending.removeFirst()
            val seen = hashSetOf<String>()
            var page = 1
            do {
                currentCoroutineContext().ensureActive()
                check()
                val req = ListRequest(parent, page)
                val result = api.list(req).checked()
                check()
                val children = result.content.orEmpty()
                for (child in children) {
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
    suspend fun transfer(path: String, target: File, checkOwner: () -> Unit, progress: (Long, Long?) -> Unit): SourceInfo {
        val context = currentCoroutineContext()
        fun check() { context.ensureActive(); checkOwner() }
        check()
        val remote = api.get(FileRequest(path)).checked()
        val source = SourceInfo.from(remote.size, remote.modified)
        val url = remote.rawUrl?.toHttpUrlOrNull()?.takeIf { it.isHttps }
            ?: throw ExportProblem("没有可下载的 HTTPS 地址")
        fun fetch(link: HttpUrl, offset: Long = 0, validator: String? = null): Response {
            check()
            val request = Request.Builder().url(link).header("Accept-Encoding", "identity")
            if (offset > 0 && validator != null) request.header("Range", "bytes=$offset-").header("If-Range", validator)
            val response = client.newCall(request.build()).execute()
            if (response.isSuccessful) return response
            response.close()
            throw ExportProblem("媒体服务返回 HTTP ${response.code}")
        }
        val buffer = ByteArray(65536)
        var bytes = 0L
        fun copy(response: Response, output: OutputStream, total: Long?) {
            val input = response.body.byteStream()
            while (true) {
                check()
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                bytes += n
                progress(bytes, total)
            }
            check()
        }
        if (path.endsWith(".m3u8", true)) {
            // 2.a、直接写入独立目录。清单和全部分片就绪前，播放器看不到这些文件。
            target.deleteRecursively()
            if (!target.mkdirs()) throw ExportProblem("无法创建离线目录")
            HlsArchive({ relative ->
                val out = File(target, relative)
                out.parentFile?.mkdirs()
                out.outputStream()
            }, { fetch(it) }, { link, out -> fetch(link).use { copy(it, out, null) } }).write(url, "index.m3u8")
            return source
        }
        target.parentFile?.mkdirs()
        val tag = File(target.parentFile, target.name + ".etag")
        val validator = tag.takeIf { it.isFile }?.readText()?.takeIf { it.startsWith('"') }
        val offset = if (validator == null) 0 else target.length()
        val response = try { fetch(url, offset, validator) }
        catch (e: ExportProblem) {
            if (offset == 0L || !e.message.orEmpty().endsWith("416")) throw e
            fetch(url)
        }
        response.use {
            val range = it.header("Content-Range")
            val append = it.code == 206 && offset > 0 && range?.startsWith("bytes $offset-") == true
            if (it.code == 206 && !append) throw ExportProblem("续传范围无效，请重试")
            bytes = if (append) offset else 0
            val total = if (append) range.substringAfter('/').toLongOrNull()
                else it.body.contentLength().takeIf { n -> n > 0 }
            java.io.FileOutputStream(target, append).use { out ->
                if (!append) tag.writeText(it.header("ETag").orEmpty())
                copy(it, out, total)
            }
            if (bytes == 0L || (total != null && total != bytes)) throw ExportProblem("文件传输不完整")
        }
        tag.delete()
        return source
    }
}

/** 文件名必须只含一个路径分量，归档禁止上级路径、反斜杠与控制字符。 */
internal fun safeDownloadName(value: String) = value.isNotBlank() && value != "." && value != ".." &&
    !Regex("^[A-Za-z]:").containsMatchIn(value) && value.none { it == '/' || it == '\\' || it.code < 32 }
