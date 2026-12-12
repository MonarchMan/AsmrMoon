package dev.asmrmoon.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import android.text.format.Formatter
import dev.asmrmoon.MainActivity
import dev.asmrmoon.MoonApp
import dev.asmrmoon.R
import dev.asmrmoon.data.local.DownloadDestination
import dev.asmrmoon.data.repository.DownloadRepository
import dev.asmrmoon.data.repository.ExportProblem
import dev.asmrmoon.data.repository.safeDownloadName
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 用户发起的下载由数据同步前台服务串行执行，离开页面或播放切歌均不打断传输。 */
class DownloadService : Service() {
    private val app get() = application as MoonApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gate = Mutex()
    private val notices get() = getSystemService(NotificationManager::class.java)
    private val exporter by lazy { DownloadRepository(app.account.api, app.http) }

    override fun onCreate() {
        super.onCreate()
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "资源下载", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            scope.cancel()
            stopSelf()
            return START_NOT_STICKY
        }
        val path = intent?.getStringExtra("path")
        val type = MediaType.entries.find { it.name == intent?.getStringExtra("type") }
        if (path == null || type == null || !path.startsWith('/') || !path.drop(1).split('/').all(::safeDownloadName)) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val item = MediaEntry(path, type)
        val owner = intent.getStringExtra("owner")
        startForeground(ACTIVE, notification("正在下载", item.name, active = true))
        scope.launch {
            gate.withLock {
                var last = 0L
                val message = try {
                    val location = withContext(Dispatchers.IO) {
                        fun checkOwner() {
                            if (app.account.username.value != owner) throw ExportProblem("账号已切换，下载已取消")
                        }
                        checkOwner()
                        DownloadDestination(this@DownloadService).save(item) { output ->
                            exporter.write(item, output, ::checkOwner) { bytes ->
                                val now = SystemClock.elapsedRealtime()
                                if (now - last >= 1000) {
                                    last = now
                                    notices.notify(ACTIVE, notification(item.name, "已下载 " +
                                        Formatter.formatShortFileSize(this@DownloadService, bytes), true))
                                }
                            }
                            currentCoroutineContext().ensureActive()
                            checkOwner()
                        }
                    }
                    "下载完成 · " + location
                } catch (e: CancellationException) { throw e }
                catch (e: ExportProblem) { e.message ?: "下载失败" }
                catch (_: Exception) { "下载失败，请检查网络、账号权限或可用空间后重试" }
                app.downloadNotices.emit(message)
                notices.notify(RESULT, notification(item.name, message, false))
            }
            stopSelfResult(startId)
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
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private companion object {
        const val CHANNEL = "resource_downloads"
        const val ACTIVE = 7341
        const val RESULT = 7342
        const val CANCEL = "dev.asmrmoon.CANCEL_DOWNLOADS"
    }
}
