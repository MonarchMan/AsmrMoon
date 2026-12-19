package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Restriction
import org.junit.Assert.assertEquals
import org.junit.Test

/** 覆盖筛选、重复命中、权限和父目录合并。 */
class ResourceBatchTest {
    private val file = MediaEntry("/a/曲目.mp3", MediaType.AUDIO)

    @Test fun eligibility() {
        val locked = file.copy(restriction = Restriction("password"))
        val tier = file.copy(path = "/b", restriction = Restriction("tier", 2))
        val rows = listOf(locked, tier, file.copy(path = "/c", unavailable = true), locked)
        assertEquals(emptyList<MediaEntry>(), selectableResources(rows, emptySet()))
        assertEquals(listOf(locked), selectableResources(rows, setOf(locked.path, tier.path)))
    }

    @Test fun nestedSearchSelection() {
        val folder = MediaEntry("/a", MediaType.FOLDER)
        val sibling = file.copy(path = "/ab/另一首.mp3")
        val rows = listOf(file, sibling, folder.copy(path = "/a/b"), folder)
        assertEquals(listOf(sibling, folder), downloadRoots(rows))
    }
}
