package dev.asmrmoon.data.repository

import com.google.gson.JsonObject

/** 与站点设置页一致，只更新已知类型，不覆盖服务端新增的通知类别。 */
internal val notificationKinds = linkedMapOf("reply" to "回复", "mention" to "提及", "moderation" to "审核", "system" to "系统")

internal fun JsonObject.preferences() = notificationKinds.keys.mapNotNull { key ->
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean?.let { key to it }
}.toMap()

/** 保存成功后只合并站点确认的通知类别。保留资料快照中的身份、其他开关和未知字段。 */
internal fun JsonObject.withNotificationPreferences(saved: Map<String, Boolean>): JsonObject {
    val updated = deepCopy()
    val notify = updated.child("settings")?.child("notify") ?: return this
    saved.forEach { (key, value) -> if (key in notificationKinds) notify.addProperty(key, value) }
    return updated
}

/** 拒绝将异常用户标识拼入社区请求路径。 */
internal fun validUser(value: String) = value.matches(Regex("[a-zA-Z0-9_-]{1,128}"))
