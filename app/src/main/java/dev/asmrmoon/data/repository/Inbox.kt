package dev.asmrmoon.data.repository

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/** 保留消息 ID 的原始 JSON 类型，避免将大整数转换为浮点数。 */
sealed interface ReadTarget {
    data object All : ReadTarget
    data class One(val id: JsonPrimitive) : ReadTarget
}

data class InboxPage(val items: List<Notice>, val cursor: String?)
data class Notice(val id: JsonPrimitive, val kind: String, val read: Boolean, val actor: String?,
    val title: String?, val path: String?, val excerpt: String?, val commentId: Long?, val time: String?)

internal fun JsonObject.child(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
internal fun JsonObject.unreadCount() = text("notifications", "count", "unread_count")?.toIntOrNull()?.takeIf { it >= 0 }

/** 关联对象可以已删除。只接收站点内部的绝对资源路径。 */
internal fun JsonObject.toNotice(): Notice? {
    val id = get("id")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
        ?.takeIf { !it.isBoolean && it.asString.isNotBlank() } ?: return null
    val page = child("page")
    val comment = child("comment")
    val path = page?.text("key")?.takeIf { key ->
        key.startsWith("/") && !key.startsWith("//") && key.none { it.isISOControl() || it == '\\' } &&
            key.split('/').none { it == "." || it == ".." }
    }
    return Notice(id, text("kind") ?: "system", text("read") == "true", child("actor")?.text("name"),
        page?.text("title") ?: path?.substringAfterLast('/'), path, comment?.text("excerpt"),
        comment?.text("id")?.toLongOrNull()?.takeIf { it > 0 }, text("created_at"))
}
