package com.par9uet.jm.ui.interaction

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollLinkedChromeStateTest {
    @Test
    fun `tracks vertical scroll pixels 1 to 1 and snaps cleanly on settle`() = runTest {
        val state = ScrollLinkedChromeState(backgroundScope)
        assertEquals(0f, state.collapseFraction, 0.001f)
        assertTrue(state.isMostlyVisible)

        // Scroll down 34px out of 68px travel -> 50% collapsed
        state.onScrollDelta(availableY = -34f, travelPx = 68f, allowCollapse = true)
        assertEquals(0.5f, state.collapseFraction, 0.001f)

        // Settle past 0.45f threshold -> snaps to 1f (hidden)
        state.settle(forceReveal = false, animate = false)
        assertEquals(1f, state.collapseFraction, 0.001f)
        assertFalse(state.isMostlyVisible)

        // Pull back up 40px -> moves smoothly back down from 1f
        state.onScrollDelta(availableY = 40f, travelPx = 68f, allowCollapse = true)
        assertEquals(1f - 40f / 68f, state.collapseFraction, 0.001f)
        assertTrue(state.collapseFraction < 0.45f)

        // Settle below 0.45f threshold -> snaps to 0f (visible)
        state.settle(forceReveal = false, animate = false)
        assertEquals(0f, state.collapseFraction, 0.001f)
        assertTrue(state.isMostlyVisible)
    }

    @Test
    fun `near top blocks collapsing while still allowing reveal`() = runTest {
        val state = ScrollLinkedChromeState(backgroundScope)
        state.onScrollDelta(availableY = -50f, travelPx = 68f, allowCollapse = false)
        assertEquals(0f, state.collapseFraction, 0.001f)

        state.onScrollDelta(availableY = -68f, travelPx = 68f, allowCollapse = true)
        assertEquals(1f, state.collapseFraction, 0.001f)

        state.reveal(animate = false)
        assertEquals(0f, state.collapseFraction, 0.001f)
    }
}
