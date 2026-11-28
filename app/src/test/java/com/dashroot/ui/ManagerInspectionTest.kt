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
