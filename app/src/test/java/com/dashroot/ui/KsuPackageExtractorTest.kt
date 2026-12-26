package com.dashroot.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KsuPackageExtractorTest {
    @get:Rule val temp = TemporaryFolder()
    private val elf = byteArrayOf(0x7f, 0x45, 0x4c, 0x46) + ByteArray(90_000) { it.toByte() }
    private val cli = "lib/arm64-v8a/libksud.so"
    private val module = "android15-6.6_kernelsu.ko"
    private val extractor = KsuPackageExtractor

    private fun apk(vararg entries: Pair<String, ByteArray>): File {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return file
    }

    @Test fun extractsOnlySelectedBasenamesAndLeavesApkUntouched() {
        val source = apk(
            "classes.dex" to byteArrayOf(0), "assets/" to byteArrayOf(),
            "lib/x86_64/libksud.so" to byteArrayOf(1), cli to elf,
            "assets/$module" to "module".toByteArray(), "assets/android14-6.1.ko" to byteArrayOf(3),
            "assets/ksuinit" to "init".toByteArray(), "other/ksuinit" to byteArrayOf(4),
            "assets/nested/$module" to byteArrayOf(5), "assets/unknown.ko" to byteArrayOf(6),
        )
        val before = sha256Of(source)
        val dir = File(temp.root, "outputs")
        val result = extractor.extractFromApk(source, dir)
        assertEquals(source, result.apkFile)
        assertEquals(before, sha256Of(source))
        assertEquals(File(dir, "libksud.so"), result.ksudFile)
        assertArrayEquals(elf, result.ksudFile!!.readBytes())
        assertEquals(sha256Of(result.ksudFile), result.ksudSha256)
        assertEquals("init", result.ksuinitFile!!.readText())
        assertEquals(setOf("android15-6.6", "android14-6.1"), result.lkmFilesByKmi.keys)
        assertEquals("module", result.lkmFilesByKmi.getValue("android15-6.6").readText())
        assertEquals(setOf("libksud.so", "ksuinit", module, "android14-6.1.ko"), dir.list()!!.toSet())
    }

    @Test fun randomizedCliFiltersByAbiPatternExclusionsSizeAndElfHeader() {
        val naming = CliNaming.Randomized(setOf("libskip.so"), 1024L)
        val source = apk(
            "lib/arm64-v8a/libSKIP.so" to elf, "lib/x86/libwrong.so" to elf,
            "lib/arm64-v8a/libx.so" to elf, "lib/arm64-v8a/libtiny.so" to elf.copyOf(10),
            "lib/arm64-v8a/libtext.so" to ByteArray(2048), "lib/arm64-v8a/libAbc_123.so" to elf,
        )
        val dir = temp.newFolder()
        val result = extractor.extractFromApk(source, dir, naming)
        assertEquals("libAbc_123.so", result.ksudFile!!.name)
        assertArrayEquals(elf, result.ksudFile.readBytes())
        assertEquals(sha256Of(result.ksudFile), result.ksudSha256)
        assertEquals(1, dir.list()!!.size)
        assertNull(result.ksuinitFile)
        assertTrue(result.lkmFilesByKmi.isEmpty())
    }

    @Test fun missingCliIsOptionalButBadFixedElfAndAmbiguousLibrariesAreRejected() {
        val result = extractor.extractFromApk(apk("assets/ksuinit" to byteArrayOf(7)), temp.newFolder())
        assertNull(result.ksudFile)
        assertEquals("", result.ksudSha256)
        val dir = temp.newFolder()
        assertThrows(IllegalArgumentException::class.java) {
            extractor.extractFromApk(apk(cli to "ELF".toByteArray()), dir)
        }
        val two = apk("lib/arm64-v8a/libaaaa.so" to elf, "lib/arm64-v8a/libbbbb.so" to elf)
        assertThrows(IllegalArgumentException::class.java) {
            extractor.extractFromApk(two, dir, CliNaming.Randomized(emptySet(), 0L))
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun rejectsTraversalEvenOnIgnoredEntriesAndNeverPublishesPartialOutput() {
        for (path in listOf("../bad", "assets/../ksuinit", "assets/..\\bad", "/abs", "C:/abs", "lib/a..b")) {
            val dir = temp.newFolder()
            val source = apk(cli to elf, path to byteArrayOf(1))
            assertThrows(IllegalArgumentException::class.java) { extractor.extractFromApk(source, dir) }
            assertFalse(File(temp.root, "bad").exists())
            assertTrue(dir.list()!!.isEmpty())
        }
    }

    @Test fun oversizedDeflatedEntryWithoutDeclaredLengthIsBoundedEvenIfIgnored() {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("ignored"))
            val block = ByteArray(1024 * 1024)
            repeat(65) { zip.write(block) }
        }
        val dir = temp.newFolder()
        assertThrows(IllegalArgumentException::class.java) { extractor.extractFromApk(file, dir) }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun normalizesKernelReleasesAndCanonicalKmi() {
        assertEquals("android15-6.6", extractor.normalizeKmi("6.6.139-android15-8-g123abc"))
        assertEquals("android15-6.6", extractor.normalizeKmi(" android15-6.6 "))
        assertEquals("android14-6.1", extractor.normalizeKmi("Linux version 6.1.92-android14-11-gabc"))
        assertEquals("android13-5.15", extractor.normalizeKmi("ANDROID13-5.15_kernelsu.ko"))
        for (bad in listOf(null, "", "unknown", "android15-8", "6.6.139", "6.6.1 unrelated android15")) {
            assertNull(extractor.normalizeKmi(bad))
        }
    }

    @Test fun bootScanHandlesReleaseAndPartialDigitsAcrossBlockBoundary() {
        val block = 256 * 1024
        for ((text, split) in listOf(
            "6.6.139-android15-8-gabcd" to 5,
            "6.6.139-android15-8-gabcd" to "6.6.139-android1".length,
            "android15-6.6" to 9,
        )) {
            val file = temp.newFile()
            RandomAccessFile(file, "rw").use {
                it.seek((block - split).toLong())
                it.writeBytes(text)
            }
            assertEquals("android15-6.6", extractor.detectKmiFromBootImage(file))
        }
    }

    @Test fun bootScanStopsAt48MiB() {
        val file = temp.newFile()
        RandomAccessFile(file, "rw").use {
            it.seek(48L * 1024 * 1024)
            it.writeBytes("android15-6.6")
        }
        assertNull(extractor.detectKmiFromBootImage(file))
    }
}
