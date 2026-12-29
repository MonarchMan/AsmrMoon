package dev.asmrmoon.playback

import androidx.media3.common.*

data class PlaybackState(
    val controller: Player? = null,
    val path: String? = null,
    val queue: List<String> = emptyList(),
    val index: Int = -1,
    val previous: Int = -1,
    val before: List<String> = emptyList(),
    val previousPlayed: String? = null,
    val next: Int = -1,
    val wantsPlay: Boolean = false,
    val seekable: Boolean = false,
    val videoAspect: Float? = null,
    val videoReady: Boolean = false,
    val audioAvailable: Boolean = false,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val canGoBack: Boolean get() = previousPlayed != null || previous >= 0
    /** 播放器和本地记录均无有效画幅时才用 16:9 占位，占位值不能参与全屏方向判断。 */
    val aspect: Float get() = videoAspect ?: (16f / 9)
}

/** Media3 已处理旋转元数据，按实际像素宽高比还原画幅。未知尺寸不参与方向选择。 */
internal fun videoAspectRatio(width: Int, height: Int, pixelRatio: Float): Float? {
    if (width <= 0 || height <= 0) return null
    return (width * pixelRatio / height).takeIf { it.isFinite() && it > 0f }
}
