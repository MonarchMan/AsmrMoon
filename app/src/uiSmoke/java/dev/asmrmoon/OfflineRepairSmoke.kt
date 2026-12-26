package dev.asmrmoon

import androidx.media3.session.MediaController
import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.validatePlaylist
import dev.asmrmoon.playback.queueItem
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** 仪器线程驱动同一播放服务。只改动验收包创建的私有文件，重下必须经本地下载页和真实下载服务。 */
fun SmokeApp.verifyOfflineRepair(
    player: MediaController, report: (String) -> Unit, repair: (String) -> Unit,
) = runBlocking {
    check(packageName == "dev.asmrmoon.uitest")
    val grid = preferences.grid.first()
    val paths = setOf(hlsSample.path, samplePath)
    suspend fun stop() = withContext(Dispatchers.Main) {
        player.pause()
        player.stop()
        player.clearMediaItems()
    }
    suspend fun clearSamples() {
        downloads.tasks.first().filter { it.path in paths }.forEach { downloads.change(it.id, "cancel") }
        downloads.delete(paths.mapNotNull { downloads.find(it) })
    }

    /** 每次重建媒体源，避免上一轮已缓冲的字节遮住损坏。时长为空表示仅离线入口应明确失败。 */
    suspend fun play(row: Offline, offline: Boolean, duration: Long?) {
        withContext(Dispatchers.Main) {
            player.setMediaItem(queueItem(row.path, localOnly = offline))
            player.prepare()
            player.play()
        }
        withTimeout(15_000) {
            while (!withContext(Dispatchers.Main) {
                if (duration == null) player.playerError != null && !player.isPlaying
                else player.currentMediaItem?.mediaId == row.path && player.isPlaying &&
                    player.duration == duration && player.currentPosition >= 350L &&
                    memory.opened.local.value[row.path] == offline &&
                    memory.opened.unchanged(row.path, row.uri.takeIf { offline })
            }) delay(80)
        }
        stop()
    }

    suspend fun verify(row: Offline, localMs: Long, siteMs: Long, damage: (File) -> Unit) {
        val path = row.path
        val file = File(row.storage)
        check(file.canonicalFile.startsWith(File(filesDir, "offline").canonicalFile))
        fun reads() = if (path == hlsSample.path) hlsSample.requests.get() else downloadsRead.get()
        // 1、先让实际播放器成功打开一次，保证再次打开会检查先前缓存过的同一版本。
        report("验证完整副本离线播放 · ${row.name}")
        val before = reads()
        play(row, true, localMs)
        damage(file)
        report("缺失或截短后仅离线入口拒绝播放 · ${row.name}")
        play(row, true, null)
        check(reads() == before)
        report("在线入口回退站点 · ${row.name}")
        play(row, false, siteMs)
        check(reads() > before)

        // 2、刷新保留损坏副本的索引，以便用户修复，但不再交给离线队列。
        report("刷新后保留损坏记录并排除不可播放项 · ${row.name}")
        downloads.refresh()
        withTimeout(5_000) {
            downloads.indexed.first { it[path] == row }
            downloads.damaged.first { row.sameFile(it[path]) }
            downloads.files.first { path !in it }
        }
        // 3、真实点击重新下载，等待新索引和任务落盘，再验证新 URI 对应的媒体确实可播放。
        val prior = reads()
        repair(row.name)
        report("等待手动重下完成并恢复可播放状态 · ${row.name}")
        val next = withTimeout(25_000) {
            val result = downloads.files.first { it[path] != null && it[path]?.uri != row.uri }.getValue(path)
            downloads.damaged.first { path !in it }
            downloads.tasks.first { tasks -> tasks.none { it.path == path } }
            result
        }
        check(reads() > prior)
        report("验证修复后离线播放 · ${row.name}")
        val after = reads()
        play(next, true, siteMs)
        check(reads() == after)
    }

    report("准备隔离包私有下载和列表视图")
    stop()
    clearSamples()
    try {
        preferences.setGrid(false)
        verify(downloadHls(3), 24_000, 24_000) { playlist ->
            // 仅删除尾部分片，首段和清单本身仍可打开。
            check(validatePlaylist(playlist).last { it.extension == "aac" }.delete())
        }
        localSample()
        verify(checkNotNull(downloads.find(samplePath)), 30_000, 240_000) { audio ->
            // 保留 URI 和合法 WAV 文件头，播放器必须按实际长度发现截断。
            RandomAccessFile(audio, "rw").use { it.setLength(2048) }
        }
    } finally {
        stop()
        clearSamples()
        preferences.setGrid(grid)
    }
}
