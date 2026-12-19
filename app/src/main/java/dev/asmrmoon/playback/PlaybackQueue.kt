package dev.asmrmoon.playback

import androidx.media3.common.Player
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Mode

/** 由 Media3 原生时间线处理队尾衔接，避免手动重建队列或绕过「本首结束」定时。 */
internal val Mode.mediaRepeatMode: Int
    get() = when (this) {
        Mode.ORDER -> Player.REPEAT_MODE_ALL
        Mode.ONE -> Player.REPEAT_MODE_ONE
        Mode.RANDOM -> Player.REPEAT_MODE_OFF
    }

fun queuePaths(entries: List<MediaEntry>): List<String> =
    entries.filter { it.kind != MediaType.FOLDER && !it.unavailable }.map { it.path }.distinct()

fun savedPosition(position: Long, completed: Boolean) =
    if (completed) 0L else position.coerceAtLeast(0L)

/** 以当前作品开头随机排列其余作品，当前项不会因为打乱而被跳过。 */
internal fun randomized(paths: List<String>, current: String): List<String> =
    listOf(current) + paths.filterNot { it == current }.shuffled()

/** 退出随机模式时恢复原序，移除的作品不复活，新加的作品按出现次序放在末尾。 */
internal fun orderedPaths(original: List<String>, queue: List<String>): List<String> {
    val rest = queue.toMutableSet()
    return original.filter { rest.remove(it) } + rest
}

/** 已在当前项之前的作品移走后，当前下标也会前移。 */
internal fun nextSlot(current: Int, from: Int) = if (from in 0 until current) current else current + 1

/** 随机模式可按原列表再次点播。只有来源相同、现存成员完全一致时才沿用用户刚排好的顺序。 */
internal fun sameQueue(request: List<String>, live: List<String>, original: List<String>?): Boolean =
    request == live || (request == original && request.size == live.size && request.toSet() == live.toSet())
