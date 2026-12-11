package dev.asmrmoon.data.remote.dto

import com.google.gson.annotations.SerializedName

data class ListRequest(
    val path: String, val page: Int, val per_page: Int = 40,
    val password: String = "", val refresh: Boolean = false,
)
data class SearchRequest(
    val keywords: String, val page: Int, val per_page: Int = 40,
    val parent: String = "/", val password: String = "",
)
data class FileRequest(val path: String, val password: String = "")
data class Directory(val content: List<RemoteEntry>?, val total: Int)
data class RemoteEntry(
    val name: String?, val parent: String?, val thumb: String?,
    @SerializedName("is_dir") val directory: Boolean,
    val modified: String? = null,
)
data class RemoteFile(@SerializedName("raw_url") val rawUrl: String?, val sign: String? = null, val size: Long = 0, val thumb: String? = null,
    val header: String? = null, val readme: String? = null, val modified: String? = null)
