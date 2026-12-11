package dev.asmrmoon.playback

sealed interface SleepTimer {
    data object Off : SleepTimer
    data object EndOfTrack : SleepTimer
    data class Deadline(val elapsedMs: Long) : SleepTimer {
        fun remaining(now: Long) = (elapsedMs - now).coerceAtLeast(0L)
    }
}
