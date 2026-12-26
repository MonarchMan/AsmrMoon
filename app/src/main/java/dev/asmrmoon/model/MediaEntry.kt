package dev.asmrmoon.model

/** 只保存资源的公开元数据。旧目录快照缺少标签和访问提示时仍可读取。 */
data class MediaEntry(val path: String, val kind: MediaType, val thumbnail: String? = null, val modified: String? = null,
    val restriction: Restriction? = null, val labels: List<String>? = null, val bytes: Long? = null,
    val unavailable: Boolean = false, val device: DeviceMetadata? = null) {
    val origin: MediaOrigin get() = if (isDeviceId(path)) MediaOrigin.DEVICE else MediaOrigin.SITE
    val name: String get() = device?.fileName ?: path.substringAfterLast('/')
}

/** 访问结论以服务端为准，9999 是站点的满级标识，不能按普通等级渲染。 */
data class Restriction(val reason: String?, val tier: Int? = null) {
    fun message(names: Map<Int, String> = emptyMap()): String = when (reason) {
        "password" -> "需要访问密码"
        "tier" -> when {
            tier == 9999 -> "需要满级会员"
            tier == null || tier <= 0 -> "需要会员权限"
            else -> "需要 ${names[tier] ?: "Lv.$tier"}"
        }
        else -> "暂无访问权限"
    }
}

internal val MediaEntry.title get() = device?.title?.takeIf { it.isNotBlank() }
    ?: if (kind == MediaType.FOLDER) name else name.substringBeforeLast('.').ifBlank { name }
