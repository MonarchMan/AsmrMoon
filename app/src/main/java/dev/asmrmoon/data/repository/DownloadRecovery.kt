package dev.asmrmoon.data.repository

/** 同一领取窗口内的网络退避。由队列锁保护，只有单调时钟参与倒计时，暂停或重启不继承计时。 */
internal class DownloadRecovery {
    private data class Retry(val issue: ConnectionIssue, val count: Int, val due: Long?)
    private val retries = mutableMapOf<WorkKey, Retry>()
    private val seconds = longArrayOf(1, 2, 4, 10, 20, 40)

    /** 1、网络标记正常也可能临时解析失败。每次只预约一次，耗尽预算后交还普通的失败处理。 */
    fun defer(key: WorkKey, error: Exception, now: Long): Boolean {
        val issue = error.connectionIssue() ?: return false
        val count = retries[key]?.count ?: 0
        val wait = seconds.getOrNull(count) ?: return false
        retries[key] = Retry(issue, count + 1, now + wait * 1000L)
        return true
    }

    /** 2、到期仅恢复领取资格，不直接发请求。并发、网络偏好、账号和播放让行仍由调度器检查。 */
    fun advance(now: Long, reconnected: Boolean = false): Boolean {
        var ready = false
        for (entry in retries.entries) {
            val due = entry.value.due ?: continue
            if (reconnected || now >= due) {
                entry.setValue(entry.value.copy(due = null))
                ready = true
            }
        }
        return ready
    }

    fun waiting(key: WorkKey) = retries[key]?.due != null

    /** 等待中的子项在 Room 中仍为 queued，扩展查询窗口，避免遮住后续可领取的作品。 */
    fun candidateLimit(id: String) = 6 + retries.count { (key, retry) ->
        key.id == id && key.path.isNotEmpty() && retry.due != null
    }

    fun message(key: WorkKey, now: Long): String? {
        val retry = retries[key] ?: return null
        val due = retry.due ?: return null
        val left = ((due - now + 999) / 1000).coerceAtLeast(1)
        return "${retry.issue.label}，${left} 秒后重试"
    }

    /** 3、单项控制不影响兄弟文件。正常完成、重试耗尽和用户操作都撤销对应预约。 */
    fun remove(key: WorkKey) { retries.remove(key) }
    fun forget(id: String, path: String?) {
        retries.keys.removeAll { it.id == id && (path == null || it.path == path) }
    }
    fun clear() = retries.clear()
}

/** 短退避结束要立即撤掉倒计时，等待响应头期间不能让旧速度、剩余时间继续递减。 */
internal fun TransferProgress.retrying(seconds: Int) = copy(
    speed = 0, sampledAt = 0, message = if (seconds > 0) "${seconds} 秒后重试" else "正在重试"
)

/** 连续 3 秒没有进度时隐藏旧速率。保留进度条和已经写入的字节数。 */
internal fun TransferProgress.idle(now: Long): TransferProgress =
    if (!held && sampledAt > 0 && now - sampledAt >= 3_000L && message == null)
        copy(speed = 0, message = if (bytes == 0L) "正在连接" else "等待数据")
    else this
