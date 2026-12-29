package dev.asmrmoon.ui.navigation

import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.newDeviceId
import dev.asmrmoon.ui.components.locationRow
import org.junit.Assert.*
import org.junit.Test

/** 目标的归属只由逻辑身份决定，查询结果和离线缓存不会改变上级。 */
class NavigationCoordinatorTest {
    /** 面包屑不穿过搜索、跨区页面或仅同名前缀的另一个作者。 */
    @Test fun breadcrumbStopsAtVisitBoundary() {
        val visits = listOf("/", "/中文", null, "/中文/作者", "/中文/作者/合辑")
        assertEquals(4, ancestorDepth(visits, "/中文/作者"))
        assertNull(ancestorDepth(visits, "/"))
        assertNull(ancestorDepth(listOf("/", "/a", "/ab/曲目"), "/a"))
        assertEquals(1, ancestorDepth(listOf("/", "/a", "/a/b"), "/"))
    }

    /** 跨区访问改变高亮，控制器及根页归属保持不变。 */
    @Test fun nestedVisitsAndManualTabChoicesAreIndependent() {
        val trail = listOf("root", "updates/{category}", "library/{type}", "folder/{path}")
            .map { pageTab(it, 0) }
        assertEquals(listOf(0, 0, 2, 1), trail)
        assertEquals(TabSelection(0, 2), selectTab(0, trail, 0))
        assertEquals(TabSelection(0, 3), selectTab(0, trail, 2))
        assertEquals(TabSelection(1, 2, reset = true), selectTab(0, trail, 1))
        assertEquals(TabSelection(1, 2), selectTab(0, trail.dropLast(1), 1))
        assertEquals(TabSelection(1, 1, scroll = true), selectTab(1, listOf(1), 1))
        assertEquals(TabSelection(1, 1), selectTab(1, listOf(1, 1, 2, 1), 1))
    }

    @Test fun directParentAndAuthorAreDifferentForNestedTracks() {
        val file = MediaEntry("/分类/作者 #1%/子目录/曲目.m4a", MediaType.AUDIO)
        val parent = directoryTarget(file) as NavigationTarget.World
        assertEquals(1, parent.tab)
        assertEquals("/分类/作者 #1%/子目录", parent.path)
        assertEquals(file.path, parent.locate)
        val author = directoryTarget(file, authorOf(file)) as NavigationTarget.World
        assertEquals("/分类/作者 #1%", author.path)
        assertNull(author.locate)
        val direct = file.copy(path = "/分类/作者 #1%/曲目.m4a")
        assertEquals(direct.path, directoryTarget(direct, authorOf(direct))?.locate)
    }

    @Test fun localMediaUsesStableParentOrLibraryRoot() {
        val parent = newDeviceId()
        val track = MediaEntry(newDeviceId(), MediaType.VIDEO, device = DeviceMetadata("视频.mp4", folderId = parent))
        val target = directoryTarget(track) as NavigationTarget.Device
        assertEquals(2, target.tab)
        assertEquals(parent, target.folder)
        assertEquals(track.path, target.locate)
        assertNull((directoryTarget(track.copy(device = DeviceMetadata("视频.mp4"))) as NavigationTarget.Device).folder)
        assertNull(directoryTarget(track.copy(unavailable = true)))
        assertNull(directoryTarget(track.copy(device = DeviceMetadata("视频.mp4", folderId = "/伪造"))))
    }

    @Test fun rootAndHeaderOffsetsAreIndependentOfColumnCount() {
        val root = directoryTarget(MediaEntry("/首曲.mp3", MediaType.AUDIO)) as NavigationTarget.World
        assertEquals("/", root.path)
        assertEquals(13, locationRow(45, 4, 2))
        assertEquals(47, locationRow(45, 1, 2))
        assertEquals(0, locationRow(3, 4, 0))
    }
}
