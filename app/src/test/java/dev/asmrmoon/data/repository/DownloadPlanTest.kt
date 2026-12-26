package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.data.local.entity.Transfer
import dev.asmrmoon.data.local.entity.childFolder
import dev.asmrmoon.data.local.entity.downloadRoot
import dev.asmrmoon.model.MediaType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 从站点路径构造离线索引，覆盖目录合并、增量比较、损坏检测与排队边界。 */
class DownloadPlanTest {
    @get:Rule val temp = TemporaryFolder()
    private val file = Offline("/音频/作者/合集/01.mp3", "content://test/1", "01.mp3", 3, 1000, "", "")
    private val task = Transfer("id", "/音频/作者", MediaType.FOLDER, "user", 1)
    private val source = SourceInfo(3, 800)

    /** 扫描快照不包含已下架文件时，也应把本机整棵子树一次合入，重复对账不产生新写入。 */
    @Test fun mergeLocalTreeEvenForDelistedFiles() {
        val grouped = file.copy(folder = "合集", sourceSize = 3, sourceModified = 800)
        val single = file.copy(path = "/音频/作者/旧作品.mp3", storage = "/private/old")
        val sibling = file.copy(path = "/音频/作者甲/合集/01.mp3")
        val changed = regroupedFiles(listOf(grouped, single, sibling), task)
        assertEquals(listOf(grouped.copy(folder = "作者/合集"), single.copy(folder = "作者")), changed)
        assertTrue(regroupedFiles(changed + sibling, task).isEmpty())
        assertEquals(listOf(single.copy(folder = "作者")), regroupedFiles(listOf(changed.first(), single)))
    }

    /** 父目录已扫描但尚无作品发布时，同时完成的单项也归入父级。 */
    @Test fun simultaneousChildInheritsScannedParent() {
        val child = task.copy(path = "/音频/作者/合集")
        val plan = DownloadFolders(emptyList(), child, listOf(task.path))
        assertEquals("作者/合集", plan.group(file.path))
        assertEquals("", plan.group("/音频/作者甲/合集/01.mp3"))
        assertEquals("作者", plan.group("/音频/作者/02.mp3"))
    }

    /** 单独下载 → 子目录 → 父目录 → 子目录，文件身份及上层归属均保持稳定。 */
    @Test fun parentWinsInEitherOrder() {
        val sub = task.copy(path = "/音频/作者/合集")
        val child = file.regroup(DownloadFolders(listOf(file), sub).group(file.path), source)
        assertEquals("合集", child.folder)
        assertEquals(sub.path, child.childFolder(""))
        val plan = DownloadFolders(listOf(child), task)
        val merged = child.regroup(plan.group(file.path), source)
        assertEquals("作者/合集", merged.folder)
        assertEquals(task.path, merged.downloadRoot())
        assertEquals(sub.path, merged.childFolder(task.path))
        assertNull(merged.childFolder(sub.path))
        assertEquals(file.uri, merged.uri)
        assertEquals(file.date, merged.date)
        assertEquals(file.storage, merged.storage)
        assertEquals("作者/合集", DownloadFolders(listOf(merged), sub).group("/音频/作者/合集/02.mp3"))
        assertEquals("作者/合集", DownloadFolders(listOf(merged), task.copy(path = file.path, kind = MediaType.AUDIO)).group(file.path))
        assertEquals("", plan.group("/音频/作者甲/合集/01.mp3"))
    }

    /** 同名合集按完整路径分组，父路径相似也不会串组。 */
    @Test fun distinctRootsWithSameName() {
        val a = file.copy(folder = "合集")
        val b = a.copy(path = "/音频/作者甲/合集/01.mp3")
        assertNotEquals(a.childFolder(""), b.childFolder(""))
        assertNull(b.childFolder("/音频/作者"))
        assertNull(file.downloadRoot())
    }

    /** 旧版无元数据时按已有长度和下载时间判断，再建立站点基线。 */
    @Test fun compareSource() {
        assertFalse(file.sourceChanged(source))
        assertTrue(file.sourceChanged(SourceInfo(4, null)))
        val known = file.regroup("合集", source)
        assertTrue(known.sourceChanged(SourceInfo(3, 900)))
        assertFalse(known.sourceChanged(SourceInfo(3, 700)))
        val missing = SourceInfo.from(0, "invalid")
        assertFalse(known.sourceChanged(missing))
        assertEquals(known, known.regroup("合集", missing))
        assertEquals(SourceInfo(null, null), SourceInfo.from(-1, "0001-01-01T00:00:00Z"))
    }

    /** HLS 的入口大小不能与整包相比，丢失分片时即使入口仍存在也不能复用。 */
    @Test fun missingSegmentNeedsRepair() {
        val index = temp.newFile("index.m3u8")
        val segment = File(temp.newFolder("hls-1234"), "1.ts")
        index.writeText("#EXTM3U\nhls-1234/1.ts\n#EXT-X-ENDLIST")
        segment.writeText("data")
        val row = file.copy(path = "/音频/demo.m3u8", name = "demo.m3u8", size = index.length() + segment.length(), storage = index.path)
        assertFalse(row.sourceChanged(SourceInfo(index.length(), null)))
        assertTrue(row.copy(sourceSize = 3).sourceChanged(SourceInfo(4, null)))
        assertTrue(row.isIntact { _, _ -> false })
        val cache = PlaylistFiles()
        assertTrue(row.isIntact(cache) { _, _ -> false })
        val references = cache.references(index)
        assertSame(references, cache.references(index))
        assertTrue(segment.delete())
        assertFalse(row.isIntact(cache) { _, _ -> false })
        assertFalse(row.isIntact { _, _ -> true })
        segment.writeText("x")
        index.appendText("\n#EXTINF:4,\n999.ts\n")
        val modified = row.copy(size = index.length() + segment.length())
        assertFalse(modified.isIntact(cache) { _, _ -> false })
    }

    @Test fun regroupPreservesDamageButRepublishingAtSameAddressDoesNot() {
        assertTrue(file.sameFile(file.copy(folder = "作者")))
        assertFalse(file.sameFile(file.copy(date = file.date + 1)))
        assertFalse(file.sameFile(file.copy(size = file.size + 1)))
        assertFalse(file.sameFile(null))
    }

    /** 公共文件须能读取，私有文件须实际存在且完整。 */
    @Test fun missingOrTruncated() {
        assertFalse(file.isIntact { _, _ -> false })
        assertTrue(file.isIntact { uri, size -> uri == file.uri && size == 3L })
        val content = temp.newFile("01.mp3")
        val privateFile = file.copy(storage = content.path)
        content.writeText("abc")
        assertTrue(privateFile.isIntact { _, _ -> false })
        content.writeText("a")
        assertFalse(privateFile.isIntact { _, _ -> true })
        assertTrue(content.delete())
        assertFalse(privateFile.isIntact { _, _ -> true })
    }

    /** 只复用当前账号正在进行或排队中的父目录任务。 */
    @Test fun overlappingQueue() {
        assertTrue(task.covers(file.path, task.owner))
        assertTrue(task.copy(status = "running").covers(file.path, task.owner))
        assertFalse(task.copy(status = "paused").covers(file.path, task.owner))
        assertFalse(task.covers(file.path, null))
        assertFalse(task.covers("/音频/作者甲/合集", task.owner))
        assertFalse(task.copy(kind = MediaType.AUDIO, path = file.path).covers(task.path, task.owner))
    }
}
