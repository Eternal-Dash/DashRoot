package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreAccessPolicyTest {

    @Test
    fun `evaluate maps all ContinuityRootState and evidence combinations accurately`() {
        assertEquals(MoreAccess.CHECKING, MoreAccessPolicy.evaluate(ContinuityRootState.UNCHECKED, false, false))
        assertEquals(MoreAccess.GRANTED, MoreAccessPolicy.evaluate(ContinuityRootState.GRANTED, true, true))
        assertEquals(MoreAccess.UNSUPPORTED, MoreAccessPolicy.evaluate(ContinuityRootState.GRANTED, true, false))
        assertEquals(MoreAccess.UNAUTHORIZED, MoreAccessPolicy.evaluate(ContinuityRootState.USER_DENIED, false, false))
        assertEquals(MoreAccess.UNAUTHORIZED, MoreAccessPolicy.evaluate(ContinuityRootState.NEEDS_AUTH, true, true))
        assertEquals(MoreAccess.NO_ACTIVE_ROOT, MoreAccessPolicy.evaluate(ContinuityRootState.NEEDS_AUTH, false, false))
        assertEquals(MoreAccess.UNVERIFIED, MoreAccessPolicy.evaluate(ContinuityRootState.TIMED_OUT, false, false))
        assertEquals(MoreAccess.UNVERIFIED, MoreAccessPolicy.evaluate(ContinuityRootState.CHECK_FAILED, false, false))
    }

    @Test
    fun `manager parser identifies all five KSU-family managers while rejecting unknown errors`() {
        assertEquals(ManagerKind.KERNELSU, MoreAccessPolicy.manager("ksud 3.3.2"))
        assertEquals(ManagerKind.KERNELSU, MoreAccessPolicy.manager("KernelSU 3.3.2"))
        assertEquals(ManagerKind.SUKISU_NOVA, MoreAccessPolicy.manager("SukiSU 3.0.0"))
        assertEquals(ManagerKind.SUKISU_NOVA, MoreAccessPolicy.manager("Nova 3.0.0"))
        assertEquals(ManagerKind.KERNELSU_NEXT, MoreAccessPolicy.manager("ksud-next 3.4.2"))
        assertEquals(ManagerKind.BAKASU, MoreAccessPolicy.manager("bakasu 1.0.0"))
        assertEquals(ManagerKind.FINASU, MoreAccessPolicy.manager("finasu 2.2.0"))
        assertNull(MoreAccessPolicy.manager("sh: /data/adb/ksud: not found"))
    }

    @Test
    fun `canOfferManagerUpdate rejects unverified assets, mismatches, and version conflicts`() {
        val digest = "a".repeat(64)
        val release = ManagerRelease(
            tagName = "v3.4.0",
            name = "KernelSU v3.4.0",
            htmlUrl = "https://github.com/tiann/KernelSU/releases/tag/v3.4.0",
            publishedAt = "2026-04-12T10:00:00Z",
            versionName = "3.4.0",
            versionCode = 32900L,
            apkAsset = ManagerReleaseAsset(
                name = "KernelSU_v3.4.0_32900-release.apk",
                downloadUrl = "https://example.invalid/ksu.apk",
                sizeBytes = 12L * 1024L * 1024L,
                digest = "sha256:$digest",
            ),
            lkmAssetsByKmi = emptyMap(),
            ksuinitAsset = null,
            body = null,
        )
        val installed = ManagerInspection(
            status = ManagerInstallStatus.VERSION_OLDER,
            installedPackage = ManagerCatalog.KERNELSU.officialPackage,
            installedVersionName = "3.3.2",
            installedVersionCode = 32767L,
            signerTrusted = true,
            spec = ManagerCatalog.KERNELSU,
        )
        val state = ManagerUpdateState(
            kind = ManagerKind.KERNELSU,
            latestRelease = release,
            verdict = UpgradeVerdict.UPDATE_AVAILABLE,
        )
        val verified = ApkVerification(
            status = Sha256VerifyStatus.VERIFIED,
            caption = "核验一致",
            expected = digest,
            actual = digest,
            source = ApkSource.CACHE,
        )
        val pendingRemote = ApkVerification(
            status = Sha256VerifyStatus.PENDING,
            caption = "待下载核验",
            expected = digest,
            actual = null,
            source = null,
        )
        val mismatch = ApkVerification(
            status = Sha256VerifyStatus.MISMATCH,
            caption = "摘要不一致",
            expected = digest,
            actual = "b".repeat(64),
            source = ApkSource.CACHE,
        )

        assertTrue(canOfferManagerUpdate(state, installed, verified))
        assertTrue(canOfferManagerUpdate(state, installed, pendingRemote))
        assertFalse(canOfferManagerUpdate(state, installed, mismatch))
        assertFalse(canOfferManagerUpdate(state.copy(verdict = UpgradeVerdict.UNVERIFIED_ASSET), installed, verified))
        assertFalse(canOfferManagerUpdate(state.copy(verdict = UpgradeVerdict.VERSION_CONFLICT), installed, verified))
        assertFalse(canOfferManagerUpdate(state, installed.copy(signerTrusted = false), verified))
        assertFalse(canOfferManagerUpdate(state, installed.copy(installedVersionCode = 32900L), verified))
    }

    @Test
    fun `parseTaggedProbeOutput never misaligns fields when intermediate commands output empty`() {
        val sha = "f".repeat(64)
        val probe = MoreAccessPolicy.parseTaggedProbeOutput(
            exitCode = 0,
            lines = listOf(
                "UID=0",
                "SU_V=33457",
                "SU_VER=",
                "KSUD_VER=",
                "KSUD_HELP=",
                "KSUD_SHA=$sha",
                "HINT=me.yuki.fina",
            ),
        )
        assertEquals(ContinuityRootState.GRANTED, probe.probe)
        assertEquals(33457L, probe.suVersionCode)
        assertEquals(sha, probe.ksudSha256)
        assertEquals("me.yuki.fina", probe.runtimeHint)
    }

    @Test
    fun `matchActiveCandidate prioritizes live kernel su -V over stale ksud from previous manager`() {
        val ksu = ManagerInspection(
            status = ManagerInstallStatus.MATCHED,
            installedPackage = ManagerCatalog.KERNELSU.officialPackage,
            installedVersionName = "3.3.2",
            installedVersionCode = 32767L,
            signerTrusted = true,
            spec = ManagerCatalog.KERNELSU,
        )
        val fina = ManagerInspection(
            status = ManagerInstallStatus.MATCHED,
            installedPackage = ManagerCatalog.FINASU.officialPackage,
            installedVersionName = "2.2.0",
            installedVersionCode = 33457L,
            signerTrusted = true,
            spec = ManagerCatalog.FINASU,
        )
        val nova = ManagerInspection(
            status = ManagerInstallStatus.MATCHED,
            installedPackage = ManagerCatalog.SUKISU_NOVA.officialPackage,
            installedVersionName = "3.0.0",
            installedVersionCode = 35000L,
            signerTrusted = true,
            spec = ManagerCatalog.SUKISU_NOVA,
        )
        val installed = listOf(ksu, nova, fina)

        // 即使旧 /data/adb/ksud 仍显示 KernelSU 的版本与哈希，内核 su -V=33457 必须优先锁定 FinaSU
        val probe = MoreAccessPolicy.RootIdentityProbe(
            probe = ContinuityRootState.GRANTED,
            suVersionCode = 33457L,
            versionLine = "ksud 3.3.2",
        )
        val matched = MoreAccessPolicy.matchActiveCandidate(installed, probe, hashMatchedKind = ManagerKind.KERNELSU)
        assertEquals(ManagerKind.FINASU, matched?.spec?.kind)
    }
}
