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

    @Test fun kernelReleaseMatchUnlocks004To358AndKeepsAndroid15AndOutOfRangeGated() {
        val k89 = "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k"
        val k102 = "6.6.102-android15-8-g06bc416365ef-ab14559830-4k"
        val k118 = "6.6.118-android15-8-g350f378eb496-ab14943902-4k"

        // 早期 Android 16（1.5.10.004 ~ 1.5.10.182）命中受支持内核的版本放行
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.004_ST").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.017_ST").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.063_ST").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.086_ST").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.096_ST").copy(kernelRelease = k102)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.112_ST").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.117_ST").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.138_ST").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.182_ST").copy(kernelRelease = k102)).matchesPlannedRange)

        // 后期 Android 16（1.5.10.183 ~ 1.5.10.358）继续放行
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.183_ST").copy(kernelRelease = k102)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.229_ST").copy(kernelRelease = k118)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.259_ST").copy(kernelRelease = k118)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.358_ST").copy(kernelRelease = k118)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.5.10.183_ST")).matchesPlannedRange)

        // 低于下限（< 004）与超出上限（> 358）均拦下
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.10.003_ST").copy(kernelRelease = k89)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.10.359_ST").copy(kernelRelease = k118)).support,
        )

        // Android 15 的 ZUXOS 1.1.10.043 ~ 1.1.11.263（命中 6.6.56 / 6.6.89 核）放行
        val k56 = "6.6.56-android15-8-g38447e018c92-ab12829524-4k"
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.10.043_ST", android = "15").copy(kernelRelease = k56)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.043_ST", android = "15").copy(kernelRelease = k56)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.044_ST", android = "15").copy(kernelRelease = k56)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.073_ST", android = "15").copy(kernelRelease = k56)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.076_ST", android = "15").copy(kernelRelease = k56)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.120_ST", android = "15").copy(kernelRelease = k56)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.187_ST", android = "15").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.188_ST", android = "15").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.202_ST", android = "15").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(detectDevice(fields(display = "ZUXOS_1.1.11.263_ST", android = "15").copy(kernelRelease = k89)).matchesPlannedRange)
        assertTrue(
            detectDevice(
                fields(display = "unknown", android = "15").copy(
                    fingerprint = "Lenovo/TB322FC_PRC/TB322FC:15/AQ3A.250129.001/ZUXOS_1.1.10.043_250501_PRC:user/release-keys",
                    kernelRelease = k56,
                )
            ).matchesPlannedRange
        )
        assertTrue(
            detectDevice(
                fields(display = "unknown", android = "15").copy(
                    fingerprint = "Lenovo/TB322FC_PRC/TB322FC:15/AQ3A.250129.001/ZUXOS_1.1.11.202_250919_PRC:user/release-keys",
                    kernelRelease = k89,
                )
            ).matchesPlannedRange
        )

        // 低于下限（1.1.10.042 / 1.1.09.999）、超出上限（1.1.11.264 / 1.1.12.001）、1.5.02.153 以及未知旧核均不放行
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.1.10.042_ST", android = "15").copy(kernelRelease = k56)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.1.09.999_ST", android = "15").copy(kernelRelease = k56)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.1.11.264_ST", android = "15").copy(kernelRelease = k89)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.1.12.001_ST", android = "15").copy(kernelRelease = k89)).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(
                fields(display = "ZUXOS_1.1.10.043_ST", android = "15").copy(
                    kernelRelease = "6.6.55-android15-8-g000000000000-ab00000000-4k"
                )
            ).support,
        )
        assertEquals(
            DeviceSupport.OUTSIDE_PLANNED_RANGE,
            detectDevice(fields(display = "ZUXOS_1.5.02.153_ST", android = "15").copy(kernelRelease = k89)).support,
        )

        // 未知新内核即使版本号在 004~358 范围内也必须拦下
        val mismatchedKernel = detectDevice(
            fields(display = "ZUXOS_1.5.10.358_ST").copy(kernelRelease = "6.6.120-android15-8-g000000000000-ab99999999-4k")
        )
        assertEquals(DeviceSupport.OUTSIDE_PLANNED_RANGE, mismatchedKernel.support)
    }

    @Test fun singleStageEligibilityIsStrictlyBelow183OnAndroid16() {
        assertTrue(isSingleStageEligibleZuxosVersion("1.5.10.004", "16"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.5.10.017", "16"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.5.10.096", "16"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.5.10.138", "16"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.5.10.182", "16"))

        // Android 15 1.1.10.043 ~ 1.1.11.263 具备单阶段直通资格
        assertTrue(isSingleStageEligibleZuxosVersion("1.1.10.043", "15"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.1.11.044", "15"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.1.11.073", "15"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.1.11.120", "15"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.1.11.188", "15"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.1.11.202", "15"))
        assertTrue(isSingleStageEligibleZuxosVersion("1.1.11.263", "15"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.1.10.042", "15"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.1.11.264", "15"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.1.10.043", "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.1.10.043", null))
        assertFalse(isSingleStageEligibleZuxosVersion("1.1.11.202", "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.1.11.202", null))

        // 183 及以上一律不可进入单阶段直通，防止正常双流程或已重签高版本被误拐
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.183", "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.229", "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.259", "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.358", "16"))

        // 低于下限、非 Android 16、缺失 Android 16 标识或异常版本一律拒绝（fail-closed）
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.003", "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.138", "15"))
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.138", null))
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.10.138", ""))
        assertFalse(isSingleStageEligibleZuxosVersion("1.5.02.153", "15"))
        assertFalse(isSingleStageEligibleZuxosVersion(null, "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("", "16"))
        assertFalse(isSingleStageEligibleZuxosVersion("未检测到", "16"))
        assertFalse(isSupportedZuxosVersion("1.5.10.138", null))
        assertTrue(isSupportedZuxosVersion(" 1.5.10.138 ", " 16 "))
    }
}
