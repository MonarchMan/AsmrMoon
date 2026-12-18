package dev.asmrmoon.data.repository

import com.google.gson.JsonElement
import dev.asmrmoon.data.remote.SiteError
import kotlinx.coroutines.delay
import retrofit2.HttpException
import java.io.File
import dev.asmrmoon.data.local.DownloadSink
import java.io.IOException
import java.security.MessageDigest

/** 媒体拒绝旧地址时允许再申请一次。站点拒绝访问、文件格式错误等直接交给用户处理。 */
internal class MediaFailure(val code: Int) : IOException()

/** 1、只对暂时性故障退避。再次执行整个文件请求以获取新签名，断点由传输层校验。 */
internal suspend fun <T> retryDownload(
    waiting: (Int) -> Unit = {},
    sleep: suspend (Long) -> Unit = { delay(it) },
    run: suspend () -> T
): T {
    var renewed = false
    var retries = 0
    while (true) {
        try { return run() }
        catch (e: Exception) {
            val code = when (e) {
                is MediaFailure -> e.code
                is SiteError -> e.status
                is HttpException -> e.code()
                is ExportProblem, is javax.net.ssl.SSLHandshakeException -> throw e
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
            waiting(seconds)
            sleep(seconds * 1000L)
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
