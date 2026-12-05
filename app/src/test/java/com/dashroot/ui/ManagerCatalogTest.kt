package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerCatalogTest {
    @Test fun kernelSuRemainsDefaultAndBothManagersAreEnabled() {
        val kernel = ManagerCatalog.KERNELSU
        val nova = ManagerCatalog.SUKISU_NOVA
        assertSame(kernel, ManagerCatalog.default)
        assertEquals(listOf(kernel, nova), ManagerCatalog.enabledSpecs)
        assertEquals(listOf(kernel, nova), ManagerCatalog.all)
        assertSame(kernel, ManagerCatalog.spec(ManagerKind.KERNELSU))
        assertEquals(ManagerKind.KERNELSU, kernel.kind)
        assertEquals("kernelsu", kernel.id)
        assertEquals("KernelSU", kernel.legacyKey)
        assertEquals("KernelSU", kernel.displayName)
        assertEquals("KernelSU PR", kernel.prDisplayName)
        assertEquals("me.weishu.kernelsu", kernel.officialPackage)
        assertEquals("me.weishu.kernelsu.pr", kernel.prPackage)
        assertEquals("me.weishu.kernelsu.ui.MainActivity", kernel.activityClass)
        assertEquals("3.3.1", kernel.builtinVersionName)
        assertEquals(32680L, kernel.builtinVersionCode)
        assertEquals("c371061b19d8c7d7d6133c6a9bafe198fa944e50c1b31c9d8daa8d7f1fc2d2d6", kernel.builtinSignerSha256)
        assertEquals("manager/kernelsu-32680.apk", kernel.builtinApkAsset)
        assertEquals("b4a059ace71de2fa65cc7f12b1c58d55fc23ab25e057ee4230ce779742abe450", kernel.builtinApkSha256)
        assertEquals(CliNaming.Fixed("libksud.so"), kernel.cliNaming)
        assertTrue(kernel.enabled)
        assertTrue(kernel.hasCompleteBuiltinApk)
        assertEquals(listOf("me.weishu.kernelsu", "me.weishu.kernelsu.pr"), kernel.candidatePackages)
        assertEquals(listOf(kernel.officialPackage), kernel.copy(prPackage = null).candidatePackages)
        assertEquals("SukiSU Nova", supportedManager("SukiSU Nova"))
        assertEquals("SukiSU Nova", supportedManager("sukisu-nova"))
        assertEquals("KernelSU", supportedManager("unknown"))
    }

    @Test fun novaHasCompleteBuiltinApkAndIsEnabled() {
        val nova = ManagerCatalog.SUKISU_NOVA
        assertSame(nova, ManagerCatalog.spec(ManagerKind.SUKISU_NOVA))
        assertEquals(ManagerKind.SUKISU_NOVA, nova.kind)
        assertEquals("sukisu-nova", nova.id)
        assertEquals("SukiSU Nova", nova.legacyKey)
        assertEquals("SukiSU Nova", nova.displayName)
        assertEquals("SukiSU PR", nova.prDisplayName)
        assertEquals("com.sukisu.nova", nova.officialPackage)
        assertEquals("com.sukisu.nova.pr", nova.prPackage)
        assertEquals("com.sukisu.nova.ui.MainActivity", nova.activityClass)
        assertEquals("3.0.0", nova.builtinVersionName)
        assertEquals(35000L, nova.builtinVersionCode)
        assertEquals("947ae944f3de4ed4c21a7e4f7953ecf351bfa2b36239da37a34111ad29993eef", nova.builtinSignerSha256)
        assertEquals("manager/sukisu-nova-35000.apk", nova.builtinApkAsset)
        assertEquals("1202adb835a64d8b3df703da7884a2966f8728c131cffb29fb5f48d31d81ac85", nova.builtinApkSha256)
        val naming = nova.cliNaming as CliNaming.Randomized
        assertEquals(setOf("libadbroot.so", "libkptools.so", "libkernelsu.so"), naming.excludedNames)
        assertEquals(2L * 1024L * 1024L, naming.minBytes)
        assertEquals("^lib[a-zA-Z0-9_]{4,32}\\.so$", naming.pattern.pattern)
        assertTrue(nova.enabled)
        assertTrue(nova.hasCompleteBuiltinApk)
        assertEquals(listOf("com.sukisu.nova", "com.sukisu.nova.pr"), nova.candidatePackages)
        assertTrue(ManagerInspection(ManagerInstallStatus.MISSING, spec = nova).canDirectInstallBuiltin)
        assertTrue(ManagerInspection(ManagerInstallStatus.VERSION_OLDER, spec = nova).canDirectInstallBuiltin)
        assertFalse(ManagerInspection(ManagerInstallStatus.VERSION_NEWER, spec = nova).canDirectInstallBuiltin)
        assertFalse(ManagerInspection(ManagerInstallStatus.SIGNATURE_MISMATCH, spec = nova).canDirectInstallBuiltin)
        assertEquals(KsudPolicy.INSTALLED_ONLY, KsuPatchWorker.defaultPolicyFor(nova))
        assertEquals(KsudPolicy.INSTALLED_THEN_BUNDLED, KsuPatchWorker.defaultPolicyFor(ManagerCatalog.KERNELSU))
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
        assertNull(ManagerCatalog.findById("SukiSU"))
        assertNull(ManagerCatalog.findById("unknown"))
        assertNull(ManagerCatalog.findById(" "))
        assertNull(ManagerCatalog.findById(null))
    }

    @Test fun novaClassificationUsesItsPackagesSignerAndVersionBaseline() {
        val nova = ManagerCatalog.SUKISU_NOVA
        val signer = listOf(nova.builtinSignerSha256)
        val matched = classifyManagerPackage("com.sukisu.nova", "v3.0.0", 35000L, signer, nova)
        assertSame(nova, matched.spec)
        assertEquals(ManagerInstallStatus.MATCHED, matched.status)
        assertEquals(true, matched.signerTrusted)
        assertEquals("SukiSU Nova v3.0.0 (35000)", matched.installedDisplay)
        val older = classifyManagerPackage("com.sukisu.nova", "v2.9.0", 34000L, signer, nova)
        assertEquals(ManagerInstallStatus.VERSION_OLDER, older.status)
        val newer = classifyManagerPackage("com.sukisu.nova", "v3.1.0", 36000L, signer, nova)
        assertEquals(ManagerInstallStatus.VERSION_NEWER, newer.status)
        val pr = classifyManagerPackage("com.sukisu.nova.pr", "v3.0.0", 35000L, signer, nova)
        assertEquals(ManagerInstallStatus.PR_VARIANT, pr.status)
        assertEquals("SukiSU PR v3.0.0 (35000)", pr.installedDisplay)
        val wrongSigner = classifyManagerPackage("com.sukisu.nova", "v3.0.0", 35000L, listOf(BUILTIN_MANAGER_SIGNER_SHA256), nova)
        assertEquals(ManagerInstallStatus.SIGNATURE_MISMATCH, wrongSigner.status)
        assertEquals(false, wrongSigner.signerTrusted)
        val missingSigner = classifyManagerPackage("com.sukisu.nova", "v3.0.0", 35000L, null, nova)
        assertEquals(ManagerInstallStatus.SIGNATURE_MISMATCH, missingSigner.status)
        assertNull(missingSigner.signerTrusted)
    }
}
