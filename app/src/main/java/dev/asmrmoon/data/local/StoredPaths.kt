package dev.asmrmoon.data.local

import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import dev.asmrmoon.util.media

/** 1、只接受旧格式的字符串数组。损坏记录跳过，保留其他条目位置，不回写原始文件。 */
internal fun storedStrings(raw: String?): List<String?>? {
    if (raw == null) return null
    return try {
        JsonParser.parseString(raw).takeIf { it.isJsonArray }?.asJsonArray?.map {
            it.takeIf { v -> v.isJsonPrimitive && v.asJsonPrimitive.isString }?.asString
        }
    } catch (_: JsonParseException) { null }
}

/** 2、过滤非媒体和非法路径，保留第一次出现的顺序。歌单首项名称由调用方先取出。 */
internal fun List<String?>.mediaPaths() = filterNotNull().filter { path ->
    path.startsWith('/') && media(path) != null && path.drop(1).split('/').all { part ->
        part.isNotBlank() && part != "." && part != ".." && part.none { it.isISOControl() || it == '\\' }
    }
}.distinct()
