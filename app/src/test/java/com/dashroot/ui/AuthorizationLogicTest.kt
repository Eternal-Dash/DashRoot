package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorizationLogicTest {
    @Test fun realRootRequiresSuccessfulCommandAndUidZero() {
        assertTrue(isRootIdentity(0, "0\n"))
        assertFalse(isRootIdentity(1, "0\n"))
        assertFalse(isRootIdentity(0, "2000\n"))
        assertFalse(isRootIdentity(0, "permission denied"))
        assertFalse(isRootIdentity(0, "uid=0(root)"))
    }

    @Test fun managerSelectionDoesNotSilentlySwitchManagers() {
        assertEquals(listOf("com.sukisu.ultra", "com.sukisu.ultra.pr"), managerPackages("SukiSU"))
        assertEquals(listOf("me.weishu.kernelsu", "me.weishu.kernelsu.pr"), managerPackages("KernelSU"))
        assertTrue(managerPackages("unknown").isEmpty())
    }

    @Test fun explicitActivitiesUseUpstreamClassNamespacesForReleaseAndPr() {
        assertEquals(listOf(
            ManagerComponent("me.weishu.kernelsu", "me.weishu.kernelsu.ui.MainActivity"),
            ManagerComponent("me.weishu.kernelsu.pr", "me.weishu.kernelsu.ui.MainActivity")
        ), managerComponents("KernelSU"))
        assertEquals(listOf(
            ManagerComponent("com.sukisu.ultra", "com.sukisu.ultra.ui.MainActivity"),
            ManagerComponent("com.sukisu.ultra.pr", "com.sukisu.ultra.ui.MainActivity")
        ), managerComponents("SukiSU"))
        assertTrue(managerComponents("unknown").isEmpty())
    }

    @Test fun restoredProbeNeverRestartsWithoutUserConfirmation() {
        assertEquals("AUTHORIZE", restoredAuthorizationDialog("CHECKING"))
        assertEquals("AUTHORIZE", restoredAuthorizationDialog("WAITING_MANAGER"))
        assertEquals("AUTHORIZE", restoredAuthorizationDialog("FAILED"))
        assertEquals("EXIT_CONFIRM", restoredAuthorizationDialog("EXIT_CONFIRM"))
    }

    @Test fun novaPackagesAndComponentsResolveByNameIdAndSpec() {
        val nova = ManagerCatalog.SUKISU_NOVA
        val packages = listOf("com.sukisu.nova", "com.sukisu.nova.pr")
        val components = packages.map { ManagerComponent(it, "com.sukisu.nova.ui.MainActivity") }
        assertEquals(packages, managerPackages(nova))
        assertEquals(components, managerComponents(nova))
        for (name in listOf("SukiSU Nova", "sukisu-nova")) {
            assertEquals(packages, managerPackages(name))
            assertEquals(components, managerComponents(name))
        }
        assertEquals(managerPackages("KernelSU"), managerPackages())
        assertEquals(managerComponents("KernelSU"), managerComponents())
    }

    @Test fun launchAttemptsStopAfterFirstSuccessAndReportFailure() {
        val attempted = mutableListOf<String>()
        assertTrue(launchFirstCandidate(listOf("official", "pr", "extra")) { packageName ->
            attempted.add(packageName)
            packageName == "pr"
        })
        assertEquals(listOf("official", "pr"), attempted)
        assertFalse(launchFirstCandidate(listOf("official", "pr")) { false })
        assertFalse(launchFirstCandidate(emptyList<String>()) { true })
    }
}
