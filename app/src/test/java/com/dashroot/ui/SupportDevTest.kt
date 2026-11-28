package com.dashroot.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportDevTest {

    @Test
    fun commentTemplateIncludesModelAndZuxosVersion() {
        val device = DetectedDevice(
            name = "拯救者 Y700 四代",
            model = "TB322FC",
            system = "ZUXOS 1.5.10.183",
            zuxosVersion = "1.5.10.183",
            support = DeviceSupport.IN_PLANNED_RANGE,
        )
        val template = buildSupportCommentTemplate(device)
        assertTrue(template.contains("拯救者 Y700 四代"))
        assertTrue(template.contains("ZUXOS 1.5.10.183"))
        assertTrue(template.contains("DashRoot"))
    }

    @Test
    fun commentTemplateHandlesMissingVersionGracefully() {
        val device = DetectedDevice(
            name = "TB322FC",
            model = "TB322FC",
            system = "Android 16",
            zuxosVersion = null,
            support = DeviceSupport.OUTSIDE_PLANNED_RANGE,
        )
        val template = buildSupportCommentTemplate(device)
        assertTrue(template.contains("TB322FC"))
        assertFalse(template.contains("null"))
    }

    @Test
    fun shareTextContainsRepoUrlAndFreeMessage() {
        val device = DetectedDevice(
            name = "拯救者 Y700 四代",
            model = "TB322FC",
            system = "ZUXOS 1.5.10.259",
            zuxosVersion = "1.5.10.259",
            support = DeviceSupport.IN_PLANNED_RANGE,
        )
        val share = buildSupportShareText(device)
        assertTrue(share.contains("https://github.com/Eternal-Dash/DashRoot"))
        assertTrue(share.contains("免费开源"))
        assertTrue(share.contains("ZUXOS 1.5.10.259"))
    }
}
