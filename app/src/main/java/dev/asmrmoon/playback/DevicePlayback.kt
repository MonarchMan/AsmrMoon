package dev.asmrmoon.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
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
) : DataSource by reader {
    private val expected = devicePlaybackUri(id)

    override fun getUri(): Uri? = expected.takeIf { reader.uri != null }

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri != expected) throw DeviceUnavailable()
        val revision = app.deviceRevision(id)
        try {
            // 1、每次打开重新确认文档仍在索引中，且该应用仍有持久读取权限。
            val document = runBlocking { app.deviceMedia.uriFor(id) }
                ?.takeIf { it.scheme == "content" } ?: throw DeviceUnavailable()
            // 2、保留 seek 的范围参数，成功打开后才向界面报告来源。
            val length = reader.open(dataSpec.withUri(document))
            app.memory.opened.opened(id, revision)
            return length
        } catch (_: InterruptedException) {
            throw InterruptedIOException()
        } catch (_: Exception) {
            app.memory.opened.invalidate(id)
            throw DeviceUnavailable()
        }
    }
}
