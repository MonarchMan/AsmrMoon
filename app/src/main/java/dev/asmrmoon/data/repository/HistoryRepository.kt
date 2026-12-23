package dev.asmrmoon.data.repository

import android.content.Context
import androidx.core.content.edit
import dev.asmrmoon.data.local.mediaPaths
import dev.asmrmoon.data.local.storedStrings
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

class HistoryRepository(context: Context) {
    private val prefs = context.getSharedPreferences("queue", Context.MODE_PRIVATE)
    val recent = MutableStateFlow(readRecent())
    private fun readRecent(): List<String> {
        return storedStrings(prefs.getString("recent", null))?.mediaPaths().orEmpty().take(150)
    }
    // 同一曲目缓冲或拖动时不重新写回用户刚移除的记录，换曲后重新允许写入。
    private var lastPlaying: String? = null
    fun record(path: String) {
        if (lastPlaying == path) return
        lastPlaying = path
        if (recent.value.firstOrNull() == path) return
        val paths = (listOf(path) + recent.value.filterNot { it == path }).take(150)
        prefs.edit { putString("recent", JSONArray(paths).toString()) }
        recent.value = paths
    }
    /** 仅移除记录，播放断点与下载文件保留。 */
    fun remove(path: String) {
        val remaining = recent.value - path
        prefs.edit { putString("recent", JSONArray(remaining).toString()) }
        recent.value = remaining
    }

    fun clearRecent() {
        prefs.edit { remove("recent") }
        recent.value = emptyList()
    }
}
