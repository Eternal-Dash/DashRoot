package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerInspectionTest {

    @Test
    fun classifiesExactOfficialBuiltinReleaseAsMatched() {
        val result = classifyManagerPackage(
            packageName = BUILTIN_MANAGER_PACKAGE,
            versionName = "v$BUILTIN_MANAGER_VERSION",
            versionCode = BUILTIN_MANAGER_CODE,
            signerSha256List = listOf(BUILTIN_MANAGER_SIGNER_SHA256),
        )
        assertEquals(ManagerInstallStatus.MATCHED, result.status)
        assertFalse(result.requiresGate)
        assertFalse(result.canDirectInstallBuiltin)
        assertTrue(result.canContinueWithCurrent)
        assertEquals(true, result.signerTrusted)
        assertEquals("KernelSU v3.3.1 (32680)", result.installedDisplay)
    }

    @Test
    fun distinguishesOlderAndNewerOfficialVersions() {
        val older = classifyManagerPackage(
            packageName = BUILTIN_MANAGER_PACKAGE,
            versionName = "1.0.5",
            versionCode = 12080L,
            signerSha256List = listOf(BUILTIN_MANAGER_SIGNER_SHA256),
        )
        assertEquals(ManagerInstallStatus.VERSION_OLDER, older.status)
        assertTrue(older.requiresGate)
        assertTrue(older.canDirectInstallBuiltin)
        assertTrue(older.canContinueWithCurrent)

        val newer = classifyManagerPackage(
            packageName = BUILTIN_MANAGER_PACKAGE,
            versionName = "3.4.0",
            versionCode = 33000L,
            signerSha256List = listOf(BUILTIN_MANAGER_SIGNER_SHA256),
        )
        assertEquals(ManagerInstallStatus.VERSION_NEWER, newer.status)
        assertTrue(newer.requiresGate)
        assertFalse(newer.canDirectInstallBuiltin)
        assertTrue(newer.canContinueWithCurrent)
    }

    @Test
    fun classifiesSignatureMismatchAndMissingSigner() {
        val wrongSigner = classifyManagerPackage(
            packageName = BUILTIN_MANAGER_PACKAGE,
            versionName = BUILTIN_MANAGER_VERSION,
            versionCode = BUILTIN_MANAGER_CODE,
            signerSha256List = listOf("0".repeat(64)),
        )
        assertEquals(ManagerInstallStatus.SIGNATURE_MISMATCH, wrongSigner.status)
        assertEquals(false, wrongSigner.signerTrusted)
        assertTrue(wrongSigner.requiresGate)
        assertFalse(wrongSigner.canDirectInstallBuiltin)

        val unknownSigner = classifyManagerPackage(
            packageName = BUILTIN_MANAGER_PACKAGE,
            versionName = BUILTIN_MANAGER_VERSION,
            versionCode = BUILTIN_MANAGER_CODE,
            signerSha256List = null,
        )
        assertEquals(ManagerInstallStatus.SIGNATURE_MISMATCH, unknownSigner.status)
        assertNull(unknownSigner.signerTrusted)
        assertTrue(unknownSigner.requiresGate)
    }

    @Test
    fun classifiesPrVariantSeparatelyFromOfficialPackage() {
        val pr = classifyManagerPackage(
            packageName = "me.weishu.kernelsu.pr",
            versionName = "3.3.1-pr",
            versionCode = BUILTIN_MANAGER_CODE,
            signerSha256List = listOf(BUILTIN_MANAGER_SIGNER_SHA256),
        )
        assertEquals(ManagerInstallStatus.PR_VARIANT, pr.status)
        assertTrue(pr.requiresGate)
        assertTrue(pr.canDirectInstallBuiltin)
        assertTrue(pr.canContinueWithCurrent)
    }

    @Test
    fun missingManagerCannotSkipWithoutInstalling() {
        val missing = ManagerInspection(ManagerInstallStatus.MISSING)
        assertTrue(missing.requiresGate)
        assertTrue(missing.canDirectInstallBuiltin)
        assertFalse(missing.canContinueWithCurrent)
        assertEquals("未安装", missing.installedDisplay)
    }

    @Test
    fun kernelSuUsesTheExistingMissingAndUpgradeCopy() {
        val missing = ManagerInspection(ManagerInstallStatus.MISSING)
        assertEquals("未安装 KernelSU 管理器", missing.cardSummary)
        assertEquals(
            ManagerGateCopy(
                badge = "未安装",
                title = "需要先安装 KernelSU",
                body = "您的设备尚未安装 KernelSU 管理器。请通过系统安装界面安装内置正式版 v3.3.1，完成后返回本应用即可继续。",
                primaryInstallLabel = "安装内置 KernelSU v3.3.1",
            ),
            managerGateCopy(missing),
        )
        val older = ManagerInspection(ManagerInstallStatus.VERSION_OLDER, BUILTIN_MANAGER_PACKAGE, "1.0.5", 12080L, true)
        assertEquals("KernelSU v1.0.5 (12080) · 低于内置 v3.3.1，建议升级", older.cardSummary)
        assertTrue(managerGateCopy(older).body.contains("v3.3.1 (32680)"))
    }

    @Test
    fun novaMissingCopyPromptsBuiltinInstallationAndUnbundledSpecFallsBack() {
        val missing = ManagerInspection(ManagerInstallStatus.MISSING, spec = ManagerCatalog.SUKISU_NOVA)
        assertEquals("未安装 SukiSU Nova 管理器", missing.cardSummary)
        assertTrue(missing.canDirectInstallBuiltin)
        val copy = managerGateCopy(missing)
        assertEquals("需要先安装 SukiSU Nova", copy.title)
        assertEquals("安装内置 SukiSU Nova v3.0.0", copy.primaryInstallLabel)
        assertTrue(copy.body.contains("内置正式版 v3.0.0"))

        val unbundled = ManagerCatalog.SUKISU_NOVA.copy(builtinApkAsset = null)
        val fallbackMissing = ManagerInspection(ManagerInstallStatus.MISSING, spec = unbundled)
        assertFalse(fallbackMissing.canDirectInstallBuiltin)
        val fallbackCopy = managerGateCopy(fallbackMissing)
        assertEquals("重新检查", fallbackCopy.primaryInstallLabel)
        assertTrue(fallbackCopy.body.contains("请安装配套管理器后返回重新检查"))

        val newerNova = ManagerInspection(
            status = ManagerInstallStatus.VERSION_NEWER,
            installedPackage = "com.sukisu.nova",
            installedVersionName = "v3.2.0",
            installedVersionCode = 36000L,
            signerTrusted = true,
            spec = ManagerCatalog.SUKISU_NOVA,
        )
        assertTrue(newerNova.cardSummary.contains("支持直接沿用"))
        val newerCopy = managerGateCopy(newerNova)
        assertEquals("高版本可用", newerCopy.badge)
        assertEquals("沿用高版本继续", newerCopy.primaryInstallLabel)
        assertTrue(newerCopy.body.contains("尚未在本版 DashRoot 逐一实测"))
    }

    @Test
    fun gateCopyIsDistinctAndNonEmptyForEveryStatus() {
        val samples = listOf(
            ManagerInspection(ManagerInstallStatus.MISSING),
            ManagerInspection(ManagerInstallStatus.VERSION_OLDER, BUILTIN_MANAGER_PACKAGE, "1.0.5", 12080L, true),
            ManagerInspection(ManagerInstallStatus.VERSION_NEWER, BUILTIN_MANAGER_PACKAGE, "3.4.0", 33000L, true),
            ManagerInspection(ManagerInstallStatus.SIGNATURE_MISMATCH, BUILTIN_MANAGER_PACKAGE, "3.3.1", 32680L, false),
            ManagerInspection(ManagerInstallStatus.SIGNATURE_MISMATCH, BUILTIN_MANAGER_PACKAGE, "3.3.1", 32680L, null),
            ManagerInspection(ManagerInstallStatus.PR_VARIANT, "me.weishu.kernelsu.pr", "3.3.1", 32680L, false),
            ManagerInspection(ManagerInstallStatus.QUERY_RESTRICTED),
            ManagerInspection(ManagerInstallStatus.MATCHED, BUILTIN_MANAGER_PACKAGE, "3.3.1", 32680L, true),
        )
        for (sample in samples) {
            val copy = managerGateCopy(sample)
            assertTrue(copy.badge.isNotBlank())
            assertTrue(copy.title.isNotBlank())
            assertTrue(copy.body.isNotBlank())
            assertTrue(copy.primaryInstallLabel.isNotBlank())
            assertFalse("面向用户文案不应含全角括号", copy.body.contains('（') || copy.body.contains('）'))
        }
    }
}
