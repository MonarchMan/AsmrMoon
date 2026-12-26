package dev.asmrmoon.ui.library

import dev.asmrmoon.domain.ResourceHierarchy
import dev.asmrmoon.domain.authorOf
import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.DeviceReference
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.newDeviceId
import dev.asmrmoon.model.title
import dev.asmrmoon.ui.listen.pendingListenIndex
import dev.asmrmoon.ui.navigation.resolveMedia
import org.junit.Assert.*
import org.junit.Test

/** 收藏、历史、歌单读取相同的本机信息，授权失效和主动移除均保留单项清理入口。 */
class DeviceLibraryTest {
    private val folder = MediaEntry("/系列/小雨", MediaType.FOLDER)
    private val site = MediaEntry("/系列/小雨/rain.mp4", MediaType.VIDEO)
    private val video = MediaEntry(newDeviceId(), MediaType.VIDEO,
        device = DeviceMetadata("rain.mp4", "夜色", "小雨", folderId = newDeviceId()))
    private val audio = MediaEntry(newDeviceId(), MediaType.AUDIO, device = DeviceMetadata("wind.mp3", "晨光"))
    private val stored = video.copy(device = null)

    @Test fun mixedFavoritesWaitForIndexAndKeepDeviceItemsAtRoot() {
        val favorites = listOf(stored, site, folder)
        assertNull(localFavorites(favorites, null))
        assertEquals(listOf(site, folder), localFavorites(listOf(site, folder), null))
        val visible = checkNotNull(localFavorites(favorites, mapOf(video.path to video)))
        assertEquals(listOf(video, site, folder), visible)
        val grouped = ResourceHierarchy(visible)
        assertEquals(listOf(video, folder), grouped.childrenOf())
        assertEquals(listOf(site), grouped.childrenOf(folder.path))
        assertNull(authorOf(video))
    }

    @Test fun listenWaitsForMixedHistoryOrQueuePreviewOnlyWhenNeeded() {
        val mixed = listOf(site.path, video.path)
        assertTrue(pendingListenIndex(mixed, emptyList(), null))
        assertTrue(pendingListenIndex(emptyList(), mixed, null))
        assertFalse(pendingListenIndex(listOf(site.path), mixed, null))
        assertFalse(pendingListenIndex(mixed, emptyList(), emptyMap()))
        assertFalse(pendingListenIndex(mixed, mixed, mapOf(video.path to video)))
    }

    @Test fun mixedSearchUsesVisibleNamesTitlesArtistsAndOriginalOrder() {
        val rows = listOf(site, audio, video)
        assertEquals(listOf(site, video), LibraryMedia.ALL.applyTo(rows, " RAIN "))
        assertEquals(listOf(video), LibraryMedia.VIDEO.applyTo(rows, "夜色"))
        assertEquals(listOf(site, video), LibraryMedia.VIDEO.applyTo(rows, "小雨"))
        assertTrue(LibraryMedia.AUDIO.applyTo(rows, "小雨").isEmpty())
        assertTrue(LibraryMedia.ALL.applyTo(rows, video.path).isEmpty())
    }

    @Test fun removalPreservesFavoriteKindAndNeverExposesRawId() {
        assertNull(resolveMedia(video.path, null))
        val removed = checkNotNull(localFavorites(listOf(stored), emptyMap())).single()
        assertTrue(removed.unavailable)
        assertEquals(MediaType.VIDEO, removed.kind)
        assertEquals("本地文件已移除", removed.title)
        val history = checkNotNull(resolveMedia(video.path, emptyMap()))
        assertEquals(removed.title, history.title)
        assertEquals(DeviceReference.REMOVED_WITH_TYPE, removed.device?.reference)
        assertEquals(DeviceReference.REMOVED, history.device?.reference)
        assertEquals(listOf(removed), LibraryMedia.VIDEO.applyTo(listOf(removed), ""))
        assertEquals(listOf(history), LibraryMedia.ALL.applyTo(listOf(history), ""))
        assertTrue(LibraryMedia.VIDEO.applyTo(listOf(history), "").isEmpty())
        assertTrue(LibraryMedia.AUDIO.applyTo(listOf(history), "").isEmpty())
        val expired = audio.copy(unavailable = true)
        assertEquals(listOf(expired), LibraryMedia.AUDIO.applyTo(listOf(history, expired), ""))
        assertTrue(LibraryMedia.ALL.applyTo(listOf(removed), video.path).isEmpty())
        val restored = video.copy(device = DeviceMetadata("新文件名.mp4"))
        assertEquals(listOf(restored), localFavorites(listOf(stored), mapOf(video.path to restored)))
    }

    @Test fun offlinePlaylistSkipsUnavailableAndOnlineOnlyItems() {
        val lost = video.copy(unavailable = true)
        val index = mapOf(video.path to lost, audio.path to audio)
        val rows = listOf(lost.path, site.path, audio.path, newDeviceId()).mapNotNull { resolveMedia(it, index) }
        assertEquals("夜色", rows.first().title)
        assertEquals(listOf(audio), offlinePlaylist(rows, emptySet()))
        assertEquals(listOf(site, audio), offlinePlaylist(rows, setOf(site.path)))
    }
}
