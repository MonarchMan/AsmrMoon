package dev.asmrmoon.ui.detail

import dev.asmrmoon.data.remote.PasswordRequired
import dev.asmrmoon.data.remote.SiteError
import dev.asmrmoon.data.remote.dto.RemoteFile
import dev.asmrmoon.model.Restriction
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

/** 资料请求状态决定播放器封面操作，不能把空简介、离线入口或访问限制误作网络故障。 */
class DetailLoadTest {
    @Test fun missingDescriptionDoesNotOfferRetry() {
        assertFalse(DetailLoad().retryCover)
        assertFalse(DetailLoad().begin().retryCover)
        assertFalse(DetailLoad(file = RemoteFile(null)).retryCover)
    }

    @Test fun networkFailureKeepsBodyAndMaskDuringRetry() {
        val cached = RemoteFile(null, readme = "已读内容")
        val failure = DetailLoad(cached).begin().failed(IOException())
        assertTrue(failure.retryCover)
        assertFalse(failure.loading)
        val retry = failure.begin()
        assertSame(cached, retry.file)
        assertTrue(retry.loading)
        assertTrue(retry.retryCover)
        assertTrue(retry.failed(SiteError(503)).retryCover)
    }

    @Test fun deniedOrLockedDetailsNeverShowStaleBodyOrNetworkRetry() {
        val previous = DetailLoad(RemoteFile(null, readme = "受限内容")).begin()
        for (code in listOf(401, 403)) {
            val denied = previous.failed(SiteError(code))
            assertTrue(denied.denied)
            assertNull(denied.file)
            assertFalse(denied.retryCover)
        }
        val locked = previous.failed(PasswordRequired())
        assertNull(locked.file)
        assertEquals(Restriction("password"), locked.restriction)
        assertFalse(locked.retryCover)
        assertFalse(DetailLoad(restriction = Restriction("tier", 2)).failed(IOException()).retryCover)
    }
}
