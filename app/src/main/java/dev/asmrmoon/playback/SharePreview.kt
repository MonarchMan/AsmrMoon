package dev.asmrmoon.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import dev.asmrmoon.data.repository.SharedPreview
import dev.asmrmoon.model.MediaType
import okhttp3.OkHttpClient
import java.io.IOException

/** 此占位符不属于站点逻辑路径，不能进入普通列表、收藏、缓存或历史。 */
internal const val PREVIEW_ID = "moon:share-preview"

/** 保留原始 MediaItem，避免从控制器回读时丢失离线来源和字幕配置。 */
private class SavedQueue(player: Player, memory: PlaybackMemory) {
    val timer = memory.timer.value
    val items = List(player.mediaItemCount) { player.getMediaItemAt(it) }
    val index = player.currentMediaItemIndex
    val position = if (memory.finished(player)) 0L else player.currentPosition
    val resume = player.wantsPlayback()
    val repeat = player.repeatMode
}

/** 只在主线程替换同一服务的播放源，不创建第二个播放器。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal suspend fun observePreview(player: ExoPlayer, memory: PlaybackMemory, http: OkHttpClient) {
    var saved: SavedQueue? = null
    memory.preview.collect { preview ->
        if (preview != null) {
            // 1、切换前持久化原会话。中途进程被终止时，仍能恢复旧队列。
            if (saved == null) {
                memory.save(player, queueChanged = true)
                saved = SavedQueue(player, memory)
            }
            memory.error = null
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.setMediaSource(preview.source(http))
            player.prepare()
            player.play()
        } else {
            // 2、如果已经由其他入口主动换曲，不能用旧的快照覆盖新队列。
            val previous = saved ?: return@collect
            saved = null
            if (player.currentMediaItem?.mediaId != PREVIEW_ID) {
                player.repeatMode = previous.repeat
                return@collect
            }
            val expired = previous.timer is SleepTimer.Deadline &&
                previous.timer.remaining(android.os.SystemClock.elapsedRealtime()) == 0L
            // 预览期间可以移除本机索引。只恢复仍在普通队列中的原始条目，移走当前项不自动播放下一首。
            val retained = memory.savedQueue()
            val byId = previous.items.associateBy { it.mediaId }
            val items = retained.paths.mapNotNull(byId::get)
            val current = previous.items.getOrNull(previous.index)?.mediaId
            val index = items.indexOfFirst { it.mediaId == current }
            val resume = index >= 0 && previous.resume && player.playWhenReady && !expired && previous.timer == memory.timer.value &&
                player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            player.pause()
            player.stop()
            player.repeatMode = previous.repeat
            memory.error = null
            if (items.isEmpty()) player.clearMediaItems() else {
                val target = if (index >= 0) index else retained.index.coerceIn(items.indices)
                val position = if (index >= 0) previous.position else memory.position(items[target].mediaId)
                player.setMediaItems(items, target, position)
                if (resume) {
                    player.prepare()
                    player.play()
                }
            }
        }
    }
}

/** 3、令牌只在匿名流请求发出时使用。拒绝本机协议、降级跳转、自动重试和附带原地址的错误。 */
@androidx.annotation.OptIn(UnstableApi::class)
private fun SharedPreview.source(http: OkHttpClient): androidx.media3.exoplayer.source.MediaSource {
    val item = MediaItem.Builder().setMediaId(PREVIEW_ID).setUri("moonshare://preview/item")
        .setMediaMetadata(MediaMetadata.Builder().setTitle("分享预览").build())
    if (kind == MediaType.HLS) item.setMimeType(MimeTypes.APPLICATION_M3U8)
    val network = OkHttpDataSource.Factory(http.newBuilder()
        .followSslRedirects(false).retryOnConnectionFailure(false).build())
    val source = DataSource.Factory {
        val delegate = network.createDataSource()
        object : DataSource by delegate {
            override fun open(dataSpec: DataSpec): Long {
                val uri = if (dataSpec.uri.toString() == "moonshare://preview/item") url.toUri() else dataSpec.uri
                if (uri.scheme != "https" || uri.userInfo != null) throw IOException("预览地址无效")
                return try { delegate.open(dataSpec.withUri(uri)) }
                catch (_: IOException) { throw IOException("无法打开预览") }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                try { delegate.read(buffer, offset, length) }
                catch (_: IOException) { throw IOException("预览读取中断") }
        }
    }
    return DefaultMediaSourceFactory(source)
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))
        .createMediaSource(item.build())
}
