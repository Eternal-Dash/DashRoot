package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyPairGenerator

/** AVB 解析与换钥的边界行为；真机上的逐字节一致性另行验收。 */
class AvbResignTest {

    private fun vbmetaWithoutSignature(): ByteArray {
        // 256 字节头 + 0 认证块 + 8 字节 aux；algo=0 表示未签名
        val out = ByteArray(264)
        out[0] = 'A'.code.toByte(); out[1] = 'V'.code.toByte()
        out[2] = 'B'.code.toByte(); out[3] = '0'.code.toByte()
        // version 1.0
        out[4] = 0; out[5] = 0; out[6] = 0; out[7] = 1
        // auth_block_size = 0 (offset 12), auxiliary_block_size = 8 (offset 20)
        out[27] = 8
        // algorithm_type = 0 (offset 28)
        return out
    }

    @Test
    fun inspect_recognises_raw_vbmeta_without_signature() {
        val file = File.createTempFile("vbmeta-", ".img")
        try {
            file.writeBytes(vbmetaWithoutSignature())
            val info = AvbResign.inspect(file)
            assertTrue(info.avb)
            assertFalse(info.signed)
            assertEquals("raw", info.source)
            assertEquals("NONE", info.algorithm)
        } finally {
            file.delete()
        }
    }

    @Test
    fun inspect_rejects_non_avb_file() {
        val file = File.createTempFile("plain-", ".img")
        try {
            file.writeBytes(ByteArray(4096) { (it % 251).toByte() })
            assertFalse(AvbResign.inspect(file).avb)
        } finally {
            file.delete()
        }
    }

    @Test
    fun pub_blob_matches_avb_layout() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(4096) }.generateKeyPair().private
        val blob = AvbResign.pubBlob(key)
        assertEquals(8 + 2 * 512, blob.size)
        // 头两个大端整数：bits 与 n0inv
        assertEquals(4096, ((blob[0].toInt() and 0xFF) shl 24) or ((blob[1].toInt() and 0xFF) shl 16) or
            ((blob[2].toInt() and 0xFF) shl 8) or (blob[3].toInt() and 0xFF))
        val n0inv = ((blob[4].toInt() and 0xFF) shl 24) or ((blob[5].toInt() and 0xFF) shl 16) or
            ((blob[6].toInt() and 0xFF) shl 8) or (blob[7].toInt() and 0xFF)
        // 模数最低 32 位
        val nLow = ((blob[8 + 508].toInt() and 0xFF) shl 24) or ((blob[8 + 509].toInt() and 0xFF) shl 16) or
            ((blob[8 + 510].toInt() and 0xFF) shl 8) or (blob[8 + 511].toInt() and 0xFF)
        assertEquals(0xFFFFFFFFL, (n0inv.toLong() * nLow.toLong()) and 0xFFFFFFFFL)
    }

    @Test
    fun abl_asset_is_a_single_universal_build() {
        // 2026-11-26 实测：同一份改件通用于受支持的系统版本，不再按版本挑文件。
        assertEquals("abl/abl_259_aosp.img", ResignWorker.ABL_ASSET)
    }

    @Test
    fun avb_algorithm_table_matches_aosp_standard_and_verifies_sha512_rsa4096() {
        assertEquals("NONE", AvbResign.algName(0))
        assertEquals("SHA256_RSA2048", AvbResign.algName(1))
        assertEquals("SHA256_RSA4096", AvbResign.algName(2))
        assertEquals("SHA256_RSA8192", AvbResign.algName(3))
        assertEquals("SHA512_RSA2048", AvbResign.algName(4))
        assertEquals("SHA512_RSA4096", AvbResign.algName(5))
        assertEquals("SHA512_RSA8192", AvbResign.algName(6))

        assertEquals(32, AvbTool.hashBytesOf(3))
        assertEquals(1024, AvbTool.sigBytesOf(3))
        assertEquals(64, AvbTool.hashBytesOf(4))
        assertEquals(256, AvbTool.sigBytesOf(4))
        assertEquals(64, AvbTool.hashBytesOf(5))
        assertEquals(512, AvbTool.sigBytesOf(5))

        // 用标准编号 5 (SHA512_RSA4096) 构建并验签，确保生成器与验签器完全对齐 AOSP 枚举。
        val dir = java.nio.file.Files.createTempDirectory("avb-alg5").toFile()
        try {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(4096) }.generateKeyPair().private
            val vb = File(dir, "vbmeta_sha512.img")
            AvbTool.writeFile(vb, AvbTool.buildVbmeta(emptyList(), key, 5, 0L, 0, 0, 0))
            val info = AvbResign.inspect(vb)
            assertEquals("SHA512_RSA4096", info.algorithm)
            assertEquals(4096, info.keyBits)
            assertTrue(AvbResign.verify(vb))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resign_on_unsigned_image_copies_without_change() {
        val dir = createTempDir()
        try {
            val src = File(dir, "src.img")
            val dst = File(dir, "dst.img")
            src.writeBytes(vbmetaWithoutSignature())
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
            val result = AvbResign.resign(src, dst, key)
            assertTrue(result.avb)
            assertFalse(result.signed)
            assertEquals(src.readBytes().toList(), dst.readBytes().toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
