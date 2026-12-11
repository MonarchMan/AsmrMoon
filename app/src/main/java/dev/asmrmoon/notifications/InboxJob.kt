package dev.asmrmoon.notifications

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import androidx.core.content.edit
import dev.asmrmoon.MainActivity
import dev.asmrmoon.MoonApp
import dev.asmrmoon.R
import dev.asmrmoon.data.repository.CommentRepository
import kotlinx.coroutines.*
import okio.ByteString.Companion.encodeUtf8

/** 任务参数只保存账号摘要。关闭提醒或切换账号时移除任务和旧通知。 */
internal class InboxAlerts(private val context: Context) {
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val channel = "community_messages"
    private val id = 4102
    private fun owner(user: String) = user.encodeUtf8().sha256().hex()
    fun allowed() = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    fun enabled(user: String) = jobs.getPendingJob(id)?.extras?.getString("owner") == owner(user)
    fun clear() = manager.cancel(id)

    /** 1、系统按网络、电量调度，周期不代表准时送达。 */
    fun enable(user: String): Boolean {
        manager.createNotificationChannel(NotificationChannel(channel, "社区消息", NotificationManager.IMPORTANCE_DEFAULT))
        if (!allowed()) return false
        val extras = PersistableBundle().apply { putString("owner", owner(user)) }
        val job = JobInfo.Builder(id, ComponentName(context, InboxJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(30 * 60_000L)
            .setPersisted(true).setExtras(extras).build()
        return jobs.schedule(job) == JobScheduler.RESULT_SUCCESS
    }

    fun disable() {
        jobs.cancel(id)
        clear()
    }

    /** 2、只展示汇总，不将评论正文、用户名或票据写入锁屏通知。 */
    fun show(user: String, count: Int) {
        if (!enabled(user)) return
        if (count == 0) { clear(); return }
        if (!allowed() || (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return
        val open = Intent(context, MainActivity::class.java).setAction(MainActivity.SHOW_INBOX)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notice = Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_moon)
            .setContentTitle("社区消息").setContentText("有 ${count} 条未读消息")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
            .setOnlyAlertOnce(true).setContentIntent(pending).setNumber(count).build()
        manager.notify(id, notice)
    }
}

/** 冷启动时向主站核对账号，使用独立的短期社区票据，在后台检查未读数。 */
class InboxJob : JobService() {
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as MoonApp
        val alerts = InboxAlerts(app)
        task = CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                val user = app.account.username.value?.takeUnless { it == "已保存的账号" }
                    ?: app.account.api.me().data?.username ?: return@launch
                if (!alerts.enabled(user) || !alerts.allowed()) return@launch
                val chat = CommentRepository(app.account.api, app.http)
                val count = chat.unread() ?: return@launch
                // 只有最新未读消息变化时才提醒，用户划掉通知后不重复打扰。
                val newest = if (count > 0) chat.inbox(null, true).items.firstOrNull()?.id?.asString ?: return@launch else ""
                val prefs = withContext(Dispatchers.IO) { getSharedPreferences("inbox_alerts", MODE_PRIVATE).also { it.all } }
                if (!alerts.enabled(user)) return@launch
                val key = params.extras.getString("owner") ?: return@launch
                if (count == 0 || prefs.getString(key, null) != newest) {
                    alerts.show(user, count)
                    prefs.edit { putString(key, newest) }
                }
            } catch (e: Exception) {
                ensureActive() // 网络临时不可用时等待下一轮，避免频繁唤醒。
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return false
    }
}
