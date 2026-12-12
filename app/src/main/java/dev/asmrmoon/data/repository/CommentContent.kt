package dev.asmrmoon.data.repository

import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 只有主动选择的用户才转换成站点提及标记，纯文本 @ 保持原样。 */
internal data class Mention(val name: String, val uuid: String)
internal data class Face(val label: String, val value: String, val image: String?)

/** 过滤图片服务返回的非站点 URL，避免把不可信文本拼入 Markdown。 */
internal fun chatImage(raw: String?): String? {
    val url = raw?.replace("&amp;", "&")?.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (url.host != "asmrmoon.com" && !url.host.endsWith(".asmrmoon.com")) return null
    return url.toString().replace("(", "%28").replace(")", "%29")
}

/** 支持文字、Unicode 和站点图片表情。 */
internal fun JsonObject.faces(): List<Face> = rows("groups").flatMap { group ->
    group.rows("items").mapNotNull { row ->
        val value = row.text("value") ?: return@mapNotNull null
        val key = row.text("key") ?: value
        if (group.text("type") == "image") {
            val url = chatImage(value) ?: return@mapNotNull null
            Face(key, ":[$key]", url)
        } else Face(key, value, null)
    }
}

/** 网页同样先替换完整的用户名，再按表情字典替换图片标记。 */
internal fun encodeComment(raw: String, users: List<Mention>, faces: List<Face>): String {
    var text = raw.trim()
    for (user in users.distinctBy { it.name }.sortedByDescending { it.name.length }) {
        if (!validUser(user.uuid)) continue
        val name = Regex.escape(user.name)
        text = text.replace(Regex("""@$name(?=$|[\s,.!?;:，。！？；：、)）\]】」』"'~～])""")) { "<@${user.uuid}>" }
    }
    val known = faces.filter { it.image != null }.associateBy { it.value }
    fun escape(value: String) = value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
    return text.replace(Regex(""":\[[^\]\n]{1,64}]""")) { match ->
        val face = known[match.value] ?: return@replace match.value
        """<img src="${escape(requireNotNull(face.image))}" atk-emoticon="${escape(face.label)}">"""
    }
}
