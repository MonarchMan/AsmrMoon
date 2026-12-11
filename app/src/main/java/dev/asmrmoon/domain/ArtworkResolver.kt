package dev.asmrmoon.domain

import dev.asmrmoon.model.Artwork
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// A missing subfolder or work image must never inherit an ancestor's avatar.
fun artworkUrls(settings: Artwork?, item: MediaEntry): List<String> = buildList {
    if (item.kind == MediaType.AUDIO) return@buildList
    val parts = item.path.trim('/').split('/').drop(1).toMutableList()
    val folder = item.kind == MediaType.FOLDER
    if (parts.isEmpty() || parts.any { it.isBlank() || it == "." || it == ".." }) return@buildList
    if (!folder && parts.size > 1) parts[parts.lastIndex] = parts.last().substringBeforeLast('.')
    val base = settings?.author_avatar_base_url?.toHttpUrlOrNull()?.takeIf { it.isHttps }
    val exact = if (base != null && (folder || parts.size > 1)) {
        val builder = base.newBuilder()
        parts.dropLast(1).forEach { builder.addPathSegment(it) }
        builder.addPathSegment(parts.last() + ".webp").build().toString()
    } else null
    val thumb = item.thumbnail?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()
    val avatar = base?.newBuilder()?.addPathSegment(parts.first() + ".webp")?.build()?.toString()
    if (!folder && thumb != null && thumb != avatar && thumb != settings?.audio_cover) add(thumb)
    if (exact != null) add(exact)
}.distinct()
