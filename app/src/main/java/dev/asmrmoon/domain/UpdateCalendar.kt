package dev.asmrmoon.domain

import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import java.time.*
import java.time.format.DateTimeParseException
import java.util.PriorityQueue
import kotlinx.coroutines.*

/** 固定的站点一级目录。路由只接收枚举名，首页展示无需查询站点配置。 */
internal enum class UpdateCategory(val label: String, val directory: String) {
    Chinese("中文", "中文音声"), JapaneseKorean("日韩", "日韩音声"), English("English", "English");

    val path get() = "/$directory"
}

internal val updateZone: ZoneId = ZoneId.of("Asia/Shanghai")

/** 站点使用带时区的时间，兼容仅有日期的旧快照。忽略零值和损坏的时间。 */
private fun MediaEntry.updateTime(): ZonedDateTime? {
    val raw = modified?.takeUnless { it.startsWith("0001-") } ?: return null
    return try {
        if (raw.length == 10) LocalDate.parse(raw).atStartOfDay(updateZone)
        else OffsetDateTime.parse(raw).atZoneSameInstant(updateZone)
    } catch (_: DateTimeParseException) { null }
}

private const val AUTHOR_LIMIT = 10
private const val TRACK_LIMIT = 3

/** 计数使用当前类型的全部匹配项，展示和播放仅引用截取后的作品。 */
internal data class AuthorUpdates(val author: MediaEntry, val tracks: List<MediaEntry>, val total: Int)

internal class UpdatePreview(val groups: List<AuthorUpdates>, val moreAuthors: Boolean) {
    val tracks = groups.flatMap { it.tracks }
}

/** 原始条目按时间全局倒序。先按类型过滤，再以各作者首条匹配作品确定排名。 */
internal class UpdateDay(val date: LocalDate?, val rows: List<MediaEntry>) {
    val previews = (0..2).map { filter ->
        val authors = filterEntries(rows, filter).groupBy { requireNotNull(authorOf(it)) }
        val groups = authors.entries.take(AUTHOR_LIMIT).map { (author, matching) ->
            AuthorUpdates(author, matching.take(TRACK_LIMIT), matching.size)
        }
        UpdatePreview(groups, authors.size > AUTHOR_LIMIT)
    }
}

/** 旧的最新页快照已按作者归组。恢复全局时间顺序，避免视频排名受同一作者的音频影响。 */
internal fun cachedUpdateDay(rows: List<MediaEntry>): UpdateDay {
    val sorted = rows.sortedByDescending { it.updateTime() }
    return UpdateDay(sorted.firstOrNull()?.updateTime()?.toLocalDate(), sorted)
}

private data class Branch(val path: String, val limit: ZonedDateTime)

/**
 * 只有音频和视频各自都有超过十位作者排在剩余目录前，才可确定三个筛选的预览及更多入口。
 * 尚有同日子目录时继续读取，以免少算已入选作者的作品数。
 */
private fun previewsComplete(pending: Collection<Branch>, limit: ZonedDateTime,
    matched: Collection<Pair<MediaEntry, ZonedDateTime>>): Boolean {
    if (matched.size < 2 * (AUTHOR_LIMIT + 1)) return false
    if (pending.any { it.limit.toLocalDate() == limit.toLocalDate() && it.path.count { c -> c == '/' } > 2 }) return false
    val audio = mutableSetOf<String>()
    val video = mutableSetOf<String>()
    for ((item, time) in matched) {
        if (time <= limit) continue
        val authors = if (item.kind == MediaType.AUDIO) audio else video
        authors.add(requireNotNull(authorOf(item)).path)
        if (audio.size > AUTHOR_LIMIT && video.size > AUTHOR_LIMIT) return true
    }
    return false
}

/** 从北京时间今天向前找最近的有效更新。只有音视频能确定日期，空缺名额不跨日补齐。 */
internal suspend fun findUpdateDay(category: UpdateCategory, today: LocalDate,
    read: suspend (String) -> List<MediaEntry>): UpdateDay = coroutineScope {
    val pending = PriorityQueue(compareByDescending(Branch::limit).thenBy(Branch::path))
    val matched = mutableMapOf<String, Pair<MediaEntry, ZonedDateTime>>()
    var best: LocalDate? = null
    val ceiling = today.atTime(LocalTime.MAX).atZone(updateZone)
    pending.add(Branch(category.path, ceiling))
    while (pending.isNotEmpty()) {
        ensureActive()
        // 1、只访问可能补充当前日期的目录，同一批最多三个并发请求，等整批成功再推进。
        val limit = pending.peek()?.limit ?: break
        val candidate = limit.toLocalDate()
        if (best != null && candidate < best) break
        if (candidate == best && previewsComplete(pending, limit, matched.values)) break
        val batch = buildList {
            while (size < 3 && pending.peek()?.limit?.toLocalDate() == candidate) add(pending.remove().path)
        }
        val lists = batch.map { path -> async { read(path) } }.awaitAll()
        for (rows in lists) for (item in rows) {
            val time = item.updateTime() ?: continue
            val date = time.toLocalDate()
            // 2、限制目录不递归。作者页内的受限作品仍以原访问提示展示。
            if (item.kind == MediaType.FOLDER) {
                // 只有日期没有时刻的目录按当天结束计算，不能按零点提前截断。
                val bound = if (item.modified?.length == 10) date.atTime(LocalTime.MAX).atZone(updateZone) else time
                if (item.restriction == null) pending.add(Branch(item.path, minOf(bound, ceiling)))
                continue
            }
            if (date > today || authorOf(item) == null) continue
            // 3、分页和子目录可能乱序，发现更近的作品时丢弃旧候选。
            if (best == null || date > best) {
                best = date
                matched.clear()
            }
            if (date == best) matched[item.path] = item to time
        }
    }
    val sorted = matched.values.sortedByDescending { it.second }.map { it.first }
    UpdateDay(best, sorted)
}
