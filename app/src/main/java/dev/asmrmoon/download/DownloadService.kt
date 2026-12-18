package dev.asmrmoon.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.text.format.Formatter
import dev.asmrmoon.MainActivity
import dev.asmrmoon.MoonApp
import dev.asmrmoon.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** 用户发起的下载由数据同步前台服务限流执行，离开页面或播放切歌均不打断传输。 */
class DownloadService : Service() {
    private val app get() = application as MoonApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notices get() = getSystemService(NotificationManager::class.java)

    override fun onCreate() {
        super.onCreate()
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "资源下载", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ACTIVE, notification("本地下载", "正在检查队列", true))
        scope.launch(Dispatchers.IO) {
            try {
                val library = app.downloads
                if (intent?.action == CANCEL) {
                    library.tasks.first().filter { it.status == "running" || it.status == "queued" }
                        .forEach { library.change(it.id, "cancel") }
                } else {
                    library.drain { name, bytes ->
                        notices.notify(ACTIVE, notification(name, if (bytes == 0L) "正在准备"
                            else "已下载 " + Formatter.formatShortFileSize(this@DownloadService, bytes), true))
                    }
                }
            } finally { stopSelfResult(startId) }
        }
        return START_NOT_STICKY
    }

    /** 活动通知允许取消当前和排队的下载。结果通知可从系统通知栏返回应用。 */
    private fun notification(title: String, message: String, active: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(title).setContentText(message).setContentIntent(open).setOngoing(active)
            .setOnlyAlertOnce(true).setAutoCancel(!active)
        if (active) {
            val stop = PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).setAction(CANCEL),
                PendingIntent.FLAG_IMMUTABLE)
            builder.setProgress(0, 0, true).addAction(Notification.Action.Builder(null, "取消下载", stop).build())
        }
        return builder.build()
    }
    override fun onTimeout(startId: Int, fgsType: Int) { scope.cancel(); stopSelf() }
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    internal companion object {
        /** 前台下载和后台订阅共用结果通知，权限或渠道不可用时仅保留应用内状态。 */
        fun result(app: MoonApp, message: String) {
            val manager = app.getSystemService(NotificationManager::class.java)
            if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "资源下载", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.notify(RESULT, Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_moon)
                .setContentTitle("本地下载").setContentText(message).setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build())
        }
        const val CHANNEL = "resource_downloads"
        const val RESULT = 7342
        const val ACTIVE = 7341
        const val CANCEL = "dev.asmrmoon.CANCEL_DOWNLOADS"
    }
}
