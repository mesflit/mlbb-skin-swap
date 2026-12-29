package com.mesflit.mlbbskinswap.engine

import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Wwise .bnk patcher: remaps BKHD bank_id, remaps HIRC Event (type 4) FNV-1 hashes,
 * and appends cloned Event entries for complete voiceover coverage.
 */
object WwiseBnkPatcher {

    fun fnv1_32(s: String): Int {
        var h = 2166136261L
        for (ch in s.lowercase()) {
            h = (h * 16777619L) and 0xFFFFFFFFL
            h = h xor (ch.code.toLong() and 0xFFL)
        }
        return h.toInt()
    }

    private fun readLeInt(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or
            ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or
            ((b[p + 3].toInt() and 0xFF) shl 24)

    private fun putLeInt(b: ByteArray, p: Int, v: Int) {
        b[p] = v.toByte()
        b[p + 1] = (v ushr 8).toByte()
        b[p + 2] = (v ushr 16).toByte()
        b[p + 3] = (v ushr 24).toByte()
    }

    fun readEvents(bnkFile: File): List<Int> {
        val d = bnkFile.readBytes()
        val evs = ArrayList<Int>()
        var p = 0
        while (p + 8 <= d.size) {
            val tag = String(d, p, 4, Charsets.US_ASCII)
            val sz = readLeInt(d, p + 4)
            if (tag == "HIRC") {
                val cnt = readLeInt(d, p + 8)
                var hp = p + 12
                for (i in 0 until cnt) {
                    val ot = d[hp].toInt() and 0xFF
                    val osz = readLeInt(d, hp + 1)
                    val oid = readLeInt(d, hp + 5)
                    if (ot == 4) evs.add(oid)
                    hp += 5 + osz
                }
            }
            p += 8 + sz
        }
        return evs
    }

    fun patchBnk(
        srcBnk: File,
        outFiles: List<File>,
        newBankName: String,
        eventRemap: Map<Int, Int>,
        extraEventClones: List<Pair<Int, Int>>? = null,
    ): Triple<Int, Int, Int> {
        val orig = srcBnk.readBytes()
        val out = ByteArrayOutputStream(orig.size + 512)
        val d = orig.copyOf()
        val newBankId = fnv1_32(newBankName)

        var p = 0
        var hircPos = -1
        var hircSz = 0
        var hircCnt = 0
        var remapped = 0
        val templateBodies = HashMap<Int, ByteArray>()
        val existingIds = HashSet<Int>()

        while (p + 8 <= d.size) {
            val tag = String(d, p, 4, Charsets.US_ASCII)
            val sz = readLeInt(d, p + 4)
            if (tag == "BKHD" && sz >= 8) {
                putLeInt(d, p + 12, newBankId)
            } else if (tag == "HIRC") {
                hircPos = p
                hircSz = sz
                hircCnt = readLeInt(d, p + 8)
                var hp = p + 12
                for (i in 0 until hircCnt) {
                    val otype = d[hp].toInt() and 0xFF
                    val osz = readLeInt(d, hp + 1)
                    val oid = readLeInt(d, hp + 5)
                    if (otype == 4) {
                        templateBodies[oid] = d.copyOfRange(hp + 5, hp + 5 + osz)
                        val mapped = eventRemap[oid]
                        if (mapped != null) {
                            putLeInt(d, hp + 5, mapped)
                            existingIds.add(mapped)
                            remapped++
                        } else {
                            existingIds.add(oid)
                        }
                    }
                    hp += 5 + osz
                }
            }
            p += 8 + sz
        }

        out.write(d)
        var added = 0
        if (!extraEventClones.isNullOrEmpty() && hircPos >= 0 && hircPos + 8 + hircSz == d.size) {
            val len4 = ByteArray(4)
            for ((newEvId, tplOldId) in extraEventClones) {
                if (newEvId in existingIds) continue
                val tpl = templateBodies[tplOldId]?.copyOf() ?: continue
                putLeInt(tpl, 0, newEvId)
                out.write(4)
                putLeInt(len4, 0, tpl.size)
                out.write(len4)
                out.write(tpl)
                hircSz += 5 + tpl.size
                hircCnt++
                existingIds.add(newEvId)
                added++
            }
        }

        val finalBytes = out.toByteArray()
        if (added > 0 && hircPos >= 0) {
            putLeInt(finalBytes, hircPos + 4, hircSz)
            putLeInt(finalBytes, hircPos + 8, hircCnt)
        }

        for (of in outFiles) {
            of.parentFile?.mkdirs()
            of.writeBytes(finalBytes)
        }
        return Triple(remapped, added, finalBytes.size)
    }
}
