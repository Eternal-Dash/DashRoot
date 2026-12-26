package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingNetworkTest {

    @Test
    fun `classify covers all five network states accurately`() {
        val online = OnboardingNetworkChecker.classify(
            NetworkCapabilitiesSnapshot(hasActiveNetwork = true, hasInternet = true, isValidated = true),
        )
        assertEquals(OnboardingNetworkStatus.ONLINE, online)
        assertTrue(online.isConnected)
        assertNull(online.offlineHint)

        val unvalidated = OnboardingNetworkChecker.classify(
            NetworkCapabilitiesSnapshot(hasActiveNetwork = true, hasInternet = true, isValidated = false),
        )
        assertEquals(OnboardingNetworkStatus.UNVALIDATED, unvalidated)
        assertTrue(unvalidated.isConnected)
        assertNotNull(unvalidated.offlineHint)

        val captive = OnboardingNetworkChecker.classify(
            NetworkCapabilitiesSnapshot(hasActiveNetwork = true, hasInternet = true, isCaptivePortal = true),
        )
        assertEquals(OnboardingNetworkStatus.CAPTIVE_PORTAL, captive)
        assertFalse(captive.isConnected)
        assertNotNull(captive.offlineHint)

        val offline = OnboardingNetworkChecker.classify(
            NetworkCapabilitiesSnapshot(hasActiveNetwork = false, hasInternet = false),
        )
        assertEquals(OnboardingNetworkStatus.OFFLINE, offline)
        assertFalse(offline.isConnected)
        assertNotNull(offline.offlineHint)

        val unknown = OnboardingNetworkChecker.classify(
            NetworkCapabilitiesSnapshot(hasActiveNetwork = true, hasInternet = true, isValidated = true, queryFailed = true),
        )
        assertEquals(OnboardingNetworkStatus.UNKNOWN, unknown)
        assertFalse(unknown.isConnected)
    }
}
