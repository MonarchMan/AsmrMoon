package dev.asmrmoon.model

data class MediaEntry(val path: String, val kind: MediaType, val thumbnail: String? = null, val modified: String? = null) {
    val name: String get() = path.substringAfterLast('/')
}

internal val MediaEntry.title get() = if (kind == MediaType.FOLDER) name else name.substringBeforeLast('.').ifBlank { name }
