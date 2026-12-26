package dev.asmrmoon.ui.community

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 时区跨日、自然年边界与不完整的站点日期。 */
class CommentTimeTest {
    private val zone = ZoneOffset.ofHours(8)
    private val today = LocalDate.of(2026, 1, 1)

    @Test fun comparesAfterLocalTimeConversion() {
        assertEquals("00:05", commentTime("2025-12-31T16:05:03.123Z", zone, today))
        assertEquals("12-31", commentTime("2026-01-01T00:25:00+09:00", zone, today))
        assertEquals("08:15", commentTime("2026-01-01 08:15:40", zone, today))
    }

    @Test fun usesRollingCalendarYearAcrossLeapDays() {
        assertEquals("01-01", commentTime("2025-01-01", zone, today))
        assertEquals("2024-12-31", commentTime("2024-12-31", zone, today))
        val leapDay = LocalDate.of(2024, 2, 29)
        assertEquals("02-28", commentTime("2023-02-28", zone, leapDay))
        assertEquals("2023-02-27", commentTime("2023-02-27", zone, leapDay))
    }

    @Test fun missingOrInvalidTimeNeverBecomesMidnight() {
        assertEquals("01-01", commentTime("2026-01-01", zone, today))
        for (raw in listOf(null, "", "0001-01-01T00:00:00Z", "2025-02-29", "invalid")) {
            assertNull(commentTime(raw, zone, today))
        }
    }
}
