package dev.asmrmoon.data.remote.dto

import com.google.gson.annotations.SerializedName
import dev.asmrmoon.model.Restriction

data class ListRequest(
    val path: String, val page: Int, val per_page: Int = 40,
    val password: String = "", val refresh: Boolean = false,
)
data class SearchRequest(
    val keywords: String, val page: Int, val per_page: Int = 40,
    val parent: String = "/", val password: String = "", val scope: Int = 0,
)
data class FileRequest(val path: String, val password: String = "")
data class Directory(val content: List<RemoteEntry>?, val total: Int, val per_page: Int? = null, val has_more: Boolean? = null)
/** 缺失原因的锁也按受限处理，避免把未知权限放进自动播放队列。 */
class RemoteLock(val reason: String?, val required_tier: Int?) {
    fun restriction() = Restriction(reason, required_tier)
}
data class RemoteEntry(
    val name: String?, val parent: String?, val thumb: String?,
    @SerializedName("is_dir") val directory: Boolean,
    val modified: String? = null,
    val locked: RemoteLock? = null, val label_list: List<SiteLabel?>? = null, val size: Long? = null,
)
data class RemoteFile(@SerializedName("raw_url") val rawUrl: String?, val sign: String? = null, val size: Long = 0, val thumb: String? = null,
    val header: String? = null, val readme: String? = null, val modified: String? = null,
    val locked: RemoteLock? = null, val label_list: List<SiteLabel?>? = null,
    @SerializedName("hash_info") val hashes: com.google.gson.JsonElement? = null)

/** 过滤无名标签并按站点顺序去重。 */
internal fun List<SiteLabel?>?.names() = orEmpty().mapNotNull { it?.name?.trim()?.takeIf(String::isNotEmpty) }
    .distinct().ifEmpty { null }
