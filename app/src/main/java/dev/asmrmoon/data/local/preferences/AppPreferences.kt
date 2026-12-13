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
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.Options
import dev.asmrmoon.model.nextMode
import kotlinx.coroutines.flow.map

private val Context.preferences by preferencesDataStore("playback")
private val repeatKey = booleanPreferencesKey("repeat_one")

private val modeKey = stringPreferencesKey("mode")
private val speedKey = floatPreferencesKey("speed")

private val appearanceKey = stringPreferencesKey("appearance")

private val favoriteKey = stringPreferencesKey("favorite_destination")
private val gridKey = booleanPreferencesKey("grid_enabled")
private val oldAuthorGridKey = booleanPreferencesKey("grid_authors")

/** 旧版列表循环并入顺序播放。显式保存的模式优先于更早版本遗留的单曲循环开关。 */
internal fun Preferences.playbackMode(): Mode {
    val saved = this[modeKey]
    if (saved == "ALL") return Mode.ORDER
    return Mode.entries.find { it.name == saved } ?: if (this[repeatKey] == true) Mode.ONE else Mode.ORDER
}

class AppPreferences(context: Context) {
    private val preferences = context.preferences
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

    suspend fun cycleMode() {
        preferences.edit { it[modeKey] = it.playbackMode().nextMode().name }
    }

    suspend fun configure(options: Options) {
        preferences.edit { it[modeKey] = options.mode.name; it[speedKey] = options.speed }
    }
}
