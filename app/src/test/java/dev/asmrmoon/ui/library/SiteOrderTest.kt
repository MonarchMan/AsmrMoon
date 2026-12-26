package dev.asmrmoon.ui.library

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import org.junit.Assert.*
import org.junit.Test

/** 列表、详情入口与提交前的路径核验共同保护未显示的收藏。 */
class SiteOrderTest {
    private val rows = listOf(MediaEntry("/目录/甲.mp3", MediaType.AUDIO), MediaEntry("/目录/乙.mp3", MediaType.AUDIO))

    @Test fun matchingAllLoadedRowsDoesNotGrantFilteredViewSortAccess() {
        assertEquals(rows, LibraryMedia.AUDIO.applyTo(rows, ""))
        assertFalse(LibraryMedia.AUDIO.canOrderSite(true, false, null))
        assertFalse(LibraryMedia.VIDEO.canOrderSite(true, false, null))
        assertFalse(LibraryMedia.ALL.canOrderSite(true, true, null))
        assertFalse(LibraryMedia.ALL.canOrderSite(true, false, "作者"))
        assertFalse(LibraryMedia.ALL.canOrderSite(false, false, null))
        assertTrue(LibraryMedia.ALL.canOrderSite(true, false, null))
    }

    @Test fun acceptMetadataChangesButRejectStaleOrPartialSnapshots() {
        val site = SiteList(rows)
        assertTrue(site.canReorder(rows.map { it.copy(thumbnail = "封面") }, null))
        assertFalse(site.canReorder(rows.reversed(), null))
        assertFalse(site.canReorder(rows.take(1), null))
        assertFalse(site.canReorder(rows, "作者"))
        assertFalse(site.copy(loading = true).canReorder(rows, null))
    }
}
