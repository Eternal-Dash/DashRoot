package com.dashroot.ui

import org.junit.Assert.*
import org.junit.Test

class DeviceDetectionTest {
    private fun fields(
        model: String? = "TB322FC",
        display: String? = "TB322FC_CN_OPEN_USER_Q00041.1_W_ZUXOS_1.5.10.259_ST_260611",
        android: String? = "16",
    ) = DeviceBuildFields("LENOVO", model, display, null, null, android)

    @Test fun plannedModelsAndAnySystemVersionMatchAfterRemovingVersionGate() {
        val a = detectDevice(fields())
        assertTrue(a.matchesPlannedRange)
        assertEquals("拯救者 Y700 四代", a.name)
        assertEquals("ZUXOS 1.5.10.259", a.system)

        // Android 17 (ZUXOS 2.5.10.031) 与任意更高版本均不再被版本号白名单拦截
        val a17 = detectDevice(
            fields(display = "ZUXOS_2.5.10.031_ST", android = "17").copy(
                kernelRelease = "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k",
            ),
        )
        assertTrue(a17.matchesPlannedRange)
        assertEquals("ZUXOS 2.5.10.031", a17.system)

        // 未知新内核不再在首页入口硬性拦下
        val customKernel = detectDevice(
            fields(display = "ZUXOS_1.5.10.359_ST").copy(kernelRelease = "6.6.150-android17-0-gdeadbeef-4k"),
        )
        assertTrue(customKernel.matchesPlannedRange)
    }

    @Test fun portedRomsOnTb322fcHardwareAreRecognizedWithoutZuxosVersion() {
        // 移植 ROM 修改了 Build.MODEL 与 Build.DISPLAY，但底层 vendorDevice 仍保留 TB322FC
        val ported = detectDevice(
            DeviceBuildFields(
                manufacturer = "Xiaomi",
                model = "24072RP89C",
                display = "HyperOS_Port_2.0.100",
                incremental = "V2.0.100",
                fingerprint = "Port/demo/demo:16/AQ3A/12345:user/release-keys",
                androidRelease = "16",
                kernelRelease = "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
                device = "demo",
                vendorDevice = "TB322FC",
            ),
        )
        assertTrue(ported.matchesPlannedRange)
        assertEquals("拯救者 Y700 四代", ported.name)
        assertTrue(ported.system.contains("Android 16"))

        // 保持 TB322FC 型号但刷了非 ZUXOS 第三方系统同样放行
        val lineage = detectDevice(fields(display = "Lineage_23.0"))
        assertTrue(lineage.matchesPlannedRange)
        assertTrue(lineage.system.contains("Android 16"))
    }

    @Test fun targetRatioAcceptsEitherOrientationAndRejectsPhoneOrInvalidDimensions() {
        assertTrue(isTargetY700Gen4ScreenRatio(3040, 1904))
        assertTrue(isTargetY700Gen4ScreenRatio(1904, 3040))
        assertTrue(isTargetY700Gen4ScreenRatio(1600, 1000))
        assertFalse(isTargetY700Gen4ScreenRatio(1920, 1080))
        assertFalse(isTargetY700Gen4ScreenRatio(1080, 2400))
        assertFalse(isTargetY700Gen4ScreenRatio(null, 1904))
        assertFalse(isTargetY700Gen4ScreenRatio(3040, null))
        assertFalse(isTargetY700Gen4ScreenRatio(0, 1904))
        assertFalse(isTargetY700Gen4ScreenRatio(-3040, -1904))
    }

    @Test fun targetScreenAcceptsPixelToleranceAndRatioBoundariesInEitherOrientation() {
        for ((longSide, shortSide) in listOf(
            2940 to 1904, 3140 to 1904, 3040 to 1804, 3040 to 2004,
            // 同时偏移的两个角超出了比例区间，只能由物理像素容差命中。
            2940 to 2004, 3140 to 1804, 1500 to 1000, 1700 to 1000,
        )) {
            assertTrue("${longSide}x$shortSide", isTargetY700Gen4ScreenRatio(longSide, shortSide))
            assertTrue("${shortSide}x$longSide", isTargetY700Gen4ScreenRatio(shortSide, longSide))
        }
    }

    @Test fun targetScreenRejectsUnrelatedRatiosAndDimensionsOutsideBothTolerances() {
        for ((longSide, shortSide) in listOf(
            1920 to 1080, 2340 to 1080, 2400 to 1080, 2048 to 1536,
            1499 to 1000, 1701 to 1000, 2939 to 2004, 3140 to 1803,
        )) {
            assertFalse("${longSide}x$shortSide", isTargetY700Gen4ScreenRatio(longSide, shortSide))
            assertFalse("${shortSide}x$longSide", isTargetY700Gen4ScreenRatio(shortSide, longSide))
        }
    }

    @Test fun targetKernelAcceptsRegisteredAndCustomBuildsWithinTheSameFamily() {
        assertTrue(SUPPORTED_KERNEL_RELEASES.all(::isTargetY700Gen4Kernel))
        assertTrue(isTargetY700Gen4Kernel("6.6.150-ANDROID15-8-custom"))
        for (other in listOf(null, "", "6.6.139-android150", "6.6.139-android16", "6.1.139-android15")) {
            assertFalse(isTargetY700Gen4Kernel(other))
        }
    }

    @Test fun portedRomNeedsBothHintsAndNeverChangesHardwareSupport() {
        val port = fields(model = "OtherTablet", display = "Port").copy(
            device = "demo", vendorDevice = "demo", vendorModel = "OtherTablet",
            screenWidthPx = 3040, screenHeightPx = 1904,
            kernelRelease = "6.6.139-android15-8-custom",
        )
        val suspected = detectDevice(port)
        assertTrue(suspected.screenRatioMatchesTarget)
        assertTrue(suspected.kernelMatchesTarget)
        assertTrue(suspected.suspectedPortedTarget)
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, suspected.support)
        assertFalse(detectDevice(port.copy(kernelRelease = null)).suspectedPortedTarget)
        assertFalse(detectDevice(port.copy(screenWidthPx = 1080)).suspectedPortedTarget)

        val identified = detectDevice(port.copy(vendorDevice = "TB322FC"))
        assertTrue(identified.matchesPlannedRange)
        assertFalse(identified.suspectedPortedTarget)
    }

    @Test fun otherY700ModelsAreStillRejectedAsUnsupportedHardware() {
        val detected = detectDevice(fields(model = "TB320FC"))
        assertEquals("LENOVO TB320FC", detected.name)
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, detected.support)
    }

    @Test fun missingHardwareIdentifiersStayUndetermined() {
        val missing = detectDevice(fields(model = "unknown", display = null, android = null))
        assertEquals("未检测到", missing.name)
        assertEquals("未检测到", missing.system)
        assertEquals(DeviceSupport.UNDETERMINED, missing.support)
    }

    @Test fun detectsVersionFromAnAssociatedFingerprint() {
        val result = detectDevice(
            fields(display = "unknown").copy(
                fingerprint = "Lenovo/TB322FC_PRC/TB322FC:16/id/ZUXOS_1.5.10.259_260611_PRC:user/release-keys",
            ),
        )
        assertTrue(result.matchesPlannedRange)
        assertEquals("1.5.10.259", result.zuxosVersion)
    }

    @Test fun portedTargetApprovalKeyIsOrientationInvariantAndBindsHardware() {
        val portrait = PortedTargetApprovalStore.buildApprovalKey("OPD2413", "OP615EL1", "sun", 1904, 3040)
        val landscape = PortedTargetApprovalStore.buildApprovalKey("OPD2413", "OP615EL1", "sun", 3040, 1904)
        val otherModel = PortedTargetApprovalStore.buildApprovalKey("TB320FC", "OP615EL1", "sun", 1904, 3040)
        assertEquals(portrait, landscape)
        assertEquals("OPD2413|OP615EL1|sun|1904x3040", portrait)
        assertNotEquals(portrait, otherModel)
    }

    @Test fun confirmedPortedTargetDefaultsFalseAndSwitchesSupportCleanly() {
        val c16 = detectDevice(
            DeviceBuildFields(
                manufacturer = "OPPO",
                model = "OPD2413",
                display = "OPD2413_16.0.0.1",
                incremental = "16.0.0.1",
                fingerprint = "OPPO/OPD2413/OP615EL1:16/BP2A/123:user/release-keys",
                androidRelease = "16",
                kernelRelease = "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k",
                device = "OP615EL1",
                board = "sun",
                screenWidthPx = 1904,
                screenHeightPx = 3040,
            ),
        )
        assertFalse(c16.matchesPlannedRange)
        assertTrue(c16.suspectedPortedTarget)
        assertFalse(c16.confirmedPortedTarget)

        val approved = c16.copy(
            name = "拯救者 Y700 四代",
            support = DeviceSupport.IN_PLANNED_RANGE,
            suspectedPortedTarget = false,
            confirmedPortedTarget = true,
        )
        assertTrue(approved.matchesPlannedRange)
        assertTrue(approved.confirmedPortedTarget)
        assertFalse(approved.suspectedPortedTarget)
    }

    @Test fun portedRomStartupRe98260GateAllowsMatchedAndBlocksUnmatched() {
        val hyperOs4 = DeviceBuildFields(
            manufacturer = "Xiaomi",
            model = "25091RP04C",
            display = "OS4.0.4.0.XPYCNXM",
            incremental = "OS4.0.4.0.XPYCNXM",
            fingerprint = "Xiaomi/piano/piano:17/CP2A.260605.016/OS4.0.4.0.XPYCNXM:user/release-keys",
            androidRelease = "17",
            kernelRelease = "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
            device = "piano",
            board = "sun",
            screenWidthPx = 1904,
            screenHeightPx = 3040,
            hasRe98260Profile = true,
        )
        val matched = detectDevice(hyperOs4)
        assertTrue(matched.suspectedPortedTarget)
        assertTrue(matched.hasRe98260Profile)
        assertFalse(matched.unmatchedPortedRom)
        assertTrue(SessionProfileCatalog.isPortedTargetDevice(matched))

        // 缺少对应 Re98260 Profile 但屏幕尺寸符合特征 → 视为不匹配机型并置 unmatchedPortedRom = true
        val unmatched = detectDevice(hyperOs4.copy(hasRe98260Profile = false))
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, unmatched.support)
        assertFalse(unmatched.suspectedPortedTarget)
        assertFalse(unmatched.hasRe98260Profile)
        assertTrue(unmatched.unmatchedPortedRom)
        assertTrue(SessionProfileCatalog.isPortedTargetDevice(unmatched))

        // 即使底层保留了 TB322FC 标识，只要是非 ZUXOS 移植包且缺少 Re98260 Profile，也必须拦下
        val tb322NonZuxosUnmatched = detectDevice(
            fields(display = "Lineage_23.0").copy(
                screenWidthPx = 1904,
                screenHeightPx = 3040,
                hasRe98260Profile = false,
            ),
        )
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, tb322NonZuxosUnmatched.support)
        assertTrue(tb322NonZuxosUnmatched.unmatchedPortedRom)
        assertTrue(SessionProfileCatalog.isPortedTargetDevice(tb322NonZuxosUnmatched))

        // 原厂 ZUXOS 即使没有 Re98260 Profile，仍走原厂路线不受影响
        val stockZuxos = detectDevice(
            fields().copy(
                screenWidthPx = 1904,
                screenHeightPx = 3040,
                hasRe98260Profile = false,
            ),
        )
        assertTrue(stockZuxos.matchesPlannedRange)
        assertFalse(stockZuxos.unmatchedPortedRom)
        assertFalse(SessionProfileCatalog.isPortedTargetDevice(stockZuxos))
    }
}
