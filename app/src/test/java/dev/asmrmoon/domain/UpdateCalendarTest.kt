package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType.*
import dev.asmrmoon.model.Restriction
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** 用乱序站点目录验证更新日、筛选后截取、作者排名与北京时间边界。 */
class UpdateCalendarTest {
    private val category = UpdateCategory.Chinese
    private val root = category.path
    private val today = LocalDate.of(2026, 1, 3)

    private fun folder(path: String, day: String) = MediaEntry("$root/$path", FOLDER, modified = day)
    private fun track(path: String, time: String) = MediaEntry("$root/$path", AUDIO, modified = time)

    @Test fun ignoresEmptyChangesAndPrunesOlderFolders() = runBlocking {
        val read = mutableListOf<String>()
        val day = findUpdateDay(category, today) { path ->
            read += path
            when (path) {
                root -> listOf(folder("甲", "2026-01-01"), folder("乙", "2026-01-03"),
                    folder("丙", "2026-01-02"), folder("丁", "2026-01-03").copy(restriction = Restriction("tier")))
                "$root/乙" -> emptyList()
                "$root/丙" -> listOf(folder("丙/系列", "2026-01-02"))
                "$root/丙/系列" -> listOf(track("丙/系列/a.mp3", "2026-01-01T16:00:00Z"))
                else -> error("不应访问旧目录或受限目录")
            }
        }
        assertEquals(today.minusDays(1), day.date)
        assertEquals("a.mp3", day.rows.single().name)
        assertEquals(4, read.size)
    }

    @Test fun includesSameDayAcrossGroupsAndRetainsDescendingOrder() = runBlocking {
        val day = findUpdateDay(category, today) { path ->
            when (path) {
                root -> listOf(folder("甲", "2026-01-03"), folder("乙", "2026-01-03"))
                "$root/甲" -> listOf(track("甲/早.mp3", "2026-01-02T16:00:00Z"),
                    track("甲/晚.mp3", "2026-01-03T15:59:59.999Z"),
                    track("甲/无效.mp3", "bad"), track("甲/未来.mp3", "2026-01-03T16:00:00Z"))
                else -> listOf(track("乙/午.m3u8", "2026-01-03T12:00:00+08:00").copy(kind = HLS))
            }
        }
        assertEquals(today, day.date)
        assertEquals(listOf("晚.mp3", "早.mp3", "午.m3u8"), day.previews[0].tracks.map { it.name })
        assertEquals("午.m3u8", day.previews[2].tracks.single().name)
    }

    @Test fun neverFillsEmptySlotsWithOlderTracks() = runBlocking {
        val day = findUpdateDay(category, today) { path ->
            when (path) {
                root -> listOf(folder("甲", "2026-01-03"), folder("乙", "2025-12-29"))
                "$root/甲" -> listOf(track("甲/今.mp3", "2026-01-03"), track("甲/旧.mp4", "2025-12-31").copy(kind = VIDEO))
                else -> error("较早日期不参与补齐")
            }
        }
        assertEquals(today, day.date)
        assertEquals("今.mp3", day.previews[0].tracks.single().name)
        assertTrue(day.previews[2].tracks.isEmpty())
    }

    @Test fun capsAtTenAuthorsAndThreeRowsOnlyAfterFiltering() {
        val rows = (1..11).flatMap { author ->
            (1..4).map { track("$author/曲$it.mp3", "2026-01-03T12:0${it}:00+08:00") }
        }
        val video = track("11/短片.m3u8", "2026-01-03T10:00:00+08:00").copy(kind = HLS)
        val day = cachedUpdateDay(rows + video)
        val all = day.previews[0]
        assertTrue(all.moreAuthors)
        assertEquals(10, all.groups.size)
        assertEquals(30, all.tracks.size)
        assertTrue(all.groups.all { it.total == 4 && it.tracks.map { row -> row.name } ==
            listOf("曲4.mp3", "曲3.mp3", "曲2.mp3") })
        assertFalse(video in all.tracks)
        assertEquals(listOf(video), day.previews[2].tracks)
        assertFalse(day.previews[2].moreAuthors)
        assertFalse(cachedUpdateDay(rows.take(40)).previews[0].moreAuthors)
    }

    @Test fun ranksAuthorsByMatchingMediaEvenWhenRestoringGroupedCache() {
        fun item(path: String, hour: Int) = track(path, "2026-01-03T${hour}:00:00+08:00")
        val rows = listOf(item("甲/新.mp3", 16), item("甲/旧.mp4", 10).copy(kind = VIDEO),
            item("乙/系列/短片.m3u8", 14).copy(kind = HLS))
        val day = cachedUpdateDay(rows)
        assertEquals(listOf("甲", "乙"), day.previews[0].groups.map { it.author.name })
        assertEquals(listOf("乙", "甲"), day.previews[2].groups.map { it.author.name })
    }

    @Test fun skipsRemainingAuthorsOnlyOnceBothFilterResultsAreKnown() = runBlocking {
        val day = findUpdateDay(category, today) { path ->
            if (path == root) (1..15).map { folder("作者$it", if (it <= 12)
                "2026-01-03T16:00:00+08:00" else "2026-01-03T09:00:00+08:00") }
            else {
                val author = path.substringAfterLast('/')
                check(author.removePrefix("作者").toInt() <= 12)
                listOf(track("$author/音频.mp3", "2026-01-03T16:00:00+08:00"),
                    track("$author/短片.mp4", "2026-01-03T15:00:00+08:00").copy(kind = VIDEO))
            }
        }
        assertTrue(day.previews.all { it.moreAuthors && it.groups.size == 10 })
    }

    @Test fun dateLabelsRespectYearBoundary() {
        val label = { date: String -> dev.asmrmoon.ui.listen.updateDateLabel(LocalDate.parse(date), today) }
        assertEquals("今天", label("2026-01-03"))
        assertEquals("昨天", label("2026-01-02"))
        assertEquals("1月1日", label("2026-01-01"))
        assertEquals("2025年12月31日", label("2025-12-31"))
        assertEquals("昨天", dev.asmrmoon.ui.listen.updateDateLabel(today.minusDays(3), today.minusDays(2)))
    }

    @Test fun allCategoriesStartAtTheirOwnRootAndAcceptEmptyResults() = runBlocking {
        for (type in UpdateCategory.entries) {
            val day = findUpdateDay(type, today) { path ->
                assertEquals(type.path, path)
                emptyList()
            }
            assertNull(day.date)
            assertTrue(day.previews.all { it.tracks.isEmpty() && !it.moreAuthors })
        }
    }

    @Test fun failedSiblingDoesNotPublishAnIncompleteDay() {
        assertThrows(java.io.IOException::class.java) {
            runBlocking {
                findUpdateDay(category, today) { path ->
                    when (path) {
                        root -> listOf(folder("甲", "2026-01-03"), folder("乙", "2026-01-03"))
                        "$root/甲" -> listOf(track("甲/a.wav", "2026-01-03"))
                        else -> throw java.io.IOException()
                    }
                }
            }
        }
    }
}
