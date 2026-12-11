package dev.asmrmoon.model

data class Artwork(val author_avatar_base_url: String?, val audio_cover: String?,
    val comment_enabled: String? = null, val comment_provider: String? = null) {
    fun commentsEnabled() = comment_provider == "moonchat" && comment_enabled in listOf("", "1", "true")
}
