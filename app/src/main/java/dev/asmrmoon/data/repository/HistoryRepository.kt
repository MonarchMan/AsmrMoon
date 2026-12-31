package dev.asmrmoon.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.asmrmoon.data.local.mediaPaths
import dev.asmrmoon.data.local.storedStrings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

private const val HISTORY_LIMIT = 500

/** 全部历史按实际起播顺序去重。本次播放只在进程内标记，不参与队列前进或后退。 */
class HistoryRepository internal constructor(saved: String?, private val save: (List<String>) -> Unit) {
    constructor(context: Context) : this(context.getSharedPreferences("queue", Context.MODE_PRIVATE))

    private constructor(prefs: SharedPreferences) : this(prefs.getString("recent", null), { paths ->
        prefs.edit {
            if (paths.isEmpty()) remove("recent") else putString("recent", JSONArray(paths).toString())
        }
    })

    private val history = MutableStateFlow(storedStrings(saved)?.mediaPaths().orEmpty().take(HISTORY_LIMIT))
    val recent = history.asStateFlow()
    private val played = mutableSetOf<String>()
    private val session = MutableStateFlow<List<String>>(emptyList())
    /** 最新在前，包含当前已起播的作品。暂停恢复和未成功起播的作品不计入。 */
    val sessionRecent = session.asStateFlow()
    private var lastPlaying: String? = null

    /** 1、仅由服务在实际播放时调用。缓冲、拖动等同曲事件不能写回用户刚删除的记录。 */
    @Synchronized
    fun record(path: String) {
        if (lastPlaying == path) return
        lastPlaying = path
        played.add(path)
        // 冷启动后第一首可能就是上次历史首项。无需改写磁盘，仍要记录本次起播。
        val previous = recent.value
        publish(if (previous.firstOrNull() == path) previous else (listOf(path) + (previous - path)).take(HISTORY_LIMIT))
    }

    /** 2、移除历史不影响实际播放队列、断点或下载文件。 */
    @Synchronized
    fun remove(path: String) = publish(recent.value - path)

    /** 一次发布批量移除后的快照，避免逐条改写整份历史。 */
    @Synchronized
    fun removeAll(paths: Set<String>) = publish(recent.value - paths)

    /** 3、清空两处历史，保留同曲事件保护，直到下一首真正开始播放。 */
    @Synchronized
    fun clearRecent() = publish(emptyList())

    /** 4、统一派生本次历史，删除、清空和超限淘汰都同步释放对应标识。 */
    private fun publish(paths: List<String>) {
        if (paths != history.value) {
            save(paths)
            history.value = paths
        }
        val active = paths.filter { it in played }
        if (active.size < played.size) played.retainAll(active.toSet())
        session.value = active
    }
}
