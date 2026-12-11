package dev.asmrmoon.data.cache

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import androidx.core.graphics.get
import androidx.core.graphics.scale
import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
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

// Read only ordinary, unencrypted media. Never pass site headers to a playlist or segment.
internal fun firstHlsResource(base: HttpUrl, playlist: String): HttpUrl? {
    val lines = playlist.lineSequence().map { it.trim() }.toList()
    if (lines.firstOrNull() != "#EXTM3U" || lines.any {
        it.startsWith("#EXT-X-KEY") || it.startsWith("#EXT-X-MAP") ||
            it.startsWith("#EXT-X-BYTERANGE") || it.startsWith("#EXT-X-SESSION-KEY")
    }) return null
    val links = lines.filter { it.isNotEmpty() && !it.startsWith("#") }
    // Avoid opening slates. For a master playlist select one rendition, never mix variants.
    val uri = if (links.size > 3 && lines.none { it.startsWith("#EXT-X-STREAM-INF") }) links[2]
        else links.firstOrNull() ?: return null
    return base.resolve(uri)?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
}

internal class VideoFrameCache(context: Context, private val api: AsmrMoonApi, http: OkHttpClient) {
    private val directory = File(context.cacheDir, "video-frames")
    private val client = http.newBuilder().callTimeout(6, TimeUnit.SECONDS)
        .followSslRedirects(false).retryOnConnectionFailure(false).build()
    private val lock = Mutex()
    private val slots = Semaphore(2)
    private val paths = Array(64) { Mutex() }
    private val debug = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    private fun trace(message: String) {
        if (debug) android.util.Log.d("MoonFrames", message)
    }
    private val misses = MemoryCache<String, Unit>(128)
    @Volatile private var generation = 0
    fun bytes() = directory.listFiles()?.sumOf { it.length() } ?: 0L
    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock {
            generation++
            misses.clear()
            directory.deleteRecursively()
        }
    }

    private fun frameFile(item: MediaEntry, owner: String?): File {
        val name = ("v2|" + owner.orEmpty() + "|" + item.path).encodeUtf8().sha256().hex()
        return File(directory, "$name.jpg")
    }
    suspend fun cached(item: MediaEntry, owner: String?) = withContext(Dispatchers.IO) {
        frameFile(item, owner).takeIf { it.isFile && System.currentTimeMillis() - it.lastModified() in 0 until 7 * DAY }
            ?.also { trace("disk hit") }
    }

    suspend fun load(item: MediaEntry, owner: String?): File? = withContext(Dispatchers.IO) {
        val epoch = generation
        val file = frameFile(item, owner)
        val name = file.name
        val start = android.os.SystemClock.elapsedRealtime()
        // Equal paths share a lock. Only file commits and cache clear need the global lock.
        paths[name.hashCode() and paths.lastIndex].withLock {
            if (cached(item, owner) != null) return@withLock file
            if (misses.get(name)?.fresh(10 * MINUTE) == true) return@withLock null
            slots.withPermit {
                if (epoch != generation) return@withPermit null
                val ready = android.os.SystemClock.elapsedRealtime()
                var stage = "api"
                try {
                    val info = api.get(FileRequest(item.path)).checked()
                    val raw = info.rawUrl?.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: throw IOException()
                    ensureActive()
                    val resolved = android.os.SystemClock.elapsedRealtime()
                    stage = "media"
                    val bitmap = extract(raw, item.kind == MediaType.HLS, coroutineContext.job)
                    try {
                        lock.withLock commit@{
                            ensureActive()
                            if (epoch != generation) return@commit null
                            directory.mkdirs()
                            val temp = File(directory, "pending")
                            temp.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it)) throw IOException() }
                            if (!temp.renameTo(file)) throw IOException()
                            directory.listFiles()?.sortedByDescending { it.lastModified() }?.drop(256)?.forEach { it.delete() }
                            trace("queue=${ready-start}ms api=${resolved-ready}ms frame=${android.os.SystemClock.elapsedRealtime()-resolved}ms")
                            file
                        }
                    } finally { bitmap.recycle() }
                } catch (e: Exception) {
                    ensureActive()
                    trace("$stage ${e.javaClass.simpleName} after ${android.os.SystemClock.elapsedRealtime()-ready}ms")
                    lock.withLock { if (epoch == generation) misses.put(name, Timed(Unit)) }
                    null
                }
            }
        }
    }

    private fun extract(url: HttpUrl, hls: Boolean, job: Job): Bitmap {
        var source = url
        if (hls) {
            for (level in 0..1) {
                job.ensureActive()
                val request = Request.Builder().url(source).build()
                val master = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException()
                    val body = response.body
                    if (body.source().request(BLOCK.toLong() + 1)) throw IOException()
                    val text = body.string()
                    source = firstHlsResource(response.request.url, text) ?: throw IOException()
                    text.contains("#EXT-X-STREAM-INF")
                }
                if (!master) break
                if (level == 1) throw IOException()
            }
        }
        trace("manifest ready hls=$hls")
        val retriever = MediaMetadataRetriever()
        val data = RangeSource(client, source, job, if (hls) 2 * BLOCK else BLOCK)
        try {
            retriever.setDataSource(data)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: throw IOException()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: throw IOException()
            if (w <= 0 || h <= 0) throw IOException()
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
                    full.scale(width, height).also { if (it !== full) full.recycle() }
                } ?: continue
                if ((1..7).any { x -> (1..7).any { y ->
                    val rgb = frame[x * frame.width / 8, y * frame.height / 8]
                    (rgb and 0xe0e0e0) != 0
                } }) return frame
                frame.recycle()
            }
            throw IOException()
        } finally {
            retriever.release()
            data.close()
        }
    }
}

// Android's retriever may seek to the MP4 index at EOF. Cap total reads even if the server ignores Range.
private class RangeSource(private val client: OkHttpClient, private val url: HttpUrl,
                          private val job: Job, private val blockSize: Int) : MediaDataSource() {
    private val blocks = mutableMapOf<Long, ByteArray>()
    private var length = -1L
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
            input.readByteArray(minOf(input.buffer.size, blockSize.toLong()))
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
