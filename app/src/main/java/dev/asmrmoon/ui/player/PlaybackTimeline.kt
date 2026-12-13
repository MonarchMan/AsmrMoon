package dev.asmrmoon.ui.player

/** 当前作品的时间轴，单位为毫秒。缓冲终点是当前作品中的绝对时间，不能包含队列下一项。 */
internal class PlaybackTimeline(positionMs: Long, durationMs: Long, bufferedMs: Long) {
    val duration = durationMs.coerceAtLeast(0)
    val position = positionMs.coerceIn(0, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
    // 跳转或轨道切换时可能先收到新位置、再收到新缓冲终点。过期或未知的终点不绘制。
    val buffered = if (duration > 0) bufferedMs.coerceIn(position, duration) else position
    val hasBuffer get() = buffered > position

    /** 未获取总时长时不推测比例，也不把未知时长的直播流标成已加载完成。 */
    fun fraction(timeMs: Long): Float = if (duration > 0)
        (timeMs.toDouble() / duration).coerceIn(0.0, 1.0).toFloat() else 0f
}
