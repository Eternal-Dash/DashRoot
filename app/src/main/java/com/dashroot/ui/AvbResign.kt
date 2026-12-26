package com.dashroot.ui

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec

/**
 * AVB(vbmeta) 原位换钥重签，纯 Kotlin 实现。
 *
 * 与模块化目录里 AVB-Resign 的 Avb.java 逐行等价：
 *   - 只替换公钥（自身 + 链式描述符内嵌的子公钥），保留描述符、salt、rollback、填充；
 *   - 重算 hash（header 拼 aux）并用 PKCS#1 v1.5 重新签名；
 *   - 源文件全程只读，所有写入都发生在副本上。
 *
 * AVB 所有整数字段都是大端序。
 */
internal data class AvbInfo(
    val avb: Boolean,
    val signed: Boolean,
    val source: String,
    val algorithm: String,
    val keyBits: Int,
    val keySha1: String,
    val descriptorCount: Int,
    val chainCount: Int,
    val rollbackIndex: Long,
)

internal data class AvbResult(
    val avb: Boolean,
    val signed: Boolean,
    val verified: Boolean,
    val chainKeysReplaced: Int,
    val algorithm: String,
    val oldBits: Int,
    val oldSha1: String,
    val newSha1: String,
)

internal object AvbResign {

    private val BE: ByteOrder = ByteOrder.BIG_ENDIAN

    internal class Hdr(
        val authSize: Int, val auxSize: Int, val algo: Int,
        val hashOff: Int, val hashSize: Int, val sigOff: Int, val sigSize: Int,
        val pkOff: Int, val pkSize: Int, val descOff: Int, val descSize: Int,
        val rollback: Long,
        val flags: Int,
        val rollbackIndexLocation: Int = 0,
        val requiredMinor: Int = 0,
    ) {
        companion object {
            fun parse(b: ByteArray): Hdr {
                require(b.size >= 256 && b[0] == 'A'.code.toByte() && b[1] == 'V'.code.toByte() &&
                    b[2] == 'B'.code.toByte() && b[3] == '0'.code.toByte()) { "不是 AVB0 头" }
                val bb = ByteBuffer.wrap(b, 0, 256).order(BE)
                bb.position(8)
                val requiredMinor = bb.int
                val authSize = bb.long.toInt()
                val auxSize = bb.long.toInt()
                val algo = bb.int
                val hashOff = bb.long.toInt()
                val hashSize = bb.long.toInt()
                val sigOff = bb.long.toInt()
                val sigSize = bb.long.toInt()
                val pkOff = bb.long.toInt()
                val pkSize = bb.long.toInt()
                bb.long
                bb.long
                val descOff = bb.long.toInt()
                val descSize = bb.long.toInt()
                val rollback = bb.long
                val flags = bb.int
                val rollbackLoc = bb.int
                return Hdr(authSize, auxSize, algo, hashOff, hashSize, sigOff, sigSize,
                    pkOff, pkSize, descOff, descSize, rollback, flags, rollbackLoc, requiredMinor)
            }
        }
    }

    internal class Loc(val voff: Long, val vsize: Long, val source: String)

    fun loadKey(stream: InputStream): PrivateKey {
        val der = stream.use { readAll(it) }
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
    }

    fun pubBlob(key: PrivateKey): ByteArray {
        val k = key as RSAPrivateCrtKey
        val n = k.modulus
        val bits = n.bitLength()
        val m32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = n.modInverse(m32).negate().mod(m32)
        val rr = BigInteger.ONE.shiftLeft(2 * bits).mod(n)
        val size = bits / 8
        val out = ByteArray(8 + 2 * size)
        val bb = ByteBuffer.wrap(out).order(BE)
        bb.putInt(bits)
        bb.putInt(n0inv.toInt())
        putFixed(bb, n, size)
        putFixed(bb, rr, size)
        return out
    }

    fun sha1Hex(bytes: ByteArray): String =
        hex(MessageDigest.getInstance("SHA-1").digest(bytes))

    fun inspect(file: File): AvbInfo {
        RandomAccessFile(file, "r").use { rf ->
            val loc = locate(rf) ?: return AvbInfo(false, false, "-", "NONE", 0, "", 0, 0, 0)
            val hdr = read(rf, loc.voff, 256)
            val h = Hdr.parse(hdr)
            val aux = read(rf, loc.voff + 256 + h.authSize, h.auxSize)
            var bits = 0
            var keySha1 = ""
            if (h.pkSize > 0 && h.pkOff + h.pkSize <= aux.size) {
                val pk = aux.copyOfRange(h.pkOff, h.pkOff + h.pkSize)
                bits = beInt(pk, 0)
                keySha1 = sha1Hex(pk)
            }
            var descriptors = 0
            var chain = 0
            var pos = h.descOff
            val end = h.descOff + h.descSize
            while (pos + 16 <= end && pos + 16 <= aux.size) {
                val tag = beLong(aux, pos)
                val nb = beLong(aux, pos + 8)
                if (nb <= 0L || nb > aux.size.toLong()) break
                val step = 16L + ((nb + 7L) and 7L.inv())
                if (step <= 16L || pos.toLong() + step > end.toLong() || pos.toLong() + step > aux.size.toLong()) break
                descriptors++
                if (tag == 4L) chain++
                pos += step.toInt()
            }
            return AvbInfo(true, h.algo != 0, loc.source, algName(h.algo), bits, keySha1,
                descriptors, chain, h.rollback)
        }
    }

    fun resign(src: File, dst: File, key: PrivateKey): AvbResult {
        copy(src, dst)
        var chainKeys = 0
        var algorithm = "NONE"
        var oldBits = 0
        var oldSha1 = ""
        var newSha1 = ""
        var selected = false
        var avb = false

        RandomAccessFile(dst, "rw").use { rf ->
            val loc = locate(rf)
            if (loc == null) return AvbResult(false, false, true, 0, "NONE", 0, "", "")
            avb = true
            val hdr = read(rf, loc.voff, 256)
            val h = Hdr.parse(hdr)
            algorithm = algName(h.algo)
            if (h.algo == 0) return AvbResult(true, false, true, 0, algorithm, 0, "", "")

            val aux = read(rf, loc.voff + 256 + h.authSize, h.auxSize)
            val oldPk = aux.copyOfRange(h.pkOff, h.pkOff + h.pkSize)
            oldBits = beInt(oldPk, 0)
            oldSha1 = sha1Hex(oldPk)

            val pk = pubBlob(key)
            if (pk.size != h.pkSize) {
                throw IOException("新密钥尺寸与原公钥不一致(只做等长换钥)")
            }
            System.arraycopy(pk, 0, aux, h.pkOff, pk.size)
            newSha1 = sha1Hex(pk)

            var pos = h.descOff
            val end = h.descOff + h.descSize
            while (pos + 16 <= end) {
                val tag = beLong(aux, pos)
                val nb = beLong(aux, pos + 8)
                if (nb <= 0L || nb > aux.size.toLong()) throw IOException("AVB 描述符长度异常")
                val body = pos + 16
                val step = ((nb + 7L) and 7L.inv())
                if (body.toLong() + step > end.toLong() || body.toLong() + step > aux.size.toLong()) {
                    throw IOException("AVB 描述符越界")
                }
                if (tag == 4L && body + 76 <= aux.size) {
                    val nameLen = beInt(aux, body + 4)
                    val pkLen = beInt(aux, body + 8)
                    val child = body + 76 + nameLen
                    if (nameLen >= 0 && pkLen == pk.size && child >= body + 76 && child + pkLen <= body + step.toInt()) {
                        System.arraycopy(pk, 0, aux, child, pkLen)
                        chainKeys++
                    }
                }
                pos = body + step.toInt()
            }
            selected = true

            if (h.algo !in 1..6) throw IOException("不支持的 AVB 算法编号：" + h.algo)
            val sha512 = isSha512Algorithm(h.algo)
            val mdAlg = if (sha512) "SHA-512" else "SHA-256"
            val sigAlg = if (sha512) "SHA512withRSA" else "SHA256withRSA"

            val md = MessageDigest.getInstance(mdAlg)
            md.update(hdr)
            md.update(aux)
            val digest = md.digest()

            val sg = Signature.getInstance(sigAlg)
            sg.initSign(key)
            sg.update(hdr)
            sg.update(aux)
            val sig = sg.sign()
            if (sig.size != h.sigSize) throw IOException("签名长度与 header 声明不符")

            rf.seek(loc.voff + 256 + h.authSize)
            rf.write(aux)
            rf.seek(loc.voff + 256 + h.hashOff)
            rf.write(digest, 0, minOf(digest.size, h.hashSize))
            rf.seek(loc.voff + 256 + h.sigOff)
            rf.write(sig)
        }
        val verified = verify(dst)
        return AvbResult(avb, selected, verified, chainKeys, algorithm, oldBits, oldSha1, newSha1)
    }

    fun verify(file: File): Boolean {
        return try {
            RandomAccessFile(file, "r").use { rf ->
                val loc = locate(rf) ?: return false
                val hdr = read(rf, loc.voff, 256)
                val h = Hdr.parse(hdr)
                if (h.algo == 0) return true
                if (h.algo !in 1..6) return false
                val aux = read(rf, loc.voff + 256 + h.authSize, h.auxSize)
                val auth = read(rf, loc.voff + 256, h.authSize)
                val sha512 = isSha512Algorithm(h.algo)
                val md = MessageDigest.getInstance(if (sha512) "SHA-512" else "SHA-256")
                md.update(hdr)
                md.update(aux)
                val digest = md.digest()
                val stored = ByteArray(h.hashSize)
                System.arraycopy(auth, h.hashOff, stored, 0, minOf(h.hashSize, auth.size - h.hashOff))
                if (!MessageDigest.isEqual(digest, stored)) return false
                val pk = aux.copyOfRange(h.pkOff, h.pkOff + h.pkSize)
                val bits = beInt(pk, 0)
                val kk = bits / 8
                val nb = pk.copyOfRange(8, 8 + kk)
                val pub = KeyFactory.getInstance("RSA")
                    .generatePublic(RSAPublicKeySpec(BigInteger(1, nb), BigInteger.valueOf(65537)))
                val sg = Signature.getInstance(if (sha512) "SHA512withRSA" else "SHA256withRSA")
                sg.initVerify(pub)
                sg.update(hdr)
                sg.update(aux)
                val sig = ByteArray(h.sigSize)
                System.arraycopy(auth, h.sigOff, sig, 0, minOf(h.sigSize, auth.size - h.sigOff))
                sg.verify(sig)
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun locate(rf: RandomAccessFile): Loc? {
        val len = rf.length()
        if (len >= 64) {
            val t = read(rf, len - 64, 64)
            if (t[0] == 'A'.code.toByte() && t[1] == 'V'.code.toByte() &&
                t[2] == 'B'.code.toByte() && t[3] == 'f'.code.toByte()) {
                val voff = beLong(t, 20)
                if (voff > 0 && voff + 256 <= len) return Loc(voff, beLong(t, 28), "footer")
            }
        }
        if (len >= 256) {
            val b = read(rf, 0, 4)
            if (b[0] == 'A'.code.toByte() && b[1] == 'V'.code.toByte() &&
                b[2] == 'B'.code.toByte() && b[3] == '0'.code.toByte()) {
                val h = Hdr.parse(read(rf, 0, 256))
                return Loc(0, 256L + h.authSize + h.auxSize, "raw")
            }
        }
        return null
    }

    internal fun read(rf: RandomAccessFile, off: Long, n: Int): ByteArray {
        val b = ByteArray(n)
        rf.seek(off)
        var got = 0
        while (got < n) {
            val k = rf.read(b, got, n - got)
            if (k < 0) break
            got += k
        }
        if (got != n) throw IOException("读取越界")
        return b
    }

    private fun copy(src: File, dst: File) {
        if (dst.exists() && !dst.delete()) throw IOException("输出文件被占用")
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { output ->
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            }
        }
    }

    internal fun readAll(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    internal fun beInt(b: ByteArray, off: Int): Int = ByteBuffer.wrap(b, off, 4).order(BE).int

    internal fun beLong(b: ByteArray, off: Int): Long = ByteBuffer.wrap(b, off, 8).order(BE).long

    private fun putFixed(bb: ByteBuffer, v: BigInteger, size: Int) {
        val b = v.toByteArray()
        if (b.size == size) { bb.put(b); return }
        val out = ByteArray(size)
        val copy = minOf(size, b.size)
        System.arraycopy(b, b.size - copy, out, size - copy, copy)
        bb.put(out)
    }

    private fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) {
            sb.append(Character.forDigit((x.toInt() shr 4) and 0xF, 16))
            sb.append(Character.forDigit(x.toInt() and 0xF, 16))
        }
        return sb.toString()
    }

    /** AOSP external/avb AvbAlgorithmType 标准编号：4/5/6 为 SHA-512，1/2/3 为 SHA-256。 */
    internal fun isSha512Algorithm(id: Int): Boolean = id == 4 || id == 5 || id == 6

    fun algName(id: Int): String = when (id) {
        0 -> "NONE"
        1 -> "SHA256_RSA2048"
        2 -> "SHA256_RSA4096"
        3 -> "SHA256_RSA8192"
        4 -> "SHA512_RSA2048"
        5 -> "SHA512_RSA4096"
        6 -> "SHA512_RSA8192"
        else -> "UNKNOWN($id)"
    }
}
