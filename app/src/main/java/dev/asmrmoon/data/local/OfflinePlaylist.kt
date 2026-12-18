package dev.asmrmoon.data.local

import dev.asmrmoon.data.repository.ExportProblem
import java.io.File

/** 仅接受生成器产生的相对分片引用，拒绝外部地址、上级路径与动态引用。 */
internal fun validatePlaylist(file: File): Set<File> {
    val visited = linkedSetOf<File>()
    val todo = ArrayDeque(listOf(file))
    val attribute = Regex("""\bURI="([^"]+)"""")
    val asset = Regex("""(?:hls-[0-9a-f-]+/)?[0-9]+\.[a-zA-Z0-9]{1,8}""")
    while (todo.isNotEmpty()) {
        val current = todo.removeFirst()
        if (!visited.add(current)) continue
        if (current.length() !in 1..2097152) throw ExportProblem("播放清单缺失或过大")
        val lines = current.readLines()
        if (lines.firstOrNull() != "#EXTM3U" || lines.none { it == "#EXT-X-ENDLIST" || it.startsWith("#EXT-X-STREAM-INF:") })
            throw ExportProblem("不是有效的点播清单")
        for (line in lines) {
            if (line.isBlank()) continue
            if (line.contains("://") || line.contains("{$") || line.startsWith("#EXT-X-DEFINE:"))
                throw ExportProblem("清单包含外部引用")
            val refs = if (line.startsWith('#')) attribute.findAll(line).map { it.groupValues[1] } else sequenceOf(line)
            for (ref in refs) {
                if (!asset.matches(ref)) throw ExportProblem("不支持的分片路径")
                val child = File(current.parentFile, ref)
                if (!child.isFile || child.length() == 0L) throw ExportProblem("离线分片不完整")
                if (ref.endsWith(".m3u8")) todo.add(child) else visited.add(child)
            }
        }
    }
    if (visited.none { it.extension != "m3u8" }) throw ExportProblem("没有可播放分片")
    return visited
}
