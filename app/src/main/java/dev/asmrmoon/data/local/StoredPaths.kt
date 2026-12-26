package dev.asmrmoon.data.local

import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import dev.asmrmoon.model.isDeviceId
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

/** 2、接受严格的本机 ID 或站点音视频路径。保留首次位置，恢复时不依赖异步加载的设备索引。 */
internal fun List<String?>.mediaPaths() = filterNotNull().filter { path ->
    if (isDeviceId(path)) return@filter true
    path.startsWith('/') && media(path) != null && path.drop(1).split('/').all { part ->
        part.isNotBlank() && part != "." && part != ".." && part.none { it.isISOControl() || it == '\\' }
    }
}.distinct()
