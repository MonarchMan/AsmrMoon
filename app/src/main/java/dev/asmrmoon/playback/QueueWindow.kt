package dev.asmrmoon.playback

internal const val QUEUE_HISTORY_LIMIT = 20
internal const val UPCOMING_LIMIT = 30

/** 三段都按播放顺序排列。前序仅来自排程，不读取或改写用户的实际收听记录。 */
internal data class QueueWindow(val history: List<String>, val current: String?, val upcoming: List<String>) {
    val size: Int get() = history.size + upcoming.size + if (current == null) 0 else 1
}

/** 时间线最前面可能暂时还有待裁剪的已越过项。短列表遇到下一轮时同一作品只占一行。 */
internal fun queueWindow(queue: List<String>, index: Int, before: List<String>): QueueWindow {
    val current = queue.getOrNull(index) ?: return QueueWindow(emptyList(), null, emptyList())
    val seen = hashSetOf(current)
    val history = (before + queue.take(index)).asReversed().asSequence()
        .filter(seen::add).take(QUEUE_HISTORY_LIMIT).toList().asReversed()
    val upcoming = queue.asSequence().drop(index + 1).take(UPCOMING_LIMIT).takeWhile(seen::add).toList()
    return QueueWindow(history, current, upcoming)
}
