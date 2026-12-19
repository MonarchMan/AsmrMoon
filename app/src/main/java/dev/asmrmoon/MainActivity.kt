package dev.asmrmoon

import android.app.ActivityManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.asmrmoon.ui.player.PlayerTaskPreview

/**
 * 保持原桌面组件和任务标识。系统只固定栈顶的 MoonActivity，最近任务仍可选中下层入口。
 * 入口不创建 ViewModel、播放器或第二套导航栈。
 */
class MainActivity : ComponentActivity() {
    companion object {
        const val SHOW_PLAYER = "dev.asmrmoon.SHOW_PLAYER"
        const val SHOW_INBOX = "dev.asmrmoon.SHOW_INBOX"
    }

    private var pending: Intent? = null
    private var launched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isTaskRoot) {
            enableEdgeToEdge()
            setContent {
                val title by (application as MoonApp).pipTitle.collectAsStateWithLifecycle()
                title?.let { PlayerTaskPreview(it) }
            }
        }
        // 小窗期间部分桌面只显示任务底色，取启动图标渐变的中间色。
        if (Build.VERSION.SDK_INT >= 33) {
            setTaskDescription(ActivityManager.TaskDescription.Builder()
                .setLabel(getString(R.string.app_name))
                .setBackgroundColor(getColor(R.color.launcher_background))
                .build())
        }
        // 1、从历史恢复时不再消费原始链接，尤其不能重复提交登录回调。
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            pending = intent
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pending = intent
    }

    override fun onResume() {
        super.onResume()
        val app = application as MoonApp
        val source = pending
        pending = null
        // 2、手动小窗会露出本入口。只将原任务移到后台，保留可点击的最近任务卡片。
        if (app.manualPipTask == taskId) {
            app.manualPipTask = null
            if (source == null) {
                // 让预览完成一帧再退到后台，否则部分桌面会保存空白的启动窗口。
                val view = window.decorView
                view.doOnPreDraw {
                    view.postOnAnimation { if (!isFinishing && !isDestroyed) moveTaskToBack(true) }
                }
                view.invalidate()
                return
            }
        }

        // 3、只转交已支持的路由字段。返回时优先找回系统固定的宿主，不复制外部 Intent 标志和授权。
        val launch = Intent(this, MoonActivity::class.java)
        when (source?.action) {
            Intent.ACTION_VIEW -> {
                launch.action = Intent.ACTION_VIEW
                launch.data = source.data
                source.data = null
            }
            Intent.ACTION_SEND -> if (source.type == "text/plain") {
                launch.action = Intent.ACTION_SEND
                launch.type = "text/plain"
                launch.putExtra(Intent.EXTRA_TEXT, source.getStringExtra(Intent.EXTRA_TEXT))
            }
            SHOW_PLAYER, SHOW_INBOX -> launch.action = source.action
        }
        val root = isTaskRoot
        if (launched || source == null || !root) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        launched = true
        startActivity(launch)
        // 外部链接从现有任务上方进入时，只保留原有的任务根。
        if (!root) finish()
    }
}
