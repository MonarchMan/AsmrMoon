package dev.asmrmoon.data.repository

import dev.asmrmoon.data.local.entity.DeviceMedia
import dev.asmrmoon.model.MediaOrigin
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.newDeviceId
import org.junit.Assert.*
import org.junit.Test

/** 只用虚构文档标识验证本机导入的媒体边界、去重及版本切换。 */
class DeviceMediaImportTest {
    private val file = DeviceMedia(newDeviceId(), "sample", "opaque:1", "作品.mp4", MediaType.VIDEO,
        directUri = "content://sample/document/opaque%3A1", size = 1600, modified = 12, addedAt = 35)

    @Test fun genericMimeNeedsKnownExtensionAndPlaylistsAreNeverImported() {
        assertEquals(MediaType.AUDIO, deviceKind("作品.FLAC", "application/octet-stream"))
        assertEquals(MediaType.AUDIO, deviceKind("作品", "audio/mp4; codecs=mp4a"))
        assertEquals(MediaType.VIDEO, deviceKind("画面", "video/mp4"))
        assertNull(deviceKind("未知", null))
        assertNull(deviceKind("伪装.mp4", "image/png"))
        assertNull(deviceKind("目录.mp4", "vnd.android.document/directory"))
        assertNull(deviceKind("分片.M3U8", "video/mp4"))
        assertNull(deviceKind("歌单.mp3", "audio/x-mpegurl"))
        assertNull(deviceKind("串流.mpd", "video/mp4"))
    }

    @Test fun sameDocumentInFolderRetainsBothGrantsAndDisplayInformation() {
        val original = file.copy(title = "第一集", metadataRead = true, unavailable = true,
            width = 640, height = 360, revision = 3)
        val tree = file.copy(id = newDeviceId(), directUri = null, treeUri = "content://sample/tree/a",
            folderId = newDeviceId(), addedAt = 40, fileName = "新名字.mp4")
        val merged = original.mergeDocument(tree)
        assertEquals(original.id, merged.id)
        assertEquals(original.directUri, merged.directUri)
        assertEquals(original.addedAt, merged.addedAt)
        assertEquals(tree.treeUri, merged.treeUri)
        assertEquals(tree.folderId, merged.folderId)
        assertTrue(merged.metadataRead)
        assertFalse(merged.unavailable)
        assertEquals(3L, merged.revision)
        val entry = merged.asEntry()
        assertEquals(MediaOrigin.DEVICE, entry.origin)
        assertEquals("新名字.mp4", entry.name)
        assertEquals("第一集", entry.device?.title)
        assertEquals(16f / 9f, requireNotNull(entry.device?.aspect), 0.0001f)
        assertFalse(entry.toString().contains("content://"))
        assertEquals(merged, merged.mergeDocument(file.copy(fileName = tree.fileName)))
    }

    @Test fun changedDocumentInvalidatesOldMetadataWithoutReplacingPlaybackIdentity() {
        val original = file.copy(metadataRead = true, artist = "作者", width = 100, height = 50)
        for (incoming in listOf(file.copy(size = 1601), file.copy(modified = 13))) {
            val updated = original.mergeDocument(incoming.copy(id = newDeviceId()))
            assertEquals(original.id, updated.id)
            assertEquals(original.revision + 1, updated.revision)
            assertNull(updated.artist)
            assertNull(updated.asEntry().device?.aspect)
            assertFalse(updated.metadataRead)
        }
    }

    @Test fun nameAloneCannotMergeDifferentDocumentOrProvider() {
        assertThrows(IllegalArgumentException::class.java) { file.mergeDocument(file.copy(documentId = "opaque:2")) }
        assertThrows(IllegalArgumentException::class.java) { file.mergeDocument(file.copy(authority = "other")) }
    }
}
