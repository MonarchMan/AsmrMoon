package dev.asmrmoon.playback

import dev.asmrmoon.model.DeviceMetadata
import dev.asmrmoon.model.MediaEntry
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.newDeviceId
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePlaybackTest {
    /** 打开、读取与关闭均不能保留提供方原异常，即使异常链中包含隐私地址。 */
    @Test fun providerFailuresDoNotLeakMessagesOrCauses() {
        val raw = SecurityException("content://example/document/test")
        val failure = deviceReadError(IOException(raw))
        assertTrue(failure is DeviceUnavailable)
        assertNull(failure.message)
        assertNull(failure.cause)
        assertTrue(failure.suppressed.isEmpty())
    }

    /** 取消预读或拖动中断不可转成文件损坏。多层包装也保留中断语义。 */
    @Test fun wrappedCancellationRemainsAnAnonymousInterruption() {
        for (error in listOf(InterruptedException(), InterruptedIOException(), CancellationException())) {
            val failure = deviceReadError(IOException("provider", error))
            assertTrue(failure is InterruptedIOException)
            assertNull(failure.message)
            assertNull(failure.cause)
        }
    }

    /** 现有缓冲仅在版本落后或当前版本失效时释放。旧索引先到达不影响刚打开的文件。 */
    @Test fun invalidationKeepsFreshVersionsAndStationSources() {
        val opened = OpenedSources()
        val old = newDeviceId()
        val missing = newDeviceId()
        val newer = newDeviceId()
        val unchanged = newDeviceId()
        val station = "/test.wav"
        val entries = listOf(old, missing, newer, unchanged).associateWith { id ->
            MediaEntry(id, MediaType.AUDIO, unavailable = id == missing || id == newer,
                device = DeviceMetadata("sample.wav", revision = 2L))
        }
        opened.opened(station, null)
        opened.opened(old, "1")
        opened.opened(missing, "2")
        opened.opened(newer, "3")
        opened.opened(unchanged, "2")
        assertEquals(setOf(old, missing), opened.invalidateStaleDevices(entries))
        assertEquals(mapOf(station to false, newer to true, unchanged to true), opened.local.value)
        assertTrue(opened.invalidateStaleDevices(entries).isEmpty())
    }
}
