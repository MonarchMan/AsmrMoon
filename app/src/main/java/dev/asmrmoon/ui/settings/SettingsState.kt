package dev.asmrmoon.ui.settings

import dev.asmrmoon.MoonApp
import dev.asmrmoon.model.FavoriteDestination
import dev.asmrmoon.model.Appearance
import dev.asmrmoon.model.BufferDuration
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** null 仅表示尚未读取外观。「跟随系统」是用户可以明确选择的值，不能拿它占位。 */
internal fun Flow<Appearance>.restoreAppearance(scope: CoroutineScope): StateFlow<Appearance?> =
    catch { error ->
        // 首次读取失败仍能绘制首页，不改写偏好，也不吞掉页面销毁时的协程取消。
        if (error !is IOException) throw error
        emit(Appearance.SYSTEM)
    }.stateIn(scope, SharingStarted.Eagerly, null)

internal class SettingsState(private val app: MoonApp, private val scope: CoroutineScope) {
    val appearance = app.preferences.appearance.restoreAppearance(scope)
    fun changeAppearance(value: Appearance) {
        scope.launch { app.preferences.changeAppearance(value) }
    }

    /** 设置页与播放服务订阅同一偏好，切换时不重建播放会话。 */
    val bufferDuration = app.preferences.bufferDuration.stateIn(scope, SharingStarted.Eagerly, BufferDuration.THREE)
    fun setBufferDuration(value: BufferDuration) {
        scope.launch { app.preferences.setBufferDuration(value) }
    }

    val downloads = app.preferences.downloads.stateIn(scope, SharingStarted.Eagerly,
        dev.asmrmoon.data.local.preferences.DownloadOptions())
    fun changeDownloads(change: (dev.asmrmoon.data.local.preferences.DownloadOptions) -> dev.asmrmoon.data.local.preferences.DownloadOptions) {
        scope.launch { app.preferences.changeDownloads(change) }
    }
    val destination = app.preferences.destination.stateIn(scope, SharingStarted.Eagerly, FavoriteDestination.LOCAL)
    fun setDestination(value: FavoriteDestination) {
        scope.launch { app.preferences.setDestination(value) }
    }
    val grid = app.preferences.grid.stateIn(scope, SharingStarted.Eagerly, true)
    fun setGrid(enabled: Boolean) {
        scope.launch { app.preferences.setGrid(enabled) }
    }
    val sync = app.memory.sync
    fun enableSync(enabled: Boolean) = app.memory.enableSync(enabled)
}
