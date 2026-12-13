package dev.asmrmoon.playback

import androidx.media3.common.Player
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Mode

/** 由 Media3 原生时间线处理队尾衔接，避免手动重建队列或绕过「本首结束」定时。 */
internal val Mode.mediaRepeatMode: Int
    get() = when (this) {
        Mode.ORDER -> Player.REPEAT_MODE_ALL
        Mode.ONE -> Player.REPEAT_MODE_ONE
        Mode.RANDOM -> Player.REPEAT_MODE_OFF
    }

fun queuePaths(entries: List<MediaEntry>): List<String> =
    entries.filter { it.kind != MediaType.FOLDER && !it.unavailable }.map { it.path }.distinct()

fun savedPosition(position: Long, completed: Boolean) =
    if (completed) 0L else position.coerceAtLeast(0L)
