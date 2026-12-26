package dev.asmrmoon.ui.library

import android.net.Uri
import dev.asmrmoon.MoonApp
import dev.asmrmoon.data.repository.ImportResult
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** 跨页面共享一份按稳定标识查找的本机索引，首帧加载和空库分别表示。 */
internal class DeviceMediaState(app: MoonApp, private val scope: CoroutineScope) {
    private val repository = app.deviceMedia
    val index = app.deviceIndex
    val busy = MutableStateFlow(false)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** 文件选择器取消时不弹提示。离开页面后本次导入仍由 ViewModel 持有。 */
    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty() || busy.value) return
        busy.value = true
        scope.launch {
            try {
                messages.emit(repository.importFiles(uris).summary())
            } catch (_: Exception) {
                ensureActive()
                messages.emit("导入失败，请重新选择文件")
            } finally { busy.value = false }
        }
    }
}

/** 混合选择时分别报告成功、重复与未能读取的条数。 */
private fun ImportResult.summary() = listOfNotNull(
    "已导入 $added 项".takeIf { added > 0 },
    "$skipped 项已收录".takeIf { skipped > 0 },
    "$failed 项无法导入".takeIf { failed > 0 },
).joinToString("，").ifEmpty { "没有可导入的音视频" }
