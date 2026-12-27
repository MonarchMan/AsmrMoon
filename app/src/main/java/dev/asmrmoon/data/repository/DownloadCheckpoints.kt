package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.DownloadDestination
import dev.asmrmoon.data.local.dao.OfflineDao
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.TransferFile
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.IOException
import java.util.UUID

/** 每个文件单独归类，目录下已失败、已暂停的兄弟文件互不影响。 */
internal enum class SpaceGroup { ACTIVE, PAUSED, FAILED, UNUSED }

internal data class DownloadSpace(val free: Long, val sizes: Map<SpaceGroup, Long>) {
    operator fun get(group: SpaceGroup) = sizes[group] ?: 0L
}

/** 单独暂停优先于整组暂停。失败的子项在父目录暂停时仍属于失败分类。 */
internal fun TransferFile.group(task: Transfer): SpaceGroup = when {
    status == "paused" -> SpaceGroup.PAUSED
    status == "failed" -> SpaceGroup.FAILED
    status != "queued" -> SpaceGroup.UNUSED
    task.status == "paused" -> SpaceGroup.PAUSED
    task.status == "failed" -> SpaceGroup.FAILED
    else -> SpaceGroup.ACTIVE
}

/** 使用实际经过的天数，切换时区或跨过午夜不提前释放断点。 */
internal fun expiredCheckpoint(pausedAt: Long?, days: Int, now: Long, cold: Boolean): Boolean = when {
    days == 0 -> cold
    days < 0 || pausedAt == null || pausedAt <= 0 || pausedAt > now -> false
    else -> now - pausedAt >= days * 86_400_000L
}

/** 清单、临时分片和未写完的标记不算作可续传进度。重新下载时仍须由 HlsArchive 核对来源版本。 */
internal fun completedSegments(folder: File): Long {
    val record = File(folder.path + ".segments")
    if (File(record, "plan").length() != 32L) return 0L
    return File(folder, "hls-0").listFiles().orEmpty().sumOf { part ->
        val stamp = File(record, part.name)
        val size = part.length()
        if (part.isFile && size > 0 && stamp.isFile && stamp.length() in 1..20 &&
            stamp.readText().toLongOrNull() == size) size else 0L
    }
}

/** 下载私有暂存区与系统待发布文件共用一套定位规则。调用者在 IO 线程持有下载调度锁。 */
internal class DownloadCheckpoints(
    private val home: File, private val dao: OfflineDao, private val destination: DownloadDestination
) {
    private val staging = File(home, "transfers")
    private fun name(path: String) = UUID.nameUUIDFromBytes(path.toByteArray()).toString()
    fun temp(id: String, path: String) = File(File(staging, id), name(path))

    /** 1、发布或取消只清理本文件及伴随记录，保留同目录中尚在写入的其他文件。 */
    fun discard(key: WorkKey) {
        val dir = File(staging, key.id)
        if (key.path.isEmpty()) {
            dir.listFiles().orEmpty().forEach(::remove)
            dir.delete()
        } else {
            // 目录批量到期时按名称直接定位，避免每个子项都扫描一次所有兄弟文件。
            val prefix = name(key.path)
            for (suffix in listOf("", ".pending", ".segments", ".etag")) {
                val file = File(dir, prefix + suffix)
                if (file.exists()) remove(file)
            }
        }
    }

    private fun remove(file: File) {
        runCatching {
            if (file.extension == "pending") destination.discard(file) else file.deleteRecursively()
        }
    }

    /** 2、写入者退出后及冷启动时以实际落盘量校正。HLS 的站点大小只是清单大小。 */
    suspend fun restore(row: TransferFile, total: Long? = row.totalBytes, cold: Boolean = false): TransferProgress? {
        val file = temp(row.taskId, row.path)
        val playlist = row.path.endsWith(".m3u8", true)
        val bytes = try {
            when {
                playlist -> completedSegments(file)
                file.isFile -> file.length()
                else -> destination.pendingSize(File(file.path + ".pending"))
            }
        } catch (_: IOException) {
            // 存储介质暂时不可用时保留单项旧值，不能让一条坏断点阻断整个下载队列。
            return row.savedProgress()
        } catch (_: SecurityException) { return row.savedProgress() }
        val expected = if (playlist || bytes == 0L) null else (total ?: row.sourceSize)?.takeIf { it >= bytes }
        if (!cold || bytes != row.downloadedBytes || expected != row.totalBytes)
            dao.checkpoint(row.taskId, row.path, bytes, expected, System.currentTimeMillis())
        return TransferProgress(bytes, expected, held = true)
    }

    /** 3、过期仅移除断点，不能改变任务状态。跳过尚未释放的写入者，删除后按实际残留重新计量。 */
    suspend fun reconcile(days: Int, cold: Boolean, writing: Set<WorkKey>, now: Long = System.currentTimeMillis()) {
        val tasks = dao.tasks().first().associateBy { it.id }
        if (tasks.isEmpty()) return
        for (row in dao.children().first()) {
            val task = tasks[row.taskId] ?: continue
            val group = row.group(task)
            val key = WorkKey(row.taskId, row.path)
            if (group == SpaceGroup.UNUSED || key in writing) continue
            val start = if (row.status == "paused") row.pausedAt else task.pausedAt
            val expired = group == SpaceGroup.PAUSED && expiredCheckpoint(start, days, now, cold)
            if (expired) discard(key)
            if (cold || expired) restore(row, cold = cold)
        }
    }

    /** 4、按文件归属统计或清理。已发布作品、正在传输的文件和单独的播放缓存始终受保护。 */
    suspend fun space(clean: SpaceGroup?, writing: Set<WorkKey>, playing: List<Offline> = emptyList()): DownloadSpace {
        require(clean != SpaceGroup.ACTIVE)
        val tasks = dao.tasks().first().associateBy { it.id }
        val rows = dao.children().first().associateBy { temp(it.taskId, it.path) }
        val writers = writing.mapTo(hashSetOf()) { temp(it.id, it.path) }
        val sizes = mutableMapOf<SpaceGroup, Long>()
        fun count(group: SpaceGroup, bytes: Long) { sizes[group] = (sizes[group] ?: 0L) + bytes }
        for (dir in staging.listFiles().orEmpty()) {
            val task = tasks[dir.name]
            val files = dir.listFiles().orEmpty().groupBy { File(dir, it.name.substringBefore('.')) }
            for ((base, parts) in files) {
                val row = rows[base]
                val group = when {
                    base in writers -> SpaceGroup.ACTIVE
                    task == null || row == null -> SpaceGroup.UNUSED
                    else -> row.group(task)
                }
                if (clean == group) {
                    parts.forEach(::remove)
                    if (row != null && group != SpaceGroup.UNUSED) restore(row)
                }
                for (part in parts) {
                    if (part.isDirectory) count(group, part.walkTopDown().filter { it.isFile }.sumOf { it.length() })
                    else if (part.isFile) count(group, part.length() +
                        if (part.extension == "pending") destination.pendingSize(part) else 0L)
                }
            }
            if (clean != null && task == null && writing.none { it.id == dir.name }) dir.delete()
        }
        // 已发布的 HLS 必须整棵跳过，不能把内部清单和分片视为孤立文件。
        val keep = (dao.files() + playing).filter { it.storage.isNotEmpty() }.mapTo(hashSetOf()) {
            val file = File(it.storage)
            if (it.entry?.kind == MediaType.HLS) file.parentFile!! else file
        }
        File(home, "offline").walkTopDown().onEnter { it !in keep }.filter { it.isFile && it !in keep }
            .forEach {
                if (clean == SpaceGroup.UNUSED) it.delete()
                count(SpaceGroup.UNUSED, it.length())
            }
        return DownloadSpace(writableBytes(home), sizes)
    }
}
