package dev.asmrmoon.ui.community

import dev.asmrmoon.data.repository.CommentRepository
import dev.asmrmoon.data.repository.ReadTarget
import dev.asmrmoon.notifications.InboxAlerts
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 串行处理未读数与已读操作，过期账号的返回值不能更新新账号角标。 */
internal class InboxState(private val chat: CommentRepository, private val alerts: InboxAlerts) {
    val count = MutableStateFlow<Int?>(null)
    private val lock = Mutex()
    private var owner: String? = null

    fun switch(user: String?) {
        owner = user
        count.value = null
        if (user == null || (user != "已保存的账号" && !alerts.enabled(user))) alerts.disable()
    }

    private fun update(user: String, value: Int?) {
        if (owner != user) return
        count.value = value
        if (value == 0) alerts.clear()
    }

    suspend fun refresh(user: String) = lock.withLock {
        if (user != owner) return@withLock
        try { update(user, chat.unread()) }
        catch (e: Exception) { currentCoroutineContext().ensureActive() }
    }

    suspend fun read(user: String, target: ReadTarget) = lock.withLock {
        check(owner == user)
        val remaining = chat.markRead(target) ?: when (target) {
            ReadTarget.All -> 0
            is ReadTarget.One -> count.value?.let { (it - 1).coerceAtLeast(0) }
        }
        update(user, remaining)
    }
}
