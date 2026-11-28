package com.dashroot.ui

import org.junit.Assert.*
import org.junit.Test

class DeviceDetectionTest {
    private fun fields(model: String? = "TB322FC", display: String? = "TB322FC_CN_OPEN_USER_Q00041.1_W_ZUXOS_1.5.10.259_ST_260611", android: String? = "16") =
        DeviceBuildFields("LENOVO", model, display, null, null, android)

    @Test fun plannedModelsAndVersionsMatchWithoutClaimingRealRoot() {
        val a = detectDevice(fields())
        assertTrue(a.matchesPlannedRange)
        assertEquals("拯救者 Y700 四代", a.name)
        assertEquals("ZUXOS 1.5.10.259", a.system)
        val b = detectDevice(fields(display = "ZUXOS_1.5.10.358_ST"))
        assertTrue(b.matchesPlannedRange)
    }

    @Test fun otherY700ModelsAreNotConfusedWithTheFourthGeneration() {
        val detected = detectDevice(fields(model = "TB320FC"))
        assertEquals("LENOVO TB320FC", detected.name)
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, detected.support)
    }

    @Test fun missingAndConflictingIdentifiersDoNotPass() {
        val missing = detectDevice(fields(model = "unknown", display = null, android = null))
        assertEquals("未检测到", missing.name)
        assertEquals("未检测到", missing.system)
        assertEquals(DeviceSupport.UNDETERMINED, missing.support)
        val conflict = detectDevice(fields().copy(incremental = "ZUXOS_1.5.10.358"))
        assertEquals(DeviceSupport.UNDETERMINED, conflict.support)
    }

    @Test fun similarVersionsAndOtherOperatingSystemsDoNotPass() {
        assertFalse(detectDevice(fields(display = "ZUXOS_1.5.10.2599_ST")).matchesPlannedRange)
        val otherZuxos = detectDevice(fields(display = "ZUXOS_1.6.1.108_ST"))
        assertEquals("ZUXOS 1.6.1.108", otherZuxos.system)
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, otherZuxos.support)
        val custom = detectDevice(fields(display = "Lineage_1.5.10.259"))
        assertEquals("Android 16", custom.system)
        assertFalse(custom.matchesPlannedRange)
    }

    @Test fun detectsVersionFromAnAssociatedFingerprint() {
        val result = detectDevice(fields(display = "unknown").copy(fingerprint = "Lenovo/TB322FC_PRC/TB322FC:16/id/ZUXOS_1.5.10.259_260611_PRC:user/release-keys"))
        assertTrue(result.matchesPlannedRange)
    }

    @Test fun kernelReleaseMatchUnlocksOnly183To358AndKeepsAndroid15AndEarlyA16Gated() {
        val k89 = "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k"
        val k102 = "6.6.102-android15-8-g06bc416365ef-ab14559830-4k"
        val k118 = "6.6.118-android15-8-g350f378eb496-ab14943902-4k"

        // 仅 ZUXOS 1.5.10.183 ~ 1.5.10.358（Android 16）且命中受支持内核的版本放行
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.183_ST").copy(kernelRelease = k102)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.229_ST").copy(kernelRelease = k118)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.259_ST").copy(kernelRelease = k118)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.358_ST").copy(kernelRelease = k118)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.183_ST")).matchesPlannedRange)

        // 早期 Android 16（1.5.10.017~182）暂行断开，即使内核命中也不放行
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.10.063_ST").copy(kernelRelease = k89)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.10.096_ST").copy(kernelRelease = k102)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.10.138_ST").copy(kernelRelease = k89)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.10.182_ST").copy(kernelRelease = k102)).support,
        )
        // 超出上限（> 358）同样拦下
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.10.359_ST").copy(kernelRelease = k118)).support,
        )

        // Android 15 (1.5.02.153) 即使同为 6.6.89 核，也暂不放行
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.02.153_ST", android = "15").copy(kernelRelease = k89)).support,
        )

        // 未知新内核即使版本号在 183~358 范围内也必须拦下
        val mismatchedKernel = detectDevice(
            fields(display = "ZUXOS_1.5.10.358_ST").copy(kernelRelease = "6.6.120-android15-8-g000000000000-ab99999999-4k")
        )
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, mismatchedKernel.support)
    }
}
