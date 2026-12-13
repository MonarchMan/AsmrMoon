package dev.asmrmoon.playback

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator

private const val VIDEO_REFILL_MS = 60_000
private const val VIDEO_MAX_MS = 90_000

/** 只有非计费网络中的视频扩大预读窗口，纯音频、仅听音频和网络状态未知时沿用原上限。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun forwardBufferLimitMs(video: Boolean, unmetered: Boolean): Int =
    if (video && unmetered) VIDEO_MAX_MS else DefaultLoadControl.DEFAULT_MAX_BUFFER_MS

/** 单个播放服务持有一份加载策略，沿用 Media3 的起播、重缓冲和按轨道计算的内存阈值。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class StreamLoadControl(private val connectivity: ConnectivityManager) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    VIDEO_REFILL_MS, VIDEO_MAX_MS, DEFAULT_BUFFER_FOR_PLAYBACK_MS, DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    DEFAULT_TARGET_BUFFER_BYTES, DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS, 30_000, true,
) {
    // 1、网络回调跨线程发布计费状态，播放器的高频加载判断只读内存。
    @Volatile private var unmetered = false
    private var video = false
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            unmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }

        override fun onLost(network: Network) { unmetered = false }
    }

    private val registered = runCatching { connectivity.registerDefaultNetworkCallback(callback) }.isSuccess

    /** 2、以实际选中的轨道判断视频，兼容 HLS 音频流与视频的仅听模式。 */
    override fun onTracksSelected(
        parameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<out ExoTrackSelection?>,
    ) {
        super.onTracksSelected(parameters, trackGroups, trackSelections)
        video = trackSelections.any { it?.trackGroup?.type == C.TRACK_TYPE_VIDEO }
    }

    /** 3、窗口缩小时停止追加，保留已经下载的片段。高码率视频达到内存阈值时可提前停止。 */
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        // 先更新 Media3 的加载状态，达到上限后才会等水位降到补充阈值再继续。
        return super.shouldContinueLoading(parameters) &&
            parameters.bufferedDurationUs < forwardBufferLimitMs(video, unmetered) * 1000L
    }

    /** 与服务同寿命，停止单曲或切换队列时继续监听网络变化。 */
    fun close() {
        if (registered) connectivity.unregisterNetworkCallback(callback)
    }
}
