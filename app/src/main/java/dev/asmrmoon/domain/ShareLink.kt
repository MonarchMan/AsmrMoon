package dev.asmrmoon.domain

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 只接收本站的公开分享页。密码、票据和签名不能从外部链接参数带入。 */
internal class ShareLink(val id: String, val path: String)

internal fun shareLink(input: String): ShareLink? {
    val raw = input.trim()
    if (raw.length > 16384 || !raw.startsWith("https://asmrmoon.com/s/", true) ||
        raw.any(Char::isISOControl) || '\\' in raw || Regex("(?i)(^|/)(\\.|%2e){1,2}(/|[?#]|$)").containsMatchIn(raw)) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    val parts = url.pathSegments
    if (parts.first() != "s" || parts.size < 2 || !Regex("[A-Za-z0-9_-]{1,32}").matches(parts[1])) return null
    val rest = parts.drop(2).let { if (it.lastOrNull() == "") it.dropLast(1) else it }
    if (!rest.all(::shareSegment)) return null
    return ShareLink(parts[1], "/" + rest.joinToString("/"))
}

/** 分享目录只能沿合法的直属子项向下进入。 */
internal fun shareSegment(name: String) = name.isNotBlank() && name !in setOf(".", "..") &&
    name.none { it.isISOControl() || it == '/' || it == '\\' }
