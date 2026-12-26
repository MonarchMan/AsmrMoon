package dev.asmrmoon.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** 资料库从子层返回时按资源路径定位，表头和作品在网格换列时分别换算。 */
class LibraryAnchorsTest {
    private val paths = List(80) { "/专辑/$it.mp3" }

    @Test fun followsTheSameResourceAfterInsertionAndRotation() {
        val list = LibraryLayout("local", paths, 2, 1)
        val anchor = list.capture(41, 17)
        val grid = LibraryLayout("local", listOf("/新增") + paths, 2, 4)
        assertEquals(12 to 17, grid.locate(anchor))
        assertEquals(41 to 17, list.locate(grid.capture(12, 17)))
    }

    @Test fun fallsBackToNearbyRowWhenResourceWasRemoved() {
        val grid = LibraryLayout("site", paths, 1, 4)
        val anchor = grid.capture(19, 22)
        val fewer = LibraryLayout("site", paths.take(60), 1, 3)
        assertEquals(20 to 0, fewer.locate(anchor))
        assertEquals(0 to 0, LibraryLayout("site", emptyList(), 1, 1).locate(anchor))
    }

    @Test fun preservesHeaderOffsetAndStartsNewGroupsAtTop() {
        val list = LibraryLayout("local", paths, 2, 1)
        val grid = LibraryLayout("local", paths, 2, 4)
        assertEquals(1 to 23, grid.locate(list.capture(1, 23)))
        assertEquals(0 to 0, grid.locate(null))
    }
}
