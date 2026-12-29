package com.mesflit.mlbbskinswap.engine

import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Lossless NGUI UIAtlas skill icon patcher.
 * Copies raw ASTC/ETC2 hardware texture blocks from target skin skill atlases into a
 * non-destructive expanded canvas on the destination atlas and rewrites only the swapped
 * hero's UISpriteData rects in UIAtlas (cid=114), preserving every other hero's icons bit-for-bit.
 */
object SkillIconAtlasPatcher {

    data class SpriteEntry(
        val name: String,
        var x: Int,
        var y: Int,
        var width: Int,
        var height: Int,
        val borderAndPad: IntArray, // 8 ints
    )

    data class ParsedAtlas(
        val prefix: ByteArray, // up to mSprites count
        val sprites: MutableList<SpriteEntry>,
        val tail: ByteArray,
    )

    data class TexBlockLayout(val blockW: Int, val blockH: Int, val bytesPerBlock: Int)

    data class ParsedTex2D(
        val obj: UnityFsEngine.SfObject,
        val name: String,
        val isMask: Boolean,
        val rawObj: ByteArray,
        val headerAfterNameOff: Int,
        val width: Int,
        val height: Int,
        val completeImageSize: Int,
        val textureFormat: Int,
        val isStreamed: Boolean,
        val imgDataLenOff: Int, // offset of int32 image data length inside rawObj
        val streamInfoOff: Int, // offset of StreamingInfo (offset, size, path) inside rawObj
        val streamOffset: Int,
        val streamSize: Int,
        val pixels: ByteArray,
    )

    data class LoadedAtlasBundle(
        val bundle: UnityFsEngine.UnityFsBundle,
        val sfBuf: ByteArray,
        val sf: UnityFsEngine.SerializedFile,
        val atlasObj: UnityFsEngine.SfObject,
        val atlas: ParsedAtlas,
        val mainTex: ParsedTex2D,
        val maskTex: ParsedTex2D?,
    )

    private fun blockLayoutForFormat(fmt: Int): TexBlockLayout? = when (fmt) {
        34 -> TexBlockLayout(4, 4, 8)   // ETC_RGB4
        45 -> TexBlockLayout(4, 4, 8)   // ETC2_RGB
        46 -> TexBlockLayout(4, 4, 8)   // ETC2_RGBA1
        47 -> TexBlockLayout(4, 4, 16)  // ETC2_RGBA8
        48 -> TexBlockLayout(4, 4, 16)  // ASTC_4x4
        49 -> TexBlockLayout(5, 5, 16)  // ASTC_5x5
        50 -> TexBlockLayout(6, 6, 16)  // ASTC_6x6
        51 -> TexBlockLayout(8, 8, 16)  // ASTC_8x8
        52 -> TexBlockLayout(10, 10, 16) // ASTC_10x10
        53 -> TexBlockLayout(12, 12, 16) // ASTC_12x12
        else -> null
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

    private fun putLeLong(b: ByteArray, p: Int, v: Long) {
        putLeInt(b, p, v.toInt())
        putLeInt(b, p + 4, (v ushr 32).toInt())
    }

    private fun readAlignedStr(b: ByteArray, p: Int): Pair<String, Int> {
        val l = readLeInt(b, p)
        val s = String(b, p + 4, l, Charsets.UTF_8)
        val next = (p + 4 + l + 3) and 3.inv()
        return s to next
    }

    private fun writeAlignedStr(out: ByteArrayOutputStream, s: String) {
        val raw = s.toByteArray(Charsets.UTF_8)
        val len4 = ByteArray(4)
        putLeInt(len4, 0, raw.size)
        out.write(len4)
        out.write(raw)
        val pad = (-raw.size) and 3
        if (pad > 0) out.write(ByteArray(pad))
    }

    private fun parseUiAtlas(ob: ByteArray): ParsedAtlas? {
        if (ob.size < 52) return null
        var p = 28 // m_GameObject(12) + m_Enabled(4) + m_Script(12)
        val (_, p1) = readAlignedStr(ob, p) // m_Name
        p = p1 + 12 // material PPtr
        if (p + 4 > ob.size) return null
        val prefix = ob.copyOfRange(0, p)
        val count = readLeInt(ob, p); p += 4
        if (count <= 0 || count > 2000) return null
        val sprites = ArrayList<SpriteEntry>(count)
        for (i in 0 until count) {
            if (p + 4 > ob.size) return null
            val (spName, p2) = readAlignedStr(ob, p)
            if (p2 + 48 > ob.size) return null
            val x = readLeInt(ob, p2)
            val y = readLeInt(ob, p2 + 4)
            val w = readLeInt(ob, p2 + 8)
            val h = readLeInt(ob, p2 + 12)
            val bp = IntArray(8) { idx -> readLeInt(ob, p2 + 16 + idx * 4) }
            sprites.add(SpriteEntry(spName, x, y, w, h, bp))
            p = p2 + 48
        }
        val tail = ob.copyOfRange(p, ob.size)
        return ParsedAtlas(prefix, sprites, tail)
    }

    private fun buildUiAtlas(atlas: ParsedAtlas): ByteArray {
        val out = ByteArrayOutputStream(atlas.prefix.size + atlas.sprites.size * 64 + atlas.tail.size)
        out.write(atlas.prefix)
        val tmp4 = ByteArray(4)
        putLeInt(tmp4, 0, atlas.sprites.size)
        out.write(tmp4)
        for (sp in atlas.sprites) {
            writeAlignedStr(out, sp.name)
            putLeInt(tmp4, 0, sp.x); out.write(tmp4)
            putLeInt(tmp4, 0, sp.y); out.write(tmp4)
            putLeInt(tmp4, 0, sp.width); out.write(tmp4)
            putLeInt(tmp4, 0, sp.height); out.write(tmp4)
            for (v in sp.borderAndPad) {
                putLeInt(tmp4, 0, v); out.write(tmp4)
            }
        }
        out.write(atlas.tail)
        return out.toByteArray()
    }

    private fun parseTex2D(
        obj: UnityFsEngine.SfObject,
        ob: ByteArray,
        resSBytes: ByteArray?,
    ): ParsedTex2D? {
        val (name, p2) = readAlignedStr(ob, 0)
        if (p2 + 28 > ob.size) return null
        val width = readLeInt(ob, p2 + 8)
        val height = readLeInt(ob, p2 + 12)
        val completeImgSize = readLeInt(ob, p2 + 16)
        val fmt = readLeInt(ob, p2 + 20)
        if (width <= 0 || height <= 0 || completeImgSize <= 0) return null

        val isMask = name.lowercase().endsWith("_mask")

        // Detect inline vs .resS streamed Texture2D
        val inlineStreamTail = ob.size - 12
        val inlineImgStart = inlineStreamTail - completeImgSize
        if (inlineImgStart >= p2 + 28 && readLeInt(ob, inlineImgStart - 4) == completeImgSize) {
            val pixels = ob.copyOfRange(inlineImgStart, inlineImgStart + completeImgSize)
            return ParsedTex2D(
                obj = obj,
                name = name,
                isMask = isMask,
                rawObj = ob,
                headerAfterNameOff = p2,
                width = width,
                height = height,
                completeImageSize = completeImgSize,
                textureFormat = fmt,
                isStreamed = false,
                imgDataLenOff = inlineImgStart - 4,
                streamInfoOff = inlineStreamTail,
                streamOffset = 0,
                streamSize = 0,
                pixels = pixels,
            )
        }

        // Streamed via .resS: search for "archive:/" path string near the end of ob
        val marker = "archive:/".toByteArray(Charsets.US_ASCII)
        var pathStrPos = -1
        for (i in (p2 + 28) until (ob.size - marker.size)) {
            var ok = true
            for (j in marker.indices) {
                if (ob[i + j] != marker[j]) {
                    ok = false
                    break
                }
            }
            if (ok) {
                pathStrPos = i
                break
            }
        }
        if (pathStrPos >= 12 && resSBytes != null) {
            val pathLenOff = pathStrPos - 4
            val streamInfoOff = pathLenOff - 8 // uint32 offset + uint32 size
            val imgDataLenOff = streamInfoOff - 4
            if (imgDataLenOff >= p2 + 28 && readLeInt(ob, imgDataLenOff) == 0) {
                val sOff = readLeInt(ob, streamInfoOff)
                val sSize = readLeInt(ob, streamInfoOff + 4)
                if (sOff >= 0 && sSize > 0 && sOff + sSize <= resSBytes.size) {
                    val pixels = resSBytes.copyOfRange(sOff, sOff + sSize)
                    return ParsedTex2D(
                        obj = obj,
                        name = name,
                        isMask = isMask,
                        rawObj = ob,
                        headerAfterNameOff = p2,
                        width = width,
                        height = height,
                        completeImageSize = completeImgSize,
                        textureFormat = fmt,
                        isStreamed = true,
                        imgDataLenOff = imgDataLenOff,
                        streamInfoOff = streamInfoOff,
                        streamOffset = sOff,
                        streamSize = sSize,
                        pixels = pixels,
                    )
                }
            }
        }
        return null
    }

    private fun loadAtlasBundle(file: File): LoadedAtlasBundle? {
        val u = UnityFsEngine.parseUnityFs(file)
        val n0 = u.nodes.firstOrNull() ?: return null
        val sfBuf = u.stream.copyOfRange(n0.offset.toInt(), (n0.offset + n0.size).toInt())
        val sf = UnityFsEngine.parseSerializedFile(sfBuf)
        val resSNode = u.nodes.firstOrNull { it.name.endsWith(".resS") }
        val resSBytes = resSNode?.let {
            u.stream.copyOfRange(it.offset.toInt(), (it.offset + it.size).toInt())
        }

        var atlasObj: UnityFsEngine.SfObject? = null
        var parsedAtlas: ParsedAtlas? = null
        val textures = ArrayList<ParsedTex2D>()

        for (o in sf.objects) {
            val ob = sfBuf.copyOfRange(
                (sf.dataOffset + o.byteStart).toInt(),
                (sf.dataOffset + o.byteStart + o.byteSize).toInt(),
            )
            if (o.classId == 114 && parsedAtlas == null) {
                val pa = parseUiAtlas(ob)
                if (pa != null) {
                    atlasObj = o
                    parsedAtlas = pa
                }
            } else if (o.classId == 28) {
                parseTex2D(o, ob, resSBytes)?.let { textures.add(it) }
            }
        }

        val aObj = atlasObj ?: return null
        val pAtlas = parsedAtlas ?: return null
        val mainTex = textures.firstOrNull { !it.isMask } ?: textures.firstOrNull() ?: return null
        val maskTex = textures.firstOrNull { it.isMask && it.obj.pathId != mainTex.obj.pathId }
        return LoadedAtlasBundle(u, sfBuf, sf, aObj, pAtlas, mainTex, maskTex)
    }

    private fun nextPow2(v: Int): Int {
        var p = 1
        while (p < v) p = p shl 1
        return p
    }

    private fun blocksPerAxis(pixels: Int, blockSize: Int): Int =
        (pixels + blockSize - 1) / blockSize

    /**
     * Patches `dstAtlasFile` in-place to `outFile`, replacing sprites listed in `spriteMappings`:
     * each entry is `(dstSpriteName, srcAtlasFile, srcSpriteName)`.
     * Returns the number of skill icons successfully patched.
     */
    fun patchAtlasBundle(
        dstAtlasFile: File,
        outFile: File,
        spriteMappings: List<Triple<String, File, String>>,
    ): Int {
        if (spriteMappings.isEmpty()) return 0
        val dst = loadAtlasBundle(dstAtlasFile) ?: return 0
        val layout = blockLayoutForFormat(dst.mainTex.textureFormat) ?: return 0

        val srcCache = HashMap<String, LoadedAtlasBundle?>()
        fun getSrc(file: File): LoadedAtlasBundle? {
            if (file.canonicalPath == dstAtlasFile.canonicalPath) return dst
            return srcCache.getOrPut(file.canonicalPath) { loadAtlasBundle(file) }
        }

        val dstSpritesByName = dst.atlas.sprites.associateBy { it.name }

        data class CrossIconTask(
            val dstSprite: SpriteEntry,
            val srcBundle: LoadedAtlasBundle,
            val srcSprite: SpriteEntry,
            val srcBx0: Int,
            val srcBy0: Int,
            val nbx: Int,
            val nby: Int,
            val subOffX: Int,
            val subOffBotY: Int,
        )

        val crossTasks = ArrayList<CrossIconTask>()
        var patchedCount = 0

        for ((dstSpName, srcFile, srcSpName) in spriteMappings) {
            val dstSp = dstSpritesByName[dstSpName] ?: continue
            val src = getSrc(srcFile) ?: continue
            val srcSp = src.atlas.sprites.firstOrNull { it.name == srcSpName } ?: continue

            if (src === dst) {
                // Same atlas: directly copy sprite rect without touching texture pixels!
                dstSp.x = srcSp.x
                dstSp.y = srcSp.y
                dstSp.width = srcSp.width
                dstSp.height = srcSp.height
                for (i in dstSp.borderAndPad.indices) {
                    dstSp.borderAndPad[i] = srcSp.borderAndPad[i]
                }
                patchedCount++
                continue
            }

            // Cross-atlas: require matching hardware block format (e.g. ASTC_8x8 == 51)
            if (src.mainTex.textureFormat != dst.mainTex.textureFormat) continue

            val bw = layout.blockW
            val bh = layout.blockH
            val srcH = src.mainTex.height

            val srcBx0 = srcSp.x / bw
            val srcBx1 = (srcSp.x + srcSp.width + bw - 1) / bw
            val srcTopY = srcH - srcSp.y
            val srcBotY = srcH - (srcSp.y + srcSp.height)
            val srcBy0 = maxOf(0, srcBotY / bh)
            val srcBy1 = minOf(blocksPerAxis(srcH, bh), (srcTopY + bh - 1) / bh)
            val nbx = srcBx1 - srcBx0
            val nby = srcBy1 - srcBy0
            if (nbx <= 0 || nby <= 0) continue

            crossTasks.add(
                CrossIconTask(
                    dstSprite = dstSp,
                    srcBundle = src,
                    srcSprite = srcSp,
                    srcBx0 = srcBx0,
                    srcBy0 = srcBy0,
                    nbx = nbx,
                    nby = nby,
                    subOffX = srcSp.x - srcBx0 * bw,
                    subOffBotY = srcBotY - srcBy0 * bh,
                )
            )
        }

        if (patchedCount == 0 && crossTasks.isEmpty()) return 0

        var newMainPixels = dst.mainTex.pixels
        var newMaskPixels = dst.maskTex?.pixels
        var newWidth = dst.mainTex.width
        var newHeight = dst.mainTex.height

        if (crossTasks.isNotEmpty()) {
            val bw = layout.blockW
            val bh = layout.blockH
            val bpb = layout.bytesPerBlock
            val dstOldW = dst.mainTex.width
            val dstOldH = dst.mainTex.height
            val dstCols = blocksPerAxis(dstOldW, bw)
            val dstOldRows = blocksPerAxis(dstOldH, bh)

            // Pack crossTasks into shelves of blocks within dstCols width
            data class Placement(val task: CrossIconTask, val dstBx0: Int, val dstBy0: Int)

            val placements = ArrayList<Placement>(crossTasks.size)
            var curBx = 0
            var curBy = 0
            var shelfH = 0
            for (task in crossTasks) {
                if (curBx + task.nbx > dstCols && curBx > 0) {
                    curBx = 0
                    curBy += shelfH
                    shelfH = 0
                }
                placements.add(Placement(task, curBx, curBy))
                curBx += task.nbx
                if (task.nby > shelfH) shelfH = task.nby
            }
            val neededExtraRows = curBy + shelfH
            val neededExtraHeight = neededExtraRows * bh

            // Expand height to next power of 2 (keeps top [0..dstOldH) sprites untouched!)
            newWidth = dstOldW
            newHeight = nextPow2(dstOldH + neededExtraHeight)
            val newRows = blocksPerAxis(newHeight, bh)
            val extraRows = newRows - dstOldRows
            val rowStrideBytes = dstCols * bpb
            val totalNewBytes = dstCols * newRows * bpb

            fun expandAndBlit(oldPixels: ByteArray, isMask: Boolean): ByteArray {
                val out = ByteArray(totalNewBytes)
                // Copy original atlas pixels into the TOP rows [extraRows .. newRows)
                // so top-down y in [0 .. dstOldH) stays at the exact same pixel coordinates!
                val origStartOff = extraRows * rowStrideBytes
                System.arraycopy(oldPixels, 0, out, origStartOff, minOf(oldPixels.size, dstOldRows * rowStrideBytes))

                // Blit each target skill icon's raw hardware blocks into the BOTTOM rows [0 .. extraRows)
                for (pl in placements) {
                    val srcTex = if (isMask) pl.task.srcBundle.maskTex else pl.task.srcBundle.mainTex
                    if (srcTex == null) continue
                    val srcCols = blocksPerAxis(srcTex.width, bw)
                    val srcRowStride = srcCols * bpb
                    for (ry in 0 until pl.task.nby) {
                        val srcOff = (pl.task.srcBy0 + ry) * srcRowStride + pl.task.srcBx0 * bpb
                        val dstOff = (pl.dstBy0 + ry) * rowStrideBytes + pl.dstBx0 * bpb
                        val copyLen = pl.task.nbx * bpb
                        if (srcOff >= 0 && srcOff + copyLen <= srcTex.pixels.size && dstOff + copyLen <= out.size) {
                            System.arraycopy(srcTex.pixels, srcOff, out, dstOff, copyLen)
                        }
                    }
                }
                return out
            }

            newMainPixels = expandAndBlit(dst.mainTex.pixels, isMask = false)
            if (dst.maskTex != null) {
                newMaskPixels = expandAndBlit(dst.maskTex.pixels, isMask = true)
            }

            // Update UISpriteData rects for all crossTasks with exact sub-block alignment
            for (pl in placements) {
                val t = pl.task
                val sp = t.dstSprite
                val newX = pl.dstBx0 * bw + t.subOffX
                val newBotY = pl.dstBy0 * bh + t.subOffBotY
                val newTopY = newBotY + t.srcSprite.height
                val newY = newHeight - newTopY

                sp.x = newX
                sp.y = newY
                sp.width = t.srcSprite.width
                sp.height = t.srcSprite.height
                for (i in sp.borderAndPad.indices) {
                    sp.borderAndPad[i] = t.srcSprite.borderAndPad[i]
                }
                patchedCount++
            }
        }

        // Rebuild modified Texture2D objects + optional .resS stream + UIAtlas MonoBehaviour
        val updatedAtlasBytes = buildUiAtlas(dst.atlas)
        val newResSOut = ByteArrayOutputStream()
        val hasResS = dst.bundle.nodes.any { it.name.endsWith(".resS") }
        val updatedTexMap = HashMap<Long, ByteArray>()

        fun rebuildTexObj(tex: ParsedTex2D, newPixels: ByteArray): ByteArray {
            val p2 = tex.headerAfterNameOff
            if (!tex.isStreamed) {
                val head = tex.rawObj.copyOfRange(0, tex.imgDataLenOff)
                putLeInt(head, p2 + 8, newWidth)
                putLeInt(head, p2 + 12, newHeight)
                putLeInt(head, p2 + 16, newPixels.size)
                val out = ByteArrayOutputStream(head.size + 4 + newPixels.size + 12)
                out.write(head)
                val len4 = ByteArray(4)
                putLeInt(len4, 0, newPixels.size)
                out.write(len4)
                out.write(newPixels)
                // Keep exact original trailing StreamingInfo (12 zero bytes)
                out.write(tex.rawObj, tex.streamInfoOff, tex.rawObj.size - tex.streamInfoOff)
                return out.toByteArray()
            } else {
                val newOff = newResSOut.size()
                newResSOut.write(newPixels)
                val ob = tex.rawObj.copyOf()
                putLeInt(ob, p2 + 8, newWidth)
                putLeInt(ob, p2 + 12, newHeight)
                putLeInt(ob, p2 + 16, newPixels.size)
                putLeInt(ob, tex.streamInfoOff, newOff)
                putLeInt(ob, tex.streamInfoOff + 4, newPixels.size)
                return ob
            }
        }

        // Preserve any unrelated streamed textures in .resS if present, or rebuild main + mask cleanly
        updatedTexMap[dst.mainTex.obj.pathId] = rebuildTexObj(dst.mainTex, newMainPixels)
        if (dst.maskTex != null && newMaskPixels != null) {
            updatedTexMap[dst.maskTex.obj.pathId] = rebuildTexObj(dst.maskTex, newMaskPixels)
        }

        // Reassemble SerializedFile keeping original CAB and object order
        val sf = dst.sf
        val sfBuf = dst.sfBuf
        val headerMeta = sfBuf.copyOfRange(0, sf.dataOffset.toInt())
        val newData = ByteArrayOutputStream(sfBuf.size - sf.dataOffset.toInt() + 65536)

        for (o in sf.objects.sortedBy { it.byteStart }) {
            val ob = when {
                o.pathId == dst.atlasObj.pathId -> updatedAtlasBytes
                o.pathId in updatedTexMap -> updatedTexMap.getValue(o.pathId)
                else -> sfBuf.copyOfRange(
                    (sf.dataOffset + o.byteStart).toInt(),
                    (sf.dataOffset + o.byteStart + o.byteSize).toInt(),
                )
            }
            val pad = (-newData.size()) and 7
            if (pad > 0) newData.write(ByteArray(pad))
            val newBStart = newData.size().toLong()
            val newBSize = ob.size
            newData.write(ob)

            val eoff = o.entryOffset
            if (sf.version >= 22) {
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
        if (sf.version >= 22) {
            putBeLong(newSfBytes, 24, newSfBytes.size.toLong())
        } else {
            putBeInt(newSfBytes, 4, newSfBytes.size)
        }

        val n0 = dst.bundle.nodes[0]
        val nodesOut = ArrayList<Triple<String, ByteArray, Int>>(dst.bundle.nodes.size)
        nodesOut.add(Triple(n0.name, newSfBytes, n0.flags))
        for (i in 1 until dst.bundle.nodes.size) {
            val nd = dst.bundle.nodes[i]
            if (nd.name.endsWith(".resS") && hasResS && newResSOut.size() > 0) {
                nodesOut.add(Triple(nd.name, newResSOut.toByteArray(), nd.flags))
            } else {
                nodesOut.add(
                    Triple(
                        nd.name,
                        dst.bundle.stream.copyOfRange(nd.offset.toInt(), (nd.offset + nd.size).toInt()),
                        nd.flags,
                    )
                )
            }
        }

        UnityFsEngine.writeUnityFs(outFile, nodesOut, ver = 7, uVer = "5.x.x", uRev = dst.bundle.unityRevision)

        // Round-trip verification
        val chk = loadAtlasBundle(outFile)
        requireNotNull(chk) { "Skill icon atlas verification failed: ${outFile.name}" }
        require(chk.mainTex.width == newWidth && chk.mainTex.height == newHeight)
        return patchedCount
    }
}
