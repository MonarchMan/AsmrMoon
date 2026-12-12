package dev.asmrmoon.playback

import androidx.media3.common.*

data class PlaybackState(
    val controller: Player? = null,
    val path: String? = null,
    val queue: List<String> = emptyList(),
    val index: Int = -1,
    val previous: Int = -1,
    val next: Int = -1,
    val wantsPlay: Boolean = false,
    val seekable: Boolean = false,
    val aspect: Float = 16f / 9,
    val videoReady: Boolean = false,
    val audioAvailable: Boolean = false,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)
