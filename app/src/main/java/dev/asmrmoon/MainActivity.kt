package dev.asmrmoon

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.activity.viewModels
import dev.asmrmoon.ui.navigation.MoonViewModel
import dev.asmrmoon.ui.navigation.MoonScreen

class MainActivity : ComponentActivity() {
    companion object {
        const val SHOW_PLAYER = "dev.asmrmoon.SHOW_PLAYER"
        const val SHOW_INBOX = "dev.asmrmoon.SHOW_INBOX"
    }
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
    val supportsPip get() = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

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

    fun enterVideoWindow(): Boolean = supportsPip && !isFinishing &&
        runCatching { enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build()) }.getOrDefault(false)

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (android.os.Build.VERSION.SDK_INT < 31 && autoPip) enterVideoWindow()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        smallWindow.value = isInPictureInPictureMode
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
        expand.value = intent.action == SHOW_PLAYER
        inbox.value = intent.action == SHOW_INBOX
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        expand.value = savedInstanceState == null && intent.action == SHOW_PLAYER
        inbox.value = savedInstanceState == null && intent.action == SHOW_INBOX
        if (savedInstanceState == null) route(intent)
        setContent { MoonScreen(model, expand.value, inbox.value) { expand.value = false; inbox.value = false } }
    }
}
