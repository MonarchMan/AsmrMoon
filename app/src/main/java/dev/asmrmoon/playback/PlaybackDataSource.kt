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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import dev.asmrmoon.data.repository.OfflineLease

/** 离线入口绝不静默消耗流量。 */
internal class OfflineMissing : IOException()

/** 每个 Media3 数据源独立持有短期地址。初次播放重新鉴权，短时间内的 Range 重开复用同一地址。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackDataSource(
    private val upstream: DataSource, private val resolver: MediaUrlResolver,
    private val lease: OfflineLease?, private val root: File,
    private val blocks: dev.asmrmoon.data.cache.MediaBlocks,
    private val opened: OpenedSources,
    private val protected: (String) -> Boolean, private val owner: () -> String?,
) : DataSource by upstream {
    private data class Link(val path: String, val owner: String?, val url: String, val created: Long, val key: String?)
    private var link: Link? = null

    private var active = upstream
    private var position = 0L
    private var request: DataSpec? = null
    private var manifest: java.io.ByteArrayOutputStream? = null
    private var manifestVersion: String? = null
    private var manifestOwner: String? = null

    /** 清单保持原始 CDN 基址，读完后登记可共享的点播分片，最多收集 2 MiB。 */
    private fun playlist(spec: DataSpec, user: String?, version: String): Long {
        manifest = java.io.ByteArrayOutputStream()
        manifestVersion = version
        manifestOwner = user
        return upstream.open(spec)
    }

    /** 普通文件和已确认的分片共享缓存。缓存读写异常时从原位置直读，避免中断播放。 */
    private fun openLink(spec: DataSpec, resolved: Link): Long {
        val key = resolved.key
        val remote = spec.withUri(resolved.url.toUri())
        if (key == null) return upstream.open(remote)
        request = remote
        position = 0
        try {
            active = blocks.reader(upstream, remote.uri, key)
            return active.open(remote)
        } catch (_: androidx.media3.datasource.cache.Cache.CacheException) {
            return bypass()
        }
    }

    private fun bypass(): Long {
        runCatching { active.close() }
        active = upstream
        return upstream.open(requireNotNull(request).subrange(position))
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = try { active.read(buffer, offset, length) }
        catch (e: IOException) {
            if (active === upstream || e is HttpDataSource.HttpDataSourceException) throw e
            bypass()
            upstream.read(buffer, offset, length)
        }
        if (n > 0) position += n
        manifest?.let { capture ->
            when {
                n < 0 -> {
                    manifest = null
                    if (manifestOwner == owner()) blocks.playlists.register(manifestOwner,
                        requireNotNull(manifestVersion), upstream.uri.toString(), capture.toString("UTF-8"))
                }
                capture.size() + n > 2 * 1024 * 1024 -> manifest = null
                n > 0 -> capture.write(buffer, offset, n)
            }
        }
        return n
    }

    override fun getUri() = active.uri
    override fun getResponseHeaders() = active.responseHeaders
    override fun close() {
        manifest = null
        try { active.close() } finally { active = upstream; request = null }
    }

    override fun open(dataSpec: DataSpec): Long {
        // 1、只接受远程 HTTP 和私有区内生成的 HLS 分片，禁止外部清单读取任意本地文件。
        val uri = dataSpec.uri
        if (uri.scheme == "file") {
            val file = File(uri.path ?: throw OfflineMissing()).canonicalFile
            if (!file.startsWith(root.canonicalFile) || !file.parentFile!!.name.startsWith("hls-")) throw OfflineMissing()
            return upstream.open(dataSpec)
        }
        if (uri.scheme == "https" || uri.scheme == "http") {
            val url = uri.toString().toHttpUrlOrNull() ?: throw IOException("无效媒体地址")
            val user = owner()
            val ref = blocks.playlists.find(user, url) ?: return upstream.open(dataSpec)
            if (ref.playlist) return playlist(dataSpec, user, ref.version)
            return openLink(dataSpec, Link("", user, url.toString(), 0, dev.asmrmoon.data.cache.segmentKey(ref.version, url)))
        }
        if (uri.scheme != "moon" || (uri.authority != "track" && uri.authority != "offline")) throw OfflineMissing()
        val path = uri.path?.takeIf { it.startsWith('/') } ?: throw IOException("缺少媒体路径")
        // 2、同一媒体源重开 Range 与读取 HLS 分片期间固定版本。非 moon 来源不能借用离线索引。
        val binding = lease ?: throw OfflineMissing()
        val file = try { runBlocking { binding.find(path) } }
        catch (_: InterruptedException) { throw InterruptedIOException() }
        if (file != null) {
            val source = if (file.storage.isEmpty()) file.uri.toUri() else android.net.Uri.fromFile(File(file.storage))
            try { return upstream.open(dataSpec.withUri(source)).also { opened.opened(path, file.uri) } }
            catch (_: IOException) { upstream.close() }
            catch (_: SecurityException) { upstream.close() }
        }
        // 旧索引不保证文件仍在。仅在网络源确实打开后才允许上报听音。
        opened.invalidate(path)
        if (uri.authority == "offline") throw OfflineMissing()
        val user = owner()
        val cached = link?.takeIf { dataSpec.position > 0 && it.path == path && it.owner == user &&
            SystemClock.elapsedRealtime() - it.created in 0 until 60_000L }
        if (cached != null) {
            try { return openLink(dataSpec, cached).also { opened.opened(path, null) } }
            catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode != 401 && e.responseCode != 403) throw e
                close()
            }
        }
        // 3、旧 CDN 地址遭拒只换签一次。站点拒绝授权时直接将错误交还播放器。
        link = null
        val (url, source) = try { runBlocking { resolver.resource(path) } }
        catch (e: InterruptedException) { throw InterruptedIOException() }
        catch (e: IOException) { throw e }
        catch (e: Exception) { throw IOException("无法解析媒体地址", e) }
        if (owner() != user) throw IOException("账号已变更，请重新播放")
        if (path.endsWith(".m3u8", true) && !protected(path)) {
            dev.asmrmoon.data.cache.mediaVersion(user, path, source)?.let {
                return playlist(dataSpec.withUri(url.toUri()), user, it).also { opened.opened(path, null) }
            }
        }
        val key = if (protected(path)) null else dev.asmrmoon.data.cache.mediaBlockKey(user, path, source)
        val resolved = Link(path, user, url, SystemClock.elapsedRealtime(), key)
        val size = openLink(dataSpec, resolved)
        opened.opened(path, null)
        link = resolved
        return size
    }
}
