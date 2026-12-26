package dev.asmrmoon

import androidx.media3.common.Player
import androidx.media3.session.MediaController
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.validatePlaylist
import dev.asmrmoon.data.repository.SpaceGroup
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.playback.queueItem
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.ByteString.Companion.decodeHex

/** 隔离包内的点播站点。同路径两版清单长度不同，分片地址按版本、序号区分，避免归档去重。 */
internal class OfflineHlsSample {
    val path = "/samples/update.m3u8"
    val requests = AtomicInteger()
    @Volatile private var manifest = ByteArray(0)
    private val silence by lazy {
        // 48 kHz 双声道静音 AAC，每帧 1024 个样本，375 帧恰好 8 秒。
        val frame = "fff14c8001bffc211004608c1c".decodeHex().toByteArray()
        ByteArray(375 * frame.size) { frame[it % frame.size] }
    }

    /** 只切换模拟服务器的当前版本，下载、改写清单和发布均走正式路径。 */
    fun publish(count: Int): MediaEntry {
        manifest = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:8")
            appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
            repeat(count) {
                appendLine("#EXTINF:8.0,")
                appendLine("part.aac?v=$count&i=$it")
            }
            appendLine("#EXT-X-ENDLIST")
        }.toByteArray()
        return MediaEntry(path, MediaType.HLS, bytes = manifest.size.toLong())
    }

    fun metadata() = """{"raw_url":"https://asmrmoon.com/sample.m3u8","size":${manifest.size}}"""

    /** 统计实际媒体读取次数，用于区分本地命中和意外的联网回退。 */
    fun response(request: Request): Response? {
        val body = when (request.url.encodedPath) {
            "/sample.m3u8" -> manifest.toResponseBody("application/vnd.apple.mpegurl".toMediaType())
            "/part.aac" -> silence.toResponseBody("audio/aac".toMediaType())
            else -> return null
        }
        requests.incrementAndGet()
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body(body).build()
    }
}

/** 经同一仓库调度真实传输，索引、媒体长度及完整分片集必须指向同一版本。 */
internal suspend fun SmokeApp.downloadHls(count: Int): Offline = withTimeout(25_000) {
    val item = hlsSample.publish(count)
    downloads.enqueue(item)
    downloads.drain { _, _ -> }
    val file = checkNotNull(downloads.find(item.path))
    check(file.sourceSize == item.bytes && validatePlaylist(File(file.storage)).size == count + 1)
    downloads.files.first { it[item.path] == file }
    file
}

/** 旧会话需能读取仍未预读的分片，释放后回收旧目录，新会话使用刚发布的清单。 */
fun SmokeApp.verifyOfflineUpdate(player: MediaController, report: (String) -> Unit) = runBlocking(Dispatchers.IO) {
    check(packageName == "dev.asmrmoon.uitest")
    val path = hlsSample.path
    suspend fun stop() = withContext(Dispatchers.Main) {
        player.pause()
        player.stop()
        player.clearMediaItems()
    }
    suspend fun play() = withContext(Dispatchers.Main) {
        player.setMediaItem(queueItem(path, localOnly = true))
        player.prepare()
        player.play()
    }
    // 只有真实推进过播放位置才算成功，不能把 seek 后立刻可见的目标位置当成已读到分片。
    suspend fun awaitPlayback(file: Offline, duration: Long, position: Long) = withTimeout(12_000) {
        while (!withContext(Dispatchers.Main) {
            check(player.playerError == null)
            player.currentMediaItem?.mediaId == file.path && player.isPlaying && player.duration == duration &&
                player.currentPosition >= position + 350 && memory.opened.unchanged(file.path, file.uri)
        }) delay(80)
    }
    suspend fun clearSample() {
        downloads.tasks.first().filter { it.path == path }.forEach { downloads.change(it.id, "cancel") }
        downloads.find(path)?.let { downloads.delete(listOf(it)) }
    }
    report("准备独立 HLS 样本")
    stop()
    clearSample()
    val repeat = withContext(Dispatchers.Main) { player.repeatMode }
    var wave: File? = null
    try {
        // 1、400 秒超过最大预读窗口，确保后续跳转需要新开旧版分片文件。
        report("下载并校验 50 个静音分片")
        val old = downloadHls(50)
        val folder = checkNotNull(File(old.storage).parentFile)
        report("离线播放 400 秒旧版")
        play()
        awaitPlayback(old, 400_000, 0)
        // 2、更新时旧版持续播放。清理未使用缓存也不得回收正在使用的目录。
        report("播放中发布 16 秒新版并清理未使用缓存")
        val next = downloadHls(2)
        check(old.uri != next.uri)
        val requests = hlsSample.requests.get()
        downloads.space(SpaceGroup.UNUSED)
        check(validatePlaylist(File(old.storage)).size == 51)
        report("跳转至旧版未预读的第 350 秒")
        withContext(Dispatchers.Main) {
            check(player.bufferedPosition < 350_000)
            player.seekTo(350_000)
        }
        awaitPlayback(old, 400_000, 350_000)
        // 3、停止并移除队列，等待旧版自动回收，必须仍能按同一路径打开新版。
        report("释放旧会话并回收旧目录")
        stop()
        withTimeout(10_000) { while (folder.exists()) delay(80) }
        report("同一路径重新离线播放 16 秒新版")
        // 避免短队列循环时提前预读首项，使下一步能够独立验证切走和回切。
        withContext(Dispatchers.Main) { player.repeatMode = Player.REPEAT_MODE_OFF }
        play()
        awaitPlayback(next, 16_000, 0)
        check(hlsSample.requests.get() == requests)
        // 4、沿用同一队列，切到本地静音 WAV 再切回。回切应重读新清单，不能沿用旧时长或旧分片。
        report("追加本地静音曲目并发布 24 秒版本")
        wave = localSample()
        val second = checkNotNull(downloads.find(samplePath))
        withContext(Dispatchers.Main) { player.addMediaItem(queueItem(samplePath, localOnly = true)) }
        val replacement = downloadHls(3)
        val beforeSwitch = hlsSample.requests.get()
        val previous = checkNotNull(File(next.storage).parentFile)
        check(next.uri != replacement.uri && previous.exists())
        report("保留队列切至静音 WAV 并释放上一版 HLS")
        withContext(Dispatchers.Main) { player.seekTo(1, 0) }
        awaitPlayback(second, 30_000, 0)
        withTimeout(10_000) { while (previous.exists()) delay(80) }
        report("同一队列切回首项并播放 24 秒版本")
        withContext(Dispatchers.Main) {
            check(player.mediaItemCount == 2)
            player.seekTo(0, 0)
        }
        awaitPlayback(replacement, 24_000, 0)
        check(hlsSample.requests.get() == beforeSwitch)
    } finally {
        stop()
        withContext(Dispatchers.Main) { player.repeatMode = repeat }
        wave?.let { it.delete(); removeSample() }
        clearSample()
    }
}
