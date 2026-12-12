package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyPairGenerator
import java.security.MessageDigest

/** 非链式重签的端到端行为：init_boot 重打尾部 + vbmeta 重拼 + 签名自检。 */
class AvbToolTest {

    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
    private val partitionSize = 65536L
    private val payloadSize = 4096

    private fun payload(): ByteArray = ByteArray(payloadSize) { ((it * 31 + 7) and 0xFF).toByte() }

    /** 造一份"已带 AVB 尾部"的 init_boot 作为输入。 */
    private fun sourceInitBoot(dir: File): File {
        val file = File(dir, "init_boot.img")
        file.writeBytes(payload())
        AvbTool.addHashFooter(file, partitionSize, "init_boot", 0, key, 0, ByteArray(32) { 9 }, emptyList())
        return file
    }

    private fun digestOf(file: File, size: Long, salt: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        RandomAccessFile(file, "r").use { rf ->
            val buffer = ByteArray(1024)
            var left = size
            while (left > 0) {
                val read = rf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read <= 0) break
                md.update(buffer, 0, read)
                left -= read
            }
        }
        return md.digest()
    }

    @Test
    fun nonChainedRebuildProducesVerifiableProducts() {
        val dir = createTempDir()
        try {
            val initBootSrc = sourceInitBoot(dir)
            // 输入 vbmeta：由 init_boot 的哈希描述符组成（等价于"原 vbmeta 带过来"）
            val vbmetaSrc = File(dir, "vbmeta_in.img")
            AvbTool.writeFile(vbmetaSrc,
                AvbTool.buildVbmetaFromImages(listOf(initBootSrc), key, 1, 0, 0, 0, AvbTool.BLOCK))

            // === 与 FinalProductWorker 相同的两步 ===
            val out = File(dir, "final")
            out.mkdirs()
            val initTmp = File(out, "init_boot.img")
            initTmp.writeBytes(initBootSrc.readBytes())
            val hdrAlgo = 0
            AvbTool.addHashFooter(initTmp, initBootSrc.length(), "init_boot", hdrAlgo, key, 0,
                ByteArray(32) { 9 }, emptyList())
            val vbmetaOut = File(out, "vbmeta.img")
            AvbTool.writeFile(vbmetaOut,
                AvbTool.buildVbmetaFromImages(listOf(vbmetaSrc, initTmp), key, 1, 0, 0, 0, AvbTool.BLOCK))

            // 产物形状
            assertEquals(partitionSize, initTmp.length())
            assertEquals(0L, vbmetaOut.length() % AvbTool.BLOCK)
            assertTrue("vbmeta 必须能验签", AvbResign.verify(vbmetaOut))

            // init_boot 的哈希描述符必须与新内容对得上
            val desc = AvbTool.descriptors(vbmetaOut).firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
            assertNotNull(desc)
            assertEquals(payloadSize.toLong(), desc!!.imageSize)
            assertTrue(MessageDigest.isEqual(digestOf(initTmp, desc.imageSize, desc.salt), desc.digest))

            // init_boot 自带的尾部也要自洽
            val inner = AvbTool.descriptors(initTmp).firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
            assertNotNull(inner)
            assertTrue(MessageDigest.isEqual(digestOf(initTmp, inner!!.imageSize, inner.salt), inner.digest))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** erase_footer 必须把文件截回 original_image_size，否则重打会叠出双层尾部。 */
    @Test
    fun eraseFooterTruncatesToOriginalSize() {
        val dir = createTempDir()
        try {
            val file = sourceInitBoot(dir)
            val truncated = AvbTool.eraseFooter(file)
            assertEquals(payloadSize.toLong(), truncated)
            assertEquals(payloadSize.toLong(), file.length())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** 同一个分区名重复出现时，后进的那份描述符覆盖旧的，不会在 vbmeta 里留两份。 */
    @Test
    fun rebuildKeepsOneDescriptorPerPartition() {
        val dir = createTempDir()
        try {
            val initBootSrc = sourceInitBoot(dir)
            val rebuilt = File(dir, "rebuilt.img")
            rebuilt.writeBytes(initBootSrc.readBytes())
            AvbTool.addHashFooter(rebuilt, partitionSize, "init_boot", 0, key, 0, ByteArray(32) { 3 }, emptyList())
            val vbmetaOut = File(dir, "vbmeta.img")
            AvbTool.writeFile(vbmetaOut,
                AvbTool.buildVbmetaFromImages(listOf(initBootSrc, rebuilt), key, 1, 0, 0, 0, AvbTool.BLOCK))
            val count = AvbTool.descriptors(vbmetaOut).count { it.tag == 2 && it.partitionName == "init_boot" }
            assertEquals(1, count)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** 构造带 CHAIN(boot) 的父 vbmeta，验证流式链式重签与防篡改（单字节公钥/载荷篡改均须拦截）。 */
    @Test
    fun chainedBootVerifyMatchesParentAndRejectsTampering() {
        val dir = createTempDir()
        try {
            val rsa4096 = KeyPairGenerator.getInstance("RSA").apply { initialize(4096) }.generateKeyPair().private
            val wrongKey = KeyPairGenerator.getInstance("RSA").apply { initialize(4096) }.generateKeyPair().private
            val pub = AvbResign.pubBlob(rsa4096)

            // 编码一条 CHAIN(boot, loc=3, pk=rsa4096)
            val nameBytes = "boot".toByteArray()
            val bodyLen = 76 + nameBytes.size + pub.size
            val nb = (bodyLen + 7) and 7.inv()
            val chainRaw = java.nio.ByteBuffer.allocate(16 + nb).order(java.nio.ByteOrder.BIG_ENDIAN).apply {
                putLong(4L)
                putLong(nb.toLong())
                putInt(3)
                putInt(nameBytes.size)
                putInt(pub.size)
                putInt(0)
                repeat(60) { put(0) }
                put(nameBytes)
                put(pub)
                while (position() < 16 + nb) put(0)
            }.array()

            val parentVbmeta = File(dir, "vbmeta.img")
            AvbTool.writeFile(parentVbmeta, AvbTool.buildVbmeta(listOf(chainRaw), rsa4096, 2, 0L, 0, 0, 0))

            // 模拟 raw boot 载荷，流式复制到带 1 MiB 分区容量的链式 boot.img
            val bootRaw = File(dir, "boot-patched.img")
            bootRaw.writeBytes(ByteArray(32768) { (it * 17 + 3).toByte() })
            val bootSigned = File(dir, "boot-final.img")
            val partCap = 1024L * 1024L
            AvbTool.addHashFooterToCopy(
                src = bootRaw,
                dst = bootSigned,
                partitionSize = partCap,
                partitionName = "boot",
                algId = 2,
                key = rsa4096,
                rollbackIndex = 1738713600L,
                salt = ByteArray(32) { 5 },
                propsRaw = emptyList(),
                hashAlgorithm = "sha256",
            )
            assertEquals(32768L, bootRaw.length()) // 源文件只读未被改写

            val res = AvbTool.verifyChainedPartition(
                parentVbmeta = parentVbmeta,
                childImage = bootSigned,
                partitionName = "boot",
                expectedPublicKey = pub,
                expectedPartitionSize = partCap,
                expectedRollbackIndex = 1738713600L,
            )
            assertEquals("boot", res.partitionName)
            assertEquals(32768L, res.imageSize)
            assertEquals(1738713600L, res.rollbackIndex)
            assertEquals(3, res.parentRollbackLocation)

            // 用另一把同位数 4096 密钥签的 boot 必须被父链拒绝
            val wrongSigned = File(dir, "boot-wrong-key.img")
            AvbTool.addHashFooterToCopy(
                src = bootRaw,
                dst = wrongSigned,
                partitionSize = partCap,
                partitionName = "boot",
                algId = 2,
                key = wrongKey,
                rollbackIndex = 1738713600L,
                salt = ByteArray(32) { 5 },
                propsRaw = emptyList(),
                hashAlgorithm = "sha256",
            )
            var keyRejected = false
            try {
                AvbTool.verifyChainedPartition(parentVbmeta, wrongSigned, "boot", pub, partCap, 1738713600L)
            } catch (_: IllegalStateException) {
                keyRejected = true
            }
            assertTrue("异钥链式 boot 必须被拒绝", keyRejected)

            // 篡改载荷单字节必须被拒绝
            RandomAccessFile(bootSigned, "rw").use { rf ->
                rf.seek(100L)
                val b = rf.read()
                rf.seek(100L)
                rf.write(b xor 0xFF)
            }
            var payloadRejected = false
            try {
                AvbTool.verifyChainedPartition(parentVbmeta, bootSigned, "boot", pub, partCap, 1738713600L)
            } catch (_: IllegalStateException) {
                payloadRejected = true
            }
            assertTrue("载荷单字节篡改必须被拒绝", payloadRejected)
        } finally {
            dir.deleteRecursively()
        }
    }
}
