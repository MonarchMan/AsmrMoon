package dev.asmrmoon.playback

/** 按单调时钟倒计时，或交给 Media3 在当前作品结束时暂停。 */
sealed interface SleepTimer {
    data object Off : SleepTimer
    data object EndOfTrack : SleepTimer
    data class Deadline(val elapsedMs: Long) : SleepTimer {
        fun remaining(now: Long) = (elapsedMs - now).coerceAtLeast(0L)
    }
}

/** 自定义分钟数允许一分钟至一天，拒绝空值、溢出和小数。 */
internal fun sleepMinutes(input: String): Int? =
    input.takeIf { it.length in 1..4 && it.all { char -> char in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it in 1..1440 }

/** 由唯一播放器持有。只保存渐弱开始前的会话增益，避免每次采样对上一次结果重复衰减。 */
internal class SleepFade {
    private var baseline: Float? = null
    val active get() = baseline != null

    /** 返回需要写入的会话音量。无调整或已恢复时返回 null，不更改设备媒体音量。 */
    fun volume(timer: SleepTimer, now: Long, duration: Long, position: Long, speed: Float,
               currentVolume: Float): Float? {
        // 1、固定时长与倍速无关。本首结束按真实收听时间渐弱，未知时长的流不猜测结束点。
        val remaining = when (timer) {
            SleepTimer.Off -> return restore()
            is SleepTimer.Deadline -> timer.remaining(now)
            SleepTimer.EndOfTrack -> {
                if (duration <= 0 || position < 0 || !speed.isFinite() || speed <= 0f) return restore()
                ((duration - position).coerceAtLeast(0L) / speed.toDouble()).toLong()
            }
        }
        // 2、拖动或换曲使剩余时间超过窗口时，立即恢复渐弱前的音量。
        if (remaining >= 30_000L) return restore()
        val original = baseline ?: currentVolume.also { baseline = it }
        return original * (remaining / 30_000f)
    }

    /** 暂停、取消、到时或关闭开关都只恢复一次。 */
    fun restore(): Float? = baseline.also { baseline = null }
}
