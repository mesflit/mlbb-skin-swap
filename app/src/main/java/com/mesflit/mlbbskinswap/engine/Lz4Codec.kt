package com.mesflit.mlbbskinswap.engine

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin LZ4 block decompressor and greedy longest-match compressor
 * matching UnityFS blockInfo framing (flags = 0x43, c_info_sz < u_info_sz).
 */
object Lz4Codec {
    fun decompress(src: ByteArray, uncompressedSize: Int): ByteArray {
        val out = ByteArray(uncompressedSize)
        var i = 0
        var o = 0
        val n = src.size
        while (i < n) {
            val token = src[i++].toInt() and 0xFF
            var litLen = token ushr 4
            if (litLen == 15) {
                while (true) {
                    val b = src[i++].toInt() and 0xFF
                    litLen += b
                    if (b != 255) break
                }
            }
            System.arraycopy(src, i, out, o, litLen)
            i += litLen
            o += litLen
            if (i >= n) break
            val offset = (src[i].toInt() and 0xFF) or ((src[i + 1].toInt() and 0xFF) shl 8)
            i += 2
            var matchLen = (token and 0x0F) + 4
            if ((token and 0x0F) == 15) {
                while (true) {
                    val b = src[i++].toInt() and 0xFF
                    matchLen += b
                    if (b != 255) break
                }
            }
            var matchPos = o - offset
            for (k in 0 until matchLen) {
                out[o++] = out[matchPos++]
            }
        }
        return if (o == uncompressedSize) out else out.copyOf(o)
    }

    fun compressBlock(raw: ByteArray): ByteArray {
        val n = raw.size
        val out = ByteArrayOutputStream(n + 16)
        if (n < 13) {
            if (n < 15) {
                out.write(n shl 4)
            } else {
                out.write(0xF0)
                out.write(n - 15)
            }
            out.write(raw)
            return out.toByteArray()
        }

        var anchor = 0
        var pos = 0
        val limit = n - 5
        val mflimit = n - 12

        while (pos <= mflimit) {
            var bestLen = 0
            var bestOff = 0
            val startSearch = maxOf(0, pos - 65535)
            val b0 = raw[pos]
            val b1 = raw[pos + 1]
            val b2 = raw[pos + 2]
            val b3 = raw[pos + 3]

            var idx = startSearch
            while (idx < pos) {
                if (raw[idx] == b0 && raw[idx + 1] == b1 && raw[idx + 2] == b2 && raw[idx + 3] == b3) {
                    var ml = 4
                    val maxMl = limit - pos
                    while (ml < maxMl && raw[idx + ml] == raw[pos + ml]) {
                        ml++
                    }
                    if (ml > bestLen) {
                        bestLen = ml
                        bestOff = pos - idx
                    }
                }
                idx++
            }

            if (bestLen >= 4) {
                val litLen = pos - anchor
                val matchCode = bestLen - 4
                val token = (minOf(litLen, 15) shl 4) or minOf(matchCode, 15)
                out.write(token)
                if (litLen >= 15) {
                    var rem = litLen - 15
                    while (rem >= 255) {
                        out.write(255)
                        rem -= 255
                    }
                    out.write(rem)
                }
                out.write(raw, anchor, litLen)
                out.write(bestOff and 0xFF)
                out.write((bestOff ushr 8) and 0xFF)
                if (matchCode >= 15) {
                    var rem = matchCode - 15
                    while (rem >= 255) {
                        out.write(255)
                        rem -= 255
                    }
                    out.write(rem)
                }
                pos += bestLen
                anchor = pos
            } else {
                pos++
            }
        }

        val litLen = n - anchor
        out.write(minOf(litLen, 15) shl 4)
        if (litLen >= 15) {
            var rem = litLen - 15
            while (rem >= 255) {
                out.write(255)
                rem -= 255
            }
            out.write(rem)
        }
        out.write(raw, anchor, litLen)
        return out.toByteArray()
    }
}
