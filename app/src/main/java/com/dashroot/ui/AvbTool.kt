package com.dashroot.ui

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.PrivateKey
import java.util.TreeMap

/**
 * AvbTool —— 逐行复刻 avbtool 的三个动作：erase_footer / add_hash_footer / make_vbmeta_image。
 *
 * 移植来源：模块化/AVB-Resign 的 AvbTool.java（该类已和设备实际产物做过逐字节比对）。
 * 用途：DashRoot 的「非链式重签」——把被修补过的 init_boot 重新打上 AVB 尾部，
 * 再用「原 vbmeta 的描述符 + 新分区的描述符」重拼 vbmeta，最后整体用 testkey 签名。
 *
 * 所有整数字段大端序；vbmeta = header(256) + auth(round64(hash+sig)) + aux(round64(desc+key+pkmd))。
 */
internal object AvbTool {

    const val BLOCK = 4096
    private val BE: ByteOrder = ByteOrder.BIG_ENDIAN

    /* ---------------- 算法表（严格对齐 AOSP AvbAlgorithmType） ---------------- */

    fun hashBytesOf(alg: Int): Int = when (alg) {
        0 -> 0
        1, 2, 3 -> 32
        4, 5, 6 -> 64
        else -> throw IOException("不支持的 AVB 算法编号：" + alg)
    }

    fun sigBytesOf(alg: Int): Int = when (alg) {
        0 -> 0
        1, 4 -> 256
        2, 5 -> 512
        3, 6 -> 1024
        else -> throw IOException("不支持的 AVB 算法编号：" + alg)
    }

    /* ---------------- 描述符 ---------------- */

    internal class Desc {
        var tag = 0
        var raw: ByteArray = ByteArray(0)
        var partitionName: String? = null
        var key: String? = null
        var value: String? = null
        var imageSize: Long = 0
        var salt: ByteArray = ByteArray(0)
        var digest: ByteArray = ByteArray(0)
        var hashAlgorithm: String = ""
        var rollbackIndexLocation = 0
        var publicKey: ByteArray = ByteArray(0)
    }

    /** 解析一个镜像里全部描述符（保留原始字节，便于逐字节复刻）。 */
    fun descriptors(file: File): List<Desc> {
        val out = ArrayList<Desc>()
        RandomAccessFile(file, "r").use { rf ->
            val loc = AvbResign.locate(rf) ?: return out
            val hdr = AvbResign.read(rf, loc.voff, 256)
            val h = AvbResign.Hdr.parse(hdr)
            val aux = AvbResign.read(rf, loc.voff + 256 + h.authSize, h.auxSize)
            var pos = h.descOff
            val end = h.descOff + h.descSize
            while (pos + 16 <= end) {
                val tag = AvbResign.beLong(aux, pos)
                val nb = AvbResign.beLong(aux, pos + 8)
                if (nb <= 0L || nb > aux.size.toLong()) break
                val totalLong = 16L + ((nb + 7L) and 7L.inv())
                if (totalLong <= 16L || pos.toLong() + totalLong > end.toLong() || pos.toLong() + totalLong > aux.size.toLong()) break
                val total = totalLong.toInt()
                val raw = ByteArray(total)
                System.arraycopy(aux, pos, raw, 0, total)
                val d = Desc()
                d.tag = tag.toInt()
                d.raw = raw
                val body = pos + 16
                when (tag) {
                    4L -> {
                        val nl = AvbResign.beInt(aux, body + 4)
                        val pl = AvbResign.beInt(aux, body + 8)
                        d.rollbackIndexLocation = AvbResign.beInt(aux, body)
                        d.partitionName = String(aux, body + 76, nl.coerceIn(0, 64), StandardCharsets.UTF_8)
                            .split("\u0000")[0]
                        val pk = ByteArray(pl.coerceAtLeast(0))
                        val copy = minOf(pk.size, (aux.size - (body + 76 + nl)).coerceAtLeast(0))
                        if (copy > 0) System.arraycopy(aux, body + 76 + nl, pk, 0, copy)
                        d.publicKey = pk
                    }
                    2L -> {
                        d.imageSize = AvbResign.beLong(aux, body)
                        d.hashAlgorithm = String(aux, body + 8, 32, StandardCharsets.UTF_8).split("\u0000")[0]
                        val nl = AvbResign.beInt(aux, body + 40)
                        val sl = AvbResign.beInt(aux, body + 44)
                        val dl = AvbResign.beInt(aux, body + 48)
                        val p = body + 116
                        d.partitionName = String(aux, p, nl.coerceIn(0, 64), StandardCharsets.UTF_8)
                        val salt = ByteArray(sl.coerceAtLeast(0))
                        if (salt.isNotEmpty()) System.arraycopy(aux, p + nl, salt, 0, minOf(sl, aux.size - (p + nl)))
                        d.salt = salt
                        val digest = ByteArray(dl.coerceAtLeast(0))
                        if (digest.isNotEmpty()) {
                            System.arraycopy(aux, p + nl + sl, digest, 0, minOf(dl, aux.size - (p + nl + sl)))
                        }
                        d.digest = digest
                    }
                    1L -> {
                        val nl = AvbResign.beInt(aux, body + 88)
                        d.partitionName = String(aux, body + 164, nl.coerceIn(0, 64), StandardCharsets.UTF_8)
                            .split("\u0000")[0]
                    }
                    0L -> {
                        val kl = AvbResign.beInt(aux, body)
                        val vl = AvbResign.beInt(aux, body + 4)
                        val rest = ByteArray(total - 32)
                        if (rest.isNotEmpty()) System.arraycopy(aux, body + 16, rest, 0, rest.size)
                        val z1 = indexOf(rest, 0, 0.toByte())
                        d.key = String(rest, 0, if (z1 < 0) rest.size else z1, StandardCharsets.UTF_8)
                        val vs = if (z1 < 0) rest.size else z1 + 1
                        val z2 = indexOf(rest, vs, 0.toByte())
                        d.value = String(rest, vs, (if (z2 < 0) rest.size else z2) - vs, StandardCharsets.UTF_8)
                        if (kl < 0 || vl < 0) d.value = ""
                    }
                }
                out.add(d)
                pos += total
            }
        }
        return out
    }

    fun descClassName(tag: Int): String = when (tag) {
        0 -> "AvbPropertyDescriptor"
        1 -> "AvbHashtreeDescriptor"
        2 -> "AvbHashDescriptor"
        3 -> "AvbKernelCmdlineDescriptor"
        4 -> "AvbChainPartitionDescriptor"
        else -> "AvbUnknownDescriptor"
    }

    /* ---------------- 编码 ---------------- */

    fun encodeHashDescriptor(
        partitionName: String,
        imageSize: Long,
        hashAlgorithm: String,
        salt: ByteArray,
        digest: ByteArray,
    ): ByteArray {
        val name = partitionName.toByteArray(StandardCharsets.UTF_8)
        val bodyLen = 116 + name.size + salt.size + digest.size
        val nb = (bodyLen + 7) and 7.inv()
        val bb = ByteBuffer.allocate(16 + nb).order(BE)
        bb.putLong(2L)
        bb.putLong(nb.toLong())
        bb.putLong(imageSize)
        val alg = hashAlgorithm.toByteArray(StandardCharsets.UTF_8)
        bb.put(alg)
        for (i in alg.size until 32) bb.put(0)
        bb.putInt(name.size)
        bb.putInt(salt.size)
        bb.putInt(digest.size)
        bb.putInt(0)
        repeat(60) { bb.put(0) }
        bb.put(name)
        bb.put(salt)
        bb.put(digest)
        while (bb.position() < 16 + nb) bb.put(0)
        return bb.array()
    }

    /* ---------------- vbmeta 组装 ---------------- */

    fun buildVbmeta(
        descriptors: List<ByteArray>,
        key: PrivateKey,
        algId: Int,
        rollbackIndex: Long,
        flags: Int,
        rollbackIndexLocation: Int,
        minor: Int,
    ): ByteArray {
        val desc = ByteArrayOutputStream()
        for (d in descriptors) desc.write(d)
        val descBytes = desc.toByteArray()
        val pub = if (algId == 0) ByteArray(0) else AvbResign.pubBlob(key)

        val auxSize = roundUp(descBytes.size + pub.size, 64)
        val authSize = roundUp(hashBytesOf(algId) + sigBytesOf(algId), 64)

        val hdr = ByteArray(256)
        val hb = ByteBuffer.wrap(hdr).order(BE)
        hb.put('A'.code.toByte()); hb.put('V'.code.toByte()); hb.put('B'.code.toByte()); hb.put('0'.code.toByte())
        hb.putInt(1)
        hb.putInt(minor)
        hb.putLong(authSize.toLong())
        hb.putLong(auxSize.toLong())
        hb.putInt(algId)
        hb.putLong(0)
        hb.putLong(hashBytesOf(algId).toLong())
        hb.putLong(hashBytesOf(algId).toLong())
        hb.putLong(sigBytesOf(algId).toLong())
        hb.putLong(descBytes.size.toLong())
        hb.putLong(pub.size.toLong())
        hb.putLong((descBytes.size + pub.size).toLong())
        hb.putLong(0)
        hb.putLong(0)
        hb.putLong(descBytes.size.toLong())
        hb.putLong(rollbackIndex)
        hb.putInt(flags)
        hb.putInt(rollbackIndexLocation)
        val rel = "avbtool 1.3.0".toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(rel, 0, hdr, 128, rel.size)

        val aux = ByteArray(auxSize)
        System.arraycopy(descBytes, 0, aux, 0, descBytes.size)
        System.arraycopy(pub, 0, aux, descBytes.size, pub.size)

        var hash = ByteArray(0)
        var sig = ByteArray(0)
        if (algId != 0) {
            if (algId !in 1..6) throw IOException("不支持的 AVB 算法编号：" + algId)
            val sha512 = AvbResign.isSha512Algorithm(algId)
            val md = MessageDigest.getInstance(if (sha512) "SHA-512" else "SHA-256")
            md.update(hdr)
            md.update(aux)
            hash = md.digest()
            val data = ByteArray(hdr.size + aux.size)
            System.arraycopy(hdr, 0, data, 0, hdr.size)
            System.arraycopy(aux, 0, data, hdr.size, aux.size)
            val sg = java.security.Signature.getInstance(if (sha512) "SHA512withRSA" else "SHA256withRSA")
            sg.initSign(key)
            sg.update(data)
            sig = sg.sign()
        }

        val auth = ByteArray(authSize)
        System.arraycopy(hash, 0, auth, 0, hash.size)
        System.arraycopy(sig, 0, auth, hash.size, sig.size)

        val out = ByteArrayOutputStream()
        out.write(hdr)
        out.write(auth)
        out.write(aux)
        return out.toByteArray()
    }

    fun roundUp(v: Int, m: Int): Int = ((v + m - 1) / m) * m
    fun roundUp(v: Long, m: Long): Long = ((v + m - 1) / m) * m

    /* ---------------- erase_footer ---------------- */

    /** 若尾部有 AVB footer 则截断到 original_image_size；返回截断后的长度。 */
    fun eraseFooter(file: File): Long {
        RandomAccessFile(file, "rw").use { rf ->
            val len = rf.length()
            if (len >= 64) {
                val t = AvbResign.read(rf, len - 64, 64)
                if (t[0] == 'A'.code.toByte() && t[1] == 'V'.code.toByte() &&
                    t[2] == 'B'.code.toByte() && t[3] == 'f'.code.toByte()
                ) {
                    val orig = AvbResign.beLong(t, 12)
                    if (orig > 0 && orig <= len) {
                        rf.setLength(orig)
                        return orig
                    }
                }
            }
            return len
        }
    }

    /* ---------------- add_hash_footer ---------------- */

    fun addHashFooter(
        file: File,
        partitionSize: Long,
        partitionName: String,
        algId: Int,
        key: PrivateKey,
        rollbackIndex: Long,
        salt: ByteArray,
        propsRaw: List<ByteArray>,
    ) {
        val imageSize = eraseFooter(file)
        if (partitionSize % BLOCK != 0L) throw IOException("partition_size " + partitionSize + " 不是 " + BLOCK + " 的倍数")

        val payload = ByteArray(imageSize.toInt())
        RandomAccessFile(file, "r").use { rf ->
            rf.seek(0)
            rf.readFully(payload)
        }

        val sha512 = AvbResign.isSha512Algorithm(algId)
        val hashAlg = if (sha512) "sha512" else "sha256"
        val md = MessageDigest.getInstance(if (sha512) "SHA-512" else "SHA-256")
        md.update(salt)
        md.update(payload)
        val digest = md.digest()

        val hashDesc = encodeHashDescriptor(partitionName, imageSize, hashAlg, salt, digest)
        val descs = ArrayList<ByteArray>()
        descs.add(hashDesc)
        descs.addAll(propsRaw)
        val vbmeta = buildVbmeta(descs, key, algId, rollbackIndex, 0, 0, 0)

        val vbmetaOffset = roundUp(imageSize, BLOCK.toLong())
        val vbmetaPadded = ByteArray(roundUp(vbmeta.size.toLong(), BLOCK.toLong()).toInt())
        System.arraycopy(vbmeta, 0, vbmetaPadded, 0, vbmeta.size)

        val tail = partitionSize - vbmetaOffset - vbmetaPadded.size - BLOCK
        if (tail < 0) throw IOException("镜像过大，装不下 vbmeta/footer(partition=" + partitionSize + ")")

        RandomAccessFile(file, "rw").use { rf ->
            rf.setLength(0)
            rf.seek(0)
            rf.write(payload)
            if (vbmetaOffset > imageSize) rf.write(ByteArray((vbmetaOffset - imageSize).toInt()))
            rf.write(vbmetaPadded)
            rf.write(ByteArray(tail.toInt()))
            rf.write(ByteArray(BLOCK - 64))
            val footer = ByteArray(64)
            val fb = ByteBuffer.wrap(footer).order(BE)
            fb.put('A'.code.toByte()); fb.put('V'.code.toByte()); fb.put('B'.code.toByte()); fb.put('f'.code.toByte())
            fb.putInt(1)
            fb.putInt(0)
            fb.putLong(imageSize)
            fb.putLong(vbmetaOffset)
            fb.putLong(vbmeta.size.toLong())
            rf.write(footer)
        }
    }

    /* ---------------- make_vbmeta_image ---------------- */

    fun buildVbmetaFromImages(
        images: List<File>,
        key: PrivateKey,
        algId: Int,
        rollbackIndex: Long,
        flags: Int,
        rollbackIndexLocation: Int,
        paddingSize: Int,
    ): ByteArray {
        val props = ByteArrayOutputStream()
        val named = TreeMap<String, ByteArray>()
        for (img in images) {
            for (d in descriptors(img)) {
                if (d.tag == 0 || d.tag == 3) {
                    props.write(d.raw)
                } else if (d.partitionName != null) {
                    named[descClassName(d.tag) + "_" + d.partitionName] = d.raw
                } else {
                    props.write(d.raw)
                }
            }
        }
        val list = ArrayList<ByteArray>()
        if (props.size() > 0) list.add(props.toByteArray())
        for (entry in named.values) list.add(entry)
        val blob = buildVbmeta(list, key, algId, rollbackIndex, flags, rollbackIndexLocation, 0)
        if (paddingSize > 0) {
            val padded = ByteArray(roundUp(blob.size.toLong(), paddingSize.toLong()).toInt())
            System.arraycopy(blob, 0, padded, 0, blob.size)
            return padded
        }
        return blob
    }

    fun writeFile(dst: File, data: ByteArray) {
        FileOutputStream(dst).use { out ->
            out.write(data)
            out.fd.sync()
        }
    }

    fun readAll(input: InputStream): ByteArray = AvbResign.readAll(input)

    private fun indexOf(b: ByteArray, from: Int, v: Byte): Int {
        var i = from
        while (i < b.size) {
            if (b[i] == v) return i
            i++
        }
        return -1
    }
}
