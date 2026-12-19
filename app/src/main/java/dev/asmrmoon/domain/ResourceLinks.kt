package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.util.classify
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val SITE = "https://asmrmoon.com/"
private val reserved = setOf("api", "d", "p", "assets", "img", "auth", "dav", "s", "sp", "sd", "static")

/** 分享只使用逐段编码的逻辑路径，拒绝站点管理、转发和下载地址。 */
internal fun resourceUrl(path: String): String? {
    if (!path.startsWith('/') || path.length > 4096) return null
    val parts = path.drop(1).trimEnd('/').split('/')
    if (parts.first().startsWith('@') || parts.first().lowercase() in reserved) return null
    if (parts.any { it.isBlank() || it == "." || it == ".." || it.any { c -> c.isISOControl() || c == '\\' } }) return null
    return SITE.toHttpUrl().newBuilder().apply { parts.forEach(::addPathSegment) }.build().toString()
}

/** 分享评论只包含可公开的逻辑路径与正整数编号，不转发账号、票据或播放地址。 */
internal fun commentUrl(path: String, id: Long): String? =
    if (id > 0) resourceUrl(path)?.let { "$it#comment-$id" } else null

/** 普通资源与评论锚点共用严格的站点、路径校验。旧 Artalk 编号不能当作 MoonChat 编号。 */
internal data class ResourceTarget(val item: MediaEntry, val commentId: Long?)
private val anchor = Regex("comment-([0-9]{1,19})")
internal fun resourceFromLink(text: String): MediaEntry? = resourceTarget(text)?.item

/** 只接收本站 HTTPS 页面。拒绝转义路径分隔符和身份信息，不把链接参数带给站点。 */
internal fun resourceTarget(text: String): ResourceTarget? {
    val raw = text.trim()
    if (raw.length > 16384 || !raw.startsWith(SITE, true) || '\\' in raw ||
        raw.any(Char::isISOControl) || Regex("(?i)(^|/)(\\.|%2e){1,2}(/|[?#]|$)").containsMatchIn(raw)) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.host != "asmrmoon.com" || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (url.pathSegments.any { '/' in it || '\\' in it }) return null
    val path = "/" + url.pathSegments.joinToString("/").trimEnd('/')
    resourceUrl(path) ?: return null
    val id = anchor.matchEntire(url.fragment.orEmpty())?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
    return ResourceTarget(MediaEntry(path, classify(path, false) ?: MediaType.FOLDER), id)
}
