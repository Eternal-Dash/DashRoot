package com.dashroot.ui

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class SchemeSwitchTest {

    private fun sampleEnv(): SchemeSwitchEnvSnapshot = SchemeSwitchEnvSnapshot(
        deviceName = "Lenovo Y700 四代",
        deviceModel = "TB322FC",
        systemLabel = "Android 16",
        kernelShort = "6.6.89-android15-8",
        kernelFull = "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k",
        kmiLabel = "android15-6.6",
        slot = BootSlot.A,
        slotLabel = "${BootSlot.A.label} 槽",
        bootloader = BootloaderEvaluation(
            state = BootloaderLockState.LOCKED_CONSISTENT,
            summary = "Bootloader 已锁定且多源证据一致",
            evidence = listOf("ro.boot.flash.locked=1", "ro.boot.vbmeta.device_state=locked"),
        ),
        rootState = ContinuityRootState.GRANTED,
        rootActiveInKernel = true,
        activeKind = ManagerKind.KERNELSU,
        activeInstalled = true,
        activeInspection = ManagerInspection(
            status = ManagerInstallStatus.VERSION_OLDER,
            installedPackage = ManagerCatalog.KERNELSU.officialPackage,
            installedVersionName = "3.3.1",
            installedVersionCode = 32680L,
            signerTrusted = true,
            spec = ManagerCatalog.KERNELSU,
        ),
        ksuInspection = null,
        novaInspection = null,
    )

    @Test
    fun `buildTargetInfo represents cloud-only SukiSU Nova cleanly when offline without fake builtin apk`() {
        val env = sampleEnv()
        val info = SchemeSwitchRepository.buildTargetInfo(
            spec = ManagerCatalog.SUKISU_NOVA,
            updateState = ManagerUpdateState(kind = ManagerKind.SUKISU_NOVA),
            env = env,
            forceBuiltinFallback = false,
        )
        assertFalse(info.fromCloud)
        assertEquals("官方云端", info.channelBadge)
        assertEquals("联网获取", info.versionShort)
        assertEquals(null, info.versionCode)
        assertTrue(info.detailPairs.any { it.second == "com.sukisu.nova" })
        assertTrue(info.detailPairs.any { it.second.contains("SukiSU-Nova/SukiSU-Nova") })
    }

    @Test
    fun `buildTargetInfo formats cloud release metadata and supports builtin fallback`() {
        val env = sampleEnv()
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
                sizeBytes = 14L * 1024L * 1024L,
                digest = "sha256:${"a".repeat(64)}",
            ),
            lkmAssetsByKmi = mapOf(
                "android15-6.6" to ManagerReleaseAsset(
                    name = "lkm-aarch64-android15-6.6_kernelsu.ko",
                    downloadUrl = "https://example.invalid/lkm.ko",
                    sizeBytes = 512L * 1024L,
                    digest = null,
                ),
            ),
            ksuinitAsset = null,
            body = "### Highlights\n- Fix module mount race on Android 16",
        )
        val cloudInfo = SchemeSwitchRepository.buildTargetInfo(
            spec = ManagerCatalog.KERNELSU,
            updateState = ManagerUpdateState(kind = ManagerKind.KERNELSU, latestRelease = release),
            env = env,
            forceBuiltinFallback = false,
        )
        assertTrue(cloudInfo.fromCloud)
        assertEquals("云端官方", cloudInfo.channelBadge)
        assertEquals("v3.4.0", cloudInfo.versionShort)
        assertEquals("2026-04-12", cloudInfo.publishedLabel)
        assertTrue(cloudInfo.kmiLabel.contains("已匹配"))

        val fallbackInfo = SchemeSwitchRepository.buildTargetInfo(
            spec = ManagerCatalog.KERNELSU,
            updateState = ManagerUpdateState(kind = ManagerKind.KERNELSU, latestRelease = release),
            env = env,
            forceBuiltinFallback = true,
        )
        assertFalse(fallbackInfo.fromCloud)
        assertEquals("内置回退", fallbackInfo.channelBadge)
    }

    @Test
    fun `buildSwitchyardSteps generates 6 real swap steps without demo or mock wording`() {
        val env = sampleEnv()
        val target = SchemeSwitchRepository.buildTargetInfo(
            spec = ManagerCatalog.SUKISU_NOVA,
            updateState = ManagerUpdateState(kind = ManagerKind.SUKISU_NOVA),
            env = env,
        )
        val steps = SchemeSwitchRepository.buildSwitchyardSteps(env, target)
        assertEquals(6, steps.size)
        assertEquals(listOf("01", "02", "03", "04", "05", "06"), steps.map { it.orderLabel })
        assertTrue(steps[0].description.contains("SwapFile"))
        assertTrue(steps[1].description.contains("SukiSU Nova"))
        assertTrue(steps[2].description.contains("Outdated"))
        assertTrue(steps[3].description.contains("Overwrite"))
        assertTrue(steps[4].description.contains("Product"))
        assertTrue(steps[5].description.contains("Product"))
        steps.forEach { step ->
            assertFalse(step.title.contains("模拟"))
            assertFalse(step.description.contains("模拟"))
            assertFalse(step.description.contains("演练"))
            assertFalse(step.tag.contains("模拟"))
            assertFalse(step.tag.contains("演练"))
        }
    }

    @Test
    fun `SwitchyardGeometry polyline sampling and trimming preserve exact endpoints and midpoint`() {
        val pts = listOf(
            Offset(0f, 0f),
            Offset(100f, 0f),
            Offset(100f, 100f),
        )
        assertEquals(200f, SwitchyardGeometry.polylineLength(pts), 0.01f)

        val start = SwitchyardGeometry.samplePolyline(pts, 0f)
        assertEquals(0f, start.x, 0.01f)
        assertEquals(0f, start.y, 0.01f)

        val mid = SwitchyardGeometry.samplePolyline(pts, 0.5f)
        assertEquals(100f, mid.x, 0.01f)
        assertEquals(0f, mid.y, 0.01f)

        val threeQuarter = SwitchyardGeometry.samplePolyline(pts, 0.75f)
        assertEquals(100f, threeQuarter.x, 0.01f)
        assertEquals(50f, threeQuarter.y, 0.01f)
        assertEquals(90f, threeQuarter.angleDeg, 0.01f)

        val trimmed = SwitchyardGeometry.trimPolyline(pts, 0.75f)
        assertEquals(3, trimmed.size)
        assertEquals(100f, trimmed.last().x, 0.01f)
        assertEquals(50f, trimmed.last().y, 0.01f)
    }

    @Test
    fun `SwitchyardGeometry easing curves stay bounded between 0 and 1`() {
        assertEquals(0f, SwitchyardGeometry.easeOutExpo(0f), 0.001f)
        assertEquals(1f, SwitchyardGeometry.easeOutExpo(1f), 0.001f)
        assertTrue(SwitchyardGeometry.easeOutExpo(0.5f) > 0.9f)

        assertEquals(0f, SwitchyardGeometry.easeInOutQuart(0f), 0.001f)
        assertEquals(0.5f, SwitchyardGeometry.easeInOutQuart(0.5f), 0.001f)
        assertEquals(1f, SwitchyardGeometry.easeInOutQuart(1f), 0.001f)

        assertEquals(0f, SwitchyardGeometry.smoothstep(0.2f, 0.8f, 0.1f), 0.001f)
        assertEquals(0.5f, SwitchyardGeometry.smoothstep(0.2f, 0.8f, 0.5f), 0.001f)
        assertEquals(1f, SwitchyardGeometry.smoothstep(0.2f, 0.8f, 0.9f), 0.001f)
    }

    @Test
    fun `bench fits both dimensions and switches to stack below minimum`() {
        val scale = SwitchyardGeometry.benchScale(744f, 458f)
        assertEquals(720f, 1032f * scale, .01f)
        assertEquals(428.37f, 614f * scale, .01f)
        assertEquals(.84f, SwitchyardGeometry.benchScale(1200f, 800f), .0001f)
        assertTrue(SwitchyardGeometry.benchScale(640f, 340f) < .56f)
    }

    @Test
    fun `both blades are collinear with their exact route segments after mapping`() {
        val g = SwitchyardGeometry
        val vp = g.viewport(965f, 450f)
        assertEquals(965f, vp.x(128f) + vp.x(1392f), .001f)
        assertEquals(450f, vp.y(100f) + vp.y(860f), .001f)
        fun verify(points: List<Offset>, angle: Float, expected: Float) {
            val start = points[1]
            val end = points[2]
            val radians = Math.toRadians(angle.toDouble())
            val dx = vp.x(end.x) - vp.x(start.x)
            val dy = vp.y(end.y) - vp.y(start.y)
            assertEquals(expected, angle, .0001f)
            assertEquals(0.0, dx * kotlin.math.sin(radians) - dy * kotlin.math.cos(radians), .0001)
            val length = g.polylineLength(points)
            val mid = g.samplePolyline(points, ((start - points[0]).getDistance() +
                (end - start).getDistance() / 2f) / length)
            assertEquals((start.x + end.x) / 2f, mid.x, .001f)
            assertEquals((start.y + end.y) / 2f, mid.y, .001f)
            assertEquals(angle, mid.angleDeg, .0001f)
        }
        verify(g.route, g.prepAngle, 29.427456f)
        verify(g.schematic, g.executionAngle, 28.61046f)
        assertEquals(4143.5544f, g.polylineLength(g.route), .001f)
        assertEquals(1110.5993f, g.polylineLength(g.schematic), .001f)
        assertEquals(487.84845f, g.stations[2].x, .001f)
        assertEquals(138.28097f, g.stations[2].y, .001f)
        assertEquals(listOf(.02f, .17f, .42f, .56f, .78f, .9f), g.wake)
    }

    @Test
    fun `six shells never intersect at any sampled frame including pixel rounding`() {
        val g = SwitchyardGeometry
        val cases = listOf(
            Triple(965, 450, 3f), Triple(900, 405, 3f), Triple(680, 400, 2f),
            Triple(1264, 760, 1f), Triple(820, 458, 2.5f), Triple(960, 520, 1.5f),
        )
        repeat(6) { i ->
            assertEquals(g.prep[i], g.stationRect(i, 0f))
            val last = g.stationRect(i, 1f)
            assertEquals(128f + i * 1276f / 6f, last.left, .001f)
            assertEquals(158f, last.top, .001f)
            assertEquals(66f, last.height, .001f)
            assertEquals(1204f / 6f, last.width, .001f)
        }
        var checks = 0
        for ((width, height, density) in cases) {
            val w = width * density
            val h = height * density
            val vp = g.viewport(w, h)
            for (frame in 0..10_000) {
                val bounds = Array(6) { vp.map(g.stationRect(it, frame / 10_000f)) }
                bounds.forEachIndexed { i, a ->
                    assertTrue(a.left.roundToInt() >= 0 && a.top.roundToInt() >= 0 &&
                        a.right.roundToInt() <= w.roundToInt() && a.bottom.roundToInt() <= h.roundToInt())
                    for (j in 0 until i) {
                        val b = bounds[j]
                        val separated = a.left.roundToInt() >= b.right.roundToInt() ||
                            b.left.roundToInt() >= a.right.roundToInt() ||
                            a.top.roundToInt() >= b.bottom.roundToInt() ||
                            b.top.roundToInt() >= a.bottom.roundToInt()
                        if (!separated) error("Overlap $j / $i at frame $frame on $w × $h")
                        checks++
                    }
                }
            }
        }
        assertEquals(900_090, checks)
    }

    @Test
    fun `clock caps dropped frames and keeps rails hidden until their cue`() {
        val slowDisplay = object : MonotonicFrameClock {
            var now = 0L
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                now += 100_000_000L
                return onFrame(now)
            }
        }
        runBlocking(slowDisplay) {
            val clock = SwitchyardClockState { true }
            var previous = clock.timeMs
            clock.play(760f, 4250f) {
                assertTrue(clock.timeMs - previous <= 32.001f)
                if (clock.timeMs < 1820f) assertEquals(0f, clock.track, 0f)
                if (clock.timeMs < 2440f) repeat(6) { assertEquals(0f, clock.arrival(it), 0f) }
                previous = clock.timeMs
            }
            repeat(6) { assertEquals(1f, clock.arrival(it), .0001f) }
            clock.play(4720f, 5850f)
            assertEquals(1f, clock.morph, .0001f)
            clock.play(6050f, 7800f)
            clock.abort()
            assertEquals(4250f, clock.timeMs, 0f)
            assertEquals(0f, clock.morph, 0f)
            assertEquals(0f, clock.overall, 0f)
            clock.dismiss()
            assertEquals(0f, clock.workbenchDepartP, .0001f)
        }
    }

    @Test
    fun `reduced motion reaches the terminal state without a frame clock`() = runBlocking {
        val clock = SwitchyardClockState { false }
        clock.play(760f, 4250f)
        assertEquals(1f, clock.track, 0f)
        clock.play(4720f, 8850f)
        assertEquals(1f, clock.overall, 0f)
        clock.review(2)
        assertEquals(SwitchyardGeometry.stops[2], clock.overall, .0001f)
        clock.dismiss()
        assertEquals(1f, clock.exit, 0f)
    }

    @Test
    fun `isTargetSelectable forbids choosing the active confirmed manager and allows other candidates`() {
        val ksuActive = sampleEnv().copy(activeKind = ManagerKind.KERNELSU, activeKindConfirmed = true)
        assertFalse(SchemeSwitchRepository.isTargetSelectable(ksuActive, ManagerKind.KERNELSU))
        assertTrue(SchemeSwitchRepository.isTargetSelectable(ksuActive, ManagerKind.SUKISU_NOVA))

        val novaActive = sampleEnv().copy(activeKind = ManagerKind.SUKISU_NOVA, activeKindConfirmed = true)
        assertTrue(SchemeSwitchRepository.isTargetSelectable(novaActive, ManagerKind.KERNELSU))
        assertFalse(SchemeSwitchRepository.isTargetSelectable(novaActive, ManagerKind.SUKISU_NOVA))

        val unconfirmed = sampleEnv().copy(activeKind = ManagerKind.KERNELSU, activeKindConfirmed = false)
        assertTrue(SchemeSwitchRepository.isTargetSelectable(unconfirmed, ManagerKind.KERNELSU))
        assertTrue(SchemeSwitchRepository.isTargetSelectable(unconfirmed, ManagerKind.SUKISU_NOVA))
    }
}
