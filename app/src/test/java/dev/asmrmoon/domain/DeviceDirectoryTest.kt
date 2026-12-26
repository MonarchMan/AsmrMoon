package dev.asmrmoon.domain

import dev.asmrmoon.model.*
import org.junit.Assert.*
import org.junit.Test

/** 同名目录按 ID 隔离，筛选只在所在层级的子树内展开。 */
class DeviceDirectoryTest {
    private val roots = listOf(
        DeviceDirectory("one", null, "同名", true, false),
        DeviceDirectory("two", null, "同名", true, false),
        DeviceDirectory("child", "one", "白噪音", false, false),
    )
    private val audio = MediaEntry(newDeviceId(), MediaType.AUDIO,
        device = DeviceMetadata("clip.mp3", "夜色", "林间", folderId = "child"))
    private val video = MediaEntry(newDeviceId(), MediaType.VIDEO,
        device = DeviceMetadata("clip.mp4", "夜色", folderId = "two"))
    private fun rows(parent: String?, q: String = "", kind: MediaType? = null) =
        deviceRows(roots, listOf(audio, video), parent, q, kind, DirectorySort.ORIGINAL)

    @Test fun directChildrenOnlyUnlessFiltered() {
        assertEquals(listOf("one", "two"), rows(null).map { it.path })
        assertEquals("child", rows("one").single().path)
        assertEquals(listOf(audio), rows("one", kind = MediaType.AUDIO))
        assertEquals(listOf(video), rows(null, kind = MediaType.VIDEO))
        assertTrue(rows("one", kind = MediaType.VIDEO).isEmpty())
    }

    @Test fun searchUsesDisplayValuesWithoutLeakingIdentity() {
        for (q in listOf("CLIP", " 夜色 ", "林间")) assertEquals(listOf(audio), rows("one", q))
        assertEquals(listOf(audio, video), rows(null, "夜色"))
        assertTrue(rows(null, audio.path).isEmpty())
        assertEquals("child", rows(null, "白噪").single().path)
    }
}
