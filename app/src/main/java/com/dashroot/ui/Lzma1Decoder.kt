package com.dashroot.ui

import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * 零外部依赖的纯 Kotlin LZMA1 流解压器（标准 13 字节 `.lzma` 头）。
 *
 * 用途：在完全离线环境下解压 Qualcomm UEFI `abl.img` 中的 LZMA 固件卷
 * （GUID `EE4E5898-3914-4259-9D6E-DC7BD79403CF`），以纯密码学方式检索完整的
 * 1,032 字节 `AvbRSAPublicKeyHeader`（AOSP `testkey_rsa4096` 公钥结构），彻底摆脱版本号白名单。
 */
internal object Lzma1Decoder {

    private const val NUM_POS_STATES_MAX = 16
    private const val NUM_STATES = 12
    private const val NUM_LEN_TO_POS_STATES = 4
    private const val ALIGN_BITS = 4
    private const val START_POS_MODEL_INDEX = 4
    private const val END_POS_MODEL_INDEX = 14
    private const val NUM_FULL_DISTANCES = 1 shl (END_POS_MODEL_INDEX / 2)
    private const val MATCH_MIN_LEN = 2

    private const val INIT_PROB: Short = 1024

    fun decompressBounded(raw: ByteArray, offset: Int, maxOutBytes: Int): ByteArray? = runCatching {
        decompressOrThrow(raw, offset, maxOutBytes)
    }.getOrNull()

    fun decompressOrThrow(raw: ByteArray, offset: Int, maxOutBytes: Int): ByteArray {
        if (offset < 0 || offset + 18 > raw.size) throw IOException("LZMA 头部不完整")
        var prop = raw[offset].toInt() and 0xFF
        if (prop >= 9 * 5 * 5) throw IOException("无效 LZMA props: $prop")
        val lc = prop % 9
        prop /= 9
        val lp = prop % 5
        val pb = prop / 5
        if (lc > 8 || lp > 4 || pb > 4) throw IOException("不支持的 LZMA 参数 lc=$lc lp=$lp pb=$pb")

        var dictSize = 0
        for (i in 0 until 4) {
            dictSize = dictSize or ((raw[offset + 1 + i].toInt() and 0xFF) shl (i * 8))
        }
        if (dictSize < 4096) dictSize = 4096
        if (dictSize > 32 * 1024 * 1024) throw IOException("LZMA 字典过大: $dictSize")

        var expectedOutSize = 0L
        for (i in 0 until 8) {
            expectedOutSize = expectedOutSize or ((raw[offset + 5 + i].toLong() and 0xFFL) shl (i * 8))
        }
        val limit = if (expectedOutSize in 0L until maxOutBytes.toLong()) expectedOutSize.toInt() else maxOutBytes

        val rc = RangeDecoder(raw, offset + 13)
        val out = ByteArrayOutputStream(minOf(limit, 1024 * 1024))
        val dict = ByteArray(dictSize)
        var dictPos = 0
        var totalOut = 0

        fun getByte(dist: Int): Int {
            var pos = dictPos - dist - 1
            if (pos < 0) pos += dictSize
            return dict[pos].toInt() and 0xFF
        }

        fun putByte(b: Int) {
            dict[dictPos] = b.toByte()
            dictPos++
            if (dictPos == dictSize) dictPos = 0
            out.write(b)
            totalOut++
        }

        val isMatch = ShortArray(NUM_STATES shl 4) { INIT_PROB }
        val isRep = ShortArray(NUM_STATES) { INIT_PROB }
        val isRepG0 = ShortArray(NUM_STATES) { INIT_PROB }
        val isRepG1 = ShortArray(NUM_STATES) { INIT_PROB }
        val isRepG2 = ShortArray(NUM_STATES) { INIT_PROB }
        val isRep0Long = ShortArray(NUM_STATES shl 4) { INIT_PROB }

        val posSlotDecoders = Array(NUM_LEN_TO_POS_STATES) { BitTreeDecoder(6) }
        val posDecoders = ShortArray(NUM_FULL_DISTANCES - END_POS_MODEL_INDEX) { INIT_PROB }
        val alignDecoder = BitTreeDecoder(ALIGN_BITS)
        val matchLenDecoder = LenDecoder(1 shl pb)
        val repLenDecoder = LenDecoder(1 shl pb)

        val numLitStates = 1 shl (lc + lp)
        val litProbs = Array(numLitStates) { ShortArray(0x300) { INIT_PROB } }
        val lpMask = (1 shl lp) - 1
        val pbMask = (1 shl pb) - 1

        var state = 0
        var rep0 = 0
        var rep1 = 0
        var rep2 = 0
        var rep3 = 0

        while (totalOut < limit) {
            val posState = totalOut and pbMask
            if (rc.decodeBit(isMatch, (state shl 4) + posState) == 0) {
                val prevByte = if (totalOut == 0) 0 else getByte(0)
                val litIdx = ((totalOut and lpMask) shl lc) + (prevByte ushr (8 - lc))
                val probs = litProbs[litIdx]
                var symbol = 1
                if (state >= 7) {
                    var matchByte = getByte(rep0)
                    do {
                        val matchBit = (matchByte ushr 7) and 1
                        matchByte = matchByte shl 1
                        val bit = rc.decodeBit(probs, ((1 + matchBit) shl 8) + symbol)
                        symbol = (symbol shl 1) or bit
                        if (matchBit != bit) break
                    } while (symbol < 0x100)
                }
                while (symbol < 0x100) {
                    symbol = (symbol shl 1) or rc.decodeBit(probs, symbol)
                }
                putByte(symbol and 0xFF)
                state = when {
                    state < 4 -> 0
                    state < 10 -> state - 3
                    else -> state - 6
                }
            } else {
                val len: Int
                if (rc.decodeBit(isRep, state) == 1) {
                    if (rc.decodeBit(isRepG0, state) == 0) {
                        if (rc.decodeBit(isRep0Long, (state shl 4) + posState) == 0) {
                            state = if (state < 7) 9 else 11
                            putByte(getByte(rep0))
                            continue
                        }
                    } else {
                        val distance: Int
                        if (rc.decodeBit(isRepG1, state) == 0) {
                            distance = rep1
                        } else {
                            if (rc.decodeBit(isRepG2, state) == 0) {
                                distance = rep2
                            } else {
                                distance = rep3
                                rep3 = rep2
                            }
                            rep2 = rep1
                        }
                        rep1 = rep0
                        rep0 = distance
                    }
                    len = repLenDecoder.decode(rc, posState) + MATCH_MIN_LEN
                    state = if (state < 7) 8 else 11
                } else {
                    rep3 = rep2
                    rep2 = rep1
                    rep1 = rep0
                    len = matchLenDecoder.decode(rc, posState) + MATCH_MIN_LEN
                    state = if (state < 7) 7 else 10
                    val lenState = minOf(len - MATCH_MIN_LEN, NUM_LEN_TO_POS_STATES - 1)
                    val posSlot = posSlotDecoders[lenState].decode(rc)
                    if (posSlot >= START_POS_MODEL_INDEX) {
                        val numDirectBits = (posSlot ushr 1) - 1
                        rep0 = (2 or (posSlot and 1)) shl numDirectBits
                        if (posSlot < END_POS_MODEL_INDEX) {
                            rep0 += reverseDecode(posDecoders, rep0 - posSlot - 1, rc, numDirectBits)
                        } else {
                            rep0 += rc.decodeDirectBits(numDirectBits - ALIGN_BITS) shl ALIGN_BITS
                            rep0 += alignDecoder.reverseDecode(rc)
                            if (rep0 < 0) {
                                // 0xFFFFFFFF 明确表示 LZMA EOS 结束标记
                                if (rep0 == -1) break
                                throw IOException("LZMA 距离越界")
                            }
                        }
                    } else {
                        rep0 = posSlot
                    }
                }
                if (rep0 < 0 || rep0 >= totalOut || rep0 >= dictSize) {
                    throw IOException("LZMA 回溯距离非法: rep0=$rep0 totalOut=$totalOut")
                }
                val copyCount = minOf(len, limit - totalOut)
                repeat(copyCount) {
                    putByte(getByte(rep0))
                }
            }
        }
        return out.toByteArray()
    }

    private class RangeDecoder(private val data: ByteArray, start: Int) {
        private var pos = start
        private var range = -1
        private var code = 0

        init {
            if (pos + 5 > data.size) throw IOException("LZMA RangeDecoder 初始化数据不足")
            if (data[pos] != 0.toByte()) throw IOException("LZMA 起始保留字节非 0")
            pos++
            repeat(4) {
                code = (code shl 8) or (data[pos++].toInt() and 0xFF)
            }
        }

        private fun normalize() {
            if ((range and 0xFF000000.toInt()) == 0) {
                range = range shl 8
                val next = if (pos < data.size) data[pos++].toInt() and 0xFF else 0
                code = (code shl 8) or next
            }
        }

        fun decodeBit(probs: ShortArray, index: Int): Int {
            val prob = probs[index].toInt() and 0xFFFF
            val bound = (range ushr 11) * prob
            val codeUnsigned = code xor Int.MIN_VALUE
            val boundUnsigned = bound xor Int.MIN_VALUE
            return if (codeUnsigned < boundUnsigned) {
                range = bound
                probs[index] = (prob + ((2048 - prob) ushr 5)).toShort()
                normalize()
                0
            } else {
                range -= bound
                code -= bound
                probs[index] = (prob - (prob ushr 5)).toShort()
                normalize()
                1
            }
        }

        fun decodeDirectBits(numBits: Int): Int {
            var result = 0
            for (i in numBits downTo 1) {
                range = range ushr 1
                val t = (code - range) ushr 31
                code -= range and (t - 1)
                result = (result shl 1) or (1 - t)
                normalize()
            }
            return result
        }
    }

    private class BitTreeDecoder(private val numBitLevels: Int) {
        private val models = ShortArray(1 shl numBitLevels) { INIT_PROB }

        fun decode(rc: RangeDecoder): Int {
            var m = 1
            repeat(numBitLevels) {
                m = (m shl 1) or rc.decodeBit(models, m)
            }
            return m - (1 shl numBitLevels)
        }

        fun reverseDecode(rc: RangeDecoder): Int {
            var m = 1
            var symbol = 0
            for (bitIndex in 0 until numBitLevels) {
                val bit = rc.decodeBit(models, m)
                m = (m shl 1) or bit
                symbol = symbol or (bit shl bitIndex)
            }
            return symbol
        }
    }

    private class LenDecoder(numPosStates: Int) {
        private val choice = ShortArray(2) { INIT_PROB }
        private val low = Array(numPosStates.coerceAtMost(NUM_POS_STATES_MAX)) { BitTreeDecoder(3) }
        private val mid = Array(numPosStates.coerceAtMost(NUM_POS_STATES_MAX)) { BitTreeDecoder(3) }
        private val high = BitTreeDecoder(8)

        fun decode(rc: RangeDecoder, posState: Int): Int {
            if (rc.decodeBit(choice, 0) == 0) return low[posState].decode(rc)
            return if (rc.decodeBit(choice, 1) == 0) {
                8 + mid[posState].decode(rc)
            } else {
                16 + high.decode(rc)
            }
        }
    }

    private fun reverseDecode(models: ShortArray, startIndex: Int, rc: RangeDecoder, numBitLevels: Int): Int {
        var m = 1
        var symbol = 0
        for (bitIndex in 0 until numBitLevels) {
            val bit = rc.decodeBit(models, startIndex + m)
            m = (m shl 1) or bit
            symbol = symbol or (bit shl bitIndex)
        }
        return symbol
    }
}
