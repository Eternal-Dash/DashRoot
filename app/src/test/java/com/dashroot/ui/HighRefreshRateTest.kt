package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HighRefreshRateTest {
    private val y700Modes = listOf(
        RefreshModeSpec(1, 1904, 3040, 120.00001f),
        RefreshModeSpec(2, 1904, 3040, 165.0f),
        RefreshModeSpec(3, 1904, 3040, 144.00002f),
        RefreshModeSpec(4, 1904, 3040, 90.0f),
        RefreshModeSpec(5, 1904, 3040, 60.000004f),
        RefreshModeSpec(6, 1904, 3040, 30.000002f),
    )

    @Test
    fun y700RequestsPeakSoftPreferenceWithoutExactModeLockEvenWhenWakingFrom60Hz() {
        val decision = HighRefreshPolicy.decide(
            supportedModes = y700Modes,
            currentWidth = 1904,
            currentHeight = 3040,
            currentRefreshRate = 60.0f,
        )
        assertTrue(decision.enabled)
        assertEquals(0, decision.preferredDisplayModeId)
        assertEquals(165.0f, decision.preferredRefreshRate, 0.01f)
        assertEquals(165.0f, decision.viewFrameRate, 0.01f)
    }

    @Test
    fun y700Under165HzActiveModeKeeps165HzWithoutExactModeLock() {
        val decision = HighRefreshPolicy.decide(
            supportedModes = y700Modes,
            currentWidth = 1904,
            currentHeight = 3040,
            currentRefreshRate = 165.0f,
        )
        assertTrue(decision.enabled)
        assertEquals(0, decision.preferredDisplayModeId)
        assertEquals(165.0f, decision.preferredRefreshRate, 0.01f)
        assertEquals(165.0f, decision.viewFrameRate, 0.01f)
    }

    @Test
    fun ninetyHzDeviceUsesNinetyHzAndIgnoresOtherResolutions() {
        val modes = listOf(
            RefreshModeSpec(1, 1080, 2400, 60f),
            RefreshModeSpec(2, 1080, 2400, 90f),
            RefreshModeSpec(3, 1440, 3200, 144f),
        )
        val decision = HighRefreshPolicy.decide(modes, 1080, 2400, 60f)
        assertTrue(decision.enabled)
        assertEquals(0, decision.preferredDisplayModeId)
        assertEquals(90f, decision.preferredRefreshRate, 0.01f)
        assertEquals(90f, decision.viewFrameRate, 0.01f)
    }

    @Test
    fun sixtyHzDisplayDisablesHighRefreshController() {
        val modes = listOf(RefreshModeSpec(1, 1080, 2400, 60f))
        val decision = HighRefreshPolicy.decide(modes, 1080, 2400, 60f)
        assertFalse(decision.enabled)
        assertEquals(0, decision.preferredDisplayModeId)
    }
}
