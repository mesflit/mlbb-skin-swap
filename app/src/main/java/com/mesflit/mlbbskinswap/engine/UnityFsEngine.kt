package com.mesflit.mlbbskinswap.engine

import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAInputStream
import org.tukaani.xz.LZMAOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Full UnityFS (v6/v7) + SerializedFile (v17/v21/v22) reader, rewriter, and round-trip verifier.
 * Produces exact Unity 2019.4.33f1 bundles (flags=0x43 real LZ4 blockInfo, bflags=0x0041 512KB LZMA1).
 */
object UnityFsEngine {

    data class BlockInfo(val uncompressedSize: Int, val compressedSize: Int, val flags: Int)
    data class NodeInfo(val name: String, val offset: Long, val size: Long, val flags: Int)

    data class UnityFsBundle(
        val version: Int,
        val unityVersion: String,
        val unityRevision: String,
        val flags: Int,
        val cInfoSize: Int,
        val uInfoSize: Int,
        val blocks: List<BlockInfo>,
        val nodes: List<NodeInfo>,
        val stream: ByteArray,
    )

    data class SfObject(
        val entryOffset: Int,
        val pathId: Long,
        val byteStart: Long,
        val byteSize: Int,
        val typeIndex: Int,
        val classId: Int,
    )

    data class SerializedFile(
        val version: Int,
        val endian: Int,
        val metaSize: Int,
        val fileSize: Long,
        val dataOffset: Long,
        val unityVersion: String,
        val objects: List<SfObject>,
    )

    data class ContainerEntry(val key: String, val infoBytes: ByteArray, val pathId: Long)

    data class AssetBundleObj(
        val mName: String,
        val preloadRaw: ByteArray,
        val containers: List<ContainerEntry>,
        val mainAndRt: ByteArray,
        val abName: String,
        val tailRaw: ByteArray,
    )

    data class SynthMeta(
        val cab: String,
        val mName: String,
        val abName: String,
        val containerKey: String,
        val rootGoName: String,
    )

    private fun readCStr(data: ByteArray, pos: Int): Pair<String, Int> {
        var end = pos
        while (end < data.size && data[end] != 0.toByte()) end++
        return String(data, pos, end - pos, Charsets.UTF_8) to (end + 1)
    }

    private fun readBeInt(b: ByteArray, p: Int): Int =
        ((b[p].toInt() and 0xFF) shl 24) or
            ((b[p + 1].toInt() and 0xFF) shl 16) or
            ((b[p + 2].toInt() and 0xFF) shl 8) or
            (b[p + 3].toInt() and 0xFF)

    private fun readBeShort(b: ByteArray, p: Int): Int =
        ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)

    private fun readBeLong(b: ByteArray, p: Int): Long =
        ((readBeInt(b, p).toLong() and 0xFFFFFFFFL) shl 32) or
            (readBeInt(b, p + 4).toLong() and 0xFFFFFFFFL)

    private fun readLeInt(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or
            ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or
            ((b[p + 3].toInt() and 0xFF) shl 24)

    private fun readLeLong(b: ByteArray, p: Int): Long =
        (readLeInt(b, p).toLong() and 0xFFFFFFFFL) or
            ((readLeInt(b, p + 4).toLong() and 0xFFFFFFFFL) shl 32)

    private fun putBeInt(b: ByteArray, p: Int, v: Int) {
        b[p] = (v ushr 24).toByte()
        b[p + 1] = (v ushr 16).toByte()
        b[p + 2] = (v ushr 8).toByte()
        b[p + 3] = v.toByte()
    }

    private fun putBeLong(b: ByteArray, p: Int, v: Long) {
        putBeInt(b, p, (v ushr 32).toInt())
        putBeInt(b, p + 4, v.toInt())
    }

    private fun putLeInt(b: ByteArray, p: Int, v: Int) {
        b[p] = v.toByte()
        b[p + 1] = (v ushr 8).toByte()
        b[p + 2] = (v ushr 16).toByte()
        b[p + 3] = (v ushr 24).toByte()
    }

    private fun putLeLong(b: ByteArray, p: Int, v: Long) {
        putLeInt(b, p, v.toInt())
        putLeInt(b, p + 4, (v ushr 32).toInt())
    }

    private fun lzmaUnityDecompress(chunk: ByteArray, uncompressedSize: Int): ByteArray {
        val propByte = chunk[0]
        val dictSize = readLeInt(chunk, 1)
        LZMAInputStream(ByteArrayInputStream(chunk, 5, chunk.size - 5), uncompressedSize.toLong(), propByte, dictSize).use { lis ->
            lis.enableRelaxedEndCondition()
            val out = ByteArray(uncompressedSize)
            var off = 0
            while (off < uncompressedSize) {
                val n = lis.read(out, off, uncompressedSize - off)
                if (n <= 0) break
                off += n
            }
            require(off == uncompressedSize) { "LZMA eksik açıldı: $off != $uncompressedSize" }
            return out
        }
    }

    private fun lzmaUnityCompress(raw: ByteArray): ByteArray {
        // Exact Unity 2019.4.33f1 LZMA1: lc=3, lp=0, pb=2, dictSize=512 KiB, with EOPM -> 5-byte props 5d 00 00 08 00
        val opts = LZMA2Options()
        opts.setLcLp(3, 0)
        opts.pb = 2
        opts.dictSize = 512 * 1024
        val baos = ByteArrayOutputStream(raw.size / 2 + 64)
        LZMAOutputStream(baos, opts, true).use { los ->
            los.write(raw)
        }
        val streamBytes = baos.toByteArray()
        val header = ByteArray(5 + streamBytes.size)
        header[0] = 0x5D.toByte()
        putLeInt(header, 1, 512 * 1024)
        System.arraycopy(streamBytes, 0, header, 5, streamBytes.size)
        return header
    }

    fun parseUnityFs(file: File): UnityFsBundle = parseUnityFs(file.readBytes())

    fun parseUnityFs(data: ByteArray): UnityFsBundle {
        var pos = 0
        val (sig, p1) = readCStr(data, pos); pos = p1
        require(sig == "UnityFS") { "UnityFS değil: $sig" }
        val ver = readBeInt(data, pos); pos += 4
        val (uVer, p2) = readCStr(data, pos); pos = p2
        val (uRev, p3) = readCStr(data, pos); pos = p3
        val totalSize = readBeLong(data, pos); pos += 8
        val cInfoSz = readBeInt(data, pos); pos += 4
        val uInfoSz = readBeInt(data, pos); pos += 4
        val flags = readBeInt(data, pos); pos += 4
        require(totalSize == data.size.toLong()) { "UnityFS boyut uyuşmazlığı: $totalSize != ${data.size}" }
        if (ver >= 7) {
            pos = (pos + 15) and 15.inv()
        }
        val comp = flags and 0x3F
        val infoRaw: ByteArray
        var bp: Int
        if ((flags and 0x80) != 0) {
            infoRaw = data.copyOfRange(data.size - cInfoSz, data.size)
            bp = pos
        } else {
            infoRaw = data.copyOfRange(pos, pos + cInfoSz)
            bp = pos + cInfoSz
        }
        val info = when (comp) {
            0 -> infoRaw
            2, 3 -> Lz4Codec.decompress(infoRaw, uInfoSz)
            1 -> lzmaUnityDecompress(infoRaw, uInfoSz)
            else -> error("Desteklenmeyen blockInfo sıkıştırması: $comp")
        }
        require(info.size == uInfoSz) { "blockInfo boyut hatası: ${info.size} != $uInfoSz" }

        var p = 16
        val bcount = readBeInt(info, p); p += 4
        val blocks = ArrayList<BlockInfo>(bcount)
        for (i in 0 until bcount) {
            val usz = readBeInt(info, p); p += 4
            val csz = readBeInt(info, p); p += 4
            val bf = readBeShort(info, p); p += 2
            blocks.add(BlockInfo(usz, csz, bf))
        }
        val ncount = readBeInt(info, p); p += 4
        val nodes = ArrayList<NodeInfo>(ncount)
        for (i in 0 until ncount) {
            val noff = readBeLong(info, p); p += 8
            val nsz = readBeLong(info, p); p += 8
            val nf = readBeInt(info, p); p += 4
            val (nname, np) = readCStr(info, p); p = np
            nodes.add(NodeInfo(nname, noff, nsz, nf))
        }

        if ((flags and 0x200) != 0) {
            bp = (bp + 15) and 15.inv()
        }
        val totalUncomp = blocks.sumOf { it.uncompressedSize }
        val stream = ByteArray(totalUncomp)
        var sOff = 0
        for (blk in blocks) {
            val bc = blk.flags and 0x3F
            val chunk = data.copyOfRange(bp, bp + blk.compressedSize)
            bp += blk.compressedSize
            val dec = when (bc) {
                0 -> chunk
                2, 3 -> Lz4Codec.decompress(chunk, blk.uncompressedSize)
                1 -> lzmaUnityDecompress(chunk, blk.uncompressedSize)
                else -> error("Desteklenmeyen blok sıkıştırması: $bc")
            }
            System.arraycopy(dec, 0, stream, sOff, dec.size)
            sOff += dec.size
        }
        return UnityFsBundle(ver, uVer, uRev, flags, cInfoSz, uInfoSz, blocks, nodes, stream)
    }

    fun writeUnityFs(
        outFile: File,
        nodesData: List<Triple<String, ByteArray, Int>>,
        ver: Int = 7,
        uVer: String = "5.x.x",
        uRev: String = "2019.4.33f1",
    ) {
        val streamOut = ByteArrayOutputStream()
        val nodeEntries = ArrayList<NodeInfo>(nodesData.size)
        for ((name, raw, nflags) in nodesData) {
            val off = streamOut.size().toLong()
            streamOut.write(raw)
            nodeEntries.add(NodeInfo(name, off, raw.size.toLong(), nflags))
        }
        val rawStream = streamOut.toByteArray()
        val compStream = lzmaUnityCompress(rawStream)

        val infoOut = ByteArrayOutputStream()
        infoOut.write(ByteArray(16)) // 16-byte zero hash
        val tmp4 = ByteArray(4)
        val tmp10 = ByteArray(10)
        putBeInt(tmp4, 0, 1); infoOut.write(tmp4)
        putBeInt(tmp10, 0, rawStream.size)
        putBeInt(tmp10, 4, compStream.size)
        tmp10[8] = 0x00; tmp10[9] = 0x41 // 0x0041 = kStreamed | LZMA1
        infoOut.write(tmp10)
        putBeInt(tmp4, 0, nodeEntries.size); infoOut.write(tmp4)
        val tmp20 = ByteArray(20)
        for (ne in nodeEntries) {
            putBeLong(tmp20, 0, ne.offset)
            putBeLong(tmp20, 8, ne.size)
            putBeInt(tmp20, 16, ne.flags)
            infoOut.write(tmp20)
            infoOut.write(ne.name.toByteArray(Charsets.UTF_8))
            infoOut.write(0)
        }
        val rawInfo = infoOut.toByteArray()
        val uInfoSz = rawInfo.size
        val lz4Info = Lz4Codec.compressBlock(rawInfo)
        val cInfo: ByteArray
        val flags: Int
        if (lz4Info.size < uInfoSz) {
            cInfo = lz4Info
            flags = 0x43
        } else {
            cInfo = rawInfo
            flags = 0x40
        }

        val hdrOut = ByteArrayOutputStream()
        hdrOut.write("UnityFS".toByteArray(Charsets.US_ASCII)); hdrOut.write(0)
        putBeInt(tmp4, 0, ver); hdrOut.write(tmp4)
        hdrOut.write(uVer.toByteArray(Charsets.US_ASCII)); hdrOut.write(0)
        hdrOut.write(uRev.toByteArray(Charsets.US_ASCII)); hdrOut.write(0)
        val sizePos = hdrOut.size()
        val meta20 = ByteArray(20)
        putBeInt(meta20, 8, cInfo.size)
        putBeInt(meta20, 12, uInfoSz)
        putBeInt(meta20, 16, flags)
        hdrOut.write(meta20)
        if (ver >= 7) {
            val pad = (-hdrOut.size()) and 15
            if (pad > 0) hdrOut.write(ByteArray(pad))
        }
        val hdrBytes = hdrOut.toByteArray()
        val totalSize = hdrBytes.size.toLong() + cInfo.size.toLong() + compStream.size.toLong()
        putBeLong(hdrBytes, sizePos, totalSize)

        outFile.parentFile?.mkdirs()
        outFile.outputStream().buffered().use { fos ->
            fos.write(hdrBytes)
            fos.write(cInfo)
            fos.write(compStream)
        }
    }

    fun parseSerializedFile(buf: ByteArray): SerializedFile {
        var metaSz = readBeInt(buf, 0)
        var fileSz = readBeInt(buf, 4).toLong() and 0xFFFFFFFFL
        val version = readBeInt(buf, 8)
        var dataOff = readBeInt(buf, 12).toLong() and 0xFFFFFFFFL
        val endian = buf[16].toInt() and 0xFF
        require(endian == 0) { "Sadece little-endian SerializedFile desteklenir." }
        var p = 20
        if (version >= 22) {
            metaSz = readBeInt(buf, 20)
            fileSz = readBeLong(buf, 24)
            dataOff = readBeLong(buf, 32)
            p = 48
        }
        val (uVer, p1) = readCStr(buf, p); p = p1
        p += 4 // platform
        val hasTree = buf[p++].toInt() and 0xFF
        val typeCount = readLeInt(buf, p); p += 4
        val types = IntArray(typeCount)
        for (i in 0 until typeCount) {
            val cid = readLeInt(buf, p); p += 4
            if (version >= 16) p += 1
            if (version >= 17) p += 2
            if (cid == 114) p += 16
            p += 16
            if (hasTree != 0) {
                val nodeCount = readLeInt(buf, p)
                val strBufSz = readLeInt(buf, p + 4)
                p += 8
                val nodeSz = if (version >= 19) 32 else 24
                p += nodeCount * nodeSz + strBufSz
                if (version >= 21) {
                    val depCnt = readLeInt(buf, p); p += 4 + depCnt * 4
                }
            }
            types[i] = cid
        }
        val objCount = readLeInt(buf, p); p += 4
        val objs = ArrayList<SfObject>(objCount)
        for (i in 0 until objCount) {
            p = (p + 3) and 3.inv()
            val entryOff = p
            val pid = readLeLong(buf, p); p += 8
            val bstart: Long
            if (version >= 22) {
                bstart = readLeLong(buf, p); p += 8
            } else {
                bstart = readLeInt(buf, p).toLong() and 0xFFFFFFFFL; p += 4
            }
            val bsize = readLeInt(buf, p); p += 4
            val tidx = readLeInt(buf, p); p += 4
            objs.add(SfObject(entryOff, pid, bstart, bsize, tidx, types[tidx]))
        }
        return SerializedFile(version, endian, metaSz, fileSz, dataOff, uVer, objs)
    }

    private fun readAlignedStr(b: ByteArray, p: Int): Pair<String, Int> {
        val l = readLeInt(b, p)
        val s = String(b, p + 4, l, Charsets.UTF_8)
        val next = (p + 4 + l + 3) and 3.inv()
        return s to next
    }

    private fun writeAlignedStr(s: String): ByteArray {
        val raw = s.toByteArray(Charsets.UTF_8)
        val pad = (-raw.size) and 3
        val out = ByteArray(4 + raw.size + pad)
        putLeInt(out, 0, raw.size)
        System.arraycopy(raw, 0, out, 4, raw.size)
        return out
    }

    fun parseAssetBundleObj(ob: ByteArray): AssetBundleObj {
        var p = 0
        val (mName, p1) = readAlignedStr(ob, p); p = p1
        val preloadStart = p
        val preloadCnt = readLeInt(ob, p); p += 4 + preloadCnt * 12
        val preloadRaw = ob.copyOfRange(preloadStart, p)

        val contCnt = readLeInt(ob, p); p += 4
        val containers = ArrayList<ContainerEntry>(contCnt)
        for (i in 0 until contCnt) {
            val (k, pk) = readAlignedStr(ob, p); p = pk
            val infoBytes = ob.copyOfRange(p, p + 20)
            val pathId = readLeLong(infoBytes, 12)
            p += 20
            containers.add(ContainerEntry(k, infoBytes, pathId))
        }
        val mainAndRt = ob.copyOfRange(p, p + 24); p += 24
        val (abName, pAb) = readAlignedStr(ob, p); p = pAb
        val tailRaw = ob.copyOfRange(p, ob.size)
        return AssetBundleObj(mName, preloadRaw, containers, mainAndRt, abName, tailRaw)
    }

    private fun buildAssetBundleObj(
        ab: AssetBundleObj,
        newMName: String,
        newContainerKeys: List<String>,
        newAbName: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(writeAlignedStr(newMName))
        out.write(ab.preloadRaw)
        val tmp4 = ByteArray(4)
        putLeInt(tmp4, 0, ab.containers.size); out.write(tmp4)
        for ((i, c) in ab.containers.withIndex()) {
            val nk = if (i < newContainerKeys.size) newContainerKeys[i] else c.key
            out.write(writeAlignedStr(nk))
            out.write(c.infoBytes)
        }
        out.write(ab.mainAndRt)
        out.write(writeAlignedStr(newAbName))
        out.write(ab.tailRaw)
        return out.toByteArray()
    }

    private fun parseGameObjectName(ob: ByteArray): Triple<String, ByteArray, ByteArray> {
        val cnt = readLeInt(ob, 0)
        val p = 4 + cnt * 12 + 4
        val (name, pAfter) = readAlignedStr(ob, p)
        return Triple(name, ob.copyOfRange(0, p), ob.copyOfRange(pAfter, ob.size))
    }

    private fun rewriteGameObjectName(ob: ByteArray, newName: String): ByteArray {
        val (_, pre, suf) = parseGameObjectName(ob)
        val enc = writeAlignedStr(newName)
        return pre + enc + suf
    }

    private fun parseNamedObject(ob: ByteArray): Pair<String, ByteArray> {
        val (name, pAfter) = readAlignedStr(ob, 0)
        return name to ob.copyOfRange(pAfter, ob.size)
    }

    private fun rewriteNamedObject(ob: ByteArray, newName: String): ByteArray {
        val (_, suf) = parseNamedObject(ob)
        return writeAlignedStr(newName) + suf
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, fromIndex: Int): Int {
        if (needle.isEmpty()) return fromIndex
        val max = haystack.size - needle.size
        outer@ for (i in fromIndex..max) {
            if (haystack[i] != needle[0]) continue
            for (j in 1 until needle.size) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun replaceBytesSameLength(src: ByteArray, oldB: ByteArray, newB: ByteArray): ByteArray {
        require(oldB.size == newB.size)
        var idx = indexOfBytes(src, oldB, 0)
        if (idx == -1) return src
        val out = src.copyOf()
        while (idx != -1) {
            System.arraycopy(newB, 0, out, idx, newB.size)
            idx = indexOfBytes(out, oldB, idx + newB.size)
        }
        return out
    }

    private fun rewriteAlignedStringsInBlob(ob: ByteArray, replacements: List<Pair<String, String>>): Pair<ByteArray, Int> {
        var buf = ob
        var total = 0
        for ((oldSub, newSub) in replacements) {
            if (oldSub.isEmpty() || oldSub == newSub) continue
            val oldB = oldSub.toByteArray(Charsets.UTF_8)
            var searchPos = 0
            while (true) {
                val idx = indexOfBytes(buf, oldB, searchPos)
                if (idx == -1) break
                var spanStart = -1
                var spanEnd = -1
                var fullStr = ""
                val startCand = idx and 3.inv()
                var st = startCand
                val minSt = maxOf(4, idx - 160)
                while (st >= minSt) {
                    val slen = readLeInt(buf, st - 4)
                    if (slen in oldB.size..256 && st <= idx && idx + oldB.size <= st + slen) {
                        val endAligned = (st + slen + 3) and 3.inv()
                        if (endAligned <= buf.size) {
                            var padOk = true
                            for (k in (st + slen) until endAligned) {
                                if (buf[k] != 0.toByte()) { padOk = false; break }
                            }
                            if (padOk) {
                                var asciiOk = true
                                for (k in st until (st + slen)) {
                                    val c = buf[k].toInt() and 0xFF
                                    if (c < 32 || c >= 127) { asciiOk = false; break }
                                }
                                if (asciiOk) {
                                    spanStart = st - 4
                                    spanEnd = endAligned
                                    fullStr = String(buf, st, slen, Charsets.US_ASCII)
                                    break
                                }
                            }
                        }
                    }
                    st -= 4
                }
                if (spanStart == -1) {
                    searchPos = idx + oldB.size
                    continue
                }
                val newFull = fullStr.replace(oldSub, newSub)
                val newEnc = writeAlignedStr(newFull)
                val rebuilt = ByteArray(spanStart + newEnc.size + (buf.size - spanEnd))
                System.arraycopy(buf, 0, rebuilt, 0, spanStart)
                System.arraycopy(newEnc, 0, rebuilt, spanStart, newEnc.size)
                System.arraycopy(buf, spanEnd, rebuilt, spanStart + newEnc.size, buf.size - spanEnd)
                buf = rebuilt
                searchPos = spanStart + newEnc.size
                total++
            }
        }
        return buf to total
    }

    fun md5Hex(s: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun makeSynthMeta(bundleBaseName: String, containerPrefabPath: String, assetSubdir: String = "art/android"): SynthMeta {
        val low = bundleBaseName.lowercase()
        val cab = "CAB-" + md5Hex("mlbb_univ_swap:$assetSubdir:$low")
        val abStr = "assets/res_version/android/$assetSubdir/$low.unity3d"
        return SynthMeta(cab, abStr, abStr, containerPrefabPath.lowercase(), bundleBaseName)
    }

    fun extractAllTextAssets(file: File): Map<String, ByteArray> {
        val u = parseUnityFs(file)
        val n0 = u.nodes[0]
        val buf = u.stream.copyOfRange(n0.offset.toInt(), (n0.offset + n0.size).toInt())
        val sf = parseSerializedFile(buf)
        val out = LinkedHashMap<String, ByteArray>()
        for (o in sf.objects) {
            if (o.classId == 49) {
                val ob = buf.copyOfRange((sf.dataOffset + o.byteStart).toInt(), (sf.dataOffset + o.byteStart + o.byteSize).toInt())
                val nl = readLeInt(ob, 0)
                val nm = String(ob, 4, nl, Charsets.UTF_8)
                val p = (4 + nl + 3) and 3.inv()
                val bl = readLeInt(ob, p)
                out[nm] = ob.copyOfRange(p + 4, p + 4 + bl)
            }
        }
        return out
    }

    fun swapUnityBundle(
        srcFile: File,
        dstOrigFile: File?,
        outFile: File,
        extraTexRename: Map<String, String>? = null,
        synthMeta: SynthMeta? = null,
        extraObjStrRepls: List<Pair<String, String>>? = null,
    ): Pair<Long, Int> {
        val srcU = parseUnityFs(srcFile)
        val n0 = srcU.nodes[0]
        val srcCab = n0.name
        val srcSfBuf = srcU.stream.copyOfRange(n0.offset.toInt(), (n0.offset + n0.size).toInt())
        val srcSf = parseSerializedFile(srcSfBuf)

        val srcAbObj = srcSf.objects.first { it.classId == 142 }
        val srcAb = parseAssetBundleObj(
            srcSfBuf.copyOfRange((srcSf.dataOffset + srcAbObj.byteStart).toInt(), (srcSf.dataOffset + srcAbObj.byteStart + srcAbObj.byteSize).toInt())
        )
        val srcMainPid = srcAb.containers.firstOrNull()?.pathId
        val srcRootGoName = srcMainPid?.let { pid ->
            srcSf.objects.firstOrNull { it.pathId == pid && it.classId == 1 }?.let { go ->
                parseGameObjectName(
                    srcSfBuf.copyOfRange((srcSf.dataOffset + go.byteStart).toInt(), (srcSf.dataOffset + go.byteStart + go.byteSize).toInt())
                ).first
            }
        }

        var dstCab: String
        val dstAbMName: String
        val dstAbBundleName: String
        val dstContainerKeys: List<String>
        val dstRootGoName: String?

        if (synthMeta == null) {
            requireNotNull(dstOrigFile)
            val dstU = parseUnityFs(dstOrigFile)
            val dn0 = dstU.nodes[0]
            dstCab = dn0.name
            val dstSfBuf = dstU.stream.copyOfRange(dn0.offset.toInt(), (dn0.offset + dn0.size).toInt())
            val dstSf = parseSerializedFile(dstSfBuf)
            val dstAbObj = dstSf.objects.first { it.classId == 142 }
            val dstAb = parseAssetBundleObj(
                dstSfBuf.copyOfRange((dstSf.dataOffset + dstAbObj.byteStart).toInt(), (dstSf.dataOffset + dstAbObj.byteStart + dstAbObj.byteSize).toInt())
            )
            dstAbMName = dstAb.mName
            dstAbBundleName = dstAb.abName
            dstContainerKeys = dstAb.containers.map { it.key }
            val dPid = dstAb.containers.firstOrNull()?.pathId
            dstRootGoName = dPid?.let { pid ->
                dstSf.objects.firstOrNull { it.pathId == pid && it.classId == 1 }?.let { go ->
                    parseGameObjectName(
                        dstSfBuf.copyOfRange((dstSf.dataOffset + go.byteStart).toInt(), (dstSf.dataOffset + go.byteStart + go.byteSize).toInt())
                    ).first
                }
            }
        } else {
            dstCab = synthMeta.cab
            dstAbMName = synthMeta.mName
            dstAbBundleName = synthMeta.abName
            dstRootGoName = synthMeta.rootGoName
            val srcFirstKey = srcAb.containers.firstOrNull()?.key
            dstContainerKeys = if (srcFirstKey != null && "/" in srcFirstKey) {
                val dir = srcFirstKey.substringBeforeLast("/")
                listOf("$dir/${dstRootGoName.lowercase()}.prefab")
            } else {
                listOf(synthMeta.containerKey)
            }
        }

        if (srcCab.length != dstCab.length) {
            val h = md5Hex("cab_pad:$dstCab:${outFile.name}")
            dstCab = "CAB-" + h.substring(0, maxOf(0, srcCab.length - 4))
        }

        val headerMeta = srcSfBuf.copyOfRange(0, srcSf.dataOffset.toInt())
        val newData = ByteArrayOutputStream(srcSfBuf.size - srcSf.dataOffset.toInt() + 128)
        val srcCabB = srcCab.toByteArray(Charsets.US_ASCII)
        val dstCabB = dstCab.toByteArray(Charsets.US_ASCII)
        val srcCabLowB = srcCab.lowercase().toByteArray(Charsets.US_ASCII)
        val dstCabLowB = dstCab.lowercase().toByteArray(Charsets.US_ASCII)

        val objsSorted = srcSf.objects.sortedBy { it.byteStart }
        var strRewrites = 0

        for (o in objsSorted) {
            var ob = srcSfBuf.copyOfRange(
                (srcSf.dataOffset + o.byteStart).toInt(),
                (srcSf.dataOffset + o.byteStart + o.byteSize).toInt(),
            )
            when {
                o.classId == 142 -> {
                    ob = buildAssetBundleObj(srcAb, dstAbMName, dstContainerKeys, dstAbBundleName)
                }
                o.classId == 1 && dstRootGoName != null && srcRootGoName != null -> {
                    val (curName, _, _) = parseGameObjectName(ob)
                    if (o.pathId == srcMainPid || curName == srcRootGoName) {
                        ob = rewriteGameObjectName(ob, dstRootGoName)
                    }
                }
                extraTexRename != null && (o.classId == 28 || o.classId == 213) -> {
                    val (curName, _) = parseNamedObject(ob)
                    val targetName = extraTexRename[curName]
                    if (targetName != null) {
                        ob = rewriteNamedObject(ob, targetName)
                    }
                }
                extraObjStrRepls != null && (o.classId == 114 || o.classId == 74) -> {
                    val (rewritten, cnt) = rewriteAlignedStringsInBlob(ob, extraObjStrRepls)
                    ob = rewritten
                    strRewrites += cnt
                }
            }

            if (srcCab != dstCab) {
                ob = replaceBytesSameLength(ob, srcCabB, dstCabB)
                ob = replaceBytesSameLength(ob, srcCabLowB, dstCabLowB)
            }

            val pad = (-newData.size()) and 7
            if (pad > 0) newData.write(ByteArray(pad))
            val newBStart = newData.size().toLong()
            val newBSize = ob.size
            newData.write(ob)

            val eoff = o.entryOffset
            if (srcSf.version >= 22) {
                putLeLong(headerMeta, eoff + 8, newBStart)
                putLeInt(headerMeta, eoff + 16, newBSize)
            } else {
                putLeInt(headerMeta, eoff + 8, newBStart.toInt())
                putLeInt(headerMeta, eoff + 12, newBSize)
            }
        }

        val dataBytes = newData.toByteArray()
        val newSfBytes = ByteArray(headerMeta.size + dataBytes.size)
        System.arraycopy(headerMeta, 0, newSfBytes, 0, headerMeta.size)
        System.arraycopy(dataBytes, 0, newSfBytes, headerMeta.size, dataBytes.size)
        if (srcSf.version >= 22) {
            putBeLong(newSfBytes, 24, newSfBytes.size.toLong())
        } else {
            putBeInt(newSfBytes, 4, newSfBytes.size)
        }

        val nodesOut = ArrayList<Triple<String, ByteArray, Int>>(srcU.nodes.size)
        nodesOut.add(Triple(dstCab, newSfBytes, n0.flags))
        for (i in 1 until srcU.nodes.size) {
            val nd = srcU.nodes[i]
            val newName = nd.name.replace(srcCab, dstCab).replace(srcCab.lowercase(), dstCab.lowercase())
            val raw = srcU.stream.copyOfRange(nd.offset.toInt(), (nd.offset + nd.size).toInt())
            nodesOut.add(Triple(newName, raw, nd.flags))
        }

        writeUnityFs(outFile, nodesOut, ver = 7, uVer = "5.x.x", uRev = srcU.unityRevision)

        // Round-trip verification
        val chkU = parseUnityFs(outFile)
        require(chkU.cInfoSize <= chkU.uInfoSize) { "cInfoSize > uInfoSize: ${outFile.name}" }
        require(chkU.blocks[0].flags == 0x0041) { "Blok bayrağı 0x0041 değil" }
        require(chkU.nodes[0].name == dstCab)
        val cn0 = chkU.nodes[0]
        val chkBuf = chkU.stream.copyOfRange(cn0.offset.toInt(), (cn0.offset + cn0.size).toInt())
        val chkSf = parseSerializedFile(chkBuf)
        require(chkSf.fileSize == chkBuf.size.toLong())
        return outFile.length() to strRewrites
    }
}
