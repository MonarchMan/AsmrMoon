package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.TransferFile
import dev.asmrmoon.data.local.preferences.DownloadOptions
import dev.asmrmoon.model.MediaType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 时间边界、父子暂停优先级与 HLS 进度恢复不依赖系统时区或在线服务。 */
class DownloadCheckpointsTest {
    @get:Rule val temp = TemporaryFolder()
    private val task = Transfer("task", "/test/folder", MediaType.FOLDER, null, 1)
    private val file = TransferFile("task", "/test/folder/a.mp3", 200L, null)
    private val start = 1_800_000_000_000L
    private val end = start + 72 * 3_600_000L

    /** 默认值为三个完整日，时间倒退和旧记录没有时间戳时均不能提前删除。 */
    @Test fun seventyTwoHours() {
        assertEquals(3, DownloadOptions().retentionDays)
        assertFalse(expiredCheckpoint(start, 3, end - 1, true))
        assertTrue(expiredCheckpoint(start, 3, end, false))
        assertTrue(expiredCheckpoint(start, 3, end + 1, true))
        assertFalse(expiredCheckpoint(start, 3, start - 1, true))
        assertFalse(expiredCheckpoint(null, 3, end, true))
    }

    /** 退出清理只在新进程触发，永久保留和定期保留相互独立。 */
    @Test fun customRetention() {
        assertFalse(expiredCheckpoint(start, 0, end, false))
        assertTrue(expiredCheckpoint(start, 0, start, true))
        assertFalse(expiredCheckpoint(start, -1, Long.MAX_VALUE, true))
        assertFalse(expiredCheckpoint(start, 7, end, true))
        assertTrue(expiredCheckpoint(start, 1, end, false))
        assertTrue(expiredCheckpoint(start, 30, start + 30 * 86_400_000L, false))
    }

    /** 已完成子项不占任务空间，整组失败不会把独立暂停子项划入失败清理范围。 */
    @Test fun childStateWins() {
        val paused = task.copy(status = "paused")
        val failed = task.copy(status = "failed")
        assertEquals(SpaceGroup.ACTIVE, file.group(task))
        assertEquals(SpaceGroup.PAUSED, file.group(paused))
        assertEquals(SpaceGroup.PAUSED, file.copy(status = "paused").group(failed))
        assertEquals(SpaceGroup.FAILED, file.copy(status = "failed").group(paused))
        assertEquals(SpaceGroup.FAILED, file.group(failed))
        for (state in listOf("done", "reused", "cancelled"))
            assertEquals(SpaceGroup.UNUSED, file.copy(status = state).group(paused))
    }

    /** 冷启动只展示已落盘进度，不能继承上次运行的速率和剩余时间。 */
    @Test fun restoreHeldProgress() {
        val saved = file.copy(downloadedBytes = 125, totalBytes = 200, status = "paused")
        assertEquals(TransferProgress(125, 200, held = true), saved.savedProgress())
        assertNull(saved.copy(status = "done").savedProgress())
        assertNull(saved.copy(downloadedBytes = 0).savedProgress())
    }

    /** 清单、半片、缺失标记和长度不一致的分片全部排除。 */
    @Test fun onlyCountCompleteSegments() {
        val folder = temp.newFolder("work")
        val chunks = File(folder,"hls-0").apply { mkdir() }
        val marks = temp.newFolder("work.segments")
        File(folder, "index.m3u8").writeText("#EXTM3U")
        File(chunks, "1.ts").writeText("abcd")
        File(marks, "1.ts").writeText("4")
        File(chunks, "2.ts.part").writeText("xx")
        File(chunks, "3.ts").writeText("abc")
        File(marks, "3.ts").writeText("8")
        File(chunks, "4.ts").writeText("abc")
        assertEquals(0L, completedSegments(folder))
        File(marks, "plan").writeBytes(ByteArray(32))
        assertEquals(4L, completedSegments(folder))
        File(marks, "3.ts").writeText("3")
        assertEquals(7L, completedSegments(folder))
    }
}
