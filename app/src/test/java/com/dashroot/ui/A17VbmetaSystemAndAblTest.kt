package com.dashroot.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.PrivateKey

/**
 * Android 17 `vbmeta_system` 拓扑（无 `AVBf` 尾部 `init_boot`）+ 纯 Kotlin LZMA1 `abl.img` 信任锚实测套件。
 */
class A17VbmetaSystemAndAblTest {

    private fun assetFile(rel: String): File {
        val direct = File("src/main/assets/$rel")
        return if (direct.isFile) direct else File("app/src/main/assets/$rel")
    }

    private val testkey: PrivateKey by lazy {
        assetFile("testkey_rsa4096.pk8").inputStream().use { AvbResign.loadKey(it) }
    }
    private val testkeyPub: ByteArray by lazy { AvbResign.pubBlob(testkey) }
    private val testkeySha1: String by lazy { AvbResign.sha1Hex(testkeyPub) }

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

    private fun encodePropertyDescriptor(key: String, value: String): ByteArray {
        val kb = key.toByteArray(Charsets.UTF_8)
        val vb = value.toByteArray(Charsets.UTF_8)
        val bodyLen = 16 + kb.size + 1 + vb.size + 1
        val nb = (bodyLen + 7) and 7.inv()
        val bb = ByteBuffer.allocate(16 + nb).order(ByteOrder.BIG_ENDIAN)
        bb.putLong(0L)
        bb.putLong(nb.toLong())
        bb.putLong(kb.size.toLong())
        bb.putLong(vb.size.toLong())
        bb.put(kb); bb.put(0)
        bb.put(vb); bb.put(0)
        while (bb.position() < 16 + nb) bb.put(0)
        return bb.array()
    }

    private fun makeFooterlessInitBoot(dir: File, name: String, payloadSize: Int, seed: Int): File {
        val file = File(dir, name)
        val bytes = ByteArray(payloadSize) { ((it * 19 + seed) and 0xFF).toByte() }
        "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
        file.writeBytes(bytes)
        return file
    }

    @Test
    fun pureKotlinLzma1DetectsAospTestkeyInsideRealBundledAblWithoutShaShortcut() {
        val abl = assetFile("abl/abl_259_aosp.img")
        assertTrue("缺少内置 abl_259_aosp.img", abl.isFile)
        // 故意不传 bundledAospAblSha256，强迫走通用高通 UEFI LZMA1 解压路径检索 1,032B testkey 公钥
        val inspection = AospTrustProbe.inspectAblTrustsTestkey(
            ablFile = abl,
            expectedAvbPublicKeyBlob = testkeyPub,
            bundledAospAblSha256 = null,
        )
        assertTrue("纯 Kotlin LZMA1 应在真实 ABL 固件卷中检出 AOSP testkey: ${inspection.detail}", inspection.trustsAospTestkey)
        assertTrue(inspection.detail.contains("UEFI") || inspection.detail.contains("直接嵌入"))
    }

    @Test
    fun a17VbmetaSystemTopologyProbesRebuildsAndVerifiesWithoutTouchingTopVbmeta() {
        val dir = Files.createTempDirectory("dashroot-a17-vbmeta-sys-").toFile()
        try {
            val abl = assetFile("abl/abl_259_aosp.img")
            abl.copyTo(File(dir, "abl.img"), overwrite = true)

            // 1) 构造无 AVBf 尾部的纯 ANDROID! init_boot（有效载荷 12,288 B，整分区 65,536 B）
            val origInit = File(dir, "init_boot.img")
            val fullPartition = ByteArray(65536)
            val origPayload = ByteArray(12288) { ((it * 7 + 3) and 0xFF).toByte() }
            "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(origPayload, 0)
            origPayload.copyInto(fullPartition, 0)
            origInit.writeBytes(fullPartition)

            // 2) 构造 vbmeta_system.img（包含 PROP + HASH(pvmfw) + HASH(init_boot)，rloc=2，填充 65,536 B）
            val salt = ByteArray(32) { (it + 11).toByte() }
            val origInitDigest = AvbTool.streamDigest(origInit, 12288L, "sha256", salt)
            val initHashRaw = AvbTool.encodeHashDescriptor("init_boot", 12288L, "sha256", salt, origInitDigest)
            val pvmfwHashRaw = AvbTool.encodeHashDescriptor("pvmfw", 4096L, "sha256", ByteArray(32) { 3 }, ByteArray(32) { 9 })
            val propRaw = encodePropertyDescriptor("com.android.build.init_boot.os_version", "17")
            val vbSysBytes = AvbTool.buildVbmeta(
                descriptors = listOf(propRaw, pvmfwHashRaw, initHashRaw),
                key = testkey,
                algId = 2,
                rollbackIndex = 7L,
                flags = 0,
                rollbackIndexLocation = 2,
                minor = 0,
            )
            val vbSysPadded = ByteArray(65536).also { vbSysBytes.copyInto(it, 0) }
            val vbSysFile = File(dir, "vbmeta_system.img")
            AvbTool.writeFile(vbSysFile, vbSysPadded)

            // 3) 构造顶层 vbmeta.img（仅含 CHAIN(vbmeta_system)，不含 HASH(init_boot)）
            val chainSys = encodeChainDescriptor("vbmeta_system", 2, testkeyPub)
            val topVbmeta = File(dir, "vbmeta.img")
            AvbTool.writeFile(
                topVbmeta,
                AvbTool.buildVbmeta(listOf(chainSys), testkey, 2, 5L, 0, 0, 0),
            )

            // 4) 9 道密码学探针核验（含真实 abl.img LZMA1 解压）
            val report = AospTrustProbe.evaluate(
                factoryDir = dir,
                expectedTestkeySha1 = testkeySha1,
                expectedPublicKeyBlob = testkeyPub,
                requireAblCheck = true,
            )
            assertEquals(TrustProbeVerdict.VERIFIED_AOSP, report.verdict)
            assertTrue(report.isSingleStage)
            assertEquals("vbmeta_system", report.initBootHashOwner)
            assertFalse(report.initBootHasFooter)
            assertTrue(report.ablTrustsAospTestkey)
            assertEquals("vbmeta_system", AospTrustProbe.detectInitBootOwner(topVbmeta, vbSysFile))

            // 5) 模拟 A17 preserveFooterless 修补与无损重签 vbmeta_system.img
            val patchedSrc = makeFooterlessInitBoot(dir, "patched_raw.img", payloadSize = 14000, seed = 88)
            val finalDir = File(dir, "FinalProduct").apply { mkdirs() }
            val outInit = File(finalDir, "init_boot.img")
            val alignedLen = AvbTool.prepareFooterlessImage(patchedSrc, outInit, 65536L)
            assertEquals(16384L, alignedLen) // 14000 向上对齐到 4096 倍数
            assertEquals(null, AvbTool.readFooter(outInit))

            val newDigest = AvbTool.streamDigest(outInit, alignedLen, "sha256", salt)
            val newHashRaw = AvbTool.encodeHashDescriptor("init_boot", alignedLen, "sha256", salt, newDigest)
            val overrideDesc = AvbTool.Desc().apply {
                tag = 2
                raw = newHashRaw
                partitionName = "init_boot"
                imageSize = alignedLen
                this.salt = salt
                digest = newDigest
                hashAlgorithm = "sha256"
            }
            val rebuiltSys = File(finalDir, "vbmeta_system.img")
            AvbTool.writeFile(
                rebuiltSys,
                AvbTool.buildVbmetaMergingDescriptors(
                    baseVbmeta = vbSysFile,
                    overrideDescriptors = listOf(overrideDesc),
                    key = testkey,
                    algId = 2,
                    rollbackIndex = 7L,
                    flags = 0,
                    rollbackIndexLocation = 2,
                    requiredMinor = 0,
                    minPaddedSize = 65536,
                ),
            )

            // 6) 验证原体积、rollbackIndexLocation、其他描述符（pvmfw + PROP）全部无损保留且成对校验通过
            assertEquals(65536L, rebuiltSys.length())
            assertTrue(AvbResign.verify(rebuiltSys))
            assertEquals(16384L, FinalProductCheck.verifyPair(rebuiltSys, outInit, testkeySha1))
            RandomAccessFile(rebuiltSys, "r").use { rf ->
                val hdr = AvbResign.Hdr.parse(AvbResign.read(rf, 0, 256))
                assertEquals(7L, hdr.rollback)
                assertEquals(2, hdr.rollbackIndexLocation)
                assertEquals(0, hdr.flags)
            }
            val outDescs = AvbTool.descriptors(rebuiltSys)
            assertNotNull("pvmfw HASH 描述符必须无损保留", outDescs.firstOrNull { it.tag == 2 && it.partitionName == "pvmfw" })
            val outProp = outDescs.firstOrNull { it.tag == 0 && it.key == "com.android.build.init_boot.os_version" }
            assertNotNull("PROP 描述符必须无损保留", outProp)
            assertEquals("17", outProp!!.value)
            assertArrayEquals(pvmfwHashRaw, outDescs.first { it.tag == 2 && it.partitionName == "pvmfw" }.raw)

            // 7) 验证动态写入路由与互斥防混刷检查
            assertEquals("vbmeta_system", FinalProductCheck.resolveParentVbmetaPartition(finalDir))
            assertEquals(
                listOf("init_boot.img", "vbmeta_system.img"),
                FinalProductCheck.filesFor(kpmEnabled = false, parentPartition = "vbmeta_system"),
            )
            assertEquals(
                listOf("boot.img", "init_boot.img", "vbmeta_system.img"),
                FinalProductCheck.filesFor(kpmEnabled = true, parentPartition = "vbmeta_system"),
            )
            // 同时存在 vbmeta.img 与 vbmeta_system.img 时必须抛错阻断混刷
            File(finalDir, "vbmeta.img").writeBytes(ByteArray(64))
            assertThrows(IllegalStateException::class.java) {
                FinalProductCheck.resolveParentVbmetaPartition(finalDir)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
