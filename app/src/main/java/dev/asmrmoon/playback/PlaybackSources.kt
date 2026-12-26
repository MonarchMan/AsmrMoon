package dev.asmrmoon.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MaskingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import dev.asmrmoon.data.repository.OfflineLease
import dev.asmrmoon.model.isDeviceId

/** 以 Media3 实际使用的媒体源为单位固定离线版本。预读下一首、当前播放和新队列各持自己的引用。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackSources(newLease: () -> OfflineLease, device: (MediaItem) -> MediaSource,
    stream: (OfflineLease?) -> DataSource): MediaSource.Factory {
    val other = DefaultMediaSourceFactory(DataSource.Factory { stream(null) })
    return object : MediaSource.Factory by other {
        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            // 设备文件只能经本机索引读取，不检查站点下载，不占用离线租约。
            if (isDeviceId(mediaItem.mediaId)) return device(mediaItem)
            val config = mediaItem.localConfiguration
            if (config?.uri?.scheme != "moon") return other.createMediaSource(mediaItem)

            // 1、Media3 在播放线程准备媒体源、创建数据源。加载线程只拿到本次准备的引用，
            // 即使上一轮加载迟到，也不能借用下一轮的版本。生成队列本身不会查库或持有文件。
            var lease: OfflineLease? = null
            val data = DataSource.Factory { stream(checkNotNull(lease)) }
            val child = DefaultMediaSourceFactory(data).createMediaSource(mediaItem)
            // 重新启用时父时间线可能仍有旧时长。HLS 要等新清单返回才能创建实际播放周期。
            val source = if (config.mimeType == MimeTypes.APPLICATION_M3U8) MaskingMediaSource(child, false) else child
            return object : WrappingMediaSource(source) {
                override fun prepareSourceInternal() {
                    lease = newLease()
                    super.prepareSourceInternal()
                }

                // 2、切走的条目仍可能留在队列。释放子源以清空旧清单，回切时按最新索引重新准备。
                override fun disableInternal() {
                    super.disableInternal()
                    releaseChildSource()
                    closeLease()
                }

                override fun enableInternal() {
                    super.enableInternal()
                    prepareSourceInternal()
                }

                // 3、停止或替换队列也可能直接释放。暂停、拖动和单个分片读完均不走此路径。
                override fun releaseSourceInternal() {
                    try { super.releaseSourceInternal() } finally { closeLease() }
                }

                private fun closeLease() {
                    lease?.close()
                    lease = null
                }
            }
        }
    }
}
