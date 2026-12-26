package dev.asmrmoon.data.local

import dev.asmrmoon.data.local.entity.Offline
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/** 记录文件可见与 Room 提交之间的短窗口。只包含本机地址与版本，不保存播放链接。 */
internal data class Publication(val task: String, val next: Offline, val previous: Offline?)

/** 外层下载锁串行发布。以任务和路径定位记录，写完再原子替换，冷启动逐项对账。 */
internal class PublicationJournal(home: File) {
    private val dir = File(home, "publications")

    fun marker(task: String, path: String) =
        File(dir, UUID.nameUUIDFromBytes("$task:$path".toByteArray()).toString() + ".record")

    fun prepare(record: Publication) {
        dir.mkdirs()
        val target = marker(record.task, record.next.path)
        val tmp = File(dir, target.name + ".tmp")
        tmp.outputStream().use { stream ->
            val output = DataOutputStream(stream.buffered())
            output.writeUTF(record.task)
            output.row(record.next)
            output.writeBoolean(record.previous != null)
            record.previous?.let { output.row(it) }
            output.flush()
            stream.fd.sync()
        }
        if (!tmp.renameTo(target)) throw IOException("无法记录下载发布状态")
    }

    fun entries() = dir.listFiles().orEmpty().filter { it.extension == "record" }

    /** 复用已落盘的发布记录。进程被终止时，下一次冷启动只回收记录中的上一版。 */
    fun retired() = dir.listFiles().orEmpty().filter { it.extension == "retired" }

    fun retiredMarker(row: Offline) = File(dir, UUID.nameUUIDFromBytes(row.uri.toByteArray()).toString() + ".retired")

    fun defer(record: Publication): Boolean =
        marker(record.task, record.next.path).renameTo(retiredMarker(requireNotNull(record.previous)))

    /** 损坏记录不参与恢复，也不允许据此清理任何媒体。 */
    fun read(file: File): Publication? = try {
        DataInputStream(file.inputStream().buffered()).use { input ->
            val task = input.readUTF()
            val next = input.row()
            val old = if (input.readBoolean()) input.row() else null
            Publication(task, next, old).takeIf {
                (file == marker(task, next.path) || old != null && file == retiredMarker(old)) &&
                    (old == null || old.path == next.path) &&
                    next.size > 0 && next.path.startsWith("/") && input.read() == -1
            }
        }
    } catch (_: IOException) { null }

    private fun DataOutputStream.row(row: Offline) {
        writeUTF(row.path)
        writeUTF(row.uri)
        writeUTF(row.name)
        writeLong(row.size)
        writeLong(row.date)
        writeUTF(row.folder)
        writeUTF(row.storage)
        writeLong(row.sourceSize ?: -1)
        writeLong(row.sourceModified ?: -1)
    }

    private fun DataInputStream.row() = Offline(readUTF(), readUTF(), readUTF(), readLong(), readLong(),
        readUTF(), readUTF(), readLong().takeIf { it >= 0 }, readLong().takeIf { it >= 0 })
}
