package dev.asmrmoon.data.local.preferences

import org.junit.Assert.*
import org.junit.Test

/** 退出后清理与固定天数不能直接按偏好编码比较。 */
class RetentionTest {
    @Test fun switchingExpiryTriggerRequiresConsent() {
        for (days in retentionChoices.filter { it > 0 }) {
            assertTrue(confirmRetentionChange(0, days))
            assertTrue(confirmRetentionChange(days, 0))
            assertTrue(confirmRetentionChange(-1, days))
            assertFalse(confirmRetentionChange(days, -1))
            assertFalse(confirmRetentionChange(days, days))
        }
        assertTrue(confirmRetentionChange(-1, 0))
        assertTrue(confirmRetentionChange(3, 1))
        assertFalse(confirmRetentionChange(1, 3))
    }
}
