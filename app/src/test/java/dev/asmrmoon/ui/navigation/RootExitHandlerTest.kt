package dev.asmrmoon.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

/** 只在前一次有效返回之后的两秒内接受确认，过期后从新提示重新计时。 */
class RootExitHandlerTest {
    @Test fun firstBackAndResetNeverConfirmExit() {
        assertEquals(0L, exitTimeLeft(null, 200))
        assertEquals(0L, exitTimeLeft(500, 499))
    }

    @Test fun windowStartsAtBackAndExcludesDeadline() {
        assertEquals(2_000L, exitTimeLeft(500, 500))
        assertEquals(1L, exitTimeLeft(500, 2_499))
        assertEquals(0L, exitTimeLeft(500, 2_500))
        assertEquals(0L, exitTimeLeft(500, 3_000))
        assertEquals(1_900L, exitTimeLeft(3_000, 3_100))
    }
}
