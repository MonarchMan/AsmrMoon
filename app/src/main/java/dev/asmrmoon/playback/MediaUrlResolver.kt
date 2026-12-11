package dev.asmrmoon.playback

import dev.asmrmoon.data.remote.AsmrMoonApi
import dev.asmrmoon.data.remote.checked
import dev.asmrmoon.data.remote.dto.FileRequest
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class MediaUrlResolver(private val api: AsmrMoonApi) {
    private val signs = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 12
    })
    fun signature(path: String) = signs.get(path)

    suspend fun resolve(path: String): String {
        val file = api.get(FileRequest(path)).checked()
        val raw = file.rawUrl
        if (raw?.toHttpUrlOrNull()?.isHttps != true) throw IOException("Invalid media URL")
        val sign = raw.toHttpUrlOrNull()?.queryParameter("sign") ?: file.sign
        if (!sign.isNullOrBlank()) signs.put(path, sign) else signs.remove(path)
        return raw
    }
}
