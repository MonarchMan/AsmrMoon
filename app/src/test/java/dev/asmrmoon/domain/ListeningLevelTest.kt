package dev.asmrmoon.domain

import com.google.gson.Gson
import dev.asmrmoon.data.remote.dto.Listening
import org.junit.Assert.*
import org.junit.Test

class ListeningLevelTest {
    private fun level(tier: Int, seconds: Double, next: Long?) = requireNotNull(Gson().fromJson(
        """{"tier":$tier,"played_seconds":$seconds,"thresholds":[0,18000,32400,118800],
            "next_threshold":$next,"actual_played_seconds":15,"bonus_seconds":3600,
            "tier_names":["月球基地","猎鹰五号","猎鹰九号","星舰"]}""", Listening::class.java).levelInfo())

    @Test fun eachPromotionOccupiesOneThirdOfTheRing() {
        assertEquals(0f, level(1, 0.0, 18000).progress)
        assertEquals(1f / 3, level(2, 18000.0, 32400).progress)
        assertEquals(.5f, level(2, 25200.0, 32400).progress)
        assertEquals(2f / 3, level(3, 32400.0, 118800).progress)
        assertEquals(1f, level(4, 118800.0, null).progress)
    }

    @Test fun remainingUsesCreditedTimeAndRoundsUpToMinutes() {
        val info = level(3, 107390.0, 118800)
        assertEquals(191 * 60L, info.remaining)
        assertEquals("猎鹰九号", info.name)
        assertEquals(.956f, info.progress!!, .001f)
        assertNull(level(2, 20000.0, null).progress)
        assertTrue(level(4, 130000.0, null).complete)
    }
}
