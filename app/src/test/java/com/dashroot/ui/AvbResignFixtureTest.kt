package com.dashroot.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 与独立工具产物的逐字节对照。
 *
 * 需要宿主准备样本并在环境变量 DASHRoot_FIXTURE 指向的目录里放：
 *   factory-vbmeta.img / expect-vbmeta.img / factory-boot.img / expect-boot.img / testkey.pk8
 * 没有该变量时直接跳过，常规构建不受影响。
 */
class AvbResignFixtureTest {

    private val base: File? = System.getenv("DASHRoot_FIXTURE")?.let { File(it) }
        ?.takeIf { it.isDirectory && File(it, "testkey.pk8").isFile }

    @Test
    fun boot_is_byte_identical_to_reference_output() {
        val dir = base ?: return
        val key = File(dir, "testkey.pk8").inputStream().use { AvbResign.loadKey(it) }
        val out = File(dir, "out-boot.img")
        val result = AvbResign.resign(File(dir, "factory-boot.img"), out, key)
        assertTrue("重签后应能自校验", result.verified)
        assertTrue("应替换到链式描述符里的子公钥（boot 自身 header）", result.oldSha1 != result.newSha1)
        assertArrayEquals(File(dir, "expect-boot.img").readBytes(), out.readBytes())
    }

    @Test
    fun vbmeta_avb_region_matches_reference() {
        val dir = base ?: return
        val key = File(dir, "testkey.pk8").inputStream().use { AvbResign.loadKey(it) }
        val out = File(dir, "out-vbmeta.img")
        val result = AvbResign.resign(File(dir, "factory-vbmeta.img"), out, key)
        assertTrue("重签后应能自校验", result.verified)
        assertTrue("vbmeta 至少替换 1 处链式子公钥", result.chainKeysReplaced >= 1)
        // 参考件是 12288 字节的打包件，尾部填充与 65536 的转储件不同，只比 AVB 区。
        val expect = File(dir, "expect-vbmeta.img").readBytes()
        assertArrayEquals(expect, out.readBytes().copyOf(expect.size))
    }
}
