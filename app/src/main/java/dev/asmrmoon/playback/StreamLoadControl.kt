package dev.asmrmoon.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl

private const val FORWARD_BUFFER_MS = 180_000
private const val REFILL_THRESHOLD_MS = 150_000
private const val BACK_BUFFER_MS = 30_000

/** 所有音视频共用三分钟预读目标。保留 Media3 按轨道计算的内存上限，高码率时允许提前停载。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun streamLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
    // 1、只扩大预读窗口，起播和卡顿恢复仍采用默认门槛，无需等到缓冲满三分钟。
    .setBufferDurationsMs(
        REFILL_THRESHOLD_MS, FORWARD_BUFFER_MS,
        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    )
    // 2、保留回退位置之前的关键帧，便于视频短距离回看。
    .setBackBuffer(BACK_BUFFER_MS, true)
    .build()
