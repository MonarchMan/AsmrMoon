package dev.asmrmoon.playback

import dev.asmrmoon.model.isDeviceId

/** 一次加入的实际结果。重复作品不占配额，也不让后面的新作品失去机会。 */
internal data class QueueAddition(val added: Int, val overflow: Int = 0, val connected: Boolean = true) {
    fun message(batch: Boolean = false) = when {
        !connected -> "正在连接播放服务"
        overflow > 0 && added == 0 -> "待播队列已满，最多手动加入 ${UPCOMING_LIMIT} 首"
        overflow > 0 -> "已加入 $added 首，队列已满，剩余 $overflow 首未加入"
        added == 0 -> "已在播放队列中"
        batch -> "已加入队列 $added 首"
        else -> "已添加到播放队列"
    }
}

/** 来源只存可播放标识和分页位置。deck 与目录顺序分开，随机一轮内只发放一次。 */
internal data class QueueSource(
    val ids: List<String>, val page: QueuePage? = null,
    val deck: List<String> = ids, val offline: Set<String> = emptySet(),
)

/** 单个队列位置。即使跨轮后再次出现同一作品，手动加入和仅离线约束也只属于各自的位置。 */
internal data class QueuePoint(
    val id: String, val local: Boolean = false, val manual: Boolean = false, val first: Boolean = false,
)

/** 实际窗口加上一批插队和一次完整回退让位的尾项。异常快照不能恢复任意长度的隐藏排程。 */
internal const val SAVED_POSITION_LIMIT = 1 + 2 * (UPCOMING_LIMIT + QUEUE_HISTORY_LIMIT)

/**
 * 当前位置两侧都是实际顺序，不从去重后的收听记录推断。后退或插队时让位的尾项仍按原位留在 ahead 中。
 * 只有补给时才从来源读取标识，最多补至 30 条。回退最多增加 20 个位置，手动待播最多加入 30 项。
 */
internal data class QueuePlan(
    val point: QueuePoint,
    val source: QueueSource = QueueSource(emptyList()),
    val offset: Int = 0,
    val ahead: List<QueuePoint> = emptyList(),
    val past: List<QueuePoint> = emptyList(),
    val random: Boolean = false,
    val skipped: Set<String> = emptySet(),
) {
    constructor(current: String, random: Boolean = false) : this(QueuePoint(current), random = random)

    val current get() = point.id
    // Media3 只持有当前和接下来连续且不重复的 30 项。回退到上一轮时不能错过后面的同名位置。
    private val visible = run {
        val used = hashSetOf(current)
        ahead.take(UPCOMING_LIMIT).takeWhile { used.add(it.id) }
    }
    val waiting = visible.map { it.id }
    val paths = listOf(current) + waiting
    val manual = ahead.filter { it.manual }.mapTo(hashSetOf()) { it.id }
    val offline = (listOf(point) + visible).filter { it.local }.mapTo(hashSetOf()) { it.id }
    val needsPage get() = ahead.size <= 10 && source.page != null && offset == source.deck.size

    /** 大目录跨尾照常显示前序。短列表有重叠时只保留本轮的前序，仍可回到上一轮的末尾。 */
    val before: List<String> get() {
        val ids = past.map { it.id }
        if (ids.none(paths::contains)) return ids
        if (point.first) return emptyList()
        return ids.drop(past.indexOfLast { it.first }.coerceAtLeast(0))
    }

    /** 1、顺序和随机共用来源游标。已有待播不重新抽取，分页尚未结束时不提前回绕。 */
    fun fill(force: Boolean = false): QueuePlan {
        // 移除或删除本机文件可能让前后两轮相同的作品相邻。不能因此隐藏其后全部待播。
        if (ahead.firstOrNull()?.id == current) return copy(ahead = ahead.dropWhile { it.id == current }).fill(force)
        val short = source.page == null && source.ids.size <= UPCOMING_LIMIT + 1
        if ((!force && !short && ahead.size > 10) || ahead.size >= UPCOMING_LIMIT) return this
        val result = ahead.toMutableList()
        val used = result.mapTo(hashSetOf(current)) { it.id }
        var src = source
        var i = offset
        var omit = skipped
        var wrapped = false
        while (result.size < UPCOMING_LIMIT) {
            if (i >= src.deck.size) {
                if (src.page != null || src.ids.isEmpty() || wrapped) break
                val next = if (random) src.ids.shuffled().sortedBy { it in used } else src.ids
                src = src.copy(deck = next)
                omit = emptySet()
                wrapped = true
                i = 0
            }
            val id = src.deck[i]
            if (id in manual || id in omit) { i++; continue }
            // 新一轮首项与上一轮末项重合时调整一次，避免卡成单曲循环。
            if (id == current && result.isEmpty() && src.ids.size > 1) {
                val next = (i + 1 until src.deck.size).firstOrNull { src.deck[it] !in omit && src.deck[it] !in used }
                if (next != null) {
                    src = src.copy(deck = src.deck.toMutableList().apply { java.util.Collections.swap(this, i, next) })
                    continue
                }
            }
            if (!used.add(id)) break
            // 首轮随机牌组已移走当前项，索引零仍属于同一轮；其后每一轮都包含完整来源。
            val first = i == 0 && (!random || src.deck.size == src.ids.size)
            result.add(QueuePoint(id, id in src.offline, first = first))
            i++
        }
        return copy(source = src, offset = i, ahead = result, skipped = omit)
    }

    /** 2、切换来源或模式保留手动安排。顺序从中段点播时可以立即回到相邻的前一首。 */
    fun start(id: String, origin: QueueSource, shuffle: Boolean): QueuePlan {
        val keep = ahead.filter { it.manual && it.id != id }
        val deck = if (shuffle) origin.ids.filterNot { it == id || it in manual }.shuffled() else origin.ids
        val at = if (shuffle) -1 else deck.indexOf(id)
        val previous = if (at <= 0) emptyList() else deck.subList(0, at).asReversed().asSequence()
            .filterNot(manual::contains).take(QUEUE_HISTORY_LIMIT)
            .map { QueuePoint(it, it in origin.offline, first = it == deck.first()) }.toList().asReversed()
        // 切换播放模式时当前项可能是其他目录手动插入的离线作品，来源列表本身没有这条限制。
        val active = if (id == current && origin === source) point.copy(first = at <= 0)
            else QueuePoint(id, id in origin.offline, first = at <= 0)
        return QueuePlan(active, origin.copy(deck = deck),
            at + 1, keep, previous, shuffle, keep.mapTo(hashSetOf()) { it.id }).fill(true)
    }

    /** 从历史页点播只替换当前项，不能把收听记录作为循环来源。 */
    fun single(id: String): QueuePlan = copy(point = QueuePoint(id, id in offline || ahead.any { it.id == id && it.local }, first = point.first),
        ahead = ahead.filterNot { it.id == id }, past = past.filterNot { it.id == id }, skipped = skipped + id)

    /** 3、后加入的批次优先，批内按原顺序去重。超量的自动项仅让出时间线，仍在原位置等待。 */
    fun add(ids: List<String>, localOnly: Boolean): Pair<QueuePlan, QueueAddition> {
        val unique = ids.distinct().filterNot { it == current || it in manual }
        val free = minOf(UPCOMING_LIMIT - manual.size, SAVED_POSITION_LIMIT - 1 - ahead.size - past.size)
        val accepted = unique.take(free.coerceAtLeast(0))
        val inserted = accepted.toSet()
        val tighten = if (localOnly) ids.filterNotTo(hashSetOf(), ::isDeviceId) else emptySet()
        fun QueuePoint.tighten() = if (id in tighten) copy(local = true) else this
        val extra = accepted.map { id ->
            QueuePoint(id, id in tighten || id in source.offline || ahead.any { it.id == id && it.local }, manual = true)
        }
        val rest = ahead.filterNot { it.id in inserted }.map { it.tighten() }
        return copy(point = point.tighten(), ahead = extra + rest, past = past.filterNot { it.id in inserted },
            skipped = skipped + inserted) to QueueAddition(accepted.size, unique.size - accepted.size)
    }

    /** 4、只移动光标。跨过尚未起播的作品时也保留其位置，由播放器独立决定何时写播放历史。 */
    fun advance(id: String): QueuePlan {
        val at = waiting.indexOf(id)
        if (at < 0) return this
        val crossed = (past + point + ahead.take(at)).takeLast(QUEUE_HISTORY_LIMIT)
        return copy(point = ahead[at], past = crossed, ahead = ahead.drop(at + 1)).fill()
    }

    /** 后退不重新生成来源或随机顺序。重新前进时按原序归还所有让位项。 */
    fun back(id: String): QueuePlan {
        val at = past.indexOfLast { it.id == id }
        if (at < 0) return this
        return copy(point = past[at], past = past.take(at), ahead = past.drop(at + 1) + point + ahead)
    }

    /** 5、仅编辑可见待播位置。相同路径若出现在下一轮，不移动或移除下一轮的槽位。 */
    fun move(id: String, anchor: String, down: Boolean): QueuePlan {
        val from = waiting.indexOf(id)
        val target = waiting.indexOf(anchor)
        if (from < 0 || target < 0 || from == target) return this
        val rows = ahead.toMutableList()
        val to = target - (if (from < target) 1 else 0) + (if (down) 1 else 0)
        rows.add(to, rows.removeAt(from))
        return copy(ahead = rows)
    }

    /** 移除本轮候选，撤销由服务恢复编辑前的整个排程。 */
    fun remove(id: String): QueuePlan {
        val index = waiting.indexOf(id)
        if (index < 0) return this
        return copy(ahead = ahead.toMutableList().apply { removeAt(index) }, skipped = skipped + id).fill()
    }

    /** 6、分页只追加新作品，既有前后顺序不受迟到结果影响。 */
    fun extend(ids: List<String>, page: QueuePage?): QueuePlan {
        val known = source.ids.toHashSet()
        val fresh = ids.filter(known::add)
        val tail = if (random) fresh.shuffled() else fresh
        return copy(source = source.copy(ids = source.ids + fresh, deck = source.deck + tail, page = page)).fill(true)
    }

    /** 主动移除本机文件时同步裁掉已越过的位置和窗口外的候选，防止回退时复活。 */
    fun prune(removed: Set<String>): QueuePlan? {
        val ids = source.ids - removed
        val deck = source.deck - removed
        val kept = (listOf(point) + ahead).filterNot { it.id in removed }
        val first = kept.firstOrNull() ?: ids.firstOrNull()?.let { QueuePoint(it, it in source.offline) } ?: return null
        return copy(point = first, source = source.copy(ids = ids, deck = deck, offline = source.offline - removed),
            offset = source.deck.take(offset).count { it !in removed }, ahead = kept.drop(1),
            past = past.filterNot { it.id in removed }, skipped = skipped - removed).fill()
    }
}
