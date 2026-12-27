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

/** 服务持有的不可变排程。播放器只接收 current 和 waiting，手动条目是 waiting 的子集。 */
internal data class QueuePlan(
    val current: String,
    val source: QueueSource = QueueSource(emptyList()),
    val offset: Int = 0,
    val waiting: List<String> = emptyList(),
    val manual: Set<String> = emptySet(),
    val offline: Set<String> = emptySet(),
    val random: Boolean = false,
    val skipped: Set<String> = emptySet(),
) {
    val paths get() = listOf(current) + waiting
    val needsPage get() = waiting.size <= 10 && source.page != null && offset == source.deck.size

    /** 1、优先消费本轮剩余项。下一页尚未返回时不提前绕回；短列表只补到第一个重复位置。 */
    fun fill(force: Boolean = false): QueuePlan {
        if (!force && waiting.size > 10 || waiting.size >= UPCOMING_LIMIT) return this
        val result = waiting.toMutableList()
        val used = paths.toMutableSet()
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
            // 新一轮的首项可能恰好等于上一轮末项，交换下一条可用项，避免卡成单曲循环。
            if (id == current && result.isEmpty() && src.ids.size > 1) {
                val next = (i + 1 until src.deck.size).firstOrNull { src.deck[it] !in omit && src.deck[it] !in used }
                if (next != null) {
                    src = src.copy(deck = src.deck.toMutableList().apply { java.util.Collections.swap(this, i, next) })
                    continue
                }
            }
            if (!used.add(id)) break
            result.add(id)
            i++
        }
        return copy(source = src, offset = i, waiting = result, skipped = omit,
            offline = offline + result.filter(src.offline::contains))
    }

    /** 2、切换目录或模式保留手动安排。顺序从点播位置继续，随机从未安排的作品中抽取。 */
    fun start(id: String, origin: QueueSource, shuffle: Boolean): QueuePlan {
        val keep = waiting.filter { it in manual && it != id }
        val deck = if (shuffle) origin.ids.filterNot { it == id || it in manual }.shuffled() else origin.ids
        return QueuePlan(id, origin.copy(deck = deck), if (shuffle) 0 else deck.indexOf(id) + 1,
            keep, keep.toSet(), offline.intersect(keep.toSet()) + (listOf(id) + keep).filter(origin.offline::contains),
            shuffle, keep.toSet()).fill(true)
    }

    /** 历史点播只替换当前项，避免把历史列表作为一个新的循环来源。 */
    fun single(id: String): QueuePlan = copy(current = id, waiting = waiting - id, manual = manual - id,
        offline = offline.intersect((waiting + id).toSet()), skipped = skipped + id)

    /** 3、后加入的批次优先，批次内稳定去重。被挤出的自动项按原顺序退还来源。 */
    fun add(ids: List<String>, localOnly: Boolean): Pair<QueuePlan, QueueAddition> {
        val unique = ids.distinct().filterNot { it == current || it in manual }
        val accepted = unique.take(UPCOMING_LIMIT - manual.size)
        val inserted = accepted.toSet()
        val ordered = accepted + waiting.filterNot(inserted::contains)
        val pinned = manual + inserted
        var available = UPCOMING_LIMIT - pinned.size
        val (kept, returned) = ordered.partition { it in pinned || available-- > 0 }
        val src = if (returned.isEmpty()) source else source.copy(deck = (returned + source.deck.drop(offset)).distinct())
        val local = if (localOnly) offline + ids.filterNot(::isDeviceId) else offline
        return copy(source = src, offset = if (returned.isEmpty()) offset else 0, waiting = kept, manual = pinned,
            offline = local.intersect((kept + current).toSet()), skipped = skipped + inserted) to
            QueueAddition(accepted.size, unique.size - accepted.size)
    }

    /** 4、只有真实前进才消费相应前缀。跳过的条目不写历史。 */
    fun advance(id: String): QueuePlan {
        val at = waiting.indexOf(id)
        if (at < 0) return this
        val rest = waiting.drop(at + 1)
        return copy(current = id, waiting = rest, manual = manual.intersect(rest.toSet()),
            offline = offline.intersect((rest + id).toSet())).fill()
    }

    /** 5、移除本轮候选，撤销由服务使用原位置和来源约束恢复。 */
    fun remove(id: String) = copy(waiting = waiting - id, offline = offline - id,
        manual = manual - id, skipped = skipped + id).fill()

    /** 6、追加分页交集。已加载、手动提前及本轮移除的路径不能再次出现。 */
    fun extend(ids: List<String>, page: QueuePage?): QueuePlan {
        val known = source.ids.toHashSet()
        val fresh = ids.filter(known::add)
        val tail = if (random) fresh.shuffled() else fresh
        return copy(source = source.copy(ids = source.ids + fresh, deck = source.deck + tail, page = page)).fill(true)
    }

    /** 主动移除本机文件时同步裁掉尚未进入播放窗口的项，防止下一轮复活。 */
    fun prune(removed: Set<String>): QueuePlan? {
        val ids = source.ids - removed
        val deck = source.deck - removed
        val kept = paths - removed
        val first = kept.firstOrNull() ?: ids.firstOrNull() ?: return null
        return copy(current = first, source = source.copy(ids = ids, deck = deck, offline = source.offline - removed),
            offset = source.deck.take(offset).count { it !in removed }, waiting = kept.drop(1),
            manual = manual - removed - first, skipped = skipped - removed, offline = offline - removed).fill()
    }
}
