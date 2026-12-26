package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerCatalogTest {
    @Test fun kernelSuRemainsOnlyBuiltinAndAllFiveManagersAreEnabled() {
        val kernel = ManagerCatalog.KERNELSU
        val nova = ManagerCatalog.SUKISU_NOVA
        val next = ManagerCatalog.KERNELSU_NEXT
        val baka = ManagerCatalog.BAKASU
        val fina = ManagerCatalog.FINASU
        assertSame(kernel, ManagerCatalog.default)
        assertEquals(listOf(kernel, nova, next, baka, fina), ManagerCatalog.enabledSpecs)
        assertEquals(listOf(kernel, nova, next, baka, fina), ManagerCatalog.all)
        assertSame(kernel, ManagerCatalog.spec(ManagerKind.KERNELSU))
        assertTrue(kernel.hasCompleteBuiltinApk)
        assertEquals("manager/kernelsu-32767.apk", kernel.builtinApkAsset)
        assertEquals(CliNaming.Fixed("libksud.so"), kernel.cliNaming)
        assertEquals(listOf("me.weishu.kernelsu", "me.weishu.kernelsu.pr"), kernel.candidatePackages)

        // 其余 4 款均已改为联网云端获取，不内置 APK 减小体积
        for (cloudOnly in listOf(nova, next, baka, fina)) {
            assertTrue(cloudOnly.enabled)
            assertFalse(cloudOnly.hasCompleteBuiltinApk)
            assertNull(cloudOnly.builtinApkAsset)
            assertNotNull(cloudOnly.updateSpec)
            assertTrue(cloudOnly.updateSpec!!.enabled)
            assertEquals(KsudPolicy.INSTALLED_ONLY, KsuPatchWorker.defaultPolicyFor(cloudOnly))
        }
        assertEquals(KsudPolicy.INSTALLED_THEN_BUNDLED, KsuPatchWorker.defaultPolicyFor(kernel))
        assertEquals("SukiSU Nova", supportedManager("SukiSU Nova"))
        assertEquals("SukiSU Nova", supportedManager("sukisu-nova"))
        assertEquals("KernelSU-Next", supportedManager("kernelsu-next"))
        assertEquals("BakaSU", supportedManager("bakasu"))
        assertEquals("FinaSU", supportedManager("finasu"))
        assertEquals("KernelSU", supportedManager("unknown"))
    }

    @Test fun allFourCloudManagersExposeRealPackagesSignersAndReleaseSpecs() {
        val nova = ManagerCatalog.SUKISU_NOVA
        assertEquals("com.sukisu.nova", nova.officialPackage)
        assertEquals("SukiSU-Nova/SukiSU-Nova", nova.updateSpec?.repository)
        assertTrue(nova.updateSpec!!.releaseApkPattern.matches("SukiSU_Nova_v3.0.0_35000-arm64-v8a-release.apk"))
        assertTrue(nova.updateSpec!!.lkmAssetPattern!!.matches("lkm-aarch64-android15-6.6_kernelsu.ko"))
        assertEquals("ksuinit-aarch64", nova.updateSpec!!.ksuinitAssetName)
        val naming = nova.cliNaming as CliNaming.Randomized
        assertEquals(2L * 1024L * 1024L, naming.minBytes)

        val next = ManagerCatalog.KERNELSU_NEXT
        assertEquals("com.rifsxd.ksunext", next.officialPackage)
        assertEquals("KernelSU-Next/KernelSU-Next", next.updateSpec?.repository)
        assertTrue(next.updateSpec!!.releaseApkPattern.matches("KernelSU_Next_v3.4.2_33355-release.apk"))
        assertFalse(next.updateSpec!!.releaseApkPattern.matches("KernelSU_Next_v3.4.2-spoofed_33355-release.apk"))
        assertTrue(next.updateSpec!!.lkmAssetPattern!!.matches("aarch64_android15-6.6_kernelsu.ko"))
        assertNull(next.updateSpec!!.ksuinitAssetName)

        val baka = ManagerCatalog.BAKASU
        assertEquals("com.resukisu.resukisu", baka.officialPackage)
        assertEquals("Baka-SU/BakaSU", baka.updateSpec?.repository)
        assertTrue(baka.updateSpec!!.releaseApkPattern.matches("BakaSU_v1.0.0_35341-arm64-v8a-release.apk"))
        assertFalse(baka.updateSpec!!.releaseApkPattern.matches("BakaSU_v1.0.0_35341-wear-arm64-v8a-release.apk"))
        assertNull(baka.updateSpec!!.lkmAssetPattern)

        val fina = ManagerCatalog.FINASU
        assertEquals("me.yuki.fina", fina.officialPackage)
        assertEquals("LyraVoid/FinaSU", fina.updateSpec?.repository)
        assertTrue(fina.updateSpec!!.releaseApkPattern.matches("FinaSU_v2.2.0_33457-release.apk"))
        assertTrue(fina.updateSpec!!.lkmAssetPattern!!.matches("aarch64_android15-6.6_kernelsu.ko"))
        assertEquals("aarch64_ksuinit", fina.updateSpec!!.ksuinitAssetName)
    }

    @Test fun apkMetadataRequiresAllFourValidFields() {
        val spec = ManagerCatalog.default
        assertFalse(spec.copy(builtinVersionName = " ").hasCompleteBuiltinApk)
        assertFalse(spec.copy(builtinVersionCode = 0L).hasCompleteBuiltinApk)
        assertFalse(spec.copy(builtinApkAsset = "manager/").hasCompleteBuiltinApk)
        assertFalse(spec.copy(builtinApkSha256 = "z".repeat(64)).hasCompleteBuiltinApk)
    }

    @Test fun lookupSupportsCatalogIdsAndHistoricalDisplayNames() {
        assertSame(ManagerCatalog.KERNELSU, ManagerCatalog.findById(" KernelSU "))
        assertSame(ManagerCatalog.SUKISU_NOVA, ManagerCatalog.findById(" SUKISU-NOVA "))
        assertSame(ManagerCatalog.SUKISU_NOVA, ManagerCatalog.findById(" sukisu nova "))
        assertSame(ManagerCatalog.KERNELSU_NEXT, ManagerCatalog.findById("KernelSU-Next"))
        assertSame(ManagerCatalog.BAKASU, ManagerCatalog.findById("BakaSU"))
        assertSame(ManagerCatalog.FINASU, ManagerCatalog.findById("me.yuki.fina"))
        assertNull(ManagerCatalog.findById("SukiSU"))
        assertNull(ManagerCatalog.findById("unknown"))
        assertNull(ManagerCatalog.findById(" "))
        assertNull(ManagerCatalog.findById(null))
    }

    @Test fun cloudOnlyManagerClassificationValidatesPackageAndSigner() {
        val nova = ManagerCatalog.SUKISU_NOVA
        val signer = listOf(nova.builtinSignerSha256)
        val matched = classifyManagerPackage("com.sukisu.nova", "v3.0.0", 35000L, signer, nova)
        assertSame(nova, matched.spec)
        assertEquals(ManagerInstallStatus.MATCHED, matched.status)
        assertEquals(true, matched.signerTrusted)
        assertEquals("SukiSU Nova v3.0.0 (35000)", matched.installedDisplay)
        val pr = classifyManagerPackage("com.sukisu.nova.pr", "v3.0.0", 35000L, signer, nova)
        assertEquals(ManagerInstallStatus.PR_VARIANT, pr.status)
        val wrongSigner = classifyManagerPackage("com.sukisu.nova", "v3.0.0", 35000L, listOf(BUILTIN_MANAGER_SIGNER_SHA256), nova)
        assertEquals(ManagerInstallStatus.SIGNATURE_MISMATCH, wrongSigner.status)
        assertEquals(false, wrongSigner.signerTrusted)
        val missingSigner = classifyManagerPackage("com.sukisu.nova", "v3.0.0", 35000L, null, nova)
        assertEquals(ManagerInstallStatus.SIGNATURE_MISMATCH, missingSigner.status)
        assertNull(missingSigner.signerTrusted)
    }
}
