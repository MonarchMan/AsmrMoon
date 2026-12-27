package dev.asmrmoon.ui.mine

import dev.asmrmoon.data.local.entity.Offline
import dev.asmrmoon.ui.components.SortSymbol
import org.junit.Assert.assertEquals
import org.junit.Test

/** 下载列表、播放顺序和设置中的分组占用应共用相同统计口径。 */
class DownloadOrderTest {
    private fun file(path: String, size: Long, date: Long) =
        Offline(path, "content://offline/fixture", path.substringAfterLast('/'), size, date, "", "")

    @Test fun cycleKeepsThreeSortModesAndTheirSymbols() {
        val audio = file("/中文/A/z.mp3", 15, 10)
        val hls = file("/中文/A/b.m3u8", 12, 30)
        val video = file("/中文/B/a.mp4", 20, 20)
        val files = listOf(audio, hls, video)
        val newest = DownloadOrder.NEWEST
        val name = newest.next()
        val size = name.next()
        assertEquals(newest, size.next())
        assertEquals(listOf(SortSymbol.DEFAULT, SortSymbol.NAME_ASC, SortSymbol.LARGEST),
            listOf(newest, name, size).map { it.symbol })
        assertEquals(listOf(hls, video, audio), newest.files(files))
        assertEquals(listOf(video, hls, audio), name.files(files))
        assertEquals(listOf(video, audio, hls), size.files(files))
    }

    @Test fun foldersUseTheirOwnNamesNewestChildAndTotalBytes() {
        val a = "/中文/B/A"
        val b = "/中文/A/B"
        val groups = linkedMapOf(
            b to listOf(file("$b/a.mp3", 20, 20)),
            a to listOf(file("$a/z.mp3", 15, 10), file("$a/y.mp4", 12, 30))
        )
        DownloadOrder.entries.forEach { assertEquals(listOf(a, b), it.folders(groups)) }
    }

    @Test fun groupTotalsIncludeHlsAsVideoAndCountEveryFileOnce() {
        val files = listOf(file("/中文/A/a.mp3", 15, 10), file("/中文/A/b.m3u8", 12, 30),
            file("/中文/B/c.mp4", 20, 20), file("/中文/B/d.txt", 5, 40))
        fun totals(filter: Int) = groupDownloads(files, filter).map { it.title to it.bytes }
        assertEquals(listOf("A" to 27L, "B" to 20L, "其他" to 5L), totals(0))
        assertEquals(listOf("/中文/A" to 27L, "/中文/B" to 25L), totals(1))
        assertEquals(listOf("视频" to 32L, "音频" to 15L, "其他" to 5L), totals(2))
    }
}
