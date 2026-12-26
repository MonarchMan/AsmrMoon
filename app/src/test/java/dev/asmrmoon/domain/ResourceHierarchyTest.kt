package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 收藏层级只取决于本来源已收录的路径，不虚构中间目录，也不改变原有顺序。 */
class ResourceHierarchyTest {
    private val author = MediaEntry("/作者", MediaType.FOLDER)
    private val album = MediaEntry("/作者/系列/专辑", MediaType.FOLDER)
    private val track = MediaEntry("/作者/系列/专辑/曲目.mp3", MediaType.AUDIO)

    /** 父目录在后续分页才出现时，子项归入最近已收录的祖先。 */
    @Test fun lateParentsAdoptDescendantsAcrossMissingLevels() {
        val tree = ResourceHierarchy(listOf(track, album, author))
        assertEquals(listOf(author), tree.childrenOf())
        assertEquals(listOf(album), tree.childrenOf(author.path))
        assertEquals(listOf(track), tree.childrenOf(album.path))
        assertEquals(album, tree.groupFor(album.path))
        assertEquals(album, tree.parentOf(track.path))
        assertEquals(author, tree.parentOf(album.path))
        assertNull(tree.parentOf(author.path))
    }

    /** 移除中间目录只提级子项，原导航位置能够退到上一级。 */
    @Test fun removingFolderPromotesItsChildren() {
        val tree = ResourceHierarchy(listOf(author, track))
        assertEquals(listOf(track), tree.childrenOf(author.path))
        assertEquals(author, tree.groupFor(album.path))
        val root = ResourceHierarchy(listOf(track))
        assertEquals(listOf(track), root.childrenOf())
        assertNull(root.groupFor(album.path))
    }

    /** 最后一条作品取消收藏后，空目录仍可见，但不再作为可展开的分组。 */
    @Test fun emptyFolderFallsBackToPopulatedAncestor() {
        val tree = ResourceHierarchy(listOf(album, author))
        assertEquals(listOf(album), tree.childrenOf(author.path))
        assertEquals(author, tree.groupFor(album.path))
        assertNull(ResourceHierarchy(listOf(album)).groupFor(album.path))
        assertNull(tree.groupFor(null))
    }

    /** 相似前缀和文件名不能误作父目录。 */
    @Test fun onlyWholeFolderSegmentsOwnChildren() {
        val other = track.copy(path = "/作者甲/曲目.mp3")
        val nested = track.copy(path = "${other.path}/另一首.mp3")
        val rows = listOf(other, author, nested)
        assertEquals(rows, ResourceHierarchy(rows).childrenOf())
    }

    /** 按完整路径去重，同名作品保留各自的展示和播放信息。 */
    @Test fun siblingsKeepSourceOrderAndMetadata() {
        val video = MediaEntry("/作者/预告.mp4", MediaType.VIDEO, thumbnail = "封面", bytes = 1024L)
        val alternate = track.copy(path = "/作者/曲目.mp3", labels = listOf("现场版"))
        val tree = ResourceHierarchy(listOf(video, track, author, video.copy(thumbnail = null), alternate))
        assertEquals(listOf(video, track, alternate), tree.childrenOf(author.path))
    }

    /** 同一路径在本地收藏和站点收藏中独立分组。 */
    @Test fun sourcesNeverBorrowOneAnothersFolders() {
        val local = ResourceHierarchy(listOf(author, track))
        val site = ResourceHierarchy(listOf(album, track))
        assertEquals(author, local.parentOf(track.path))
        assertEquals(album, site.parentOf(track.path))
        assertNull(site.parentOf(album.path))
    }
}
