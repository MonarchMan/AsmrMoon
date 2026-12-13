package dev.asmrmoon.data.local.preferences

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.asmrmoon.model.Mode
import dev.asmrmoon.model.nextMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** 验证不同安装版本的模式兼容，尤其是同时留有新旧两个偏好键的升级场景。 */
class PlaybackModeTest {
    private val mode = stringPreferencesKey("mode")
    private val repeat = booleanPreferencesKey("repeat_one")

    @Test fun legacyListLoopJoinsOrderAndCyclesToRepeatOne() {
        val saved = preferencesOf(mode to "ALL", repeat to true)
        assertEquals(Mode.ORDER, saved.playbackMode())
        assertEquals(Mode.ONE, saved.playbackMode().nextMode())
    }

    @Test fun validModeTakesPrecedenceOverLegacyFlag() {
        for (value in Mode.entries) {
            assertEquals(value, preferencesOf(mode to value.name, repeat to true).playbackMode())
        }
    }

    @Test fun absentOrUnknownModeKeepsLegacyFallback() {
        assertEquals(Mode.ORDER, preferencesOf().playbackMode())
        assertEquals(Mode.ONE, preferencesOf(repeat to true).playbackMode())
        assertEquals(Mode.ONE, preferencesOf(mode to "unknown", repeat to true).playbackMode())
    }
}
