package dev.asmrmoon.data.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import androidx.core.graphics.get
import androidx.core.graphics.scale
import androidx.core.net.toUri
import dev.asmrmoon.data.remote.DirectoryAccess
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8

private const val BLOCK = 128 * 1024
private const val LIMIT = 8 * BLOCK
private const val PLAYLIST_PREFIX = 8192L

/** 仅选择完整且未加密的普通分片。范围响应可能在地址中间截断，最后一行不能直接拼入 URL。 */
internal fun firstHlsResource(base: HttpUrl, playlist: String, partial: Boolean = false): HttpUrl? {
    val complete = if (partial) playlist.substringBeforeLast('\n', "") else playlist
    val lines = complete.lineSequence().map { it.trim() }.toList()
    if (lines.firstOrNull() != "#EXTM3U" || lines.any {
        it.startsWith("#EXT-X-KEY") || it.startsWith("#EXT-X-MAP") ||
            it.startsWith("#EXT-X-BYTERANGE") || it.startsWith("#EXT-X-SESSION-KEY")
    }) return null
    val links = lines.filter { it.isNotEmpty() && !it.startsWith("#") }
    // 优先避开片头，主清单只选择一条码率线路。
    val uri = if (links.size >= 3 && lines.none { it.startsWith("#EXT-X-STREAM-INF") }) links[2]
        else links.firstOrNull() ?: return null
    return base.resolve(uri)?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
}

/** 按账号与路径缓存视频缩略帧。网络准备和原生解码分别限流，避免列表阻塞播放。 */
internal class VideoFrameCache(
    context: Context, private val api: DirectoryAccess, http: OkHttpClient,
    private val sessionScope: () -> String?,
) {
    private val directory = File(context.cacheDir, "video-frames")
    private val aspects = VideoAspectCache(File(context.cacheDir, "video-aspects"))
    private val revisions = VideoRevisions(File(context.cacheDir, "video-revisions"))

    /** 仅采纳刚收到的站点结果。过期目录快照不能把版本倒退到上一次访问。 */
    suspend fun observe(rows: List<MediaEntry>, owner: String?, current: () -> String?) = withContext(Dispatchers.IO) {
        val videos = rows.filter(::canRead)
        if (videos.isEmpty()) return@withContext
        lock.withLock {
            val scope = sessionScope() ?: return@withLock
            if (current() == owner) revisions.observe(scope, videos)
        }
    }

    fun revision(path: String) = revisions.changes.map {
        sessionScope()?.let { revisions.key(it, path) }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)
    // CDN 可能先于连接池关闭空闲连接。允许 OkHttp 重新连接，沿用取帧字节和超时上限。
    private val client = http.newBuilder().callTimeout(6, TimeUnit.SECONDS)
        .followSslRedirects(false).retryOnConnectionFailure(true).build()
    private val lock = Mutex()
    private val slots = Semaphore(4)
    private val decoders = Semaphore(2)
    private val paths = Array(64) { Mutex() }
    private val debug = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    private fun trace(message: String) {
        if (debug) android.util.Log.d("MoonFrames", message)
    }
    private val misses = MemoryCache<String, Unit>(128)
    @Volatile private var generation = 0
    /** 在同一把写锁下统计并淘汰过期帧，保留最新的 256 张，合计最多 24 MiB。 */
    private fun trimFrames(): Long {
        val now = System.currentTimeMillis()
        var bytes = 0L
        var count = 0
        val newest = directory.listFiles().orEmpty().map { it to it.lastModified() }.sortedByDescending { it.second }
        for ((file, modified) in newest) {
            val length = file.length()
            if (file.extension != "jpg" || now - modified !in 0 until 7 * DAY ||
                count >= 256 || bytes + length > 24L * 1024 * 1024) {
                if (!file.delete()) bytes += length
            } else {
                count++
                bytes += length
            }
        }
        return bytes
    }

    suspend fun bytes() = withContext(Dispatchers.IO) { lock.withLock { trimFrames() + aspects.bytes() + revisions.bytes() } }
    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock {
            generation++
            misses.clear()
            aspects.clear()
            revisions.clear()
            directory.deleteRecursively()
        }
    }

    private fun frameFile(item: MediaEntry, owner: String?, revision: String? = null): File {
        val id = revision ?: item.path
        val name = ("v2|" + owner.orEmpty() + "|" + id).encodeUtf8().sha256().hex()
        return File(directory, "$name.jpg")
    }
    suspend fun cached(item: MediaEntry, owner: String?) = withContext(Dispatchers.IO) {
        val revision = sessionScope()?.let { revisions.key(it, item.path) }
        frameFile(item, owner, revision).takeIf { fresh(it) }
            ?.also { trace("disk hit") }
    }
    private fun fresh(file: File) = file.isFile && System.currentTimeMillis() - file.lastModified() in 0 until 7 * DAY

    /** 离线封面只读取本地媒体。复用帧缓存与解码并发限制，文件变更后不复用旧帧。 */
    suspend fun offline(context: Context, row: dev.asmrmoon.data.local.entity.Offline): File? = withContext(Dispatchers.IO) {
        val item = row.entry ?: return@withContext null
        val owner = "offline:${row.date}"
        val file = frameFile(item, owner)
        val epoch = generation
        paths[file.name.hashCode() and paths.lastIndex].withLock {
            if (fresh(file)) return@withLock file
            try {
                val bitmap = decoders.withPermit {
                    val reader = MediaMetadataRetriever()
                    try {
                        if (item.kind == MediaType.HLS) {
                            val segment = dev.asmrmoon.data.local.validatePlaylist(File(row.storage))
                                .firstOrNull { it.extension.equals("ts", true) } ?: return@withPermit null
                            reader.setDataSource(segment.path)
                        } else reader.setDataSource(context, row.uri.toUri())
                        if (android.os.Build.VERSION.SDK_INT >= 27)
                            reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 384, 384)
                        else null
                    } finally { reader.release() }
                } ?: return@withLock null
                try {
                    lock.withLock {
                        if (epoch != generation) null else {
                            directory.mkdirs()
                            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                            trimFrames()
                            file
                        }
                    }
                } finally { bitmap.recycle() }
            } catch (_: Exception) { ensureActive(); null }
        }
    }

    /** 1、媒体服务记录实际显示比例。密码目录不写入，切换账号或清理期间开始的旧任务不回填。 */
    suspend fun rememberPlayback(path: String, ratio: Float) {
        val epoch = generation
        withContext(Dispatchers.IO) {
            val scope = sessionScope() ?: return@withContext
            lock.withLock {
                if (epoch == generation && scope == sessionScope() && !api.protected(path)) {
                    aspects.put(revisions.key(scope, path), ratio, measured = true)
                }
            }
        }
    }

    /** 2、优先读画幅索引。升级前已经生成的本地帧保留完整画面，只读 JPEG 头，不用站点裁切图猜方向。 */
    suspend fun aspect(item: MediaEntry, owner: String?, probe: Boolean): Float? = withContext(Dispatchers.IO) {
        if (!canRead(item)) return@withContext null
        val scope = sessionScope() ?: return@withContext null
        val key = revisions.key(scope, item.path)
        lock.withLock { aspects.get(key) }?.let { return@withContext it }
        cached(item, owner)?.let { file ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            metadataAspect(bounds.outWidth, bounds.outHeight, 0)?.let { return@withContext it }
        }
        if (!probe) return@withContext null
        // 2.a、仅展开的暂停视频才补查。与封面共享路径锁，拿到锁后再检查有无取帧结果。
        request(item, owner, metadataOnly = true)
        lock.withLock { if (scope == sessionScope()) aspects.get(key) else null }
    }

    private fun canRead(item: MediaEntry) =
        item.path.startsWith('/') && (item.kind == MediaType.VIDEO || item.kind == MediaType.HLS) &&
            !item.unavailable && item.restriction == null && !api.protected(item.path)

    suspend fun load(item: MediaEntry, owner: String?): File? = withContext(Dispatchers.IO) {
        request(item, owner, metadataOnly = false)
    }

    /** 3、相同条目串行复查磁盘缓存，清理前启动的旧请求不得回写。仅探测画幅时不解码缩略帧。 */
    private suspend fun request(item: MediaEntry, owner: String?, metadataOnly: Boolean): File? = coroutineScope {
        if (!canRead(item)) return@coroutineScope null
        val epoch = generation
        val scope = sessionScope()
        val key = scope?.let { revisions.key(it, item.path) }
        val file = frameFile(item, owner, key)
        val name = file.name
        val missKey = if (metadataOnly) "aspect:$name" else name
        val start = android.os.SystemClock.elapsedRealtime()
        // 同路径复用一次取帧，只有提交文件与清理缓存需要全局写锁。
        paths[name.hashCode() and paths.lastIndex].withLock {
            if (!metadataOnly && fresh(file)) return@withLock file
            if (metadataOnly && (key == null || lock.withLock { aspects.get(key) } != null ||
                    misses.get(missKey)?.fresh(MINUTE) == true)) return@withLock null
            if (misses.get(name)?.fresh(10 * MINUTE) == true) return@withLock null
            slots.withPermit {
                if (epoch != generation || scope != sessionScope() || !canRead(item)) return@withPermit null
                val ready = android.os.SystemClock.elapsedRealtime()
                var stage = "api"
                try {
                    val info = api.get(FileRequest(item.path)).checked()
                    if (info.locked != null) throw IOException()
                    val raw = info.rawUrl?.toHttpUrlOrNull()?.takeIf {
                        it.isHttps && it.username.isEmpty() && it.password.isEmpty()
                    } ?: throw IOException()
                    ensureActive()
                    val resolved = android.os.SystemClock.elapsedRealtime()
                    stage = "media"
                    val bitmap = extract(raw, item.kind == MediaType.HLS, metadataOnly) { aspect ->
                        lock.withLock {
                            ensureActive()
                            if (key != null && epoch == generation && scope == sessionScope() && canRead(item)) {
                                aspects.put(key, aspect, measured = false)
                            }
                        }
                    } ?: return@withPermit null
                    try {
                        lock.withLock commit@{
                            ensureActive()
                            if (epoch != generation || scope != sessionScope() || !canRead(item)) return@commit null
                            if (scope != null && key != revisions.key(scope, item.path)) return@commit null
                            directory.mkdirs()
                            val temp = File(directory, "pending")
                            temp.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it)) throw IOException() }
                            if (!temp.renameTo(file)) throw IOException()
                            trimFrames()
                            trace("queue=${ready-start}ms api=${resolved-ready}ms frame=${android.os.SystemClock.elapsedRealtime()-resolved}ms")
                            file
                        }
                    } finally { bitmap.recycle() }
                } catch (e: Exception) {
                    ensureActive()
                    trace("$stage ${e.javaClass.simpleName} after ${android.os.SystemClock.elapsedRealtime()-ready}ms")
                    lock.withLock { if (epoch == generation) misses.put(missKey, Timed(Unit)) }
                    null
                }
            }
        }
    }

    /** 1、仅取清单开头定位分片，大型清单不必整份下载。服务端忽略 Range 时也限制读取量。 */
    private fun hlsSegment(url: HttpUrl, job: Job): HttpUrl {
        var source = url
        repeat(2) {
            job.ensureActive()
            val request = Request.Builder().url(source).header("Range", "bytes=0-${PLAYLIST_PREFIX - 1}").build()
            val master = client.newCall(request).execute().use { response ->
                val range = response.header("Content-Range")
                if (response.code != 200 && !(response.code == 206 && range?.startsWith("bytes 0-") == true)) {
                    throw IOException()
                }
                val input = response.body.source()
                input.request(PLAYLIST_PREFIX)
                val count = minOf(input.buffer.size, PLAYLIST_PREFIX)
                val total = if (response.code == 206) range?.substringAfterLast('/')?.toLongOrNull()
                    else response.body.contentLength().takeIf { it >= 0 }
                val partial = total?.let { it > count } ?: (count == PLAYLIST_PREFIX || response.code == 206)
                val text = input.readUtf8(count)
                source = firstHlsResource(response.request.url, text, partial) ?: throw IOException()
                text.contains("#EXT-X-STREAM-INF")
            }
            if (!master) return source
        }
        throw IOException()
    }

    /** 2、先准备媒体首块，再占用解码名额。最多两个解码器，其他请求可并行等待网络。 */
    private suspend fun extract(
        url: HttpUrl, hls: Boolean, metadataOnly: Boolean, onAspect: suspend (Float) -> Unit,
    ): Bitmap? {
        val job = currentCoroutineContext().job
        val source = if (hls) hlsSegment(url, job) else url
        val data = RangeSource(client, source, job, hls)
        try {
            val preview = data.prepare()
            return decoders.withPermit {
                job.ensureActive()
                // 2.a、关键帧较大或片头全黑时，沿用同一份首块和剩余读取预算继续探测。
                if (preview != null) {
                    try {
                        return@withPermit decode(preview, true, metadataOnly, onAspect)
                    } catch (e: Exception) {
                        job.ensureActive()
                        if (e !is IOException && e !is RuntimeException) throw e
                        trace("retry with extended TS prefix")
                    }
                }
                decode(data, hls, metadataOnly, onAspect)
            }
        } finally { data.close() }
    }

    /** 3、按预览尺寸解码，跳过黑帧，完整画面交给各视口居中裁切。 */
    private suspend fun decode(
        data: MediaDataSource, hls: Boolean, metadataOnly: Boolean, onAspect: suspend (Float) -> Unit,
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(data)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: throw IOException()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: throw IOException()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            onAspect(metadataAspect(w, h, rotation) ?: throw IOException())
            if (metadataOnly) return null
            val scale = minOf(1f, 640f / maxOf(w, h))
            val width = (w * scale).toInt().coerceAtLeast(1)
            val height = (h * scale).toInt().coerceAtLeast(1)
            val sync = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            for (time in if (hls) longArrayOf(0, 1_500_000) else longArrayOf(4_000_000, 0)) {
                val frame = if (android.os.Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(time, sync, width, height)
                } else {
                    if (w.toLong() * h > 4_194_304L) throw IOException()
                    val full = retriever.getFrameAtTime(time, sync) ?: continue
                    val rotated = rotation % 180 != 0
                    full.scale(if (rotated) height else width, if (rotated) width else height)
                        .also { if (it !== full) full.recycle() }
                } ?: continue
                if ((1..7).any { x -> (1..7).any { y ->
                    val rgb = frame[x * frame.width / 8, y * frame.height / 8]
                    (rgb and 0xe0e0e0) != 0
                } }) return frame
                frame.recycle()
            }
            throw IOException()
        } finally { retriever.release() }
    }
}

/** MPEG-TS 可从分片头解出关键帧，避免解码器到分片尾部探测时长。普通 MP4 保留按需跳读索引。 */
private class RangeSource(private val client: OkHttpClient, private val url: HttpUrl,
                          private val job: Job, private val hls: Boolean) : MediaDataSource() {
    private val blockSize = if (hls) 2 * BLOCK else BLOCK
    private val blocks = mutableMapOf<Long, ByteArray>()
    private var length = -1L
    private var transportStream = false
    private val started = System.nanoTime()
    private var requests = 0
    private fun block(start: Long) = blocks.getOrPut(start) {
        if (!job.isActive) throw IOException()
        if (++requests > LIMIT / blockSize || System.nanoTime() - started > 9_000_000_000L) throw IOException()
        val request = Request.Builder().url(url).header("Range", "bytes=$start-${start + blockSize - 1}").build()
        client.newCall(request).execute().use { response ->
            val body = response.body
            val range = response.header("Content-Range")
            when {
                response.code == 206 && range?.startsWith("bytes $start-") == true ->
                    length = range.substringAfterLast('/').toLongOrNull() ?: -1
                response.code == 200 && start == 0L -> length = body.contentLength()
                else -> throw IOException()
            }
            val input = body.source()
            input.request(blockSize.toLong())
            val bytes = input.readByteArray(minOf(input.buffer.size, blockSize.toLong()))
            if (start == 0L) transportStream = hls && isTransportStream(bytes)
            // TS 回退仍只看预算内的连续数据，防止取时长时跳到尾块，挤占关键帧所需的读取次数。
            if (transportStream) length = previewLength(length)
            bytes
        }
    }

    /** 预读首块。TS 前缀可独立解码，预览解码器释放时不能清掉回退所需的原始块。 */
    fun prepare(): MediaDataSource? {
        val bytes = block(0)
        if (!transportStream || length == bytes.size.toLong()) return null
        return object : MediaDataSource() {
            override fun getSize() = bytes.size.toLong()
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (size == 0) return 0
                if (position < 0 || position >= bytes.size) return -1
                return this@RangeSource.readAt(position, buffer, offset, size)
            }
            override fun close() = Unit
        }
    }
    @Synchronized override fun getSize(): Long {
        if (length < 0) block(0)
        return length
    }
    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || length >= 0 && position >= length) return -1
        val index = (position % blockSize).toInt()
        val bytes = block(position - index)
        val n = minOf(size, bytes.size - index)
        if (n <= 0) return -1
        bytes.copyInto(buffer, offset, index, index + n)
        return n
    }
    override fun close() = blocks.clear()
}

/** 连续三个 188 字节包的同步字节均匹配时，才能按传输流处理前缀。 */
internal fun isTransportStream(bytes: ByteArray) = bytes.size >= 3 * 188 &&
    (0..2).all { bytes[it * 188] == 0x47.toByte() }

/** 分片总长未知时同样限制探测范围，不能让解码器读到预算以外。 */
internal fun previewLength(length: Long) = if (length < 0) LIMIT.toLong() else minOf(length, LIMIT.toLong())
