package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.dto.CommentPage
import dev.asmrmoon.model.CommentOrder.NEWEST
import dev.asmrmoon.model.CommentOrder.TOP
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart.UNDISPATCHED
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用受控响应精确交错楼内读取，避免用延时猜测网络时序。 */
class CommentPagesTest {
    private val pages = CommentPages()
    private val result = CommentPage(emptyList(), "new")

    @Test fun shareInFlightOnlyForSameFloorAndCursor() = runBlocking {
        val gate = CompletableDeferred<CommentPage>()
        val first = async(start = UNDISPATCHED) { pages.load(4, null, TOP, false) { gate.await() } }
        val duplicate = async(start = UNDISPATCHED) { pages.load(4, null, NEWEST, false) { error("重复请求") } }
        val another = async(start = UNDISPATCHED) { pages.load(16, null, NEWEST, false) { result } }
        val next = async(start = UNDISPATCHED) { pages.load(4, "next", TOP, false) { result } }
        try {
            assertTrue(another.isCompleted && next.isCompleted)
        } finally {
            gate.complete(result)
        }
        assertSame(result, first.await())
        assertSame(result, duplicate.await())
    }

    @Test fun cancelledOwnerAllowsWaitingReaderToTakeOver() = runBlocking {
        val gate = CompletableDeferred<CommentPage>()
        val owner = async(start = UNDISPATCHED) { pages.load(3, null, TOP, false) { gate.await() } }
        val waiting = async(start = UNDISPATCHED) { pages.load(3, null, TOP, false) { result } }
        owner.cancelAndJoin()
        assertSame(result, waiting.await())
        assertSame(result, pages.load(3, null, TOP, false) { error("已经成功") })
    }

    @Test fun clearPreventsLateResponseFromReplacingNewPage() = runBlocking {
        val gate = CompletableDeferred<CommentPage>()
        val first = async(start = UNDISPATCHED) { pages.load(7, null, TOP, false) { gate.await() } }
        pages.clear()
        val stale = CommentPage(null, "stale")
        val second = async(start = UNDISPATCHED) { pages.load(7, null, TOP, false) { result } }
        gate.complete(stale)
        assertSame(stale, first.await())
        assertSame(result, second.await())
        assertSame(result, pages.load(7, null, TOP, false) { error("已有新页") })
    }

    @Test fun failedRequestCanRetryAndForceCanReplaceCachedResult() = runBlocking {
        assertTrue(runCatching { pages.load(9, null, TOP, false) { error("网络中断") } }.isFailure)
        val first = CommentPage(null, null)
        assertSame(first, pages.load(9, null, TOP, false) { first })
        assertSame(result, pages.load(9, null, TOP, true) { result })
        assertSame(result, pages.load(9, null, TOP, false) { error("已有新页") })
    }

    /** 写入时主列表全部排序失效，相关楼层的旧分页无法回填，其他楼层仍可复用。 */
    @Test fun targetedInvalidationCoversEveryCursorAndRejectsLateResponses() = runBlocking {
        val old = CommentPage(null, "old")
        val gate = CompletableDeferred<CommentPage>()
        val pending = async(start = UNDISPATCHED) { pages.load(3, "next", TOP, false) { gate.await() } }
        pages.load(null, null, TOP, false) { old }
        pages.load(null, "next", NEWEST, false) { old }
        pages.load(3, null, TOP, false) { old }
        pages.load(4, null, TOP, false) { old }
        pages.invalidate(setOf(3L))
        gate.complete(old)
        pending.await()
        assertSame(result, pages.load(null, null, TOP, false) { result })
        assertSame(result, pages.load(null, "next", NEWEST, false) { result })
        assertSame(result, pages.load(3, null, TOP, false) { result })
        assertSame(result, pages.load(3, "next", TOP, false) { result })
        assertSame(old, pages.load(4, null, TOP, false) { result })
    }
}
