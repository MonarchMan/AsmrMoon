package dev.asmrmoon.data.cache

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import dev.asmrmoon.data.repository.SourceInfo
import dev.asmrmoon.util.classify
import dev.asmrmoon.model.MediaType
import okio.ByteString.Companion.encodeUtf8
import java.io.File

/** 1、先鉴权，再按账号、路径及版本共享普通文件的字节。无可靠版本时不跨请求拼接。 */
internal fun mediaBlockKey(user: String?, path: String, source: SourceInfo): String? {
    if (classify(path, false) !in listOf(MediaType.AUDIO, MediaType.VIDEO)) return null
    return mediaVersion(user, path, source)
}

/** 点播清单版本只参与生成分片键，不能作为清单本身的磁盘键。 */
internal fun mediaVersion(user: String?, path: String, source: SourceInfo): String? {
    if (user == "已保存的账号" || source.size == null || source.modified == null) return null
    val scope = user?.let { "user:$it" } ?: "guest"
    return "$scope\u0000$path\u0000${source.size}\u0000${source.modified}".encodeUtf8().sha256().hex()
}

/** 2、独立的可回收媒体区。只有加载线程和下载线程会初始化磁盘索引。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class MediaBlocks(private val app: Context) {
    val playlists = HlsBlocks()
    private val cache by lazy {
        SimpleCache(File(app.cacheDir, "media-blocks"), LeastRecentlyUsedCacheEvictor(512L * 1024 * 1024),
            StandaloneDatabaseProvider(app))
    }
    fun bytes() = cache.cacheSpace
    fun clear() {
        playlists.clear()
        cache.keys.forEach { cache.removeResource(it) }
    }
    fun invalidate(key: String) = cache.removeResource(key)

    /** 3、上游独占签名地址。即使发生 CDN 重定向，Media3 的元数据也只看到逻辑 URI。 */
    fun reader(upstream: DataSource, remote: Uri, key: String): DataSource {
        val logical = "moon-cache://media/$key".toUri()
        val privateSource = object : DataSource by upstream {
            override fun open(dataSpec: DataSpec) = upstream.open(dataSpec.withUri(remote))
            override fun getUri() = logical
        }
        // 4、已提交的片段立即可用。遇到另一个写入者时允许播放器直接联网，避免与缓冲让行互相等待。
        val reader = CacheDataSource(cache, privateSource, FileDataSource(), CacheDataSink(cache, 2L * 1024 * 1024),
            CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR, null)
        return object : DataSource by reader {
            override fun open(dataSpec: DataSpec): Long = reader.open(dataSpec.buildUpon()
                .setKey(key).setUri(logical).setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
        }
    }
}
