package dev.asmrmoon.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.isDeviceId
import dev.asmrmoon.model.title
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/** 会话内只用标识寻址，真实文档地址不出数据源。 */
internal fun devicePlaybackUri(id: String): Uri =
    Uri.Builder().scheme("moon").authority("device").appendPath(id).build()

/** 索引尚未恢复时用中性占位，避免把 UUID 显示到锁屏。 */
internal fun deviceMetadata(entry: MediaEntry?): MediaMetadata = MediaMetadata.Builder()
    .setTitle(entry?.takeIf { it.device != null }?.title ?: "本地媒体")
    .setArtist(entry?.device?.artist).build()

/** 与下载的版本检查共用来源记录，不存储原文件位置。 */
internal fun MoonApp.deviceRevision(id: String) = deviceIndex.value?.get(id)?.device?.revision?.toString() ?: "pending"

/** 提供方异常可能携带隐私路径，向播放器仅报告不可读取。 */
internal class DeviceUnavailable : IOException()

/** 提供方可能在多层 I/O 异常内附带文件地址。保留取消语义，但不转交消息、原始 cause 或附带的异常。 */
internal fun deviceReadError(error: Exception): IOException {
    val interrupted = generateSequence<Throwable>(error) { it.cause }.take(12).any {
        it is InterruptedException || it is InterruptedIOException || it is CancellationException ||
            it is java.nio.channels.ClosedByInterruptException
    }
    return if (interrupted) InterruptedIOException() else DeviceUnavailable()
}

/** 仅支持直接读取的单个文件。独立的渐进式媒体源不解析外部清单，没有网络回退或授权丢失重试。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun MoonApp.deviceSource(item: MediaItem): MediaSource {
    val id = item.mediaId
    require(isDeviceId(id))
    return ProgressiveMediaSource.Factory(DataSource.Factory { DeviceSource(this, id) })
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))
        .createMediaSource(item)
}

/** 每个媒体源绑定一个设备 ID。仅在 Media3 的加载线程上查询授权，不接受外部传入的 content 地址。 */
@androidx.annotation.OptIn(UnstableApi::class)
private class DeviceSource(
    private val app: MoonApp, private val id: String,
    private val reader: ContentDataSource = ContentDataSource(app),
) : BaseDataSource(false) {
    private val expected = devicePlaybackUri(id)
    private var revision: Long? = null
    private var opened = false

    override fun getUri(): Uri? = expected.takeIf { opened }

    /** 取消预读、切歌与拖动都可能中断加载，不能因此将文件误判为不可读。 */
    private inline fun <T> guarded(operation: () -> T): T = try {
        operation()
    } catch (error: Exception) {
        val failure = deviceReadError(error)
        if (failure is DeviceUnavailable) app.memory.opened.invalidate(id)
        throw failure
    }

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri != expected) throw DeviceUnavailable()
        // 1、只向外层监听器发送逻辑地址。真实授权地址仅交给内部文档读取器。
        transferInitializing(dataSpec)
        val length = guarded {
            val (document, version) = runBlocking { app.deviceMedia.playbackFile(id) } ?: throw DeviceUnavailable()
            // 2、同一播放周期内拖动会重开文件。重定位后不允许把新文件中段拼接到旧缓冲。
            if (document.scheme != "content" || revision?.let { it != version } == true) throw DeviceUnavailable()
            reader.open(dataSpec.withUri(document)).also {
                revision = version
                app.memory.opened.opened(id, version.toString())
            }
        }
        opened = true
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = guarded { reader.read(buffer, offset, length) }
        if (count > 0) bytesTransferred(count)
        return count
    }

    override fun close() {
        try {
            guarded { reader.close() }
        } finally {
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
