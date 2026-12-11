package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType

fun authorOf(item: MediaEntry): MediaEntry? {
    val parts = item.path.trim('/').split('/')
    if (parts.size < 2 || parts.size == 2 && item.kind != MediaType.FOLDER) return null
    return MediaEntry("/" + parts.take(2).joinToString("/"), MediaType.FOLDER)
}
