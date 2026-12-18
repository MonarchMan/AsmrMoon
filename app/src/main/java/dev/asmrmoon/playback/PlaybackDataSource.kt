package dev.asmrmoon.playback

import android.os.SystemClock
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InterruptedIOException
import java.io.File
import dev.asmrmoon.data.repository.OfflineLibrary

/** 离线入口绝不静默消耗流量。 */
internal class OfflineMissing : IOException()

/** 每个 Media3 数据源独立持有短期地址。初次播放重新鉴权，短时间内的 Range 重开复用同一地址。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackDataSource(
    private val upstream: DataSource, private val resolver: MediaUrlResolver,
    private val library: OfflineLibrary, private val root: File, private val owner: () -> String?,
) : DataSource by upstream {
    private data class Link(val path: String, val owner: String?, val url: String, val created: Long)
    private var link: Link? = null

    override fun open(dataSpec: DataSpec): Long {
        // 1、只接受远程 HTTP 和私有区内生成的 HLS 分片，禁止外部清单读取任意本地文件。
        val uri = dataSpec.uri
        if (uri.scheme == "file") {
            val file = File(uri.path ?: throw OfflineMissing()).canonicalFile
            if (!file.startsWith(root.canonicalFile) || !file.parentFile!!.name.startsWith("hls-")) throw OfflineMissing()
            return upstream.open(dataSpec)
        }
        if (uri.scheme == "https" || uri.scheme == "http") return upstream.open(dataSpec)
        if (uri.scheme != "moon") throw OfflineMissing()
        val path = uri.path?.takeIf { it.startsWith('/') } ?: throw IOException("缺少媒体路径")
        // 2、Media3 加载线程查索引并保留 Range。HLS 返回真实文件 URI 以便解析子清单。
        val file = runBlocking { library.find(path) }
        if (file != null) {
            val source = if (file.storage.isEmpty()) file.uri.toUri() else android.net.Uri.fromFile(File(file.storage))
            try { return upstream.open(dataSpec.withUri(source)) }
            catch (_: IOException) { upstream.close() }
            catch (_: SecurityException) { upstream.close() }
        }
        if (uri.authority == "offline") throw OfflineMissing()
        val user = owner()
        val cached = link?.takeIf { dataSpec.position > 0 && it.path == path && it.owner == user &&
            SystemClock.elapsedRealtime() - it.created in 0 until 60_000L }
        if (cached != null) {
            try { return upstream.open(dataSpec.withUri(cached.url.toUri())) }
            catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode != 401 && e.responseCode != 403) throw e
                upstream.close()
            }
        }
        // 3、旧 CDN 地址遭拒只换签一次。站点拒绝授权时直接将错误交还播放器。
        link = null
        val url = try { runBlocking { resolver.resolve(path) } }
        catch (e: InterruptedException) { throw InterruptedIOException() }
        catch (e: IOException) { throw e }
        catch (e: Exception) { throw IOException("无法解析媒体地址", e) }
        if (owner() != user) throw IOException("账号已变更，请重新播放")
        val size = upstream.open(dataSpec.withUri(url.toUri()))
        link = Link(path, user, url, SystemClock.elapsedRealtime())
        return size
    }
}
