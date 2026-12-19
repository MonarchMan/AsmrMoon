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

    /** 只允许为当前作品补查。用户开始播放后由 Media3 读取数据，避免再开启独立的探测请求。 */
    suspend fun videoAspect(item: MediaEntry, owner: String?, probe: Boolean): Float? {
        val state = playback.value
        if (state.path != item.path || owner != app.account.username.value) return null
        if (probe && (state.controller?.playbackState != androidx.media3.common.Player.STATE_IDLE ||
                state.error != null || state.wantsPlay)) return null
        return app.frames.aspect(item, owner, probe && item.path !in app.downloads.files.value)
    }

    val options = app.preferences.options.stateIn(scope, SharingStarted.Eagerly, Options())

    val timer = app.memory.timer.asStateFlow()
    fun setTimer(value: SleepTimer) { app.memory.timer.value = value }
    fun audioOnly(path: String) = app.memory.audioOnly(path)
    fun setAudioOnly(path: String, enabled: Boolean) = app.memory.setAudioOnly(path, enabled)
    fun append(entry: MediaEntry) = connection.append(entry)
    fun playNext(entry: MediaEntry) = connection.playNext(entry)
    fun move(from: Int, to: Int) = connection.move(from, to)
    fun remove(path: String) = connection.remove(path)
    fun restore(path: String, index: Int) = connection.restore(path, index)
    fun jump(index: Int) = connection.jump(index)

    fun play(entry: MediaEntry, rows: List<MediaEntry>, localOnly: Boolean = false) = connection.start(entry, rows, localOnly)

    fun cycleMode() {
        scope.launch { app.preferences.cycleMode() }
    }

    fun configure(value: Options) {
        scope.launch { app.preferences.configure(value) }
    }

    fun release() = connection.release()
}
