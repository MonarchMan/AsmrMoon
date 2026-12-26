package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.validatePlaylist
import java.io.File

/** 只缓存 HLS 清单解析结果。命中时仍校验各分片的存在性与长度，避免外部损坏被过期结果遮盖。 */
internal class PlaylistFiles {
    private data class Manifest(val file: File, val modified: Long, val size: Long) {
        fun unchanged() = file.lastModified() == modified && file.length() == size
    }
    private data class Package(val manifests: List<Manifest>, val files: Set<File>)
    private val recent = LinkedHashMap<File, Package>(16, .75f, true)

    /** 清单或子清单变化后按原有安全规则重新解析。磁盘读取在缓存锁外执行。 */
    fun references(file: File): Set<File> {
        val cached = synchronized(recent) { recent[file] }
        if (cached != null && cached.manifests.all { it.unchanged() }) return cached.files
        val files = validatePlaylist(file)
        if (files.size <= 8192) {
            val manifests = files.filter { it.extension == "m3u8" }.map { Manifest(it, it.lastModified(), it.length()) }
            synchronized(recent) {
                recent[file] = Package(manifests, files)
                while (recent.size > 32 || recent.values.sumOf { it.files.size } > 8192) recent.remove(recent.keys.first())
            }
        }
        return files
    }
}
