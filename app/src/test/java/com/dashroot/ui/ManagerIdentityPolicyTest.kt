package com.dashroot.ui

import com.dashroot.ui.MoreAccessPolicy.RootIdentityProbe
import org.junit.Assert.*
import org.junit.Test

class ManagerIdentityPolicyTest {
    private val granted = RootIdentityProbe(ContinuityRootState.GRANTED)
    private val ksu = installed(ManagerCatalog.KERNELSU, 32767L, "3.3.2")
    private val nova = installed(ManagerCatalog.SUKISU_NOVA, 35000L, "3.0.0")

    private fun installed(spec: ManagerSpec, code: Long, version: String) = ManagerInspection(
        ManagerInstallStatus.MATCHED, spec.officialPackage, version, code, true, spec,
    )

    private fun snapshot(
        probe: RootIdentityProbe,
        vararg present: ManagerInspection,
        hashes: Set<ManagerKind> = emptySet(),
    ): MoreAccessSnapshot {
        val all = ManagerCatalog.enabledSpecs.associate { spec ->
            spec.kind to (present.singleOrNull { it.spec.kind == spec.kind }
                ?: ManagerInspection(ManagerInstallStatus.MISSING, spec = spec))
        }
        return MoreAccessSnapshot(
            rootState = probe.probe,
            inspectionsByKind = all,
            automatic = ManagerIdentityPolicy.detect(all.values, probe) { hashes },
            suVersionCode = probe.suVersionCode,
        )
    }

    @Test fun uninstalledRunningBranchNeverBorrowsTheOnlyRemainingPackage() {
        for (probe in listOf(
            granted.copy(suVersionText = "SukiSU Nova v3.0.0"),
            granted.copy(runtimeHint = "com.sukisu.nova.pr"),
            granted.copy(versionLine = "sukisu 3.0.0"),
        )) {
            val result = snapshot(probe, ksu, hashes = setOf(ManagerKind.KERNELSU))
            assertEquals(ManagerKind.SUKISU_NOVA, result.detectedKind)
            assertEquals(ManagerInstallStatus.MISSING, result.installedInspection?.status)
            assertEquals(DetectionSource.RUNTIME_SIGNATURE, result.detectionSource)
            assertTrue(result.activeKindConfirmed)
            assertFalse(result.identityVerified)
            assertNull(MoreAccessPolicy.matchActiveCandidate(listOf(ksu), probe))
        }
    }

    @Test fun everyCatalogPackageIsRecognizableWithoutAnyInstalledApk() {
        ManagerCatalog.enabledSpecs.forEach { spec ->
            spec.candidatePackages.forEach { pkg ->
                val result = snapshot(granted.copy(runtimeHint = "manager=$pkg"))
                assertEquals(pkg, spec.kind, result.detectedKind)
                assertEquals(ManagerInstallStatus.MISSING, result.installedInspection?.status)
            }
        }
    }

    @Test fun distinguishesOverlappingBranchNamesAndGenericHelp() {
        for ((text, kind) in listOf(
            "ReSukiSU 1.0" to ManagerKind.BAKASU,
            "KernelSU-Next" to ManagerKind.KERNELSU_NEXT,
            "ksud_next" to ManagerKind.KERNELSU_NEXT,
            "FinaSU" to ManagerKind.FINASU,
            "SukiSU-Nova" to ManagerKind.SUKISU_NOVA,
        )) assertEquals(text, kind, snapshot(granted.copy(versionLine = text)).detectedKind)
        assertNull(snapshot(granted.copy(helpLine = "ksud boot-patch next option"), ksu, nova).detectedKind)
    }

    @Test fun exactBuiltinCodeSurvivesUninstall() {
        val result = snapshot(granted.copy(suVersionCode = 32767L), nova)
        assertEquals(ManagerKind.KERNELSU, result.detectedKind)
        assertEquals(DetectionSource.KERNEL_VERSION_CODE, result.detectionSource)
        assertEquals(ManagerInstallStatus.MISSING, result.installedInspection?.status)
    }

    @Test fun explicitBranchConflictingWithCodeIsNeverAssignedToTheInstalledManager() {
        val result = snapshot(granted.copy(suVersionCode = 32767L, runtimeHint = "FinaSU"), ksu)
        assertNull(result.detectedKind)
        assertFalse(result.activeKindConfirmed)
        assertEquals(DetectionSource.AMBIGUOUS_UNCONFIRMED, result.detectionSource)
    }

    @Test fun conflictingBranchesAndDuplicateCodesRequireConfirmation() {
        assertNull(snapshot(granted.copy(suVersionText = "SukiSU", versionLine = "BakaSU"), nova).detectedKind)
        assertNull(snapshot(granted.copy(suVersionCode = 32767L), nova.copy(installedVersionCode = 32767L)).detectedKind)
    }

    @Test fun unmatchedCodeRejectsStaleHashVersionAndSinglePackage() {
        val result = snapshot(granted.copy(suVersionCode = 45100L, versionLine = "ksud 3.3.2"),
            ksu, hashes = setOf(ManagerKind.KERNELSU))
        assertNull(result.detectedKind)
        assertNull(result.installedInspection)
    }

    @Test fun multipleInstalledWithoutEvidenceNeverDependOnCatalogOrder() {
        for (list in listOf(listOf(ksu, nova), listOf(nova, ksu))) {
            val result = ManagerIdentityPolicy.detect(list, granted.copy(versionLine = "ksud generic"))
            assertNull(result.kind)
            assertFalse(result.confirmed)
        }
    }

    @Test fun singlePackageIsWeakAndNeverConfirmsActiveKind() {
        val result = snapshot(granted, ksu)
        assertEquals(ManagerKind.KERNELSU, result.detectedKind)
        assertEquals(DetectionSource.SINGLE_INSTALLED_WEAK, result.detectionSource)
        assertFalse(result.activeKindConfirmed)
        assertFalse(result.identityVerified)
    }

    @Test fun hiddenOrUntrustedPackageDoesNotProvideSinglePackageEvidence() {
        val hidden = ManagerInspection(ManagerInstallStatus.QUERY_RESTRICTED, spec = nova.spec)
        assertNull(snapshot(granted, hidden, ksu).detectedKind)
        assertNull(snapshot(granted, nova.copy(signerTrusted = false)).detectedKind)
        assertNull(snapshot(granted.copy(suVersionText = "MagiskSU"), ksu).detectedKind)
        assertEquals(ManagerInstallStatus.QUERY_RESTRICTED,
            snapshot(granted.copy(runtimeHint = "SukiSU"), hidden, ksu).installedInspection?.status)
    }

    @Test fun hashMustBeUniqueAndIsNotNeededAfterStrongEvidence() {
        val result = snapshot(granted, ksu, nova, hashes = setOf(ManagerKind.SUKISU_NOVA))
        assertEquals(DetectionSource.KSUD_HASH, result.detectionSource)
        assertTrue(result.identityVerified)
        assertNull(snapshot(granted, nova, ksu, hashes = setOf(ManagerKind.KERNELSU, ManagerKind.SUKISU_NOVA)).detectedKind)
        ManagerIdentityPolicy.detect(listOf(ksu), granted.copy(suVersionCode = 32767L)) { error("unexpected lookup") }
    }

    @Test fun versionNamesAreWeakAndCollisionsAreNotResolvedByOrder() {
        val probe = granted.copy(versionLine = "ksud v3.0.0")
        val result = snapshot(probe, ksu, nova)
        assertEquals(DetectionSource.VERSION_NAME, result.detectionSource)
        assertFalse(result.activeKindConfirmed)
        assertNull(snapshot(probe, ksu.copy(installedVersionName = "3.0.0"), nova).detectedKind)
    }

    @Test fun numericManagerHintRecognizesMatchingPackageAndVetoesMismatch() {
        val probe = MoreAccessPolicy.parseTaggedProbeOutput(0, listOf("UID=0", "HINT=manager_uid: 10501"))
        assertEquals(10501, probe.managerUid)
        // 内核明确返回管理器 UID 对应 SukiSU Nova，但手机上仅安装了 KernelSU：识别为已卸载的 SukiSU Nova，绝不张冠李戴成 KernelSU
        val uninstalled = snapshot(probe.copy(uidPackages = setOf(nova.spec.officialPackage)), ksu)
        assertEquals(ManagerKind.SUKISU_NOVA, uninstalled.detectedKind)
        assertEquals(ManagerInstallStatus.MISSING, uninstalled.installedInspection?.status)
        // 内核返回管理器 UID 对应已安装的 KernelSU：直接正向确认为 RUNTIME_SIGNATURE
        val matched = snapshot(probe.copy(uidPackages = setOf(ksu.spec.officialPackage)), ksu)
        assertEquals(ManagerKind.KERNELSU, matched.detectedKind)
        assertTrue(matched.activeKindConfirmed)
    }

    @Test fun manualSelectionWorksForMissingBranchAndClearingRestoresAutomaticInference() {
        val automatic = snapshot(granted, ksu)
        val manual = automatic.copy(manualKind = ManagerKind.FINASU)
        assertEquals(DetectionSource.MANUAL_OVERRIDE, manual.detectionSource)
        assertEquals(ManagerKind.FINASU, manual.installedInspection?.spec?.kind)
        assertEquals(ManagerInstallStatus.MISSING, manual.installedInspection?.status)
        assertTrue(manual.activeKindConfirmed)
        assertTrue(manual.allowed)
        assertFalse(manual.identityVerified)
        assertEquals(automatic, manual.copy(manualKind = null))
    }

    @Test fun manualSelectionCannotGrantRootOrConvertAnUnconfirmedGuessIntoWriteAuthority() {
        val result = snapshot(granted, ksu, nova).copy(manualKind = ManagerKind.KERNELSU)
        assertTrue(result.allowed)
        assertFalse(result.identityVerified)
        for (state in ContinuityRootState.entries.filterNot { it == ContinuityRootState.GRANTED }) {
            val denied = result.copy(rootState = state)
            assertNull(denied.detectedKind)
            assertFalse(denied.allowed)
        }
    }

    @Test fun duplicateUidOrFailedExitCannotClaimRoot() {
        val duplicate = MoreAccessPolicy.parseTaggedProbeOutput(0, listOf("UID=2000", "UID=0"))
        assertEquals(ContinuityRootState.CHECK_FAILED, duplicate.probe)
        val denied = MoreAccessPolicy.parseTaggedProbeOutput(1, listOf("UID=0", "HINT=SukiSU"))
        assertEquals(ContinuityRootState.USER_DENIED, denied.probe)
        assertNull(snapshot(denied, ksu).detectedKind)
    }

    @Test fun conflictingManagerUidRecognizesTrueBranchAndRejectsStaleHashOrVersion() {
        val probe = granted.copy(managerUid = 10501, uidPackages = setOf(nova.spec.officialPackage))
        assertEquals(ManagerKind.SUKISU_NOVA, snapshot(probe, nova, ksu, hashes = setOf(ManagerKind.KERNELSU)).detectedKind)
        assertEquals(ManagerKind.SUKISU_NOVA, snapshot(probe.copy(versionLine = "ksud 3.3.2"), nova, ksu).detectedKind)
    }

    @Test fun missingBaselineIsNotKeptIndefinitelyAfterReboot() {
        val saved = ManagerIdentityOverride(ManagerKind.FINASU, null, 18)
        assertFalse(saved.isStale(32767L, 18))
        assertFalse(saved.isStale(null, 19))
        assertTrue(saved.isStale(32767L, 19))
    }

    @Test fun overrideExpiresWhenBootAndVersionChange() {
        val saved = ManagerIdentityOverride(ManagerKind.FINASU, 33457L, 18)
        assertFalse(saved.isStale(32767L, 18))
        assertFalse(saved.isStale(33457L, 19))
        assertFalse(saved.isStale(null, 19))
        assertTrue(saved.isStale(32767L, 19))
        assertTrue(saved.isStale(32767L, -1))
        assertTrue(saved.isStale(33457L, 1))
    }
}
