package dev.asmrmoon.util

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType

fun classify(name: String, directory: Boolean): MediaType? {
    if (directory) return MediaType.FOLDER
    return when (name.substringAfterLast('.', "").lowercase()) {
        "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus" -> MediaType.AUDIO
        "mp4", "m4v", "mkv", "webm", "mov", "ts", "flv" -> MediaType.VIDEO
        "m3u8" -> MediaType.HLS
        else -> null
    }
}

internal fun media(path: String) = classify(path, false)?.let { MediaEntry(path, it) }
