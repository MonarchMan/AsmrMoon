package dev.asmrmoon.playback

import androidx.media3.common.Player
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.isDeviceId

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

/** 在线与纯离线约束不能互换。仅比较实际打开过的目标文件，下载兄弟项不影响当前缓冲。 */
internal class OpenedSources {
    private val revisions = linkedMapOf<String, String?>()
    private val sources = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** 只公布成功打开的来源。true 为本地，false 为在线，未知或已失效时没有条目。 */
    val local: kotlinx.coroutines.flow.StateFlow<Map<String, Boolean>> = sources

    @Synchronized fun invalidate(path: String? = null) {
        if (path == null) revisions.clear()
        else if (path in revisions) revisions.remove(path)
        else return
        sources.value = revisions.mapValues { it.value != null }
    }

    @Synchronized fun opened(path: String, uri: String?) {
        revisions.remove(path)
        revisions[path] = uri
        if (revisions.size > 32) revisions.remove(revisions.keys.first())
        sources.value = revisions.mapValues { it.value != null }
    }

    @Synchronized fun unchanged(path: String, uri: String?) =
        if (path in revisions) revisions[path] == uri else uri == null

    /** 只比较已打开的本机文件。索引异步更新，迟到的旧快照不得使刚打开的新版本失效。 */
    @Synchronized fun invalidateStaleDevices(index: Map<String, MediaEntry>): Set<String> {
        val stale = mutableSetOf<String>()
        for ((id, version) in revisions) {
            if (!isDeviceId(id)) continue
            val entry = index[id] ?: continue
            val actual = version?.toLongOrNull() ?: continue
            val latest = entry.device?.revision ?: continue
            if (actual < latest || (actual == latest && entry.unavailable)) stale.add(id)
        }
        if (stale.isNotEmpty()) {
            revisions.keys.removeAll(stale)
            sources.value = revisions.mapValues { it.value != null }
        }
        return stale
    }
}

/** 仅站点路径需要记忆下载入口的限制。本机媒体本身只能从设备读取。 */
internal fun sameConstraints(paths: List<String>, offline: Set<String>, localOnly: Boolean) =
    if (localOnly) paths.all { it in offline || isDeviceId(it) } && offline.size == paths.count { !isDeviceId(it) }
    else offline.isEmpty()
