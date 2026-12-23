package dev.asmrmoon.data.cache

import dev.asmrmoon.data.repository.SourceInfo
import dev.asmrmoon.model.MediaEntry
import java.io.*
import kotlinx.coroutines.flow.MutableStateFlow

/** 暂停恢复时队列只有逻辑路径。单独保存最近视频的版本摘要，使其与列表命中相同的封面和画幅。 */
internal class VideoRevisions(private val file: File) {
    private val temp = File(file.path + ".tmp")
    private val versions = linkedMapOf<String, SourceInfo>()
    private var loaded = false
    val changes = MutableStateFlow(0L)

    private fun load() {
        if (loaded) return
        loaded = true
        if (!file.isFile) return
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val count = input.readInt()
                if (count !in 0..LIMIT) throw IOException()
                repeat(count) {
                    val key = input.readUTF()
                    versions[key] = SourceInfo(input.readLong().takeIf { it > 0 }, input.readLong().takeIf { it > 0 })
                }
            }
        } catch (_: IOException) { versions.clear() }
    }

    /** 缺字段时沿用已知信息，不能让搜索结果抹掉目录中的版本。 */
    @Synchronized fun observe(scope: String, rows: List<MediaEntry>) {
        load()
        var dirty = false
        for (item in rows) {
            val info = SourceInfo.from(item.bytes, item.modified)
            if (info.size == null && info.modified == null) continue
            val key = aspectKey(scope, item.path)
            val old = versions[key]
            val next = SourceInfo(info.size ?: old?.size, info.modified ?: old?.modified)
            if (next == old) continue
            versions.remove(key)
            versions[key] = next
            if (versions.size > LIMIT) versions.remove(versions.keys.first())
            dirty = true
        }
        if (!dirty) return
        changes.value++
        try {
            DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.writeInt(versions.size)
                for ((key, info) in versions) {
                    out.writeUTF(key)
                    out.writeLong(info.size ?: 0L)
                    out.writeLong(info.modified ?: 0L)
                }
            }
            if (!temp.renameTo(file)) temp.delete()
        } catch (_: IOException) { temp.delete() }
    }

    @Synchronized fun key(scope: String, path: String): String {
        load()
        val base = aspectKey(scope, path)
        val info = versions[base] ?: return base
        return aspectKey(base, "${info.size}:${info.modified}")
    }

    fun bytes() = file.length() + temp.length()
    @Synchronized fun clear() {
        versions.clear()
        loaded = true
        file.delete()
        temp.delete()
        changes.value++
    }

    private companion object { const val LIMIT = 2048 }
}
