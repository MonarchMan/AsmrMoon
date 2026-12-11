package dev.asmrmoon.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerGestureTest {
    @Test fun slowDragUsesDistance() {
        assertFalse(shouldDismissPlayer(40f, 0f))
        assertTrue(shouldDismissPlayer(64f, 0f))
    }

    @Test fun shortSwipeRequiresDownwardSpeedAndTravel() {
        assertTrue(shouldDismissPlayer(20f, 650f))
        assertFalse(shouldDismissPlayer(20f, -650f))
        assertFalse(shouldDismissPlayer(5f, 1200f))
    }
}
