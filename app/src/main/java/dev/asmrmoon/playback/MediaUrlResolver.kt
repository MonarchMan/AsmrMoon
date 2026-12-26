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

    suspend fun resolve(path: String): String = resource(path).first

    /** 地址和版本来自同一次鉴权，避免站点替换文件后复用旧字节。 */
    internal suspend fun resource(path: String): Pair<String, dev.asmrmoon.data.repository.SourceInfo> {
        // 本机标识与外部地址不能被当作站点路径交给鉴权接口。
        if (!path.startsWith('/')) throw IOException("缺少站点路径")
        val file = api.get(FileRequest(path)).checked()
        val raw = file.rawUrl
        if (raw?.toHttpUrlOrNull()?.isHttps != true) throw IOException("Invalid media URL")
        val sign = raw.toHttpUrlOrNull()?.queryParameter("sign") ?: file.sign
        if (!sign.isNullOrBlank()) signs.put(path, sign) else signs.remove(path)
        return raw to dev.asmrmoon.data.repository.SourceInfo.from(file.size, file.modified)
    }
}
