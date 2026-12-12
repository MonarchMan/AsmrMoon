package dev.asmrmoon.data.repository

import com.google.gson.JsonObject

/** 与站点设置页一致，只更新已知类型，不覆盖服务端新增的通知类别。 */
internal val notificationKinds = linkedMapOf("reply" to "回复", "mention" to "提及", "moderation" to "审核", "system" to "系统")

internal fun JsonObject.preferences() = notificationKinds.keys.mapNotNull { key ->
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean?.let { key to it }
}.toMap()

/** 拒绝将异常用户标识拼入社区请求路径。 */
internal fun validUser(value: String) = value.matches(Regex("[a-zA-Z0-9_-]{1,128}"))
