package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.DeviceFolder
import dev.asmrmoon.data.local.entity.DeviceMedia
import dev.asmrmoon.model.MediaType
import org.junit.Assert.*
import org.junit.Test

/** 根目录、隐式子目录和独立添加的深层子目录共享同一组文件归属规则。 */
class DeviceTreeTest {
    private val root = DeviceFolder("a", "source", "opaque1", "音乐", treeUri = "root")
    private val child = DeviceFolder("b", "source", "opaque2", "自然", parentId = "a")
    private val nested = DeviceFolder("c", "source", "opaque3", "水声", parentId = "b", treeUri = "nested")
    private val leaf = DeviceFolder("d", "source", "opaque4", "细雨", parentId = "c")
    private val other = DeviceFolder("e", "source", "opaque5", "音乐", treeUri = "other")
    private val folders = listOf(leaf, nested, child, other, root)

    @Test fun removeRootKeepsIndependentlyGrantedSubtreeAndSameNameElsewhere() {
        val keep = retainedFolders(folders, root.id)
        assertEquals(mapOf(nested.copy(parentId = null) to "nested", leaf to "nested", other to "other"), keep)
    }

    @Test fun removeNestedGrantKeepsParentCoverage() {
        val keep = retainedFolders(folders, nested.id)
        assertEquals(folders.size, keep.size)
        assertEquals("root", keep[nested.copy(treeUri = null)])
        assertEquals("root", keep[leaf])
        assertEquals("other", keep[other])
    }

    @Test fun incompleteHierarchyCannotBeUsedToDropFiles() {
        assertThrows(IllegalStateException::class.java) {
            retainedFolders(folders - child, root.id)
        }
    }

    @Test fun renewedGrantRetriesMetadataAndKeepsPlaybackIdentity() {
        val missing = DeviceMedia("track", "source", "opaque6", "细雨.wav", MediaType.AUDIO,
            directUri = "single", unavailable = true, metadataRead = true)
        val incoming = DeviceMedia("new", "source", "opaque6", "细雨.wav", MediaType.AUDIO,
            treeUri = "nested", folderId = leaf.id)
        val updated = missing.mergeDocument(incoming)
        assertEquals(missing.id, updated.id)
        assertEquals(missing.directUri, updated.directUri)
        assertEquals(incoming.folderId, updated.folderId)
        assertFalse(updated.unavailable)
        assertFalse(updated.metadataRead)
        assertEquals(missing.revision + 1, updated.revision)
    }
}
