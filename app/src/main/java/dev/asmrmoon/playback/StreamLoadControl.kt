package dev.asmrmoon.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.upstream.DefaultAllocator
import dev.asmrmoon.model.BufferDuration

private const val MINUTE_MS = 60_000
private const val REFILL_GAP_US = 30_000_000L
private const val BACK_BUFFER_MS = 30_000

/** 服务只持有一个播放器。Media3 负责分配器、轨道字节上限、起播和回退，时间窗口可随播放动态调整。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun streamLoadControl(duration: () -> BufferDuration = { BufferDuration.THREE }): LoadControl {
    // 1、将固定时间上限设为最大可选值。低于它时仍由 Media3 检查内存是否足够。
    val maxMs = BufferDuration.FIVE.minutes * MINUTE_MS
    return object : DefaultLoadControl(
        DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), maxMs, maxMs,
        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        DefaultLoadControl.DEFAULT_TARGET_BUFFER_BYTES, DefaultLoadControl.DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS,
        BACK_BUFFER_MS, true,
    ) {
        private var loading = false

        override fun onPrepared(playerId: PlayerId) {
            loading = false
            super.onPrepared(playerId)
        }

        override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
            // 2、降低时长只停止后续加载，不丢弃已有数据。提高时长后在下一次调度补足。
            val targetUs = duration().minutes * MINUTE_MS * 1_000L
            val buffered = parameters.bufferedDurationUs
            val refillUs = ((targetUs - REFILL_GAP_US) * parameters.playbackSpeed.coerceAtLeast(1f))
                .toLong().coerceAtMost(targetUs)
            // 3、常速消耗 30 秒才重新补充。加速时提早恢复，仍受所选时长和轨道内存限制。
            loading = buffered < targetUs && (loading || buffered < refillUs) && super.shouldContinueLoading(parameters)
            return loading
        }
    }
}
