package dev.asmrmoon.model

data class Artwork(val author_avatar_base_url: String?, val audio_cover: String?,
    val comment_enabled: String? = null, val comment_provider: String? = null,
    val allow_register: String? = null, val sso_login_enabled: String? = null,
    val sso_login_platform: String? = null, val sso_compatibility_mode: String? = null,
    val avatar_enabled: String? = null) {
    val googleEnabled get() = sso_login_enabled == "true" && sso_login_platform == "Google" && sso_compatibility_mode != "true"
    fun commentsEnabled() = comment_provider == "moonchat" && comment_enabled in listOf("", "1", "true")
}
