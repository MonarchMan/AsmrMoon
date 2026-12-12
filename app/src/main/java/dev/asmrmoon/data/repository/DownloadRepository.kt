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
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 可直接呈现给用户的下载错误，不携带地址、票据或签名。 */
internal class ExportProblem(message: String) : IOException(message)

/** 站点只接收逻辑路径和账号凭据；媒体数据始终使用独立的公开 HTTPS 客户端。调用方提供 IO 调度器。 */
internal class DownloadRepository(private val api: AsmrMoonApi, http: OkHttpClient) {
    private val client = http.newBuilder().followSslRedirects(false).build()

    /** 下载当前文件，或分页遍历整个目录并保留原始相对路径。每次网络操作复核身份。 */
    suspend fun write(item: MediaEntry, target: OutputStream, checkOwner: () -> Unit, progress: (Long) -> Unit) {
        val context = currentCoroutineContext()
        fun check() { context.ensureActive(); checkOwner() }
        suspend fun resolve(path: String): HttpUrl {
            check()
            val url = api.get(FileRequest(path)).checked().rawUrl?.toHttpUrlOrNull()
            check()
            return url?.takeIf { it.isHttps } ?: throw ExportProblem("没有可下载的 HTTPS 地址")
        }
        var transferred = 0L
        fun fetch(url: HttpUrl): Response {
            check()
            val response = client.newCall(Request.Builder().url(url).build()).execute()
            if (response.isSuccessful) return response
            response.close()
            throw ExportProblem("媒体服务返回 HTTP " + response.code)
        }
        val buffer = ByteArray(64 * 1024)
        fun copy(url: HttpUrl, output: OutputStream) = fetch(url).use { response ->
            val input = response.body.byteStream()
            while (true) {
                check()
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                transferred += n
                progress(transferred)
            }
        }

        if (item.kind != MediaType.FOLDER && item.kind != MediaType.HLS) {
            copy(resolve(item.path), target)
            return
        }
        // 1、归档流直接写到待发布文件，媒体无需完整载入内存。
        ZipOutputStream(target).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION)
            val streams = HlsArchive(zip, ::fetch, ::copy)
            if (item.kind == MediaType.HLS) {
                streams.write(resolve(item.path), "index.m3u8")
                return
            }
            // 2、迭代遍历避免深目录耗尽调用栈，每层按原站 total 读取所有页。
            val folders = ArrayDeque<Pair<String, String>>()
            folders.add(item.path to "")
            while (folders.isNotEmpty()) {
                val (path, prefix) = folders.removeFirst()
                val seen = mutableSetOf<String>()
                var page = 1
                do {
                    check()
                    val req = ListRequest(path, page)
                    val result = api.list(req).checked()
                    val children = result.content.orEmpty()
                    for (child in children) {
                        val name = child.name?.takeIf(::safeDownloadName) ?: throw ExportProblem("目录包含无效文件名")
                        if (!seen.add(name)) throw ExportProblem("目录内容已变更，请重新下载")
                        val childPath = path.trimEnd('/') + "/" + name
                        val relative = prefix + name
                        when {
                            child.directory -> {
                                zip.putNextEntry(ZipEntry(relative + "/"))
                                zip.closeEntry()
                                folders.add(childPath to (relative + "/"))
                            }
                            name.endsWith(".m3u8", true) -> streams.write(resolve(childPath), relative)
                            else -> {
                                zip.putNextEntry(ZipEntry(relative))
                                copy(resolve(childPath), zip)
                                zip.closeEntry()
                            }
                        }
                    }
                    if (page.toLong() * req.per_page >= result.total) break
                    if (children.isEmpty()) throw ExportProblem("目录分页不完整，请重试")
                    page++
                } while (true)
            }
            check()
        }
    }
}

/** 文件名必须只含一个路径分量，归档禁止上级路径、反斜杠与控制字符。 */
internal fun safeDownloadName(value: String) = value.isNotBlank() && value != "." && value != ".." &&
    !Regex("^[A-Za-z]:").containsMatchIn(value) && value.none { it == '/' || it == '\\' || it.code < 32 }
