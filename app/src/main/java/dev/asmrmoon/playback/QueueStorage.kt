package dev.asmrmoon.playback

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.asmrmoon.data.local.mediaPaths
import dev.asmrmoon.domain.DirectoryOrder
import dev.asmrmoon.model.SearchKind

/** 与原 paths/current 一起提交。来源较大，单纯切歌只写小窗口和游标，不重编码整份来源。 */
internal fun QueueSource.encode() = JsonObject().apply {
    putIds("ids", ids)
    if (deck != ids) putIds("deck", deck)
    putIds("offline", offline)
    page?.takeUnless { it.transient }?.let {
        addProperty("cursor", it.cursor)
        addProperty("filter", it.filter)
        addProperty("path", it.path)
        addProperty("query", it.query)
        addProperty("scope", it.kind.scope)
        addProperty("favorites", it.favorites)
        addProperty("author", it.author)
        it.folders?.let { paths -> putIds("folders", paths) }
        addProperty("owner", it.owner)
        addProperty("sort", it.sort.ordinal)
        addProperty("descending", it.descending)
    }
}.toString()

/** 窗口中的路径与离线限制沿用旧键，重启时不依赖页面或内存缓存。 */
internal fun QueuePlan.encode() = JsonObject().apply {
    addProperty("offset", offset)
    addProperty("random", random)
    putIds("manual", manual)
    putIds("skipped", skipped)
}.toString()

private fun JsonObject.putIds(key: String, ids: Collection<String>) {
    add(key, JsonArray().apply { ids.forEach { add(it) } })
}

/** 1、先校验来源及分页条件。损坏时保留旧时间线，不能把坏游标解释为任意外部地址。 */
private fun JsonObject.ids(key: String) = getAsJsonArray(key).map { it.asString }.mediaPaths()
private fun JsonObject.directory(key: String) = get(key).asString.also { require(safeDirectory(it)) }
private fun safeDirectory(value: String) = value.startsWith('/') && value.none { it == '\\' || it.isISOControl() } &&
    value.split('/').none { it == "." || it == ".." }

private fun JsonObject.source(): QueueSource {
    val ids = ids("ids")
    val known = ids.toSet()
    val deck = if (has("deck")) ids("deck").filter(known::contains) else ids
    val page = if (!has("cursor")) null else QueuePage(
        get("cursor").asLong, get("filter").asInt, directory("path"), get("query").asString,
        SearchKind.entries.single { it.scope == get("scope").asInt }, get("favorites").asBoolean,
        get("author")?.takeUnless { it.isJsonNull }?.asString,
        getAsJsonArray("folders")?.map { it.asString.also { path -> require(safeDirectory(path)) } },
        get("owner").asString, DirectoryOrder.entries[get("sort").asInt], get("descending").asBoolean,
    ).also { require(it.filter in 0..2 && (it.favorites || it.cursor in 1L until Int.MAX_VALUE.toLong())) }
    return QueueSource(ids, page, deck, ids("offline").intersect(known))
}

/** 2、兼容旧版完整列表及原来的随机顺序。选中位置之后最多恢复 29 项，后续由来源继续供应。 */
internal fun restorePlan(
    paths: List<String>, index: Int, offline: Set<String>, original: List<String>?,
    source: String?, window: String?,
): QueuePlan {
    val current = paths[index]
    if (source != null && window != null && index == 0 && paths.size <= UPCOMING_LIMIT + 1) {
        try {
            val src = JsonParser.parseString(source).asJsonObject.source()
            val state = JsonParser.parseString(window).asJsonObject
            val offset = state.get("offset").asInt
            require(offset in 0..src.deck.size)
            val waiting = paths.drop(1)
            return QueuePlan(current, src, offset, waiting, state.ids("manual").intersect(waiting.toSet()),
                offline, state.get("random").asBoolean, state.ids("skipped").toSet())
        } catch (_: RuntimeException) {
            // 旧键仍包含最近一次可用的有序窗口。
        }
    }
    val ids = if (original == null) paths else orderedPaths(original, paths)
    return QueuePlan(current, QueueSource(ids, deck = paths, offline = offline), index + 1,
        offline = offline.intersect(setOf(current)), random = original != null).fill(true)
}
