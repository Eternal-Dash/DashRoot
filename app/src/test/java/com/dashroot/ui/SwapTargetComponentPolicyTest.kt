package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapTargetComponentPolicyTest {

    @Test
    fun `builtin KernelSU fast path triggers when offline or cloud version is not newer`() {
        assertTrue(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.KERNELSU, null))
        assertTrue(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.KERNELSU, 32767L))
        assertTrue(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.KERNELSU, 32700L))
        assertFalse(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.KERNELSU, 32800L))

        // 云端专属管理器永远不走内置快路径
        assertFalse(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.SUKISU_NOVA, null))
        assertFalse(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.KERNELSU_NEXT, null))
        assertFalse(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.BAKASU, null))
        assertFalse(SwapTargetComponentPolicy.shouldUseBuiltin(ManagerCatalog.FINASU, null))
    }

    @Test
    fun `switching back to builtin KernelSU succeeds without external lkm or ksuinit files`() {
        val err = SwapTargetComponentPolicy.validateComponents(
            spec = ManagerCatalog.KERNELSU,
            kmi = "android15-6.6",
            usedBuiltinKsud = true,
            ksudReady = true,
            lkmReady = false,
            ksuinitReady = false,
        )
        assertNull(err)

        val args = SwapTargetComponentPolicy.buildPatchArgs(
            ksudPath = "/data/app/libksud.so",
            srcPath = "/sdcard/TempFiles/SwapFile/Outdated/init_boot.img",
            outDirPath = "/sdcard/TempFiles/SwapFile/.staging",
            kmi = "android15-6.6",
            lkmPath = null,
            ksuinitPath = null,
            needsRemoteInit = true,
        )
        assertTrue(args.contains("--kmi"))
        assertTrue(args.contains("android15-6.6"))
        assertFalse(args.contains("-m"))
        assertFalse(args.contains("-i"))
    }

    @Test
    fun `cloud releases still enforce remote lkm and ksuinit integrity per manager spec`() {
        // 云端新版 KernelSU / SukiSU Nova / FinaSU 需 ksuinit + LKM
        assertNotNull(
            SwapTargetComponentPolicy.validateComponents(
                spec = ManagerCatalog.KERNELSU,
                kmi = "android15-6.6",
                usedBuiltinKsud = false,
                ksudReady = true,
                lkmReady = true,
                ksuinitReady = false,
            ),
        )
        assertNull(
            SwapTargetComponentPolicy.validateComponents(
                spec = ManagerCatalog.SUKISU_NOVA,
                kmi = "android15-6.6",
                usedBuiltinKsud = false,
                ksudReady = true,
                lkmReady = true,
                ksuinitReady = true,
            ),
        )
        // KernelSU-Next 需 LKM 但无需外部 ksuinit
        assertNull(
            SwapTargetComponentPolicy.validateComponents(
                spec = ManagerCatalog.KERNELSU_NEXT,
                kmi = "android15-6.6",
                usedBuiltinKsud = false,
                ksudReady = true,
                lkmReady = true,
                ksuinitReady = false,
            ),
        )
        assertNotNull(
            SwapTargetComponentPolicy.validateComponents(
                spec = ManagerCatalog.KERNELSU_NEXT,
                kmi = "android15-6.6",
                usedBuiltinKsud = false,
                ksudReady = true,
                lkmReady = false,
                ksuinitReady = false,
            ),
        )
        // BakaSU 单包内置全系 LKM，无需外部 LKM / ksuinit
        assertNull(
            SwapTargetComponentPolicy.validateComponents(
                spec = ManagerCatalog.BAKASU,
                kmi = "android15-6.6",
                usedBuiltinKsud = false,
                ksudReady = true,
                lkmReady = false,
                ksuinitReady = false,
            ),
        )
    }

    @Test
    fun `buildPatchArgs passes -m and -i only when explicit components are complete`() {
        val explicitArgs = SwapTargetComponentPolicy.buildPatchArgs(
            ksudPath = "/files/ksud",
            srcPath = "/outdated/init_boot.img",
            outDirPath = "/staging",
            kmi = "android15-6.6",
            lkmPath = "/files/lkm.ko",
            ksuinitPath = "/files/ksuinit",
            needsRemoteInit = true,
        )
        assertEquals(
            listOf(
                "/files/ksud", "boot-patch",
                "-b", "/outdated/init_boot.img",
                "-o", "/staging",
                "--partition", "init_boot",
                "-m", "/files/lkm.ko",
                "-i", "/files/ksuinit",
            ),
            explicitArgs,
        )

        val partialArgs = SwapTargetComponentPolicy.buildPatchArgs(
            ksudPath = "/files/ksud",
            srcPath = "/outdated/init_boot.img",
            outDirPath = "/staging",
            kmi = "android15-6.6",
            lkmPath = "/files/lkm.ko",
            ksuinitPath = null,
            needsRemoteInit = true,
        )
        assertTrue(partialArgs.contains("--kmi"))
        assertFalse(partialArgs.contains("-m"))
    }
}
