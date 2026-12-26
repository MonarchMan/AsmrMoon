package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.title
import dev.asmrmoon.playback.queuePaths
import dev.asmrmoon.ui.library.LibraryMedia
import dev.asmrmoon.ui.listen.authorCapacity
import dev.asmrmoon.ui.listen.recentAuthors
import dev.asmrmoon.ui.player.speedLabel
import dev.asmrmoon.util.clock
import dev.asmrmoon.util.media
import dev.asmrmoon.util.modifiedDate
import org.junit.Assert.*
import org.junit.Test

class MoonlightTest {
    @Test fun authorRowOnlyFitsWholeAvatars() {
        assertEquals(1, authorCapacity(64))
        assertEquals(3, authorCapacity(285))
        assertEquals(4, authorCapacity(286))
        assertEquals(5, authorCapacity(360))
    }

    private val folder = MediaEntry("/中文音声/青屿", MediaType.FOLDER)
    private val audio = MediaEntry("/中文音声/青屿/风声.第一章.mp3", MediaType.AUDIO)
    private val video = MediaEntry("/中文音声/青屿/风声.mp4", MediaType.VIDEO)
    private val stream = MediaEntry("/中文音声/青屿/雨.m3u8", MediaType.HLS)
    private val rows = listOf(audio, folder, stream, video)

    /** 同一作者连续播放超过一屏，仍从完整历史补足 15 位不同作者。 */
    @Test fun authorRowDeduplicatesBeforeApplyingItsOwnLimit() {
        val repeated = List(16) { audio.copy(path = "${folder.path}/专辑/$it.mp3") }
        val others = List(18) { audio.copy(path = "/中文音声/作者$it/片段.mp3") }
        val authors = recentAuthors(repeated + others, others.last())
        assertEquals(listOf("青屿") + List(14) { "作者$it" }, authors.map { it.name })
        assertEquals(listOf(folder), recentAuthors(listOf(video), audio))
        assertEquals(listOf(folder), recentAuthors(emptyList(), audio))
        assertTrue(recentAuthors(emptyList(), null).isEmpty())
    }

    @Test fun filtersExcludeFoldersAndKeepQueueOrder() {
        assertEquals(rows, filterEntries(rows, 0))
        for (filter in 1..2) assertTrue(filterEntries(listOf(folder), filter).isEmpty())
        assertEquals(listOf(audio), filterEntries(rows, 1))
        assertEquals(listOf(stream, video), filterEntries(rows, 2))
        assertEquals(listOf(stream.path, video.path), queuePaths(filterEntries(rows, 2)))
    }

    /** 资料库的类型展示顺序与目录不同。过滤后队列必须与屏幕对应，目录不能混入。 */
    @Test fun librarySearchIntersectsTypeAndKeepsVisiblePlaybackOrder() {
        assertEquals(listOf("全部", "视频", "音频"), LibraryMedia.entries.map { it.label })
        assertEquals(rows, LibraryMedia.ALL.applyTo(rows, " "))
        assertEquals(listOf(stream, video), LibraryMedia.VIDEO.applyTo(rows, "青屿"))
        assertEquals(listOf(video.path), queuePaths(LibraryMedia.VIDEO.applyTo(rows, " 风声 ")))
        assertEquals(listOf(audio), LibraryMedia.AUDIO.applyTo(rows, "MP3"))
        assertTrue(LibraryMedia.AUDIO.applyTo(rows, "雨").isEmpty())
    }

    @Test fun showOnlyMediaTypesPresentInLoadedRows() {
        assertTrue(mediaFilters(emptyList()).isEmpty())
        assertTrue(mediaFilters(listOf(folder)).isEmpty())
        assertTrue(mediaFilters(listOf(audio)).isEmpty())
        assertTrue(mediaFilters(listOf(stream, video)).isEmpty())
        assertEquals(listOf(0, 1), mediaFilters(listOf(folder, audio)))
        assertEquals(listOf(0, 2), mediaFilters(listOf(stream, folder)))
        assertEquals(listOf(0, 1, 2), mediaFilters(rows))
    }

    @Test fun datesSkipMissingOrInvalidValues() {
        assertNull(modifiedDate(null))
        assertNull(modifiedDate("0001-01-01T00:00:00Z"))
        assertNull(modifiedDate("invalid"))
        assertEquals("2026-12-09", modifiedDate("2026-12-09"))
        val instant = java.time.Instant.parse("2026-12-10T23:00:00Z")
        assertEquals(instant.atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(), modifiedDate(instant.toString()))
    }

    @Test fun artistUsesCategoryAndAuthorOnly() {
        // 作者页与深层目录属于同一作者，只有作者页本身与作者路径相等。
        assertEquals(folder, authorOf(folder))
        assertEquals(folder, authorOf(MediaEntry("/中文音声/青屿/系列", MediaType.FOLDER)))
        assertEquals(folder, authorOf(MediaEntry("/中文音声/青屿/系列/第一季", MediaType.FOLDER)))
        assertEquals(folder, authorOf(audio))
        assertEquals(folder, authorOf(MediaEntry("/中文音声/青屿/系列/雨.flac", MediaType.AUDIO)))
        assertNull(authorOf(MediaEntry("/中文音声/雨.flac", MediaType.AUDIO)))
        assertNull(authorOf(MediaEntry("/中文音声", MediaType.FOLDER)))
    }

    @Test fun titlesKeepDotsAndDoNotChangeIds() {
        assertEquals("风声.第一章", audio.title)
        assertEquals("Studio.A", MediaEntry("/中文音声/Studio.A", MediaType.FOLDER).title)
        assertEquals(audio, media(audio.path))
        assertNull(media("/文档/readme.md"))
    }

    @Test fun longDurationAndSpeedAreReadable() {
        assertEquals("0:00", clock(-1))
        assertEquals("59:59", clock(3599999))
        assertEquals("1:01:01", clock(3661000))
        assertEquals("1×", speedLabel(1f))
        assertEquals("0.75×", speedLabel(.75f))
    }
}
