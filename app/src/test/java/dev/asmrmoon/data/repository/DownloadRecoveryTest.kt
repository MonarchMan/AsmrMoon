package dev.asmrmoon.data.repository

import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.SiteError
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** 不依赖真实时钟和网络，覆盖断网、DNS 暂时不可用与本地失败的边界。 */
class DownloadRecoveryTest {
    private val key = WorkKey("task", "/a.mp3")
    private val dns = IOException("内部地址", UnknownHostException("域名"))

    @Test fun boundedRetryAndCountdown() {
        val recovery = DownloadRecovery()
        var now = 100L
        for (seconds in listOf(1, 2, 4, 10, 20, 40)) {
            assertTrue(recovery.defer(key, dns, now))
            assertEquals("域名解析失败，${seconds} 秒后重试", recovery.message(key, now))
            now += seconds * 1000L
            assertFalse(recovery.advance(now - 1))
            assertEquals("域名解析失败，1 秒后重试", recovery.message(key, now - 1))
            assertTrue(recovery.advance(now))
            assertFalse(recovery.waiting(key))
            assertNull(recovery.message(key, now))
            assertFalse(recovery.advance(now))
        }
        assertFalse(recovery.defer(key, dns, now))
        recovery.remove(key)
        assertTrue(recovery.defer(key, dns, now))
    }

    @Test fun networkReturnDoesNotResumePausedSiblings() {
        val recovery = DownloadRecovery()
        val sibling = WorkKey(key.id, "/b.mp3")
        recovery.defer(key, SocketTimeoutException(), 100)
        recovery.defer(sibling, ConnectException(), 100)
        recovery.forget(key.id, key.path)
        assertNull(recovery.message(key, 100))
        assertTrue(recovery.waiting(sibling))
        assertTrue(recovery.advance(101, reconnected = true))
        assertFalse(recovery.waiting(sibling))
        recovery.defer(key, dns, 200)
        recovery.defer(sibling, dns, 200)
        recovery.forget(key.id, null)
        assertFalse(recovery.advance(300, reconnected = true))
    }

    @Test fun stalledChildrenDoNotHideLaterCandidates() {
        val recovery = DownloadRecovery()
        repeat(6) { recovery.defer(WorkKey("batch", "/$it.wav"), dns, 100L) }
        recovery.defer(WorkKey("batch"), dns, 100L)
        assertEquals(12, recovery.candidateLimit("batch"))
        assertEquals(6, recovery.candidateLimit("other"))
        recovery.advance(1_100L)
        assertEquals(6, recovery.candidateLimit("batch"))
    }

    @Test fun permanentErrorsAndMessagesDoNotLeakDetails() {
        for (error in listOf(SSLHandshakeException("内部地址"), PasswordRequired(), SiteError(403, "内部地址"),
            MediaFailure(404), IOException("内部地址"), SecurityException("内部地址"))) {
            assertFalse(DownloadRecovery().defer(key, error, 100))
            assertFalse(error.downloadMessage().contains("内部地址"))
        }
        assertEquals("域名解析失败，请检查网络后重试", dns.downloadMessage())
        val failure = assertThrows(ExportProblem::class.java) { writingDownload { throw IOException("内部地址") } }
        assertTrue(failure.downloadMessage().startsWith("无法写入"))
    }

    @Test fun retryEndClearsStaleRateAndCountdown() = runBlocking {
        val sample = TransferProgress(100, 200, 50, sampledAt = 100)
        assertSame(sample, sample.idle(3099))
        assertEquals(0L, sample.idle(3100).speed)
        assertEquals("等待数据", sample.idle(3100).message)
        val countdown = mutableListOf<Int>()
        var calls = 0
        retryDownload(waiting = { countdown += it }, sleep = {}) {
            if (calls++ < 3) throw MediaFailure(503)
        }
        assertEquals(listOf(1, 0, 2, 1, 0, 4, 3, 2, 1, 0), countdown)
        assertEquals("正在重试", sample.retrying(0).message)
        assertEquals(0L, sample.retrying(0).speed)
        // 已接管的连接故障释放并发名额，不能先占住名额做三次短重试。
        val issue = runCatching { retryDownload(waiting = { fail() }, sleep = { fail() }) { throw dns } }
        assertSame(dns, issue.exceptionOrNull())
    }
}
