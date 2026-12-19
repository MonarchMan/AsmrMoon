package dev.asmrmoon.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.net.toUri
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.data.remote.dto.ListRequest
import dev.asmrmoon.domain.*
import dev.asmrmoon.util.childPath
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 页面只拿到逻辑路径和来源。下一页由用户请求，避免对大目录作无界扫描。 */
internal data class AttachmentPage(val paths: List<String>, val next: Int?, val local: Boolean)

/** 只展示本地定义的提示，网络异常、临时下载地址和签名不进入界面。 */
internal class AttachmentProblem(message: String) : IOException(message)

/** 列表只查当前一层，点开后再鉴权取内容。公开连接池不带站点登录头，响应不落盘。 */
internal class AttachmentRepository(
    private val api: AsmrMoonApi, http: OkHttpClient, private val username: () -> String?,
    private val localOnly: (String) -> Boolean, private val files: () -> Map<String, Offline>,
    private val open: (Offline) -> InputStream?,
) {
    constructor(app: MoonApp) : this(app.account.api, app.http, { app.account.username.value },
        app.memory::localOnly, { app.downloads.files.value }, { file ->
            val uri = file.uri.toUri()
            require(uri.scheme == "content")
            app.contentResolver.openInputStream(uri)
        })

    private val client by lazy {
        http.newBuilder().followSslRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()
    }

    /** 1、离线队列和已有本地副本只匹配下载索引。分享预览 ID 不是站点路径，不能进入目录接口。 */
    private fun offline(video: String) = localOnly(video) || video in files()

    /** 2、连续跳过没有可预览条目的空页，单次最多取五页。后续页面保留站点原始页码。 */
    suspend fun list(parent: String, video: String?, page: Int, owner: String?) = withContext(Dispatchers.IO) {
        require(page > 0 && (parent == "/" || resourceUrl(parent) != null))
        if (video != null) require(resourceUrl(video) != null && video.substringBeforeLast('/').ifEmpty { "/" } == parent)
        fun accepts(path: String) = if (video == null) attachmentKind(path) != null else subtitleFor(video, path)
        if (video != null && offline(video)) {
            val paths = files().keys.filter { accepts(it) }.sorted()
            return@withContext AttachmentPage(paths, null, true)
        }
        val paths = linkedSetOf<String>()
        var index = page
        repeat(5) {
            ensureActive()
            check(owner == username() && (video == null || !offline(video)))
            val request = ListRequest(parent, index, per_page = 100)
            val result = api.list(request).checked()
            check(owner == username())
            val children = result.content.orEmpty()
            for (row in children) {
                val name = row.name?.takeIf(::safeDownloadName) ?: continue
                if (row.directory || row.locked != null) continue
                val path = childPath(parent, name)
                if (accepts(path) && resourceUrl(path) != null) paths.add(path)
            }
            val end = children.isEmpty() || index.toLong() * request.per_page >= result.total
            index++
            if (end || paths.isNotEmpty()) return@withContext AttachmentPage(paths.toList(), if (end) null else index, false)
        }
        AttachmentPage(emptyList(), index, false)
    }

    /** 3、离线文件丢失直接提示，绝不改用远端地址。读取过程中身份、播放来源改变时丢弃结果。 */
    suspend fun bytes(path: String, local: Boolean, owner: String?, video: String? = null) = withContext(Dispatchers.IO) {
        val kind = requireNotNull(attachmentKind(path))
        require(resourceUrl(path) != null && (video == null || subtitleFor(video, path)))
        if (local) {
            val saved = files()[path] ?: throw AttachmentProblem("本地附件已移除")
            checkLength(saved.size, kind.limit)
            val stream = open(saved) ?: throw AttachmentProblem("无法打开本地附件")
            return@withContext stream.use { it.readAttachment(kind.limit) { ensureActive() } }
        }
        fun validate() = check(owner == username() && (video == null || !offline(video)))
        validate()
        val file = api.get(FileRequest(path)).checked()
        validate()
        if (file.locked != null) throw AttachmentProblem("暂无附件访问权限")
        checkLength(file.size, kind.limit)
        val url = file.rawUrl?.toHttpUrlOrNull()
        require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty())
        fetch(url, kind.limit).also { validate() }
    }

    /** 4、关闭页面同时取消排队、连接和正在传输的内容。未知长度和压缩后的正文也按实际读取量设限。 */
    private suspend fun fetch(url: HttpUrl, limit: Int): ByteArray = suspendCancellableCoroutine { result ->
        val call = client.newCall(Request.Builder().url(url).build())
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                val bytes = try {
                    response.use {
                        if (!it.isSuccessful || it.body.contentType()?.subtype == "html") throw IOException()
                        checkLength(it.body.contentLength(), limit)
                        it.body.byteStream().readAttachment(limit) { result.context.ensureActive() }
                    }
                } catch (e: Exception) {
                    result.resumeWithException(e)
                    return
                }
                result.resume(bytes)
            }
        })
    }
}

/** 站点声明的长度只作为提前拒绝的依据，不能用于预分配内存。 */
private fun checkLength(size: Long, limit: Int) {
    if (size > limit) throw AttachmentProblem("附件超过 " + limit / 1024 / 1024 + " MB，无法预览")
}

/** 最多探测上限以外的一个字节，不能把截断的文件当作完整附件。 */
internal fun InputStream.readAttachment(limit: Int, check: () -> Unit): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        check()
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size() + 1))
        if (n < 0) return out.toByteArray()
        checkLength(out.size().toLong() + n, limit)
        out.write(buffer, 0, n)
    }
}

/** 读取像素边界后再降采样，避免压缩体积很小的超大图占满堆。动态图仅预览首帧。 */
internal fun attachmentBitmap(bytes: ByteArray): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val edge = maxOf(options.outWidth, options.outHeight)
    if (edge !in 1..32768 || options.outWidth.toLong() * options.outHeight > 64_000_000)
        throw AttachmentProblem("图片尺寸无效或过大")
    while (edge / options.inSampleSize > 2048) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw AttachmentProblem("无法解析图片")
}
