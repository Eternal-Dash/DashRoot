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
}
