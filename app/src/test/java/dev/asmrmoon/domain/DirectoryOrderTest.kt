package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test

class DirectoryOrderTest {
    private val folder = MediaEntry("/Z", MediaType.FOLDER)
    private val two = MediaEntry("/Part2.mp3", MediaType.AUDIO, modified = "2026-02-01T08:10:00+08:00")
    private val ten = MediaEntry("/Part10.mp3", MediaType.AUDIO, modified = "2026-02-01T01:00:00Z")
    private val unknown = MediaEntry("/Part1.mp3", MediaType.AUDIO, modified = "未知")
    private val rows = listOf(ten, unknown, folder, two)

    @Test fun naturalNamesAndFoldersRemainOrderedAcrossDirections() {
        assertEquals(rows, orderDirectory(rows, DirectoryOrder.ORIGINAL, false))
        assertEquals(listOf(folder, unknown, two, ten), orderDirectory(rows, DirectoryOrder.NAME, false))
        assertEquals(listOf(folder, ten, two, unknown), orderDirectory(rows, DirectoryOrder.NAME, true))
    }

    @Test fun timestampsRespectOffsetsAndMissingTimesStayLast() {
        assertEquals(listOf(folder, two, ten, unknown), orderDirectory(rows, DirectoryOrder.MODIFIED, false))
        assertEquals(listOf(folder, ten, two, unknown), orderDirectory(rows, DirectoryOrder.MODIFIED, true))
    }
}
