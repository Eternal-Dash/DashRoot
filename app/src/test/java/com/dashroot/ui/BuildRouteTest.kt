package com.dashroot.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.PrivateKey

/**
 * 自动分支（单阶段直通 vs 标准两阶段）与 RSA2048 链式描述符无损保留测试。
 */
class BuildRouteTest {

    private val testkey: PrivateKey by lazy {
        val asset = File("src/main/assets/testkey_rsa4096.pk8")
        val file = if (asset.isFile) asset else File("app/src/main/assets/testkey_rsa4096.pk8")
        file.inputStream().use { AvbResign.loadKey(it) }
    }
    private val testkeySha1: String by lazy { AvbResign.sha1Hex(AvbResign.pubBlob(testkey)) }

    private fun encodeChainDescriptor(partitionName: String, rollbackIndexLocation: Int, pubBlob: ByteArray): ByteArray {
        val name = partitionName.toByteArray(Charsets.UTF_8)
        val bodyLen = 76 + name.size + pubBlob.size
        val nb = (bodyLen + 7) and 7.inv()
        val bb = ByteBuffer.allocate(16 + nb).order(ByteOrder.BIG_ENDIAN)
        bb.putLong(4L)
        bb.putLong(nb.toLong())
        bb.putInt(rollbackIndexLocation)
        bb.putInt(name.size)
        bb.putInt(pubBlob.size)
        repeat(64) { bb.put(0) }
        bb.put(name)
        bb.put(pubBlob)
        while (bb.position() < 16 + nb) bb.put(0)
        return bb.array()
    }

    private fun makeInitBoot(dir: File, name: String, seed: Int, algo: Int = 0, key: PrivateKey = testkey): File {
        val file = File(dir, name)
        file.writeBytes(ByteArray(4096) { ((it * 17 + seed) and 0xFF).toByte() })
        AvbTool.addHashFooter(file, 65536L, "init_boot", algo, key, 0L, ByteArray(32) { 5 }, emptyList())
        return file
    }

    private fun makeSignedChild(dir: File, fileName: String, partName: String, key: PrivateKey, algId: Int): File {
        val file = File(dir, fileName)
        file.writeBytes(ByteArray(4096) { ((it * 23 + partName.length) and 0xFF).toByte() })
        AvbTool.addHashFooter(file, 65536L, partName, algId, key, 0L, ByteArray(32) { 9 }, emptyList())
        return file
    }

    @Test
    fun earlyA16AospWithRsa2048SystemChainSelectsSingleStageAndPreservesExactDescriptors() {
        val dir = Files.createTempDirectory("dashroot-route-aosp").toFile()
        try {
            val initBoot = makeInitBoot(dir, "init_boot.img", seed = 3)
            val rsa2048 = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
            val rsa2048Pub = AvbResign.pubBlob(rsa2048)
            val testkeyPub = AvbResign.pubBlob(testkey)

            // 同步构造配套的 boot.img（RSA4096 testkey）与 vbmeta_system.img（RSA2048），模拟 1.5.10.096/112/117。
            makeSignedChild(dir, "boot.img", "boot", testkey, 2)
            makeSignedChild(dir, "vbmeta_system.img", "vbmeta_system", rsa2048, 1)

            val initHashDesc = AvbTool.descriptors(initBoot).first { it.tag == 2 && it.partitionName == "init_boot" }.raw
            val chainBoot = encodeChainDescriptor("boot", 1, testkeyPub)
            val chainSystem = encodeChainDescriptor("vbmeta_system", 2, rsa2048Pub)
            val vbmeta = File(dir, "vbmeta.img")
            AvbTool.writeFile(
                vbmeta,
                AvbTool.buildVbmeta(listOf(chainBoot, chainSystem, initHashDesc), testkey, 2, 12L, 0, 0, 0),
            )

            val report = AospTrustProbe.evaluate(dir, testkeySha1)
            assertEquals("2597c218aae470a130f61162feaae70afd97f011", testkeySha1)
            assertEquals(BuildRoute.SINGLE_STAGE_AOSP, report.route)
            assertTrue(report.isSingleStage)
            assertEquals(4096, report.vbmetaKeyBits)

            // 模拟单阶段直通：ksud 修补后的 init_boot 重打尾部，并与原厂 FactoryImage/vbmeta.img 非链式重拼。
            val patched = makeInitBoot(dir, "patched_init_boot.img", seed = 99)
            val rebuiltVbmeta = File(dir, "final_vbmeta.img")
            AvbTool.writeFile(
                rebuiltVbmeta,
                AvbTool.buildVbmetaFromImages(listOf(vbmeta, patched), testkey, 2, 12L, 0, 0, AvbTool.BLOCK),
            )

            assertEquals(4096L, FinalProductCheck.verifyPair(rebuiltVbmeta, patched, testkeySha1))
            val outDescs = AvbTool.descriptors(rebuiltVbmeta)
            val outSystemChain = outDescs.firstOrNull { it.tag == 4 && it.partitionName == "vbmeta_system" }
            val outBootChain = outDescs.firstOrNull { it.tag == 4 && it.partitionName == "boot" }
            assertNotNull("vbmeta_system 的 RSA2048 链式描述符必须无损保留", outSystemChain)
            assertNotNull("boot 的 RSA4096 链式描述符必须无损保留", outBootChain)
            // 逐字节比对完整 raw 描述符、rollbackIndexLocation 与公钥。
            assertArrayEquals(chainSystem, outSystemChain!!.raw)
            assertArrayEquals(chainBoot, outBootChain!!.raw)
            assertEquals(2, outSystemChain.rollbackIndexLocation)
            assertEquals(1, outBootChain.rollbackIndexLocation)
            RandomAccessFile(rebuiltVbmeta, "r").use { rf ->
                val hdr = AvbResign.Hdr.parse(AvbResign.read(rf, 0, 256))
                assertEquals(12L, hdr.rollback)
                assertEquals(0, hdr.flags)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun vendorSignedVbmetaSelectsStandardTwoStage() {
        val dir = Files.createTempDirectory("dashroot-route-vendor").toFile()
        try {
            val initBoot = makeInitBoot(dir, "init_boot.img", seed = 7)
            val vendorKey = KeyPairGenerator.getInstance("RSA").apply { initialize(4096) }.generateKeyPair().private
            val vbmeta = File(dir, "vbmeta.img")
            AvbTool.writeFile(
                vbmeta,
                AvbTool.buildVbmetaFromImages(listOf(initBoot), vendorKey, 2, 0L, 0, 0, AvbTool.BLOCK),
            )

            val report = AospTrustProbe.evaluate(dir, testkeySha1)
            assertEquals(BuildRoute.TWO_STAGE, report.route)
            assertFalse(report.isSingleStage)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mismatchedInitBootOrChildChainOrFlagsOrDuplicateDescriptorFallsBackToTwoStage() {
        val dir = Files.createTempDirectory("dashroot-route-strict").toFile()
        try {
            val initBoot = makeInitBoot(dir, "init_boot.img", seed = 11)
            val rsa2048 = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
            val otherRsa2048 = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
            val initHashDesc = AvbTool.descriptors(initBoot).first { it.tag == 2 && it.partitionName == "init_boot" }.raw
            val chainSystem = encodeChainDescriptor("vbmeta_system", 2, AvbResign.pubBlob(rsa2048))
            val vbmeta = File(dir, "vbmeta.img")

            // 1) 正常基准：vbmeta_system 用同一把 RSA2048 签 → 单阶段通过。
            makeSignedChild(dir, "vbmeta_system.img", "vbmeta_system", rsa2048, 1)
            val goodBytes = AvbTool.buildVbmeta(listOf(chainSystem, initHashDesc), testkey, 2, 0L, 0, 0, 0)
            AvbTool.writeFile(vbmeta, goodBytes)
            assertEquals(BuildRoute.SINGLE_STAGE_AOSP, AospTrustProbe.evaluate(dir, testkeySha1).route)

            // 2) vbmeta_system.img 公钥与 Chain(vbmeta_system) 不一致 → 保守回退两阶段。
            makeSignedChild(dir, "vbmeta_system.img", "vbmeta_system", otherRsa2048, 1)
            assertEquals(BuildRoute.TWO_STAGE, AospTrustProbe.evaluate(dir, testkeySha1).route)
            makeSignedChild(dir, "vbmeta_system.img", "vbmeta_system", rsa2048, 1)

            // 3) FactoryImage/init_boot.img 与 vbmeta 中的 Hash(init_boot) 不一致 → 保守回退两阶段。
            makeInitBoot(dir, "init_boot.img", seed = 77)
            assertEquals(BuildRoute.TWO_STAGE, AospTrustProbe.evaluate(dir, testkeySha1).route)
            makeInitBoot(dir, "init_boot.img", seed = 11)

            // 4) vbmeta flags 非 0 → 保守回退两阶段。
            AvbTool.writeFile(vbmeta, AvbTool.buildVbmeta(listOf(chainSystem, initHashDesc), testkey, 2, 0L, 2, 0, 0))
            assertEquals(BuildRoute.TWO_STAGE, AospTrustProbe.evaluate(dir, testkeySha1).route)

            // 5) 重复的 init_boot 哈希描述符 → 保守回退两阶段。
            AvbTool.writeFile(vbmeta, AvbTool.buildVbmeta(listOf(chainSystem, initHashDesc, initHashDesc), testkey, 2, 0L, 0, 0, 0))
            assertEquals(BuildRoute.TWO_STAGE, AospTrustProbe.evaluate(dir, testkeySha1).route)

            // 6) 签名区被篡改 → 保守回退两阶段。
            val badBytes = goodBytes.copyOf()
            badBytes[300] = (badBytes[300].toInt() xor 0xFF).toByte()
            AvbTool.writeFile(vbmeta, badBytes)
            assertEquals(BuildRoute.TWO_STAGE, AospTrustProbe.evaluate(dir, testkeySha1).route)

            // 7) 第三方移植包常见的已签名 init_boot（AVBf Footer + SHA256_RSA4096，且与 vbmeta HASH 一致）→ 宽松放行单阶段直通。
            AvbTool.writeFile(vbmeta, goodBytes)
            makeInitBoot(dir, "init_boot.img", seed = 11, algo = 2, key = testkey)
            val signedFooterReport = AospTrustProbe.evaluate(dir, testkeySha1)
            assertEquals(BuildRoute.SINGLE_STAGE_AOSP, signedFooterReport.route)
            assertTrue(signedFooterReport.initBootHasFooter)

            // 7b) 既无 AVBf 尾部也无 ANDROID! 魔数的损坏镜像 → 阻断。
            File(dir, "init_boot.img").writeBytes(ByteArray(4096) { 0x55 })
            assertTrue(AospTrustProbe.evaluate(dir, testkeySha1).isBlocked)

            // 8) 缺少文件 → 保守回退两阶段。
            vbmeta.delete()
            assertEquals(BuildRoute.TWO_STAGE, AospTrustProbe.evaluate(dir, testkeySha1).route)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun routePolicyDelegatesEntirelyToCryptographicProbeWithoutVersionWhitelist() {
        assertTrue(BuildRoutePolicy.SINGLE_STAGE_FAST_TRACK_ENABLED)
        // 版本号白名单已废除：任意 ZUXOS / Android 17 / 移植 ROM 只要密码学探针通过即可单阶段直通
        for (ver in listOf("1.1.10.043", "1.5.10.138", "1.5.10.259", "1.5.10.358", "2.5.10.031", null, "", "HyperOS")) {
            assertTrue(BuildRoutePolicy.isSingleStageAllowed(true, ver, "17"))
            assertFalse(BuildRoutePolicy.isSingleStageAllowed(false, ver, "17"))
        }

        val probeAosp = AospTrustReport(
            route = BuildRoute.SINGLE_STAGE_AOSP,
            vbmetaKeySha1 = testkeySha1,
            vbmetaKeyBits = 4096,
            reason = "probe-aosp",
            verdict = TrustProbeVerdict.VERIFIED_AOSP,
            initBootHashOwner = "vbmeta_system",
            initBootHasFooter = false,
            ablTrustsAospTestkey = true,
        )
        for (ver in listOf("1.5.10.138", "1.5.10.259", "2.5.10.031", null, "")) {
            val resolved = BuildRoutePolicy.resolve(probeAosp, ver, "17")
            assertEquals(BuildRoute.SINGLE_STAGE_AOSP, resolved.route)
            assertTrue(resolved.isSingleStage)
            assertEquals("vbmeta_system", resolved.initBootHashOwner)
            assertFalse(resolved.initBootHasFooter)
        }

        val probeTwoStage = AospTrustReport(
            route = BuildRoute.TWO_STAGE,
            vbmetaKeySha1 = "deadbeef",
            vbmetaKeyBits = 4096,
            reason = "probe-vendor",
            verdict = TrustProbeVerdict.NEEDS_AOSP_CHAIN,
        )
        assertEquals(probeTwoStage, BuildRoutePolicy.resolve(probeTwoStage, "2.5.10.031", "17"))
    }
}
