package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.DeviceFolder
import dev.asmrmoon.data.local.entity.DeviceMedia
import dev.asmrmoon.model.MediaType
import org.junit.Assert.*
import org.junit.Test

/** 所有输入均为内存中的文档快照，测试不需要真实文档地址或文件权限。 */
class DeviceRefreshTest {
    private val root = DeviceFolder("root", "a", "r", "音乐", treeUri = "tree1")
    private val child = DeviceFolder("child", "a", "c", "自然", parentId = root.id, treeUri = "tree2")
    private val media = DeviceMedia("old", "a", "doc", "细雨.mp3", MediaType.AUDIO, treeUri = "tree1",
        folderId = root.id, size = 300, modified = 200, addedAt = 22, revision = 6, metadataRead = true,
        title = "小雨", durationMs = 4000)
    private val current = media.copy(id = "fresh", addedAt = 56, revision = 1, metadataRead = false,
        title = null, durationMs = null)
    private val snapshot = DeviceTree(listOf(root), listOf(media))
    private fun DeviceRefresh.result() = changes { _, _ -> false }

    @Test fun unchangedScanDoesNotReplaceAnyRow() {
        val refresh = DeviceRefresh(snapshot)
        refresh.include(DeviceTree(listOf(root), listOf(current)))
        val delta = refresh.result()
        assertTrue(delta.files.isEmpty())
        assertTrue(delta.folders.isEmpty())
        assertEquals(DeviceRefreshResult(0, 0, 0, 0), delta.result)
    }

    @Test fun versionChangesAndMissingDocumentsAreIndependent() {
        val missing = media.copy(id = "gone", documentId = "m")
        val added = current.copy(id = "other", documentId = "n")
        val refresh = DeviceRefresh(DeviceTree(listOf(root), listOf(media, missing)))
        refresh.include(DeviceTree(listOf(root), listOf(current.copy(modified = 201), added)))
        val delta = refresh.result()
        assertEquals(DeviceRefreshResult(1, 1, 1, 0), delta.result)
        val changes = delta.files.associateBy { it.id }
        assertEquals(missing.copy(unavailable = true), changes[missing.id])
        assertEquals(added, changes[added.id])
        val changed = requireNotNull(changes[media.id])
        assertEquals(media.revision + 1, changed.revision)
        assertFalse(changed.metadataRead)
        assertNull(changed.title)
    }

    @Test fun incompleteTreeDoesNotEraseOrDetachOldRecords() {
        val dual = media.copy(directUri = "single")
        val refresh = DeviceRefresh(DeviceTree(listOf(root), listOf(dual)))
        refresh.failedTree(root, unavailable = false)
        refresh.includeDirect(dual.id, current.copy(directUri = "single", treeUri = null, folderId = null))
        val delta = refresh.result()
        assertTrue(delta.files.isEmpty())
        assertTrue(delta.folders.isEmpty())
        assertEquals(DeviceRefreshResult(0, 0, 0, 1), delta.result)
    }

    @Test fun parentGrantLossCannotHideAnIndependentlyGrantedChild() {
        val refresh = DeviceRefresh(DeviceTree(listOf(root, child), listOf(media.copy(folderId = child.id))))
        refresh.failedTree(root, unavailable = true)
        refresh.include(DeviceTree(listOf(child), listOf(current.copy(folderId = child.id, treeUri = "tree2"))))
        val delta = refresh.result()
        assertEquals(0, delta.result.unavailable)
        assertTrue(root.copy(unavailable = true) in delta.folders)
        assertTrue(child.copy(parentId = null) in delta.folders)
        assertEquals(media.copy(folderId = child.id, treeUri = "tree2"), delta.files.single())
    }

    @Test fun overlappingRootsOnlyCreateOneFileAndCanRecoverTheOriginalId() {
        val refresh = DeviceRefresh(DeviceTree(listOf(root, child), listOf(media.copy(unavailable = true))))
        refresh.include(DeviceTree(listOf(root, child), listOf(current)))
        refresh.include(DeviceTree(listOf(child), listOf(current.copy(treeUri = "tree2", folderId = child.id))))
        val delta = refresh.result()
        assertEquals(DeviceRefreshResult(0, 1, 0, 0), delta.result)
        assertEquals(media.id, delta.files.single().id)
        assertEquals(7L, delta.files.single().revision)
        assertFalse(delta.files.single().metadataRead)
    }

    @Test fun crossProviderRequiresFileIdentityAndNeverStealsTheSameIdTwice() {
        val local = media.copy(authority = "b", treeUri = null, folderId = null, directUri = "single")
        val refresh = DeviceRefresh(DeviceTree(listOf(root), listOf(local)))
        refresh.includeDirect(local.id, local)
        refresh.include(DeviceTree(listOf(root), listOf(current, current.copy(id = "new", documentId = "other"))))
        assertEquals(2, refresh.result().result.added)
        val delta = refresh.changes { _, _ -> true }
        assertEquals(1, delta.result.added)
        assertEquals(media.copy(directUri = "single"), delta.files.single { it.id == local.id })
        assertEquals(2, delta.files.map { it.id }.distinct().size)
    }

    @Test fun singleFileCanLoseAndRecoverAccessWithoutLosingItsIdentity() {
        val file = media.copy(treeUri = null, folderId = null, directUri = "single")
        val refresh = DeviceRefresh(DeviceTree(emptyList(), listOf(file)))
        refresh.failedFile()
        val missing = refresh.result().files.single()
        assertEquals(file.copy(unavailable = true), missing)
        val restored = DeviceRefresh(DeviceTree(emptyList(), listOf(missing)))
        restored.includeDirect(file.id, current.copy(directUri = "single", treeUri = null, folderId = null))
        assertEquals(file.revision + 1, restored.result().files.single().revision)
        assertEquals(file.id, restored.result().files.single().id)
    }

    @Test fun relinkRequiresAnUnavailableItemAndADistinctFileOfTheSameKind() {
        val missing = media.copy(unavailable = true)
        val target = current.copy(documentId = "replacement", directUri = "single", treeUri = null, folderId = null)
        assertThrows(DeviceRelinkIssue::class.java) { media.relinked(target, false) }
        assertThrows(DeviceRelinkIssue::class.java) { missing.relinked(target, true) }
        assertThrows(DeviceRelinkIssue::class.java) { missing.relinked(target.copy(kind = MediaType.VIDEO), false) }
        assertEquals(target.copy(id = media.id, addedAt = media.addedAt, revision = media.revision + 1),
            missing.relinked(target, false))
    }
}
