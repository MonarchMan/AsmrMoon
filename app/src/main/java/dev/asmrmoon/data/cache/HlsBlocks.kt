package dev.asmrmoon.data.cache

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.encodeUtf8

/** 1、点播分片按所属作品版本及完整引用摘要隔离。不同查询参数可能表示不同内容。 */
internal fun segmentKey(version: String, url: HttpUrl) =
    "$version\u0000$url".encodeUtf8().sha256().hex()

/** 2、Media3 的主清单、子清单与分片分属不同加载器，只在内存传递经清单确认的引用摘要。 */
internal class HlsBlocks {
    data class Reference(val version: String, val playlist: Boolean)
    private val refs = object : LinkedHashMap<String, Reference>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Reference>?) = size > 12000
    }

    private fun id(user: String?, url: HttpUrl) =
        segmentKey(user?.let { "user:$it" } ?: "guest", url)

    @Synchronized fun find(user: String?, url: HttpUrl) = refs[id(user, url)]
    @Synchronized fun clear() = refs.clear()

    /** 3、只识别完整未加密点播的媒体行及初始化段。直播、密钥和清单正文均不进入媒体缓存。 */
    fun register(user: String?, version: String, base: String, text: String) {
        val source = base.toHttpUrlOrNull() ?: return
        val lines = text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.toList()
        if (lines.firstOrNull() != "#EXTM3U" || lines.any { it.startsWith("#EXT-X-KEY:") ||
                it.startsWith("#EXT-X-SESSION-KEY:") || it.startsWith("#EXT-X-DEFINE:") }) return
        val master = lines.any { it.startsWith("#EXT-X-STREAM-INF:") }
        if (!master && "#EXT-X-ENDLIST" !in lines) return
        val attribute = Regex("""\bURI="([^"]+)"""")
        val entries = mutableMapOf<String, Reference>()
        for (line in lines) {
            val value = when {
                line.isBlank() -> continue
                !line.startsWith("#") -> line
                master && line.startsWith("#EXT-X-MEDIA:") || !master && line.startsWith("#EXT-X-MAP:") ->
                    attribute.find(line)?.groupValues?.get(1) ?: continue
                else -> continue
            }
            val url = source.resolve(value)?.takeIf { it.isHttps } ?: continue
            entries[id(user, url)] = Reference(version, master)
        }
        synchronized(this) { refs.putAll(entries) }
    }
}
