package dev.asmrmoon.data.local.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.Appearance
import dev.asmrmoon.model.BufferDuration
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.Options
import dev.asmrmoon.model.nextMode
import kotlinx.coroutines.flow.map
import okio.ByteString.Companion.encodeUtf8

private val Context.preferences by preferencesDataStore("playback")
private val repeatKey = booleanPreferencesKey("repeat_one")

private val modeKey = stringPreferencesKey("mode")
private val speedKey = floatPreferencesKey("speed")
private val bufferMinutesKey = androidx.datastore.preferences.core.intPreferencesKey("forward_buffer_minutes")

private val appearanceKey = stringPreferencesKey("appearance")

private val favoriteKey = stringPreferencesKey("favorite_destination")
private val gridKey = booleanPreferencesKey("grid_enabled")
private val oldAuthorGridKey = booleanPreferencesKey("grid_authors")
private val wifiKey = booleanPreferencesKey("downloads_wifi")
private val limitKey = androidx.datastore.preferences.core.intPreferencesKey("downloads_limit")
private val noticeKey = booleanPreferencesKey("downloads_results")

private val retentionKey = androidx.datastore.preferences.core.intPreferencesKey("downloads_retention_days")

/** 0 表示下一次进程冷启动时清理，-1 表示不自动清理。未知偏好回退到三天。 */
internal val retentionChoices = listOf(0, 1, 3, 7, 30, -1)

/** 退出清理与按天过期的触发点不同，双向切换都可能提前丢弃进度。 */
internal fun confirmRetentionChange(current: Int, next: Int): Boolean =
    next != current && next != -1 && (current <= 0 || next < current)
private fun Int?.retention() = this?.takeIf { it in retentionChoices } ?: 3

/** 所有下载偏好必须一起读取，更新单个开关不会覆盖其他设置。 */
internal data class DownloadOptions(val wifi: Boolean = false, val limit: Int = 2, val notices: Boolean = false,
                                    val retentionDays: Int = 3)

private fun Preferences.downloadOptions() = DownloadOptions(this[wifiKey] == true, (this[limitKey] ?: 2).coerceIn(1, 3),
    this[noticeKey] == true, this[retentionKey].retention())

/** 旧版列表循环并入顺序播放。显式保存的模式优先于更早版本遗留的单曲循环开关。 */
internal fun Preferences.playbackMode(): Mode {
    val saved = this[modeKey]
    if (saved == "ALL") return Mode.ORDER
    return Mode.entries.find { it.name == saved } ?: if (this[repeatKey] == true) Mode.ONE else Mode.ORDER
}

/** 游客与各登录账号隔离，偏好键不含账号原文。 */
internal fun searchHistoryKey(owner: String?) =
    stringPreferencesKey("world_search_" + (owner?.encodeUtf8()?.sha256()?.hex() ?: "guest"))

/** 最近使用的词放前面。拒绝外链、换行、过长的粘贴内容，避免保存签名地址或破坏分隔符。 */
internal fun updateHistory(words: List<String>, input: String, remove: Boolean): List<String> {
    val word = input.trim()
    if (word.length !in 1..128 || word.any { it.isISOControl() } || "://" in word ||
        word.contains("sign=", ignoreCase = true) || word.contains("token=", ignoreCase = true)) return words
    val rest = words.filterNot { it.equals(word, ignoreCase = true) }
    return if (remove) rest else (listOf(word) + rest).take(12)
}

/** 历史条目不含换行，单条删除与新增在同一次 DataStore 编辑中读取最新值。 */
private fun String?.searchWords() = orEmpty().lines().filter(String::isNotBlank)

class AppPreferences(context: Context) {
    private val preferences = context.preferences
    internal fun searchHistory(owner: String?) = searchHistoryKey(owner).let { key ->
        preferences.data.map { it[key].searchWords() }
    }

    /** 传入 null 只清空当前身份的历史，不影响其他偏好。 */
    internal suspend fun editSearchHistory(owner: String?, input: String?, remove: Boolean) {
        val key = searchHistoryKey(owner)
        preferences.edit { prefs ->
            val next = if (input == null) emptyList() else updateHistory(prefs[key].searchWords(), input, remove)
            if (next.isEmpty()) prefs.remove(key) else prefs[key] = next.joinToString("\n")
        }
    }
    internal val downloads = preferences.data.map {
        it.downloadOptions()
    }
    internal suspend fun changeDownloads(change: (DownloadOptions) -> DownloadOptions) {
        preferences.edit {
            val next = change(it.downloadOptions())
            it[wifiKey] = next.wifi
            it[limitKey] = next.limit.coerceIn(1, 3)
            it[noticeKey] = next.notices
            it[retentionKey] = next.retentionDays.retention()
        }
    }
    val destination = preferences.data.map { prefs ->
        FavoriteDestination.entries.find { it.name == prefs[favoriteKey] } ?: FavoriteDestination.LOCAL
    }
    suspend fun setDestination(value: FavoriteDestination) {
        preferences.edit { it[favoriteKey] = value.name }
    }
    val grid = preferences.data.map { it[gridKey] ?: it[oldAuthorGridKey] ?: true }
    suspend fun setGrid(enabled: Boolean) {
        preferences.edit { it[gridKey] = enabled }
    }
    val appearance = preferences.data.map { prefs ->
        Appearance.entries.find { it.name == prefs[appearanceKey] } ?: Appearance.SYSTEM
    }
    suspend fun changeAppearance(value: Appearance) {
        preferences.edit { it[appearanceKey] = value.name }
    }
    val options = preferences.data.map { Options(it.playbackMode(), it[speedKey] ?: 1f) }

    /** 单独更新时长，避免播放模式或倍速的异步写入覆盖预读偏好。 */
    internal val bufferDuration = preferences.data.map { BufferDuration.fromMinutes(it[bufferMinutesKey]) }
    internal suspend fun setBufferDuration(value: BufferDuration) {
        preferences.edit { it[bufferMinutesKey] = value.minutes }
    }

    suspend fun cycleMode() {
        preferences.edit { it[modeKey] = it.playbackMode().nextMode().name }
    }

    suspend fun configure(options: Options) {
        preferences.edit { it[modeKey] = options.mode.name; it[speedKey] = options.speed }
    }
}
