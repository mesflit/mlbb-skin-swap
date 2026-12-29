package com.mesflit.mlbbskinswap.engine

import com.mesflit.mlbbskinswap.transport.PrivilegedTransport
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SkinInfo(
    val rid: Int,
    val heroId: Int,
    val nameEn: String,
    val nameTr: String,
    val model: String,
    val uiCard: String?,
    val cityActions: List<String>,
    val showEvent: String?,
    val isDefault: Boolean,
    val isPainted: Boolean,
    val gra: Map<String, String>,
) {
    fun displayName(isTurkish: Boolean): String = if (isTurkish) {
        when {
            nameTr.isNotBlank() && nameEn.isNotBlank() && !nameTr.equals(nameEn, ignoreCase = true) ->
                "$nameTr ($nameEn)"
            nameTr.isNotBlank() -> nameTr
            nameEn.isNotBlank() -> nameEn
            else -> rid.toString()
        }
    } else {
        nameEn.ifBlank { nameTr.ifBlank { rid.toString() } }
    }

    val vfxCount: Int
        get() = gra.keys.count { MlbbDatabase.isVfxResource(it) }

    val skillIconCount: Int
        get() = gra.entries.count { (k, v) -> MlbbDatabase.isSkillIconEntry(k, v) }
}

data class HeroInfo(
    val heroId: Int,
    val nameEn: String,
    val nameTr: String,
    val defaultRid: Int,
    val baseModel: String?,
    val skins: List<SkinInfo>,
) {
    fun displayName(isTurkish: Boolean): String = if (isTurkish) {
        when {
            nameTr.isNotBlank() && nameEn.isNotBlank() && !nameTr.equals(nameEn, ignoreCase = true) ->
                "$nameTr ($nameEn)"
            nameTr.isNotBlank() -> nameTr
            nameEn.isNotBlank() -> nameEn
            else -> "Hero#$heroId"
        }
    } else {
        nameEn.ifBlank { nameTr.ifBlank { "Hero#$heroId" } }
    }
}

class MlbbDatabase(private val cacheDir: File) {

    var heroes: List<HeroInfo> = emptyList()
        private set
    var heroesById: Map<Int, HeroInfo> = emptyMap()
        private set
    var skinsByRid: Map<Int, SkinInfo> = emptyMap()
        private set

    fun hasCachedTables(): Boolean =
        File(cacheDir, "Document.unity3d").isFile &&
            File(cacheDir, "GameResAlternative.unity3d").isFile

    suspend fun syncTables(
        transport: PrivilegedTransport,
        force: Boolean = false,
        onProgress: (String) -> Unit = {},
    ) {
        cacheDir.mkdirs()
        val files = listOf(
            "Document/android/Document.unity3d" to "Document.unity3d",
            "Document/android/GameResAlternative.unity3d" to "GameResAlternative.unity3d",
            "Document/android/AllLanguageTurkish.unity3d" to "AllLanguageTurkish.unity3d",
        )
        for ((rel, localName) in files) {
            val dst = File(cacheDir, localName)
            if (!force && dst.isFile && dst.length() > 0L) continue
            onProgress(localName)
            val ok = transport.pullFile(rel, dst)
            if (!ok) {
                if (localName.contains("Turkish")) {
                    dst.delete()
                } else {
                    throw IllegalStateException("Could not read game table: $rel. Make sure MLBB resources are downloaded.")
                }
            }
        }
    }

    fun loadFromCache() {
        val docFile = File(cacheDir, "Document.unity3d")
        val graFile = File(cacheDir, "GameResAlternative.unity3d")
        require(docFile.isFile) { "Document.unity3d not cached yet. Sync game tables first." }
        require(graFile.isFile) { "GameResAlternative.unity3d not cached yet. Sync game tables first." }

        val docEntries = readMlbbPackEntries(docFile, setOf("AllLanguageEN.bytes", "Hero.bytes", "HeroCostume.bytes"))
        val langEn = parseLangTable(
            docEntries["AllLanguageEN.bytes"] ?: error("AllLanguageEN.bytes missing in Document.unity3d")
        )

        val trFile = File(cacheDir, "AllLanguageTurkish.unity3d")
        val langTr = if (trFile.isFile && trFile.length() > 0L) {
            runCatching {
                val assets = UnityFsEngine.extractAllTextAssets(trFile)
                assets["AllLanguageTurkish"]?.let { parseLangTable(it) }
            }.getOrNull()
        } else {
            null
        }

        // 1. Parse GameResAlternative.unity3d (per-skin VFX, skill icons, SFX, and VO overrides)
        val graAll = HashMap<Int, Map<String, String>>(1400)
        val graAssets = UnityFsEngine.extractAllTextAssets(graFile)
        val graNameRegex = Regex("^GameResAlternative(\\d+)$")
        for ((name, raw) in graAssets) {
            val match = graNameRegex.matchEntire(name) ?: continue
            val rid = match.groupValues[1].toIntOrNull() ?: continue
            if (raw.size < 29) continue
            val rows = readLeInt(raw, 21)
            var p = 29
            val mapping = HashMap<String, String>(rows * 2)
            for (i in 0 until rows) {
                if (p >= raw.size) break
                val (baseRes, p1) = readVStr(raw, p)
                p = p1 + 4 // skip skin_rid uint32
                val (altRes, p2) = readVStr(raw, p)
                p = p2
                mapping[baseRes] = altRes
            }
            graAll[rid] = mapping
        }

        // 2. Parse Hero.bytes
        val heroBytes = docEntries["Hero.bytes"] ?: error("Hero.bytes missing in Document.unity3d")
        val heroRows = readLeInt(heroBytes, 21)
        val heroIdxOff = heroBytes.size - heroRows * 8
        val heroRecs = ArrayList<Pair<Int, Int>>(heroRows)
        for (i in 0 until heroRows) {
            val hid = readLeInt(heroBytes, heroIdxOff + i * 8)
            val roff = readLeInt(heroBytes, heroIdxOff + i * 8 + 4)
            heroRecs.add(hid to roff)
        }

        val heroModelRegex = Regex("([\\u0005-\\u0040])(hero_[A-Za-z0-9_]+)", RegexOption.IGNORE_CASE)
        data class MutableHero(
            val heroId: Int,
            val nameEn: String,
            val nameTr: String,
            val defaultRid: Int,
            val baseModel: String?,
            val skins: MutableList<SkinInfo> = ArrayList(),
        )

        val tempHeroes = LinkedHashMap<Int, MutableHero>(200)
        for (i in heroRecs.indices) {
            val (hid, roff) = heroRecs[i]
            if (hid !in 1 until 1000) continue
            val noff = if (i + 1 < heroRecs.size) heroRecs[i + 1].second else heroIdxOff
            if (roff < 0 || noff <= roff || noff > heroBytes.size) continue
            val defaultRid = readLeInt(heroBytes, roff)
            val chunkLatin = String(heroBytes, roff, noff - roff, Charsets.ISO_8859_1)
            val mBm = heroModelRegex.find(chunkLatin)
            val baseModel = if (mBm != null && mBm.groupValues[2].length == mBm.groupValues[1][0].code) {
                mBm.groupValues[2]
            } else {
                null
            }
            val kh = h31(hid.toString(), HERO_NAME_SEED)
            val nEn = langEn.lookup(kh) ?: "Hero_$hid"
            val nTr = langTr?.lookup(kh) ?: nEn
            tempHeroes[hid] = MutableHero(hid, nEn, nTr, defaultRid, baseModel)
        }

        // 3. Parse HeroCostume.bytes
        val hcBytes = docEntries["HeroCostume.bytes"] ?: error("HeroCostume.bytes missing in Document.unity3d")
        val cRows = readLeInt(hcBytes, 21)
        val cIdxOff = hcBytes.size - cRows * 8
        val cRecs = ArrayList<Pair<Int, Int>>(cRows)
        for (i in 0 until cRows) {
            val rid = readLeInt(hcBytes, cIdxOff + i * 8)
            val roff = readLeInt(hcBytes, cIdxOff + i * 8 + 4)
            cRecs.add(rid to roff)
        }

        val skinModelRegex = Regex("([\\u0005-\\u0045])(hero_[A-Za-z0-9_]+)", RegexOption.IGNORE_CASE)
        val uiCardRegex = Regex("([\\u0005-\\u0025])(Hero[0-9_a-zA-Z]+)")
        val showEventRegex = Regex("(Play_show_\\d+)")

        val skinMap = HashMap<Int, SkinInfo>(2048)
        for (i in cRecs.indices) {
            val (rid, roff) = cRecs[i]
            val noff = if (i + 1 < cRecs.size) cRecs[i + 1].second else cIdxOff
            val chunkLen = noff - roff
            if (chunkLen < 20 || roff < 0 || noff > hcBytes.size) continue
            val hid = readLeInt(hcBytes, roff + 16)
            val h = tempHeroes[hid] ?: continue
            val isPainted = rid >= 600000

            val chunkLatin = String(hcBytes, roff, chunkLen, Charsets.ISO_8859_1)
            val mMod = skinModelRegex.find(chunkLatin)
            val model = if (mMod != null && mMod.groupValues[2].length == mMod.groupValues[1][0].code) {
                mMod.groupValues[2]
            } else {
                null
            } ?: continue

            val mUi = uiCardRegex.find(chunkLatin)
            var uiCard: String? = null
            var cityActions: List<String> = emptyList()
            if (mUi != null && mUi.groupValues[2].length == mUi.groupValues[1][0].code) {
                uiCard = mUi.groupValues[2]
                var p = roff + mUi.range.last + 1
                if (p < noff) {
                    val caCnt = hcBytes[p].toInt() and 0xFF
                    p++
                    if (caCnt in 1..30) {
                        val tmp = ArrayList<String>(caCnt)
                        var ok = true
                        for (c in 0 until caCnt) {
                            if (p >= noff) {
                                ok = false
                                break
                            }
                            val (s, p2) = readVStr(hcBytes, p)
                            if (s.isEmpty() || p2 > noff || s.any { it.code !in 32..126 }) {
                                ok = false
                                break
                            }
                            tmp.add(s.substringBefore('/'))
                            p = p2
                        }
                        if (ok) cityActions = tmp
                    }
                }
            }

            val showEvent = showEventRegex.find(chunkLatin)?.groupValues?.get(1)
            val ks = h31(rid.toString(), SKIN_NAME_SEED)
            val nEn = langEn.lookup(ks) ?: "Skin_$rid"
            val nTr = langTr?.lookup(ks) ?: nEn

            val info = SkinInfo(
                rid = rid,
                heroId = hid,
                nameEn = nEn,
                nameTr = nTr,
                model = model,
                uiCard = uiCard,
                cityActions = cityActions,
                showEvent = showEvent,
                isDefault = (rid == h.defaultRid),
                isPainted = isPainted,
                gra = graAll[rid].orEmpty(),
            )
            skinMap[rid] = info
            if (!isPainted) {
                h.skins.add(info)
            }
        }

        val playable = tempHeroes.values
            .filter { it.skins.isNotEmpty() }
            .map { mh ->
                val sortedSkins = mh.skins.sortedWith(
                    compareBy<SkinInfo>({ if (it.isDefault) 0 else 1 }, { it.rid })
                )
                HeroInfo(
                    heroId = mh.heroId,
                    nameEn = mh.nameEn,
                    nameTr = mh.nameTr,
                    defaultRid = mh.defaultRid,
                    baseModel = mh.baseModel,
                    skins = sortedSkins,
                )
            }
            .sortedBy { it.nameEn.lowercase() }

        heroes = playable
        heroesById = playable.associateBy { it.heroId }
        skinsByRid = skinMap
    }

    private class LangTable(private val buf: ByteArray, private val offsets: HashMap<Long, Int>) {
        fun lookup(hash: Long): String? {
            val off = offsets[hash] ?: return null
            if (off < 0 || off >= buf.size) return null
            return readVStr(buf, off).first
        }
    }

    private fun parseLangTable(buf: ByteArray): LangTable {
        val rows = readLeInt(buf, 21)
        val idx = buf.size - rows * 8
        val map = HashMap<Long, Int>(rows * 2)
        for (i in 0 until rows) {
            val rid = readLeUInt(buf, idx + i * 8)
            val roff = readLeInt(buf, idx + i * 8 + 4)
            map[rid] = roff
        }
        return LangTable(buf, map)
    }

    private fun readMlbbPackEntries(file: File, wanted: Set<String>): Map<String, ByteArray> {
        val result = HashMap<String, ByteArray>(wanted.size)
        RandomAccessFile(file, "r").use { raf ->
            val magic = ByteArray(4)
            raf.readFully(magic)
            require(String(magic, Charsets.US_ASCII) == "MLBB") {
                "Invalid Document.unity3d archive header"
            }
            val count = readLeIntFromRaf(raf)
            val entries = HashMap<String, Pair<Int, Long>>(wanted.size)
            for (i in 0 until count) {
                val nl = readLeIntFromRaf(raf)
                val nameBytes = ByteArray(nl)
                raf.readFully(nameBytes)
                val name = String(nameBytes, Charsets.UTF_8)
                val sz = readLeIntFromRaf(raf)
                val off = readLeUIntFromRaf(raf)
                if (name in wanted) {
                    entries[name] = sz to off
                }
            }
            val dataBase = raf.filePointer
            for ((name, pair) in entries) {
                val (sz, off) = pair
                val out = ByteArray(sz)
                raf.seek(dataBase + off)
                raf.readFully(out)
                result[name] = out
            }
        }
        return result
    }

    private fun readLeIntFromRaf(raf: RandomAccessFile): Int {
        val b = ByteArray(4)
        raf.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun readLeUIntFromRaf(raf: RandomAccessFile): Long =
        readLeIntFromRaf(raf).toLong() and 0xFFFFFFFFL

    companion object {
        const val HERO_NAME_SEED: Long = 0xB250EA8CL
        const val SKIN_NAME_SEED: Long = 0x1BE1B8C0L

        fun h31(s: String, seed: Long): Long {
            var h = seed and 0xFFFFFFFFL
            for (ch in s) {
                h = (h * 31L + (ch.code.toLong() and 0xFFL)) and 0xFFFFFFFFL
            }
            return h
        }

        fun readLeInt(b: ByteArray, p: Int): Int =
            (b[p].toInt() and 0xFF) or
                ((b[p + 1].toInt() and 0xFF) shl 8) or
                ((b[p + 2].toInt() and 0xFF) shl 16) or
                ((b[p + 3].toInt() and 0xFF) shl 24)

        fun readLeUInt(b: ByteArray, p: Int): Long =
            readLeInt(b, p).toLong() and 0xFFFFFFFFL

        fun readVStr(b: ByteArray, start: Int): Pair<String, Int> {
            var p = start
            var shift = 0
            var len = 0
            while (p < b.size) {
                val byte = b[p].toInt() and 0xFF
                p++
                len = len or ((byte and 0x7F) shl shift)
                if ((byte and 0x80) == 0) break
                shift += 7
            }
            val end = minOf(b.size, p + len)
            return String(b, p, end - p, Charsets.UTF_8) to end
        }

        fun artBucketRel(assetName: String): String {
            val low = assetName.lowercase()
            if (low.startsWith("zzp1_")) {
                val rest = low.substring(5)
                val b = if (rest.isNotEmpty() && rest[0] in 'a'..'z') rest[0].toString() else "111"
                return "Art/android/zzp1_$b/$assetName.unity3d"
            }
            if (low.startsWith("zzp2_")) {
                val rest = low.substring(5)
                val b = if (rest.isNotEmpty() && rest[0] in 'a'..'z') rest[0].toString() else "111"
                return "Art/android/zzp2_$b/$assetName.unity3d"
            }
            val b = if (low.isNotEmpty() && low[0] in 'a'..'z') low[0].toString() else "111"
            return "Art/android/$b/$assetName.unity3d"
        }

        fun isVfxResource(name: String): Boolean {
            if (name.isEmpty()) return false
            if (name.startsWith("Atlas_") || name.startsWith("Play_") || name.startsWith("Stop_")) return false
            if ('/' in name) return false
            val low = name.lowercase()
            if (low == "jianglin_loop" || low == "jianglin_end" || low == "huicheng_loop" || low == "huicheng_end") {
                return false
            }
            if ('_' !in name && name.length < 16) return false
            return true
        }

        fun isSkillIconEntry(key: String, value: String): Boolean =
            key.startsWith("Atlas_") && '/' in key && value.startsWith("Atlas_") && '/' in value
    }
}
