package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator

/** 第二阶段写入前的成对校验：vbmeta 与 init_boot 必须互相认账。 */
class FinalProductCheckTest {

    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
    private val keySha1 = AvbResign.sha1Hex(AvbResign.pubBlob(key))

    private fun buildPair(dir: File): Pair<File, File> {
        val initBoot = File(dir, "init_boot.img")
        initBoot.writeBytes(ByteArray(4096) { (it * 13 + 5).toByte() })
        AvbTool.addHashFooter(initBoot, 65536, "init_boot", 0, key, 0, ByteArray(32) { 7 }, emptyList())
        val vbmeta = File(dir, "vbmeta.img")
        AvbTool.writeFile(vbmeta, AvbTool.buildVbmetaFromImages(listOf(initBoot), key, 1, 0, 0, 0, AvbTool.BLOCK))
        return initBoot to vbmeta
    }

    @Test
    fun matchesWhenVbmetaDescribesThisInitBoot() {
        val dir = createTempDir()
        try {
            val (initBoot, vbmeta) = buildPair(dir)
            assertEquals(4096L, FinalProductCheck.verifyPair(vbmeta, initBoot, keySha1))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsInitBootThatDoesNotMatchTheDescriptor() {
        val dir = createTempDir()
        try {
            val (initBoot, vbmeta) = buildPair(dir)
            // 换一个内容不同的 init_boot：摘要必然对不上
            val other = File(dir, "other_init_boot.img")
            other.writeBytes(ByteArray(4096) { 1 })
            AvbTool.addHashFooter(other, 65536, "init_boot", 0, key, 0, ByteArray(32) { 7 }, emptyList())
            assertThrows(IllegalStateException::class.java) {
                FinalProductCheck.verifyPair(vbmeta, other, keySha1)
            }
            // 原文仍应通过（证明是内容比对而不是每次都抛）
            assertEquals(4096L, FinalProductCheck.verifyPair(vbmeta, initBoot, keySha1))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsVbmetaSignedByAnotherKey() {
        val dir = createTempDir()
        try {
            val (initBoot, vbmeta) = buildPair(dir)
            val foreign = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val foreignSha1 = AvbResign.sha1Hex(AvbResign.pubBlob(foreign.private))
            assertThrows(IllegalStateException::class.java) {
                FinalProductCheck.verifyPair(vbmeta, initBoot, foreignSha1)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsVbmetaWithCorruptedSignature() {
        val dir = createTempDir()
        try {
            val (initBoot, vbmeta) = buildPair(dir)
            val bytes = vbmeta.readBytes()
            bytes[300] = (bytes[300].toInt() xor 0xFF).toByte()
            vbmeta.writeBytes(bytes)
            assertThrows(IllegalStateException::class.java) {
                FinalProductCheck.verifyPair(vbmeta, initBoot, keySha1)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nodesFollowTheRunningSlot() {
        assertEquals("/dev/block/by-name/boot_a", FinalProductCheck.node("boot.img", "_a"))
        assertEquals("/dev/block/by-name/init_boot_a", FinalProductCheck.node("init_boot.img", "_a"))
        assertEquals("/dev/block/by-name/vbmeta_b", FinalProductCheck.node("vbmeta.img", "_b"))
        assertEquals(listOf("init_boot.img", "vbmeta.img"), FinalProductCheck.FILES)
        assertEquals(listOf("init_boot.img", "vbmeta.img"), FinalProductCheck.filesFor(kpmEnabled = false))
        assertEquals(listOf("boot.img", "init_boot.img", "vbmeta.img"), FinalProductCheck.filesFor(kpmEnabled = true))
    }
}
