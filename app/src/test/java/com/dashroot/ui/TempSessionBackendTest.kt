package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class TempSessionBackendTest {

    @Test
    fun resolveRoutesGhostLockWhenPresetMatchedAndExtForA17Kernel() {
        val ghostLock = TempSessionBackendRegistry.resolveForKernel(
            uname = "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
            hasGhostLockPreset = true,
        )
        assertEquals(TempSessionBackendKind.GHOSTLOCK, ghostLock?.kind)

        val ext = TempSessionBackendRegistry.resolveForKernel(
            uname = "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k",
            hasGhostLockPreset = false,
        )
        assertEquals(TempSessionBackendKind.TB322_EXT, ext?.kind)
        assertEquals("libtb322root.so", ext?.libraryName)
        assertEquals("98260", ext?.shortCode)
        assertEquals("e390e1511cc94cef44977856a1a79064b19baf760c34830005c992b29ce427e4", ext?.expectedSha256)
        assertEquals(150_000L, ext?.deadlineMs)

        val unknown = TempSessionBackendRegistry.resolveForKernel(
            uname = "6.6.999-android17-0-gdeadbeef-4k",
            hasGhostLockPreset = false,
        )
        assertNull(unknown)
    }

    @Test
    fun verifyBinaryIntegrityReportsMissingReadyAndShaMismatch() {
        val dir = Files.createTempDirectory("backend-check-").toFile()
        try {
            val missingFile = File(dir, "libtb322root.so")
            val missing = TempSessionBackendRegistry.verifyBinaryIntegrity(
                runnerFile = missingFile,
                spec = TempSessionBackendRegistry.TB322_EXT,
            )
            assertTrue(missing is BinaryCheckResult.Missing)
            assertEquals("libtb322root.so", (missing as BinaryCheckResult.Missing).libraryName)

            val payload = "dashroot-placeholder-binary".toByteArray()
            missingFile.writeBytes(payload)
            val expectedSha = MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }

            val unpinnedSpec = TempSessionBackendRegistry.TB322_EXT.copy(expectedSha256 = "")
            val readyNoPin = TempSessionBackendRegistry.verifyBinaryIntegrity(
                runnerFile = missingFile,
                spec = unpinnedSpec,
            )
            assertTrue(readyNoPin is BinaryCheckResult.Ready)
            assertEquals(expectedSha, (readyNoPin as BinaryCheckResult.Ready).sha256)

            val pinnedSpec = TempSessionBackendRegistry.TB322_EXT.copy(expectedSha256 = expectedSha)
            val readyPinned = TempSessionBackendRegistry.verifyBinaryIntegrity(
                runnerFile = missingFile,
                spec = pinnedSpec,
            )
            assertTrue(readyPinned is BinaryCheckResult.Ready)

            val wrongSpec = TempSessionBackendRegistry.TB322_EXT.copy(
                expectedSha256 = "0".repeat(64),
            )
            val mismatch = TempSessionBackendRegistry.verifyBinaryIntegrity(
                runnerFile = missingFile,
                spec = wrongSpec,
            )
            assertTrue(mismatch is BinaryCheckResult.ShaMismatch)
            assertEquals(expectedSha, (mismatch as BinaryCheckResult.ShaMismatch).actual)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun buildInvocationPreservesGhostLockAndBuildsTb322V2Contract() {
        val home = File("/data/user/0/com.eternal.root/files")
        val log = File(home, "sess-1.log")
        val ksud = File("/data/app/ksu/lib/arm64/libksud.so")
        val profile = File(home, "profile.bin")

        val ghostInv = TempSessionBackendRegistry.buildInvocation(
            spec = TempSessionBackendRegistry.GHOSTLOCK,
            runner = File("/data/app/dash/lib/arm64/libghostlock.so"),
            home = home,
            sessionLog = log,
            ksud = ksud,
            profileBin = profile,
            managerSpec = ManagerCatalog.KERNELSU,
        )
        assertEquals(
            listOf(
                File("/data/app/dash/lib/arm64/libghostlock.so").absolutePath,
                "--load-prebuilt-profile",
                profile.absolutePath,
            ),
            ghostInv.command,
        )
        assertTrue(ghostInv.environment.none { it.startsWith("DASHROOT_MANAGER_KIND=") })
        assertTrue(ghostInv.environment.contains("GHOSTLOCK_KSUD=${ksud.absolutePath}"))

        val ksuExtInv = TempSessionBackendRegistry.buildInvocation(
            spec = TempSessionBackendRegistry.TB322_EXT,
            runner = File("/data/app/dash/lib/arm64/libtb322root.so"),
            home = home,
            sessionLog = log,
            ksud = ksud,
            profileBin = null,
            managerSpec = ManagerCatalog.KERNELSU,
        )
        assertTrue(ksuExtInv.command.contains("--load-ksu"))
        assertTrue(ksuExtInv.command.contains("--ksud"))
        assertTrue(ksuExtInv.command.contains(ksud.absolutePath))
        assertTrue(ksuExtInv.command.contains("--package-name"))
        assertTrue(ksuExtInv.command.contains("me.weishu.kernelsu"))
        assertTrue(ksuExtInv.environment.contains("TB322_MANAGER=ksu"))
        assertTrue(ksuExtInv.environment.contains("TB322_KSU_LOG=${log.absolutePath}"))
        assertTrue(ksuExtInv.environment.none { it.startsWith("TB322_PROFILE=") })

        val extProfile = File(home, "ext-profile.bin")
        val novaExtInv = TempSessionBackendRegistry.buildInvocation(
            spec = TempSessionBackendRegistry.TB322_EXT,
            runner = File("/data/app/dash/lib/arm64/libtb322root.so"),
            home = home,
            sessionLog = log,
            ksud = ksud,
            profileBin = extProfile,
            managerSpec = ManagerCatalog.SUKISU_NOVA,
        )
        assertTrue(novaExtInv.command.contains("--load-nova"))
        assertTrue(novaExtInv.command.contains("com.sukisu.nova"))
        assertTrue(novaExtInv.environment.contains("TB322_MANAGER=nova"))
        assertTrue(novaExtInv.environment.contains("TB322_PROFILE=${extProfile.absolutePath}"))
        assertTrue(novaExtInv.environment.contains("DASHROOT_MANAGER_KIND=sukisu-nova"))
    }

    @Test
    fun extProgressAdvancesMonotonicallyAcrossTelemetryMilestones() {
        val lines = listOf(
            "child uid = 0",
            "module loaded",
            "KernelSU ready",
        )
        var progress = 0f
        for (line in lines) {
            val next = TempSessionBackendRegistry.progressOf(
                kind = TempSessionBackendKind.TB322_EXT,
                line = line,
                current = progress,
            )
            assertTrue("progress should increase on '$line': $progress -> $next", next > progress)
            progress = next
        }
        assertEquals(0.95f, progress, 0.0001f)
    }

    @Test
    fun extFailureClassificationAndRetryPolicyEnforceTimeoutAndRetryRules() {
        assertEquals(
            RetryAction.RETRY,
            TempSessionBackendRegistry.nextRetry(TempSessionBackendKind.TB322_EXT, SessionFailure.CLEAN_MISS, attemptsDone = 1),
        )
        assertEquals(
            RetryAction.STOP_AND_REQUIRE_REBOOT,
            TempSessionBackendRegistry.nextRetry(TempSessionBackendKind.TB322_EXT, SessionFailure.CLEAN_MISS, attemptsDone = 2),
        )

        val timeout = TempSessionBackendRegistry.classifyFailure(
            kind = TempSessionBackendKind.TB322_EXT,
            transcript = "running\n",
            scriptLog = "",
            exit = TempSessionEvaluator.TIMEOUT_EXIT,
            timedOut = true,
            stopRequested = false,
        )
        assertEquals(SessionFailure.TIMEOUT, timeout)
        assertEquals(
            RetryAction.STOP_AND_REQUIRE_REBOOT,
            TempSessionBackendRegistry.nextRetry(TempSessionBackendKind.TB322_EXT, timeout, attemptsDone = 1),
        )

        assertEquals(
            RetryAction.RETRY,
            TempSessionBackendRegistry.nextRetry(TempSessionBackendKind.GHOSTLOCK, SessionFailure.TIMEOUT, attemptsDone = 1),
        )
        assertEquals(
            RetryAction.STOP,
            TempSessionBackendRegistry.nextRetry(TempSessionBackendKind.GHOSTLOCK, SessionFailure.TIMEOUT, attemptsDone = 2),
        )
    }

    @Test
    fun settingsOverrideAndExtProfileManifestResolutionWorkEndToEnd() {
        val manifest = """
            {
              "backendId": "tb322-ext",
              "profiles": [
                {
                  "file": "tb322_a17.bin",
                  "displayName": "TB322 A17 Test",
                  "kernelRelease": "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k",
                  "deviceModel": "TB322FC"
                }
              ]
            }
        """.trimIndent()
        val parsed = SessionProfileCatalog.parseExtManifest(manifest, "ext_profiles/tb322-ext")
        assertEquals(1, parsed.size)
        assertEquals("ext:tb322-ext/tb322_a17.bin", parsed.first().id)

        val dir = Files.createTempDirectory("ext-profiles-").toFile()
        try {
            File(dir, "custom_device.profile").writeText("demo=1")
            val scanned = SessionProfileCatalog.scanExternalDirectory(dir)
            assertEquals(1, scanned.size)
            assertEquals("external:custom_device.profile", scanned.first().id)

            val allProfiles = parsed + scanned
            val backends = listOf(
                DiscoveredBackend(TempSessionBackendRegistry.GHOSTLOCK, true, "aaa", true),
                DiscoveredBackend(TempSessionBackendRegistry.TB322_EXT, true, "bbb", true),
            )
            // 自动匹配 A17 内核 → 命中 TB322_EXT 与清单中的 profile
            val autoPlan = SessionProfileCatalog.resolvePlan(
                uname = "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k",
                backends = backends,
                profiles = allProfiles,
                override = SessionBackendOverride(),
            )
            assertEquals("libtb322root.so", autoPlan.backend?.libraryName)
            assertEquals("ext:tb322-ext/tb322_a17.bin", autoPlan.profile?.id)

            // 设置页手动强选 .so 与外置 profile
            val forcedPlan = SessionProfileCatalog.resolvePlan(
                uname = "6.6.999-custom-port",
                backends = backends,
                profiles = allProfiles,
                override = SessionBackendOverride(
                    forcedBackendLibrary = "libtb322root.so",
                    forcedProfileId = "external:custom_device.profile",
                ),
            )
            assertTrue(forcedPlan.backendForced)
            assertTrue(forcedPlan.profileForced)
            assertEquals("libtb322root.so", forcedPlan.backend?.libraryName)
            assertEquals("external:custom_device.profile", forcedPlan.profile?.id)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun deadlineLabelAndPacingMatchBackendConfiguration() {
        assertEquals("2 分钟", TempSessionBackendRegistry.formatDeadlineLabel(120_000L))
        assertEquals("150 秒", TempSessionBackendRegistry.formatDeadlineLabel(150_000L))
        assertEquals(20_000L, TempSessionBackendRegistry.pacingMillisOf(TempSessionBackendKind.GHOSTLOCK))
        assertEquals(45_000L, TempSessionBackendRegistry.pacingMillisOf(TempSessionBackendKind.TB322_EXT))
        val eval = TempSessionEvaluator.evaluate(
            transcript = "running\n",
            scriptLog = "",
            exit = TempSessionEvaluator.TIMEOUT_EXIT,
            stopRequested = false,
            deadlineLabel = TempSessionBackendRegistry.formatDeadlineLabel(150_000L),
        )
        assertTrue(eval.message.contains("150 秒"))
    }

    @Test
    fun securityPatchCutoffSelects98260AndInsertsShizukuStep() {
        assertTrue(TempSessionBackendRegistry.isSecurityPatchAtLeastCutoff("2026-11-05"))
        assertTrue(TempSessionBackendRegistry.isSecurityPatchAtLeastCutoff("2026-12-01"))
        assertTrue(TempSessionBackendRegistry.isSecurityPatchAtLeastCutoff("2027-01-05"))
        assertTrue(!TempSessionBackendRegistry.isSecurityPatchAtLeastCutoff("2026-11-04"))
        assertTrue(!TempSessionBackendRegistry.isSecurityPatchAtLeastCutoff("2026-06-05"))
        assertTrue(!TempSessionBackendRegistry.isSecurityPatchAtLeastCutoff(null))

        val backends = listOf(
            DiscoveredBackend(TempSessionBackendRegistry.GHOSTLOCK, true, "aaa", true),
            DiscoveredBackend(TempSessionBackendRegistry.TB322_EXT, true, "bbb", true),
        )
        val ghostProfile = ProfileEntry(
            id = "ghostlock:gki_6.6.118.bin",
            displayName = "gki_6.6.118",
            source = ProfileSourceKind.BUNDLED_GHOSTLOCK,
            assetOrPath = "profiles/gki_6.6.118_ab14943902.bin",
            backendHint = TempSessionBackendKind.GHOSTLOCK,
            kernelRelease = "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
        )
        val newPlan = SessionProfileCatalog.resolvePlan(
            uname = "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k",
            backends = backends,
            profiles = listOf(ghostProfile),
            override = SessionBackendOverride(),
            securityPatch = "2026-11-05",
        )
        assertEquals("98260", newPlan.planCode)
        assertTrue(newPlan.requiresWirelessAdb)

        val oldPlan = SessionProfileCatalog.resolvePlan(
            uname = "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
            backends = backends,
            profiles = listOf(ghostProfile),
            override = SessionBackendOverride(),
            securityPatch = "2026-06-05",
        )
        assertEquals("43499", oldPlan.planCode)
        assertTrue(!oldPlan.requiresWirelessAdb)

        val stepsNoShizuku = journeySteps(Flow.RUN1, singleStage = false, kpmEnabled = false, needsShizuku = false)
        assertTrue(JourneyStep.SHIZUKU_ACTIVATE !in stepsNoShizuku)

        val stepsWithShizuku = journeySteps(Flow.RUN1, singleStage = false, kpmEnabled = false, needsShizuku = true)
        assertEquals(JourneyStep.DEVICE, stepsWithShizuku[0])
        assertEquals(JourneyStep.SHIZUKU_ACTIVATE, stepsWithShizuku[1])
        assertEquals(JourneyStep.PREPARATION, stepsWithShizuku[2])

        val stage2WithShizuku = journeySteps(Flow.RUN2, singleStage = false, kpmEnabled = false, needsShizuku = true)
        assertEquals(JourneyStep.SHIZUKU_ACTIVATE, stage2WithShizuku[0])
        assertEquals(JourneyStep.PREPARATION, stage2WithShizuku[1])
    }

    @Test
    fun pureKotlinSelfSignedX509CertVerifiesWithOwnPublicKey() {
        val kp = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = SelfSignedX509Der.generate(
            kp.private as java.security.interfaces.RSAPrivateKey,
            kp.public as java.security.interfaces.RSAPublicKey,
            "DashRoot",
        )
        cert.verify(kp.public)
        assertTrue(cert.subjectX500Principal.name.contains("CN=DashRoot"))
    }

    private fun makeFakeC982Blob(release: String): ByteArray {
        val blob = ByteArray(C982ProfileBin.EXACT_SIZE)
        blob[0] = 'C'.code.toByte()
        blob[1] = '9'.code.toByte()
        blob[2] = '8'.code.toByte()
        blob[3] = '2'.code.toByte()
        blob[4] = 4
        blob[5] = 0
        val relBytes = release.toByteArray(Charsets.US_ASCII)
        relBytes.copyInto(blob, destinationOffset = 88, startIndex = 0, endIndex = minOf(relBytes.size, 127))
        return blob
    }

    @Test
    fun c982ProfileBinParsesReleaseAndRejectsInvalidBlob() {
        val rel = "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k"
        val valid = makeFakeC982Blob(rel)
        assertTrue(C982ProfileBin.isValidHeader(valid))
        assertEquals(rel, C982ProfileBin.releaseOf(valid))

        assertTrue(!C982ProfileBin.isValidHeader(ByteArray(307)))
        val badVer = valid.copyOf().also { it[4] = 3 }
        assertTrue(!C982ProfileBin.isValidHeader(badVer))
        assertEquals("", C982ProfileBin.releaseOf(badVer))
    }

    @Test
    fun threeLineRoutingSeparatesStock43499Stock98260AndPortedRe98260() {
        val backends = listOf(
            DiscoveredBackend(TempSessionBackendRegistry.GHOSTLOCK, true, "aaa", true),
            DiscoveredBackend(TempSessionBackendRegistry.TB322_EXT, true, "bbb", true),
            DiscoveredBackend(TempSessionBackendRegistry.RE98260, true, "ccc", true),
        )
        val k6689 = "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k"
        val k66139 = "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k"
        val ghost6689 = ProfileEntry(
            id = "ghostlock:gki_6.6.89.bin",
            displayName = "gki_6.6.89",
            source = ProfileSourceKind.BUNDLED_GHOSTLOCK,
            assetOrPath = "profiles/gki_6.6.89_ab13680582.bin",
            backendHint = TempSessionBackendKind.GHOSTLOCK,
            kernelRelease = k6689,
        )
        val re6689 = ProfileEntry(
            id = "ext:Re98260/kernel-6.6.89-ab13680582.c982",
            displayName = "Re98260 · 6.6.89",
            source = ProfileSourceKind.BUNDLED_EXT,
            assetOrPath = "ext_profiles/Re98260/kernel-6.6.89-ab13680582.c982",
            backendHint = TempSessionBackendKind.RE98260,
            kernelRelease = k6689,
            kallsymsAssetOrPath = "ext_profiles/Re98260/kallsyms-6.6.89-ab13680582.txt",
        )
        val allProfiles = listOf(ghost6689, re6689)

        // 线 1：原厂 A15/A16 → 仍走 43499（不被 Re98260 抢占）
        val stockA16 = SessionProfileCatalog.resolvePlan(
            uname = k6689,
            backends = backends,
            profiles = allProfiles,
            override = SessionBackendOverride(),
            securityPatch = "2026-06-05",
            isPortedRom = false,
        )
        assertEquals("43499", stockA16.planCode)
        assertEquals("libghostlock.so", stockA16.backend?.libraryName)
        assertTrue(!stockA16.requiresWirelessAdb)

        // 线 2：原厂 A17 → 仍走 98260（libtb322root.so）
        val stockA17 = SessionProfileCatalog.resolvePlan(
            uname = k66139,
            backends = backends,
            profiles = allProfiles,
            override = SessionBackendOverride(),
            securityPatch = "2026-11-05",
            isPortedRom = false,
        )
        assertEquals("98260", stockA17.planCode)
        assertEquals("libtb322root.so", stockA17.backend?.libraryName)
        assertTrue(stockA17.requiresWirelessAdb)

        // 线 3：第三方移植 ROM（命中 6.6.89 外置 profile）→ 走 Re98260（libtb322ext.so）
        val portedC16 = SessionProfileCatalog.resolvePlan(
            uname = k6689,
            backends = backends,
            profiles = allProfiles,
            override = SessionBackendOverride(),
            securityPatch = "2026-10-01",
            isPortedRom = true,
        )
        assertEquals("Re98260", portedC16.planCode)
        assertEquals("libtb322ext.so", portedC16.backend?.libraryName)
        assertEquals(re6689.id, portedC16.profile?.id)
        assertTrue(portedC16.requiresWirelessAdb)

        // 线 3 未命中内核的移植 ROM（如刚刷的澎湃 OS 4 尚未提 profile）→ 返回 null，不误套旧 43499/98260
        val portedUnmatched = SessionProfileCatalog.resolvePlan(
            uname = "6.6.120-android15-8-hyperos4-4k",
            backends = backends,
            profiles = allProfiles,
            override = SessionBackendOverride(),
            securityPatch = "2026-11-05",
            isPortedRom = true,
        )
        assertNull(portedUnmatched.backend)
    }

    @Test
    fun re98260CliContractFailureClassificationAndAutoPairingWork() {
        val home = File("/data/user/0/com.eternal.root/files")
        val log = File(home, "sess-re.log")
        val ksud = File("/data/app/ksu/lib/arm64/libksud.so")
        val prof = File("/data/local/tmp/dashroot-re98260/profile.c982")
        val ksym = File("/data/local/tmp/dashroot-re98260/kallsyms.txt")

        val inv = TempSessionBackendRegistry.buildInvocation(
            spec = TempSessionBackendRegistry.RE98260,
            runner = File("/data/app/dash/lib/arm64/libtb322ext.so"),
            home = home,
            sessionLog = log,
            ksud = ksud,
            profileBin = prof,
            managerSpec = ManagerCatalog.KERNELSU,
            kallsymsFile = ksym,
        )
        assertTrue(inv.command.contains("--load-ksu"))
        assertTrue(inv.command.contains("--profile"))
        assertTrue(inv.command.contains(prof.absolutePath))
        assertTrue(inv.command.contains("--kallsyms"))
        assertTrue(inv.command.contains(ksym.absolutePath))
        assertTrue(inv.environment.none { it.startsWith("TB322_PROFILE=") })

        val wirelessCmd = TempSessionWorker.buildWirelessRe98260ShellCommand(
            runner = File("/data/app/~~abc==/lib/arm64/libtb322ext.so"),
            originalKsud = ksud,
            remoteKsud = "/data/local/tmp/dashroot-ksud",
            remoteSessLog = "/data/local/tmp/dashroot-sess-1.log",
            stagedProfile = File("/storage/emulated/0/TempFiles/ExtProfiles/.staged/re98260-profile.c982"),
            stagedKallsyms = File("/storage/emulated/0/TempFiles/ExtProfiles/.staged/re98260-kallsyms.txt"),
            managerSpec = ManagerCatalog.KERNELSU,
        )
        assertTrue(wirelessCmd.contains("--profile '/data/local/tmp/dashroot-re98260/profile.c982'"))
        assertTrue(wirelessCmd.contains("--kallsyms '/data/local/tmp/dashroot-re98260/kallsyms.txt'"))
        assertTrue(!wirelessCmd.contains("TB322_PROFILE="))

        // rc=78 / CONFIG_REJECT → CONFIG_REJECT 且 STOP（不重试、不锁重启门禁）
        val reject = TempSessionBackendRegistry.classifyFailure(
            kind = TempSessionBackendKind.RE98260,
            transcript = "[tb322] CONFIG_REJECT reason=release_mismatch\n",
            scriptLog = "",
            exit = 78,
            timedOut = false,
            stopRequested = false,
        )
        assertEquals(SessionFailure.CONFIG_REJECT, reject)
        assertEquals(RetryAction.STOP, TempSessionBackendRegistry.nextRetry(TempSessionBackendKind.RE98260, reject, 1))
        assertTrue(!rebootWorthy(reject))

        // stage3 失败（rc=6）→ STOP_AND_REQUIRE_REBOOT（同 boot 不重试）
        val stage3Fail = TempSessionBackendRegistry.classifyFailure(
            kind = TempSessionBackendKind.RE98260,
            transcript = "stage3 failed\n",
            scriptLog = "",
            exit = 6,
            timedOut = false,
            stopRequested = false,
        )
        assertEquals(RetryAction.STOP_AND_REQUIRE_REBOOT, TempSessionBackendRegistry.nextRetry(TempSessionBackendKind.RE98260, stage3Fail, 1))

        // 外置 ExtProfiles/Re98260/ 子目录零配置成对扫描
        val extRoot = Files.createTempDirectory("ext-re98260-").toFile()
        try {
            val sub = File(extRoot, "Re98260").apply { mkdirs() }
            val rel = "6.6.110-android15-8-hyperos4-4k"
            File(sub, "kernel-hyperos4.c982").writeBytes(makeFakeC982Blob(rel))
            File(sub, "kallsyms-hyperos4.txt").writeText("ffffffc080000000 T _text\n")
            val scanned = SessionProfileCatalog.scanExternalDirectory(extRoot)
            assertEquals(1, scanned.size)
            assertEquals(TempSessionBackendKind.RE98260, scanned[0].backendHint)
            assertEquals(rel, scanned[0].kernelRelease)
            assertTrue(scanned[0].kallsymsAssetOrPath.endsWith("kallsyms-hyperos4.txt"))
        } finally {
            extRoot.deleteRecursively()
        }
    }

    @Test
    fun debugBypassAllowsAlreadyRootInTempSessionEvaluator() {
        val blocked = TempSessionEvaluator.evaluate(
            transcript = "KernelSU already has root\n",
            scriptLog = "",
            exit = 0,
            stopRequested = false,
            debugBypass = false,
        )
        assertTrue(!blocked.succeeded)
        assertTrue(blocked.alreadyRoot)

        val bypassed = TempSessionEvaluator.evaluate(
            transcript = "KernelSU already has root\n",
            scriptLog = "",
            exit = 0,
            stopRequested = false,
            debugBypass = true,
        )
        assertTrue(bypassed.succeeded)
        assertTrue(!bypassed.alreadyRoot)
    }

    @Test
    fun bundledRe98260ManifestIncludesHyperOs466118AndRoutesStrictlyToRe98260() {
        val manifestFile = File("src/main/assets/ext_profiles/Re98260/manifest.json")
        assertTrue("manifest.json must exist", manifestFile.isFile)
        val entries = SessionProfileCatalog.parseExtManifest(
            manifestFile.readText(Charsets.UTF_8),
            "ext_profiles/Re98260",
        )
        val k66118 = "6.6.118-android15-8-g350f378eb496-ab14943902-4k"
        val hyperEntry = entries.firstOrNull { it.kernelRelease == k66118 }
        assertTrue("Re98260 manifest should include 6.6.118-ab14943902", hyperEntry != null)
        assertEquals("ext_profiles/Re98260/kernel-6.6.118-ab14943902.c982", hyperEntry?.assetOrPath)
        assertEquals("ext_profiles/Re98260/kallsyms-6.6.118-ab14943902.txt", hyperEntry?.kallsymsAssetOrPath)

        // 校验资产文件实际存在且 C982 v4 release 与清单一致
        val c982File = File("src/main/assets/ext_profiles/Re98260/kernel-6.6.118-ab14943902.c982")
        val ksFile = File("src/main/assets/ext_profiles/Re98260/kallsyms-6.6.118-ab14943902.txt")
        assertTrue(c982File.isFile && c982File.length() == C982ProfileBin.EXACT_SIZE.toLong())
        assertTrue(ksFile.isFile && ksFile.length() > 1_000_000L)
        assertEquals(k66118, C982ProfileBin.releaseOf(c982File.readBytes()))

        val backends = listOf(
            DiscoveredBackend(TempSessionBackendRegistry.GHOSTLOCK, true, "aaa", true),
            DiscoveredBackend(TempSessionBackendRegistry.TB322_EXT, true, "bbb", true),
            DiscoveredBackend(TempSessionBackendRegistry.RE98260, true, "ccc", true),
        )
        val ghost66118 = ProfileEntry(
            id = "ghostlock:gki_6.6.118.bin",
            displayName = "gki_6.6.118",
            source = ProfileSourceKind.BUNDLED_GHOSTLOCK,
            assetOrPath = "profiles/gki_6.6.118_ab14943902.bin",
            backendHint = TempSessionBackendKind.GHOSTLOCK,
            kernelRelease = k66118,
        )
        val allProfiles = entries + ghost66118

        // 移植版澎湃 OS 4（6.6.118 + A17 高安全补丁）→ 强制走 Re98260，绝不走 43499 或 98260
        val portedHyper = SessionProfileCatalog.resolvePlan(
            uname = k66118,
            backends = backends,
            profiles = allProfiles,
            override = SessionBackendOverride(),
            securityPatch = "2026-12-05",
            isPortedRom = true,
        )
        assertEquals("Re98260", portedHyper.planCode)
        assertEquals("libtb322ext.so", portedHyper.backend?.libraryName)
        assertEquals(hyperEntry?.id, portedHyper.profile?.id)
        assertTrue(portedHyper.requiresWirelessAdb)

        // 原厂 6.6.118（低安全补丁）→ 照常走 43499
        val stock66118 = SessionProfileCatalog.resolvePlan(
            uname = k66118,
            backends = backends,
            profiles = allProfiles,
            override = SessionBackendOverride(),
            securityPatch = "2026-06-05",
            isPortedRom = false,
        )
        assertEquals("43499", stock66118.planCode)
        assertEquals("libghostlock.so", stock66118.backend?.libraryName)
    }
}
