package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingPolicyTest {
    @Test fun assemblyIsTheDefaultAndSavedDesignsStaySelected() {
        assertEquals(OnboardingDesign.ASSEMBLY, OnboardingOptions().design)
        assertEquals(OnboardingDesign.ASSEMBLY, OnboardingDesign.fromName(null))
        assertEquals(OnboardingDesign.ASSEMBLY, OnboardingDesign.fromName("invalid"))
        for (design in OnboardingDesign.entries) {
            assertEquals(design, OnboardingDesign.fromName(design.name))
        }
    }

    @Test fun malformedPageIsContainedWithinTheJourney() {
        assertEquals(0, safeOnboardingPage(-3, false))
        assertEquals(3, safeOnboardingPage(99, false))
        assertEquals(4, safeOnboardingPage(99, true))
    }

    @Test fun completionPageCannotBeRestoredWithoutNoticeConfirmation() {
        assertEquals(3, safeOnboardingPage(4, false))
        assertEquals(4, safeOnboardingPage(4, true))
        assertEquals(2, safeOnboardingPage(2, false))
    }

    /**
     * 通知和设备校验只提示、不拦截；文件访问仍是第 3 页之后的硬前置，须知勾选是最后一页的前置。
     * 这里锁住的是"不挡路"的边界，不再锁"拒绝通知就进不去"的旧行为。
     */
    @Test fun onlyFileAccessAndTheNoticeCheckGateTheJourney() {
        assertTrue(OnboardingPermissions(files = true, notifications = false).complete)
        assertFalse(OnboardingPermissions(files = false, notifications = true).complete)
        assertFalse(OnboardingPermissions(false, false).complete)

        assertTrue(onboardingNextEnabled(page = 2, accepted = false, filesGranted = true))
        assertFalse(onboardingNextEnabled(page = 2, accepted = false, filesGranted = false))
        assertFalse(onboardingNextEnabled(page = 3, accepted = false, filesGranted = true))
        assertTrue(onboardingNextEnabled(page = 3, accepted = true, filesGranted = true))
        assertTrue(onboardingNextEnabled(page = 4, accepted = true, filesGranted = true))

        // 恢复时不再因为权限或设备校验回退页面，只按须知勾选放行。
        assertEquals(3, safeOnboardingPage(4, accepted = false))
        assertEquals(4, safeOnboardingPage(4, accepted = true))
        assertEquals(2, safeOnboardingPage(2, accepted = false))
    }

    @Test fun deviceVerificationRequiresBothMatchingIdentifiersAndAReadableSlot() {
        val device = DetectedDevice("Y700", "TB322FC", "ZUXOS 1.5.10.259", "1.5.10.259",
            DeviceSupport.IN_PLANNED_RANGE, BootSlot.A)
        assertFalse(OnboardingDeviceVerification(device).passed)
        assertTrue(OnboardingDeviceVerification(device, checking = false).passed)
        assertFalse(OnboardingDeviceVerification(device.copy(runningSlot = null), checking = false).passed)
        assertFalse(OnboardingDeviceVerification(
            device.copy(support = DeviceSupport.OUTSIDE_PLANNED_RANGE), checking = false,
        ).passed)
        assertFalse(OnboardingDeviceVerification(
            device.copy(support = DeviceSupport.UNDETERMINED), checking = false,
        ).passed)
    }

    @Test fun checkedOptionSkipsFutureLaunches() {
        val saved = completedOnboarding(OnboardingSaved(page = 4, accepted = true))
        assertTrue(saved.doNotShowAgain)
        assertTrue(saved.completed)
    }

    @Test fun uncheckedOptionPersistsAndRestartsAtWelcome() {
        val saved = completedOnboarding(OnboardingSaved(page = 4, accepted = true, introExpanded = true,
            introScroll = 123, noticeScroll = 456, welcomeSeen = true, doNotShowAgain = false))
        assertFalse(saved.completed)
        assertFalse(saved.doNotShowAgain)
        assertEquals(0, saved.page)
        assertFalse(saved.accepted)
        assertEquals(0, saved.introScroll)
        assertEquals(0, saved.noticeScroll)
        assertFalse(saved.welcomeSeen)
        assertTrue(completedOnboarding(saved.copy(page = 4, accepted = true, doNotShowAgain = true)).completed)
    }

    @Test fun outdatedNoticeRevisionResetsUncompletedAcceptanceOnly() {
        val oldInProgress = OnboardingSaved(page = 4, accepted = true, completed = false, noticeRevision = 1)
        val migrated = migrateOnboardingSaved(oldInProgress)
        assertFalse(migrated.accepted)
        assertEquals(3, migrated.page)
        assertEquals(CURRENT_NOTICE_REVISION, migrated.noticeRevision)

        val alreadyCompleted = OnboardingSaved(page = 4, accepted = true, completed = true, doNotShowAgain = true, noticeRevision = 1)
        val migratedDone = migrateOnboardingSaved(alreadyCompleted)
        assertTrue(migratedDone.completed)
        assertTrue(migratedDone.accepted)
        assertEquals(alreadyCompleted, migratedDone)
    }
}
