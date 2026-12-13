package dev.asmrmoon

import android.content.Intent
import android.os.Bundle
import androidx.activity.addCallback
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.activity.viewModels
import dev.asmrmoon.ui.navigation.MoonViewModel
import dev.asmrmoon.ui.navigation.MoonScreen

/** 唯一的 Compose 宿主。系统可把它从主任务移到小窗，再原样放回。 */
class MoonActivity : ComponentActivity() {
    private val expand = mutableStateOf(false)
    private val inbox = mutableStateOf(false)
    private val model by viewModels<MoonViewModel>()

    /** 浏览器与系统分享均只向站内导航传递 URL，不执行外部播放或写入指令。 */
    private fun route(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> if (intent.data?.path == "/api/auth/sso_callback") {
                val callback = intent.dataString.orEmpty()
                intent.data = null
                model.account.completeGoogle(callback)
            } else model.receiveLink(intent.dataString.orEmpty())
            Intent.ACTION_SEND -> if (intent.type == "text/plain") {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                model.receiveLink(Regex("https://asmrmoon[.]com/\\S+").find(text)?.value.orEmpty())
            }
        }
    }

    val smallWindow = mutableStateOf(false)
    private var autoPip = false
    private var previewVisible = false
    val supportsPip get() = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** 允许系统在可进入小窗时提前绘制下层任务预览，前景仍由播放器完整覆盖。 */
    internal fun prepareTaskPreview(title: String?) {
        if (!supportsPip || isInPictureInPictureMode) return
        (application as MoonApp).pipTitle.value = title
        val visible = title != null
        if (android.os.Build.VERSION.SDK_INT >= 30 && previewVisible != visible) {
            setTranslucent(visible)
            previewVisible = visible
        }
    }

    /** 仅当播放详情中确实显示正在播放的视频时，允许 Home 手势自动进入小窗。 */
    fun configurePip(playingVideo: Boolean, ratio: Float, source: android.graphics.Rect? = null) {
        autoPip = playingVideo
        if (!supportsPip) return
        val aspect = ratio.takeIf { it.isFinite() && it > 0 }?.coerceIn(.42f, 2.38f) ?: (16f / 9)
        val params = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational((aspect * 1000).toInt(), 1000))
            .setSourceRectHint(source)
        if (android.os.Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(playingVideo)
        setPictureInPictureParams(params.build())
    }

    /** 手动进入时下层入口会短暂恢复，只退后台一次。Home 手势本身已将任务移到后台。 */
    fun enterVideoWindow(manual: Boolean = true): Boolean {
        if (!supportsPip || isFinishing || isInPictureInPictureMode) return false
        val parentTask = taskId
        val entered = runCatching {
            enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build())
        }.getOrDefault(false)
        if (entered && manual) (application as MoonApp).manualPipTask = parentTask
        return entered
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (android.os.Build.VERSION.SDK_INT < 31 && autoPip) enterVideoWindow(manual = false)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        smallWindow.value = isInPictureInPictureMode
        if (!isInPictureInPictureMode) (application as MoonApp).manualPipTask = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
        expand.value = intent.action == MainActivity.SHOW_PLAYER
        inbox.value = intent.action == MainActivity.SHOW_INBOX
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        smallWindow.value = isInPictureInPictureMode
        // 导航栈、详情和播放层先处理返回。根页返回时退到桌面，不露出下层的任务入口。
        onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }
        expand.value = savedInstanceState == null && intent.action == MainActivity.SHOW_PLAYER
        inbox.value = savedInstanceState == null && intent.action == MainActivity.SHOW_INBOX
        if (savedInstanceState == null) route(intent)
        setContent { MoonScreen(model, expand.value, inbox.value) { expand.value = false; inbox.value = false } }
    }
}
