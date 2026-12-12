package dev.asmrmoon.ui.player

import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.Options
import dev.asmrmoon.playback.PlaybackController
import dev.asmrmoon.playback.SleepTimer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal class PlayerState(private val app: MoonApp, private val scope: CoroutineScope) {
    private val connection = PlaybackController(app)

    val playback = connection.state

    val options = app.preferences.options.stateIn(scope, SharingStarted.Eagerly, Options())

    val timer = app.memory.timer.asStateFlow()
    fun setTimer(value: SleepTimer) { app.memory.timer.value = value }
    fun audioOnly(path: String) = app.memory.audioOnly(path)
    fun setAudioOnly(path: String, enabled: Boolean) = app.memory.setAudioOnly(path, enabled)
    fun append(entry: MediaEntry) = connection.append(entry)
    fun jump(index: Int) = connection.jump(index)

    fun play(entry: MediaEntry, rows: List<MediaEntry>) = connection.start(entry, rows)

    fun cycleMode() {
        scope.launch { app.preferences.cycleMode() }
    }

    fun configure(value: Options) {
        scope.launch { app.preferences.configure(value) }
    }

    fun release() = connection.release()
}
