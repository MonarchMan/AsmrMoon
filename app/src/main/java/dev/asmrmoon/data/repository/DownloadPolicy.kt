package dev.asmrmoon.data.repository

import com.google.gson.JsonElement
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.PasswordRequired
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import retrofit2.HttpException
import java.io.File
import dev.asmrmoon.data.local.DownloadSink
import java.io.IOException
import java.io.FileNotFoundException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.security.MessageDigest

/** 媒体拒绝旧地址时允许再申请一次。站点拒绝访问、文件格式错误等直接交给用户处理。 */
internal class MediaFailure(val code: Int) : IOException()

/** Media3 会包装上游网络错误。只保留固定提示，不能把含签名的异常文本交给 UI 或数据库。 */
internal enum class ConnectionIssue(val label: String) {
    DNS("域名解析失败"), TIMEOUT("网络请求超时"), CONNECTION("网络连接中断")
}

/** 只对连接阶段和传输中的网络故障等待恢复。证书、鉴权和本地存储错误不能触发网络重连。 */
internal fun Throwable.connectionIssue(): ConnectionIssue? {
    for (error in generateSequence(this) { it.cause }.take(10)) {
        when (error) {
            is SSLException, is SiteError, is MediaFailure, is ExportProblem, is HttpException,
            is PasswordRequired, is SecurityException, is FileNotFoundException -> return null
            is UnknownHostException -> return ConnectionIssue.DNS
            is SocketTimeoutException -> return ConnectionIssue.TIMEOUT
            is SocketException -> return ConnectionIssue.CONNECTION
        }
    }
    return null
}

/** 写入、权限、站点与媒体请求分别报告。未知 I/O 不推断为磁盘不足。 */
internal fun Exception.downloadMessage(fallback: String = "下载未完成，请重试"): String {
    connectionIssue()?.let { return it.label + "，请检查网络后重试" }
    return when (this) {
        is ExportProblem -> message!!
        is PasswordRequired -> "请先解锁所在目录"
        is MediaFailure -> "媒体服务返回 HTTP $code"
        is SiteError -> "站点返回 $status"
        is HttpException -> "站点返回 HTTP ${code()}"
        is SecurityException -> "无法访问下载目录，请检查存储权限"
        is FileNotFoundException -> "下载文件不可用，请检查存储位置"
        else -> if (causedByTls()) "安全连接失败，请检查网络和系统时间" else fallback
    }
}

private fun Throwable.causedByTls() = generateSequence(this) { it.cause }.take(10).any { it is SSLException }

/** 仅包住本地写入，不捕获网络读取。系统可能在容量检查后回收文件或拒绝写入。 */
internal inline fun <T> writingDownload(write: () -> T): T = try {
    write()
} catch (e: ExportProblem) {
    throw e
} catch (_: IOException) {
    throw ExportProblem("无法写入下载文件，请检查存储位置和可用空间")
}

/** 1、只对暂时性故障退避。再次执行整个文件请求以获取新签名，断点由传输层校验。 */
internal suspend fun <T> retryDownload(
    waiting: ((Int) -> Unit)? = null,
    sleep: suspend (Long) -> Unit = { delay(it) },
    run: suspend () -> T
): T {
    var renewed = false
    var retries = 0
    while (true) {
        try { return run() }
        catch (e: Exception) {
            // 1.a、队列接管网络退避，目录订阅的独立扫描仍按短退避处理。主动暂停触发的断流不重试。
            currentCoroutineContext().ensureActive()
            if ((waiting != null && e.connectionIssue() != null) || e.causedByTls()) throw e
            val code = when (e) {
                is MediaFailure -> e.code
                is SiteError -> e.status
                is HttpException -> e.code()
                is ExportProblem, is PasswordRequired, is FileNotFoundException -> throw e
                is IOException -> null
                else -> throw e
            }
            if (e is MediaFailure && (code == 401 || code == 403) && !renewed) {
                renewed = true
                continue
            }
            if (code != null && code !in 500..599 && code !in listOf(408, 429)) throw e
            if (retries >= 3) throw e
            val seconds = 1 shl retries++
            if (waiting == null) sleep(seconds * 1000L)
            else {
                for (remaining in seconds downTo 1) {
                    waiting(remaining)
                    sleep(1000L)
                }
                waiting(0)
            }
        }
    }
}

/** 2、只使用站点显式提供的完整十六进制校验值，跳过 multipart ETag、未知算法和缺失字段。 */
internal fun verifyHash(file: DownloadSink, hashes: JsonElement?, check: () -> Unit) {
    val values = hashes?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet() ?: return
    for (name in listOf("SHA-256", "SHA-1", "MD5")) {
        val hash = values.firstOrNull { it.key.replace("-", "").equals(name.replace("-", ""), true) }
            ?.value?.takeIf { it.isJsonPrimitive }?.asString ?: continue
        val digest = MessageDigest.getInstance(name)
        if (hash.length != digest.digestLength * 2 || !hash.all { it.digitToIntOrNull(16) != null }) continue
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                check()
                val n = stream.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        if (!digest.digest().contentEquals(hash.chunked(2).map { it.toInt(16).toByte() }.toByteArray()))
            throw ExportProblem("文件校验失败，请重试")
        return
    }
}

/** 3、只计当前可写空间，不把需要系统回收其他应用缓存的容量计入可用值。 */
@android.annotation.SuppressLint("UsableSpace")
internal fun writableBytes(directory: File) = directory.usableSpace

/** 为系统保留空间。未知长度的流在写入过程中再次检查。 */
internal fun requireSpace(directory: File, remaining: Long) {
    val free = writableBytes(directory)
    if (free - 32L * 1024 * 1024 < remaining.coerceAtLeast(0)) throw ExportProblem("存储空间不足，请清理后重试")
}
