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

    /* ---------------- erase_footer & 只读 footer 解析 ---------------- */

    internal data class FooterInfo(
        val originalImageSize: Long,
        val vbmetaOffset: Long,
        val vbmetaSize: Long,
    )

    internal data class ChainedVerifyResult(
        val partitionName: String,
        val imageSize: Long,
        val partitionSize: Long,
        val rollbackIndex: Long,
        val parentRollbackLocation: Int,
        val algorithm: String,
        val hashAlgorithm: String,
        val publicKeySha1: String,
    )

    /** 只读解析末尾 64 B AVBf footer；没有尾部返回 null，有魔数但越界直接抛异常。 */
    fun readFooter(file: File): FooterInfo? {
        RandomAccessFile(file, "r").use { rf ->
            val len = rf.length()
            if (len < 64L) return null
            val t = AvbResign.read(rf, len - 64L, 64)
            if (t[0] != 'A'.code.toByte() || t[1] != 'V'.code.toByte() ||
                t[2] != 'B'.code.toByte() || t[3] != 'f'.code.toByte()
            ) {
                return null
            }
            val orig = AvbResign.beLong(t, 12)
            val voff = AvbResign.beLong(t, 20)
            val vsize = AvbResign.beLong(t, 28)
            if (orig <= 0L || orig > len - 64L || voff < orig || vsize < 256L || voff + vsize > len - 64L) {
                throw IOException("AVB footer 偏移或长度越界(orig=$orig, voff=$voff, vsize=$vsize, len=$len)")
            }
            return FooterInfo(orig, voff, vsize)
        }
    }

    /** 提取镜像 AVB0 头部携带的完整公钥字节；未签名或无 AVB 头返回 null。 */
    fun extractPublicKeyBytes(file: File): ByteArray? = RandomAccessFile(file, "r").use { rf ->
        val loc = AvbResign.locate(rf) ?: return null
        val hdr = AvbResign.read(rf, loc.voff, 256)
        val h = AvbResign.Hdr.parse(hdr)
        if (h.algo == 0 || h.pkSize <= 0) return null
        val aux = AvbResign.read(rf, loc.voff + 256L + h.authSize, h.auxSize)
        if (h.pkOff < 0 || h.pkOff + h.pkSize > aux.size) throw IOException("AVB 公钥区间越界")
        aux.copyOfRange(h.pkOff, h.pkOff + h.pkSize)
    }

    /** 流式计算 Hash(salt || file[0:imageSize])，支持 sha256 / sha512，峰值堆内存恒定 1 MiB。 */
    fun streamDigest(file: File, imageSize: Long, hashAlgorithm: String, salt: ByteArray): ByteArray {
        val jca = when (hashAlgorithm.lowercase()) {
            "sha256", "sha-256", "" -> "SHA-256"
            "sha512", "sha-512" -> "SHA-512"
            else -> throw IOException("不支持的载荷哈希算法：$hashAlgorithm")
        }
        val md = MessageDigest.getInstance(jca)
        if (salt.isNotEmpty()) md.update(salt)
        RandomAccessFile(file, "r").use { rf ->
            if (imageSize < 0L || imageSize > rf.length()) {
                throw IOException("摘要长度越界(imageSize=$imageSize, fileLen=${rf.length()})")
            }
            val buffer = ByteArray(1 shl 20)
            var left = imageSize
            rf.seek(0L)
            while (left > 0L) {
                val want = minOf(buffer.size.toLong(), left).toInt()
                val read = rf.read(buffer, 0, want)
                if (read <= 0) throw IOException("流式读取镜像提前结束")
                md.update(buffer, 0, read)
                left -= read
            }
        }
        return md.digest()
    }

    /** 若尾部有 AVB footer 则截断到 original_image_size；返回截断后的长度。 */
    fun eraseFooter(file: File): Long {
        val footer = readFooter(file)
        if (footer != null) {
            RandomAccessFile(file, "rw").use { rf ->
                rf.setLength(footer.originalImageSize)
            }
            return footer.originalImageSize
        }
        return file.length()
    }

    /* ---------------- add_hash_footer（纯流式，大镜像零 OOM） ---------------- */

    fun addHashFooter(
        file: File,
        partitionSize: Long,
        partitionName: String,
        algId: Int,
        key: PrivateKey,
        rollbackIndex: Long,
        salt: ByteArray,
        propsRaw: List<ByteArray>,
        hashAlgorithm: String? = null,
        headerFlags: Int = 0,
        rollbackIndexLocation: Int = 0,
    ) {
        if (partitionSize <= 0L || partitionSize % BLOCK != 0L) {
            throw IOException("partition_size $partitionSize 不是 $BLOCK 的正倍数")
        }
        val existingFooter = readFooter(file)
        val imageSize = existingFooter?.originalImageSize ?: file.length()
        if (imageSize <= 0L) throw IOException("镜像有效载荷为空($partitionName)")

        val resolvedHashAlg = hashAlgorithm?.takeIf { it.isNotBlank() }?.lowercase()
            ?: if (AvbResign.isSha512Algorithm(algId)) "sha512" else "sha256"
        val digest = streamDigest(file, imageSize, resolvedHashAlg, salt)
        val hashDesc = encodeHashDescriptor(partitionName, imageSize, resolvedHashAlg, salt, digest)
        val descs = ArrayList<ByteArray>(1 + propsRaw.size).apply {
            add(hashDesc)
            addAll(propsRaw)
        }
        val vbmeta = buildVbmeta(descs, key, algId, rollbackIndex, headerFlags, rollbackIndexLocation, 0)
        val vbmetaOffset = roundUp(imageSize, BLOCK.toLong())
        val vbmetaPaddedLen = roundUp(vbmeta.size.toLong(), BLOCK.toLong())
        val tail = partitionSize - vbmetaOffset - vbmetaPaddedLen - BLOCK.toLong()
        if (tail < 0L) {
            throw IOException("镜像过大，装不下 vbmeta/footer(payload=$imageSize, partition=$partitionSize)")
        }

        // 前置容量全部校验通过后再修改文件，避免容量失败时把源文件截断破坏。
        RandomAccessFile(file, "rw").use { rf ->
            if (rf.length() != imageSize) rf.setLength(imageSize)
            rf.seek(imageSize)
            writeZeros(rf, vbmetaOffset - imageSize)
            rf.write(vbmeta)
            writeZeros(rf, vbmetaPaddedLen - vbmeta.size.toLong())
            writeZeros(rf, tail)
            writeZeros(rf, (BLOCK - 64).toLong())
            rf.write(encodeFooter(imageSize, vbmetaOffset, vbmeta.size.toLong()))
            rf.fd.sync()
        }
    }

    /** 只读源文件 src，将净载荷流式复制到 dst 并打上链式/非链式 AVB 尾部（不改动 src）。 */
    fun addHashFooterToCopy(
        src: File,
        dst: File,
        partitionSize: Long,
        partitionName: String,
        algId: Int,
        key: PrivateKey,
        rollbackIndex: Long,
        salt: ByteArray,
        propsRaw: List<ByteArray>,
        hashAlgorithm: String? = null,
        headerFlags: Int = 0,
        rollbackIndexLocation: Int = 0,
    ) {
        if (partitionSize <= 0L || partitionSize % BLOCK != 0L) {
            throw IOException("partition_size $partitionSize 不是 $BLOCK 的正倍数")
        }
        val imageSize = readFooter(src)?.originalImageSize ?: src.length()
        if (imageSize <= 0L) throw IOException("源镜像有效载荷为空($partitionName)")

        val resolvedHashAlg = hashAlgorithm?.takeIf { it.isNotBlank() }?.lowercase()
            ?: if (AvbResign.isSha512Algorithm(algId)) "sha512" else "sha256"
        val jca = when (resolvedHashAlg) {
            "sha256", "sha-256" -> "SHA-256"
            "sha512", "sha-512" -> "SHA-512"
            else -> throw IOException("不支持的载荷哈希算法：$resolvedHashAlg")
        }
        val vbmetaOffset = roundUp(imageSize, BLOCK.toLong())
        // 粗检最低空间（至少 1 个 block 的 vbmeta + 1 个 block 的 footer），写完后再精检。
        if (vbmetaOffset + 2L * BLOCK > partitionSize) {
            throw IOException("镜像过大，装不下 vbmeta/footer(payload=$imageSize, partition=$partitionSize)")
        }
        if (dst.exists() && !dst.delete()) throw IOException("无法清理旧临时文件：${dst.name}")

        val md = MessageDigest.getInstance(jca)
        if (salt.isNotEmpty()) md.update(salt)
        RandomAccessFile(src, "r").use { input ->
            RandomAccessFile(dst, "rw").use { output ->
                output.setLength(0L)
                val buffer = ByteArray(1 shl 20)
                var left = imageSize
                input.seek(0L)
                while (left > 0L) {
                    val want = minOf(buffer.size.toLong(), left).toInt()
                    val read = input.read(buffer, 0, want)
                    if (read <= 0) throw IOException("复制源镜像提前结束")
                    md.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                    left -= read
                }
                val digest = md.digest()
                val hashDesc = encodeHashDescriptor(partitionName, imageSize, resolvedHashAlg, salt, digest)
                val descs = ArrayList<ByteArray>(1 + propsRaw.size).apply {
                    add(hashDesc)
                    addAll(propsRaw)
                }
                val vbmeta = buildVbmeta(descs, key, algId, rollbackIndex, headerFlags, rollbackIndexLocation, 0)
                val vbmetaPaddedLen = roundUp(vbmeta.size.toLong(), BLOCK.toLong())
                val tail = partitionSize - vbmetaOffset - vbmetaPaddedLen - BLOCK.toLong()
                if (tail < 0L) {
                    throw IOException("镜像过大，装不下 vbmeta/footer(payload=$imageSize, partition=$partitionSize)")
                }
                writeZeros(output, vbmetaOffset - imageSize)
                output.write(vbmeta)
                writeZeros(output, vbmetaPaddedLen - vbmeta.size.toLong())
                writeZeros(output, tail)
                writeZeros(output, (BLOCK - 64).toLong())
                output.write(encodeFooter(imageSize, vbmetaOffset, vbmeta.size.toLong()))
                output.fd.sync()
            }
        }
    }

    /**
     * 纯 Kotlin 父子链式验收器（对标 AOSP avb_slot_verify 链式校验语义）：
     * 校验父 vbmeta 的 CHAIN(partitionName) 完整公钥字节 == 子镜像 VBMeta 公钥字节 == expectedPublicKey，
     * 校验父子签名均通过、子头 flags==0 / rollbackIndexLocation==0、子 HASH(partitionName) 摘要与载荷一致。
     */
    fun verifyChainedPartition(
        parentVbmeta: File,
        childImage: File,
        partitionName: String,
        expectedPublicKey: ByteArray,
        expectedPartitionSize: Long? = null,
        expectedRollbackIndex: Long? = null,
    ): ChainedVerifyResult {
        val parentInfo = AvbResign.inspect(parentVbmeta)
        check(parentInfo.avb && parentInfo.signed) { "父 vbmeta 未签名或不是有效 AVB 镜像" }
        check(AvbResign.verify(parentVbmeta)) { "父 vbmeta 签名自检未通过" }
        val parentPk = extractPublicKeyBytes(parentVbmeta) ?: error("父 vbmeta 缺少公钥")
        check(MessageDigest.isEqual(parentPk, expectedPublicKey)) {
            "父 vbmeta 公钥与预期 testkey 不一致(${AvbResign.sha1Hex(parentPk).take(16)})"
        }

        val parentDescs = descriptors(parentVbmeta)
        val chains = parentDescs.filter { it.tag == 4 && it.partitionName == partitionName }
        check(chains.size == 1) { "父 vbmeta 中 CHAIN($partitionName) 数量异常(${chains.size})" }
        check(parentDescs.none { (it.tag == 1 || it.tag == 2) && it.partitionName == partitionName }) {
            "父 vbmeta 同时存在冲突的 HASH/HASHTREE($partitionName) 描述符"
        }
        val chain = chains.single()
        check(chain.rollbackIndexLocation > 0) { "父 CHAIN($partitionName) rollback_index_location 非法(${chain.rollbackIndexLocation})" }
        check(MessageDigest.isEqual(chain.publicKey, expectedPublicKey)) {
            "父 CHAIN($partitionName) 公钥字节与预期 testkey 不一致"
        }

        val actualLen = childImage.length()
        if (expectedPartitionSize != null) {
            check(actualLen == expectedPartitionSize) {
                "$partitionName 镜像长度($actualLen B)与目标分区容量($expectedPartitionSize B)不一致"
            }
        }
        check(actualLen > 0L && actualLen % BLOCK == 0L) { "$partitionName 镜像长度($actualLen B)不是 4096 对齐" }
        val footer = readFooter(childImage) ?: error("$partitionName 缺少末尾 AVBf footer")

        val childHdr = RandomAccessFile(childImage, "r").use { rf ->
            val hdrBytes = AvbResign.read(rf, footer.vbmetaOffset, 256)
            val h = AvbResign.Hdr.parse(hdrBytes)
            val declaredSize = 256L + h.authSize.toLong() + h.auxSize.toLong()
            check(declaredSize == footer.vbmetaSize) {
                "$partitionName 子 VBMeta 长度($declaredSize)与 footer 声明(${footer.vbmetaSize})不一致"
            }
            h
        }
        check(childHdr.algo != 0) { "$partitionName 链式子镜像必须带有效签名算法，不能为 NONE" }
        check(childHdr.flags == 0) { "$partitionName 子 VBMeta flags 必须为 0(实际 ${childHdr.flags})" }
        check(childHdr.rollbackIndexLocation == 0) {
            "$partitionName 子 VBMeta rollback_index_location 必须为 0(实际 ${childHdr.rollbackIndexLocation})"
        }
        if (expectedRollbackIndex != null) {
            check(childHdr.rollback >= expectedRollbackIndex) {
                "$partitionName 回滚索引(${childHdr.rollback})低于原厂基准($expectedRollbackIndex)"
            }
        }
        check(AvbResign.verify(childImage)) { "$partitionName 子 VBMeta 签名自检未通过" }
        val childPk = extractPublicKeyBytes(childImage) ?: error("$partitionName 子 VBMeta 缺少公钥")
        check(MessageDigest.isEqual(childPk, chain.publicKey)) {
            "$partitionName 子 VBMeta 公钥字节与父 CHAIN($partitionName) 不一致"
        }

        val childDescs = descriptors(childImage)
        val hashes = childDescs.filter { it.tag == 2 && it.partitionName == partitionName }
        check(hashes.size == 1) { "$partitionName 子镜像 HASH($partitionName) 数量异常(${hashes.size})" }
        val hashDesc = hashes.single()
        check(hashDesc.imageSize == footer.originalImageSize) {
            "$partitionName HASH.image_size(${hashDesc.imageSize})与 footer.original_image_size(${footer.originalImageSize})不一致"
        }
        val actualDigest = streamDigest(childImage, hashDesc.imageSize, hashDesc.hashAlgorithm, hashDesc.salt)
        check(MessageDigest.isEqual(actualDigest, hashDesc.digest)) {
            "$partitionName 载荷摘要与子 VBMeta HASH 描述符不一致"
        }

        return ChainedVerifyResult(
            partitionName = partitionName,
            imageSize = hashDesc.imageSize,
            partitionSize = actualLen,
            rollbackIndex = childHdr.rollback,
            parentRollbackLocation = chain.rollbackIndexLocation,
            algorithm = AvbResign.algName(childHdr.algo),
            hashAlgorithm = hashDesc.hashAlgorithm.ifBlank { "sha256" },
            publicKeySha1 = AvbResign.sha1Hex(childPk),
        )
    }

    private fun encodeFooter(imageSize: Long, vbmetaOffset: Long, vbmetaSize: Long): ByteArray {
        val footer = ByteArray(64)
        val fb = ByteBuffer.wrap(footer).order(BE)
        fb.put('A'.code.toByte()); fb.put('V'.code.toByte()); fb.put('B'.code.toByte()); fb.put('f'.code.toByte())
        fb.putInt(1)
        fb.putInt(0)
        fb.putLong(imageSize)
        fb.putLong(vbmetaOffset)
        fb.putLong(vbmetaSize)
        return footer
    }

    private fun writeZeros(rf: RandomAccessFile, count: Long) {
        if (count <= 0L) return
        val chunk = ByteArray(minOf(count, 1L shl 20).toInt())
        var left = count
        while (left > 0L) {
            val n = minOf(chunk.size.toLong(), left).toInt()
            rf.write(chunk, 0, n)
            left -= n
        }
    }

    /* ---------------- make_vbmeta_image & A17 无尾部/合并重建 ---------------- */

    /**
     * 面向 Android 17 无 `AVBf` 尾部纯 `ANDROID!` 镜像的 `preserveFooterless` 预备函数：
     * 流式复制净载荷到 [dst] 并按 4096 B 块对齐补零（绝不追加 `AVBf` 尾部），
     * 返回对齐后的有效载荷长度（用于计算父分区 `HASH(init_boot)` 摘要）。
     */
    fun prepareFooterlessImage(src: File, dst: File, partitionSize: Long): Long {
        if (partitionSize <= 0L || partitionSize % BLOCK != 0L) {
            throw IOException("partition_size $partitionSize 不是 $BLOCK 的正倍数")
        }
        val existingFooter = readFooter(src)
        val payloadLen = existingFooter?.originalImageSize ?: src.length()
        if (payloadLen <= 0L) throw IOException("源镜像有效载荷为空(${src.name})")
        val alignedLen = roundUp(payloadLen, BLOCK.toLong())
        if (alignedLen > partitionSize) {
            throw IOException("无尾部镜像对齐后长度($alignedLen B)超过分区容量($partitionSize B)")
        }
        if (dst.exists() && !dst.delete()) throw IOException("无法清理旧临时文件：${dst.name}")
        RandomAccessFile(src, "r").use { input ->
            RandomAccessFile(dst, "rw").use { output ->
                output.setLength(0L)
                val buf = ByteArray(1 shl 20)
                var left = payloadLen
                input.seek(0L)
                while (left > 0L) {
                    val read = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (read <= 0) throw IOException("复制无尾部镜像提前结束")
                    output.write(buf, 0, read)
                    left -= read
                }
                writeZeros(output, alignedLen - payloadLen)
                output.fd.sync()
            }
        }
        return alignedLen
    }

    /**
     * 无损合并描述符并重建父 vbmeta / vbmeta_system：
     * - 完整保留 [baseVbmeta] 内全部 `PROP` / `HASHTREE` / 其他分区的 `HASH` / `CHAIN` 描述符；
     * - 仅按 `<descClassName>_<partitionName>` 键覆盖 [overrideDescriptors] 中指定的条目（如 `AvbHashDescriptor_init_boot`）；
     * - 保留原头部的 `rollbackIndexLocation`、`rollbackIndex`、`flags`、`requiredMinor` 与最小填充体积（如 65,536 B）。
     */
    fun buildVbmetaMergingDescriptors(
        baseVbmeta: File,
        overrideDescriptors: List<Desc>,
        key: PrivateKey,
        algId: Int,
        rollbackIndex: Long,
        flags: Int,
        rollbackIndexLocation: Int,
        requiredMinor: Int = 0,
        minPaddedSize: Int = BLOCK,
    ): ByteArray {
        val props = ByteArrayOutputStream()
        val named = TreeMap<String, ByteArray>()
        fun ingest(descs: List<Desc>) {
            for (d in descs) {
                if (d.tag == 0 || d.tag == 3) {
                    props.write(d.raw)
                } else if (d.partitionName != null) {
                    named[descClassName(d.tag) + "_" + d.partitionName] = d.raw
                } else {
                    props.write(d.raw)
                }
            }
        }
        ingest(descriptors(baseVbmeta))
        ingest(overrideDescriptors)
        val list = ArrayList<ByteArray>()
        if (props.size() > 0) list.add(props.toByteArray())
        for (entry in named.values) list.add(entry)
        val blob = buildVbmeta(list, key, algId, rollbackIndex, flags, rollbackIndexLocation, requiredMinor)
        val padTarget = maxOf(roundUp(blob.size.toLong(), BLOCK.toLong()).toInt(), minPaddedSize)
        if (padTarget > blob.size) {
            val padded = ByteArray(padTarget)
            System.arraycopy(blob, 0, padded, 0, blob.size)
            return padded
        }
        return blob
    }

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
