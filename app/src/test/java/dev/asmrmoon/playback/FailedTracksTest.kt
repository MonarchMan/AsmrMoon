package dev.asmrmoon.playback

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 局部损坏允许跳过，账号或网络的公共故障必须停在原曲。 */
class FailedTracksTest {
    @Test fun onlyPermanentItemFailuresAdvance() {
        val decoding = PlaybackException.ERROR_CODE_DECODING_FAILED
        val io = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        assertTrue(isTrackFailure(io, 404, false))
        assertTrue(isTrackFailure(io, 410, false))
        assertTrue(isTrackFailure(io, null, true))
        assertTrue(isTrackFailure(decoding, null, false))
        assertTrue(isTrackFailure(PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, null, false))
        for (status in listOf(401, 403, 429, 500, 503)) {
            assertFalse(isTrackFailure(decoding, status, false))
        }
        assertFalse(isTrackFailure(io, null, false))
        assertFalse(isTrackFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null, false))
        assertFalse(isTrackFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null, false))
    }

    @Test fun shortQueueDoesNotCycleBackToFirstFailure() {
        val guard = FailedTracks()
        assertFalse(guard.advance("a", "a"))
        assertTrue(guard.advance("a", "b"))
        assertFalse(guard.advance("b", "a"))
        assertFalse(guard.advance("a", "b"))
    }

    @Test fun stopsOnThirdFailureUntilPlaybackIsHealthy() {
        val guard = FailedTracks()
        assertTrue(guard.advance("a", "b"))
        assertTrue(guard.advance("b", "c"))
        assertFalse(guard.advance("c", "d"))
        guard.reset()
        assertTrue(guard.advance("c", "a"))
    }

    @Test fun automaticChainIsBoundedButExplicitRetryAndNewQueueAreIndependent() {
        val guard = FailedTracks()
        guard.beginFailure("a")
        assertTrue(guard.advance("a", "b"))
        guard.movedTo("b")
        guard.beginFailure("b")
        assertTrue(guard.advance("b", "c"))
        guard.movedTo("c")
        guard.beginFailure("c")
        assertFalse(guard.advance("c", "a"))
        guard.beginFailure("c")
        assertTrue(guard.advance("c", "a"))
        guard.movedTo("x")
        guard.beginFailure("x")
        assertTrue(guard.advance("x", "c"))
    }
}
