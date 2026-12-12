package dev.asmrmoon.playback

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType

fun queuePaths(entries: List<MediaEntry>): List<String> =
    entries.filter { it.kind != MediaType.FOLDER && !it.unavailable }.map { it.path }.distinct()

fun savedPosition(position: Long, completed: Boolean) =
    if (completed) 0L else position.coerceAtLeast(0L)
