package dev.asmrmoon.data.repository

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

class HistoryRepository(context: Context) {
    private val prefs = context.getSharedPreferences("queue", Context.MODE_PRIVATE)
    val recent = MutableStateFlow(readRecent())
    private fun readRecent(): List<String> {
        val array = JSONArray(prefs.getString("recent", "[]") ?: "[]")
        return List(array.length()) { array.getString(it) }.filter { it.startsWith('/') }
    }
    fun record(path: String) {
        if (recent.value.firstOrNull() == path) return
        val paths = (listOf(path) + recent.value.filterNot { it == path }).take(150)
        prefs.edit { putString("recent", JSONArray(paths).toString()) }
        recent.value = paths
    }
    fun clearRecent() {
        prefs.edit { remove("recent") }
        recent.value = emptyList()
    }
}
