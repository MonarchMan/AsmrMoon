package dev.asmrmoon.playback

import dev.asmrmoon.model.Mode

internal const val QUEUE_HISTORY_LIMIT = 20
private const val QUEUE_WINDOW_LIMIT = 50
// 预留当前作品的一行。历史未满时也不增加待播配额。
internal const val UPCOMING_LIMIT = QUEUE_WINDOW_LIMIT - QUEUE_HISTORY_LIMIT - 1

/** 历史按时间从旧到新排列，待播按 Media3 实际前进方向排列。两侧都不含当前项。 */
internal data class QueueWindow(val history: List<String>, val current: String?, val upcoming: List<String>) {
    val size: Int get() = history.size + upcoming.size + if (current == null) 0 else 1
}

/** 1、只截取展示范围。顺序播放最多经过队尾一次，随机和单曲保留时间线剩余顺序。 */
internal fun queueWindow(
    queue: List<String>, index: Int, mode: Mode, recent: List<String>,
): QueueWindow {
    val current = queue.getOrNull(index) ?: return QueueWindow(emptyList(), null, emptyList())
    val history = recent.asSequence().filterNot { it == current }.take(QUEUE_HISTORY_LIMIT).toList().asReversed()
    val remaining = if (mode == Mode.ORDER) queue.lastIndex else queue.lastIndex - index
    val upcoming = List(minOf(remaining, UPCOMING_LIMIT)) { queue[(index + it + 1) % queue.size] }
    return QueueWindow(history, current, upcoming)
}

/** 2、按目标作品锚定插入位置。跨过队尾时显示下标不连续，必须先扣除移走原项造成的偏移。 */
internal fun queueMoveTarget(from: Int, anchor: Int, down: Boolean): Int =
    anchor - (if (from < anchor) 1 else 0) + (if (down) 1 else 0)
