package com.mesflit.mlbbskinswap.engine

import com.mesflit.mlbbskinswap.transport.PrivilegedTransport
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SwapOptions(
    val includeVfx: Boolean = true,
    val includeSkillIcons: Boolean = true,
    val includeLobby: Boolean = true,
    val includeUi: Boolean = true,
    val includeAudio: Boolean = true,
    val forceStopMlbb: Boolean = true,
)

data class ActiveSwapRecord(
    val id: String,
    val timestamp: String,
    val heroId: Int,
    val heroName: String,
    val fromRid: Int,
    val fromName: String,
    val toRid: Int,
    val toName: String,
    val overwrittenFiles: List<String>,
    val createdFiles: List<String>,
) {
    val totalFileCount: Int get() = overwrittenFiles.size + createdFiles.size
}

data class SwapResult(
    val swapId: String,
    val modelCount: Int,
    val vfxCount: Int,
    val skillIconCount: Int,
    val lobbyCount: Int,
    val uiCount: Int,
    val audioCount: Int,
    val stringRewrites: Int,
    val totalFilesPushed: Int,
)

class SkinSwapManager(private val rootDir: File) {

    val cacheDir: File = File(rootDir, "cache")
    val originalsDir: File = File(rootDir, "originals")
    private val workDir: File = File(rootDir, "work")
    private val stateFile: File = File(rootDir, "state.json")

    private data class UnityJob(
        val kind: String,
        val srcRel: String,
        val dstRel: String,
        val texMap: Map<String, String>? = null,
        val synthMeta: UnityFsEngine.SynthMeta? = null,
        val strRepls: List<Pair<String, String>>? = null,
    )

    private data class SkillIconPair(
        val dstAtlasName: String,
        val dstSpriteName: String,
        val srcAtlasName: String,
        val srcSpriteName: String,
    )

    private data class AudioJob(
        val kind: String,
        val srcRel: String,
        val dstList: List<String>,
        val bankName: String,
        val eventRemap: Map<Int, Int>,
        val cloneRefRel: String?,
    )

    fun loadActiveSwaps(): List<ActiveSwapRecord> {
        if (!stateFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(stateFile.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("swaps") ?: return emptyList()
            val out = ArrayList<ActiveSwapRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                out.add(
                    ActiveSwapRecord(
                        id = obj.getString("id"),
                        timestamp = obj.optString("timestamp", ""),
                        heroId = obj.getInt("hero_id"),
                        heroName = obj.getString("hero_name"),
                        fromRid = obj.getInt("from_rid"),
                        fromName = obj.getString("from_name"),
                        toRid = obj.getInt("to_rid"),
                        toName = obj.getString("to_name"),
                        overwrittenFiles = jsonToList(obj.optJSONArray("overwritten_files")),
                        createdFiles = jsonToList(obj.optJSONArray("created_files")),
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun saveActiveSwaps(swaps: List<ActiveSwapRecord>) {
        rootDir.mkdirs()
        val arr = JSONArray()
        for (s in swaps) {
            val obj = JSONObject()
            obj.put("id", s.id)
            obj.put("timestamp", s.timestamp)
            obj.put("hero_id", s.heroId)
            obj.put("hero_name", s.heroName)
            obj.put("from_rid", s.fromRid)
            obj.put("from_name", s.fromName)
            obj.put("to_rid", s.toRid)
            obj.put("to_name", s.toName)
            obj.put("overwritten_files", JSONArray(s.overwrittenFiles))
            obj.put("created_files", JSONArray(s.createdFiles))
            arr.put(obj)
        }
        val root = JSONObject().put("swaps", arr)
        stateFile.writeText(root.toString(2), Charsets.UTF_8)
    }

    private fun jsonToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) out.add(arr.getString(i))
        return out
    }

    private fun modelVariantNames(skin: SkinInfo, hero: HeroInfo): Map<String, List<String>> {
        val m = skin.model
        if (m.endsWith("_add")) {
            val stem = m.dropLast(4)
            return mapOf(
                "battle" to listOf(m),
                "high" to listOf("${stem}_high_add", "${stem}_high"),
                "shadow" to listOf("${stem}_shadow_high_add", "${stem}_shadow_high"),
            )
        }
        val battle = ArrayList<String>()
        battle.add(m)
        if (skin.isDefault && hero.baseModel != null && hero.baseModel != m) {
            battle.add(hero.baseModel)
        }
        return mapOf(
            "battle" to battle,
            "high" to listOf("${m}_high_add", "${m}_high"),
            "shadow" to listOf("${m}_shadow_high_add", "${m}_shadow_high"),
        )
    }

    private suspend fun ensurePristineBackup(transport: PrivilegedTransport, relPath: String): File? {
        val bak = File(originalsDir, relPath)
        if (bak.isFile && bak.length() > 0L) return bak
        bak.parentFile?.mkdirs()
        return if (transport.pullFile(relPath, bak)) bak else null
    }

    private suspend fun pullSourceFile(transport: PrivilegedTransport, relPath: String, workSrc: File): File? {
        val orig = File(originalsDir, relPath)
        if (orig.isFile && orig.length() > 0L) return orig
        val dst = File(workSrc, relPath)
        if (dst.isFile && dst.length() > 0L) return dst
        dst.parentFile?.mkdirs()
        return if (transport.pullFile(relPath, dst)) dst else null
    }

    private suspend fun pullCurrentPhoneFile(transport: PrivilegedTransport, relPath: String, workDirSub: File): File? {
        val dst = File(workDirSub, relPath)
        if (dst.isFile && dst.length() > 0L) return dst
        dst.parentFile?.mkdirs()
        return if (transport.pullFile(relPath, dst)) dst else null
    }

    suspend fun executeSwap(
        transport: PrivilegedTransport,
        hero: HeroInfo,
        fromSkin: SkinInfo,
        toSkin: SkinInfo,
        options: SwapOptions,
        isTurkish: Boolean,
        onProgress: (step: String, progress: Float, detail: String) -> Unit,
    ): SwapResult {
        require(fromSkin.rid != toSkin.rid) {
            if (isTurkish) "Kaynak ve hedef skin aynı olamaz." else "Source and target skin cannot be the same."
        }

        val heroLabel = hero.displayName(isTurkish)
        val fromLabel = fromSkin.displayName(isTurkish)
        val toLabel = toSkin.displayName(isTurkish)

        fun stepLabel(num: Int, en: String, tr: String): String =
            if (isTurkish) "$num/6 $tr" else "$num/6 $en"

        onProgress(stepLabel(1, "Scanning device files", "Dosyalar taranıyor"), 0.05f, "$heroLabel: $fromLabel -> $toLabel")

        val candPaths = ArrayList<String>()
        val fromMv = modelVariantNames(fromSkin, hero)
        val toMv = modelVariantNames(toSkin, hero)
        for (map in listOf(fromMv, toMv)) {
            for (list in map.values) {
                for (name in list) candPaths.add(MlbbDatabase.artBucketRel(name))
            }
        }

        val vfxBaseKeys = LinkedHashSet<String>()
        for (k in fromSkin.gra.keys + toSkin.gra.keys) {
            if (MlbbDatabase.isVfxResource(k)) vfxBaseKeys.add(k)
        }
        val vfxPairsRaw = ArrayList<Triple<String, String, String>>()
        for (bk in vfxBaseKeys.sorted()) {
            val fn = fromSkin.gra[bk] ?: bk
            val tn = toSkin.gra[bk] ?: bk
            if (fn == tn || !MlbbDatabase.isVfxResource(fn) || !MlbbDatabase.isVfxResource(tn)) continue
            vfxPairsRaw.add(Triple(bk, fn, tn))
            for (nm in listOf(fn, tn)) {
                candPaths.add(MlbbDatabase.artBucketRel(nm))
                candPaths.add(MlbbDatabase.artBucketRel("zzp1_$nm"))
                candPaths.add(MlbbDatabase.artBucketRel("zzp2_$nm"))
            }
        }

        // Custom skill icon pairs from GameResAlternative (Atlas_*/S* -> Atlas_*/S*_Skin*)
        val skillIconPairs = ArrayList<SkillIconPair>()
        if (options.includeSkillIcons) {
            val atlasKeys = (fromSkin.gra.keys + toSkin.gra.keys)
                .filter { it.startsWith("Atlas_") && '/' in it }
                .sorted()
            for (k in atlasKeys) {
                val fv = fromSkin.gra[k] ?: k
                val tv = toSkin.gra[k] ?: k
                if (fv == tv || !MlbbDatabase.isSkillIconEntry(fv, tv)) continue
                val dstAtlas = fv.substringBefore('/')
                val dstSprite = fv.substringAfter('/')
                val srcAtlas = tv.substringBefore('/')
                val srcSprite = tv.substringAfter('/')
                skillIconPairs.add(SkillIconPair(dstAtlas, dstSprite, srcAtlas, srcSprite))
                for (atlas in listOf(dstAtlas, srcAtlas)) {
                    candPaths.add("AstcInPack/UI/android/$atlas.unity3d")
                    candPaths.add("UI/android/$atlas.unity3d")
                }
            }
        }

        val caPairsRaw = ArrayList<Pair<String, String>>()
        if (options.includeLobby && fromSkin.cityActions.isNotEmpty() && toSkin.cityActions.isNotEmpty()) {
            val cnt = minOf(fromSkin.cityActions.size, toSkin.cityActions.size)
            for (i in 0 until cnt) {
                val fc = fromSkin.cityActions[i]
                val tc = toSkin.cityActions[i]
                if (fc != tc) {
                    caPairsRaw.add(fc to tc)
                    for (nm in listOf(fc, tc)) {
                        candPaths.add(MlbbDatabase.artBucketRel(nm))
                        candPaths.add(MlbbDatabase.artBucketRel("zzp1_$nm"))
                        candPaths.add(MlbbDatabase.artBucketRel("zzp2_$nm"))
                    }
                }
            }
        }

        if (options.includeUi && fromSkin.uiCard != null && toSkin.uiCard != null && fromSkin.uiCard != toSkin.uiCard) {
            for (uNm in listOf(fromSkin.uiCard, toSkin.uiCard)) {
                candPaths.add("UI/android/$uNm.unity3d")
                candPaths.add("AstcInPack/UI/android/$uNm.unity3d")
            }
        }

        val onPhone = transport.batchExists(candPaths)
        fun existsTarget(rel: String): Boolean =
            rel in onPhone || File(originalsDir, rel).isFile

        // Resolve 3D models
        val rawModelJobs = ArrayList<UnityJob>()
        val toBattle = toMv["battle"].orEmpty()
            .map { MlbbDatabase.artBucketRel(it) }
            .firstOrNull { existsTarget(it) }
            ?: throw IllegalStateException(
                if (isTurkish) {
                    "Hedef skinin 3D modeli telefonda bulunamadı (${toSkin.model}). Oyun içi kaynakların tam indirildiğinden emin olun."
                } else {
                    "Target skin 3D model not found on device (${toSkin.model}). Make sure in-game resources are fully downloaded."
                }
            )

        for (fn in fromMv["battle"].orEmpty()) {
            val fRel = MlbbDatabase.artBucketRel(fn)
            if (fRel == toBattle) continue
            if (existsTarget(fRel)) {
                rawModelJobs.add(UnityJob("model-battle", toBattle, fRel))
            } else if (fromSkin.isDefault) {
                val smeta = UnityFsEngine.makeSynthMeta(fn, "assets/art/prefabs/hero/${fn.lowercase()}.prefab")
                rawModelJobs.add(UnityJob("model-bat+", toBattle, fRel, synthMeta = smeta))
            }
        }
        for (kind in listOf("high", "shadow")) {
            val toK = toMv[kind].orEmpty().map { MlbbDatabase.artBucketRel(it) }.firstOrNull { existsTarget(it) }
            val fromK = fromMv[kind].orEmpty().map { MlbbDatabase.artBucketRel(it) }.firstOrNull { existsTarget(it) }
            if (toK != null && fromK != null && toK != fromK) {
                rawModelJobs.add(UnityJob("model-$kind", toK, fromK))
            }
        }

        // Resolve VFX (primary + zzp1 + zzp2)
        val rawVfxJobs = ArrayList<UnityJob>()
        if (options.includeVfx) {
            for ((bk, fn, tn) in vfxPairsRaw) {
                val fRel = MlbbDatabase.artBucketRel(fn)
                val tRel = MlbbDatabase.artBucketRel(tn)
                if (!existsTarget(tRel)) continue
                val hasFMain = existsTarget(fRel)
                if (!hasFMain && !(fromSkin.isDefault || fn == bk)) continue

                if (hasFMain) {
                    rawVfxJobs.add(UnityJob("vfx-main", tRel, fRel, strRepls = listOf(tn to fn)))
                } else {
                    val smeta = UnityFsEngine.makeSynthMeta(fn, "assets/art/prefabs/effect/hero/${fn.lowercase()}.prefab")
                    rawVfxJobs.add(UnityJob("vfx-main+", tRel, fRel, synthMeta = smeta, strRepls = listOf(tn to fn)))
                }

                for (zpre in listOf("zzp1_", "zzp2_")) {
                    val zfName = "$zpre$fn"
                    val ztName = "$zpre$tn"
                    val zfRel = MlbbDatabase.artBucketRel(zfName)
                    val ztRel = MlbbDatabase.artBucketRel(ztName)
                    val hasZt = existsTarget(ztRel)
                    val hasZf = existsTarget(zfRel)
                    when {
                        hasZt && hasZf -> rawVfxJobs.add(UnityJob("vfx-${zpre.dropLast(1)}", ztRel, zfRel))
                        hasZt && !hasZf -> {
                            val smeta = UnityFsEngine.makeSynthMeta(
                                zfName,
                                "assets/art/prefabs/effect/hero/${zfName.lowercase()}.prefab",
                            )
                            rawVfxJobs.add(UnityJob("vfx-${zpre.dropLast(1)}+", ztRel, zfRel, synthMeta = smeta))
                        }
                        !hasZt && hasZf -> rawVfxJobs.add(
                            UnityJob("vfx-${zpre.dropLast(1)}-fb", tRel, zfRel, strRepls = listOf(tn to zfName))
                        )
                    }
                }
            }
        }

        // Resolve Lobby showcase effects
        val rawLobbyJobs = ArrayList<UnityJob>()
        if (options.includeLobby) {
            for ((fc, tc) in caPairsRaw) {
                val fRel = MlbbDatabase.artBucketRel(fc)
                val tRel = MlbbDatabase.artBucketRel(tc)
                if (!(existsTarget(tRel) && existsTarget(fRel))) continue
                rawLobbyJobs.add(UnityJob("lobby-ca", tRel, fRel, strRepls = listOf(tc to fc)))
                for (zpre in listOf("zzp1_", "zzp2_")) {
                    val zfName = "$zpre$fc"
                    val ztName = "$zpre$tc"
                    val zfRel = MlbbDatabase.artBucketRel(zfName)
                    val ztRel = MlbbDatabase.artBucketRel(ztName)
                    if (existsTarget(ztRel) && existsTarget(zfRel)) {
                        rawLobbyJobs.add(UnityJob("lobby-${zpre.dropLast(1)}", ztRel, zfRel))
                    } else if (existsTarget(ztRel) && !existsTarget(zfRel)) {
                        val smeta = UnityFsEngine.makeSynthMeta(
                            zfName,
                            "assets/art/prefabs/effect/hero/cityaction/${zfName.lowercase()}.prefab",
                        )
                        rawLobbyJobs.add(UnityJob("lobby-${zpre.dropLast(1)}+", ztRel, zfRel, synthMeta = smeta))
                    }
                }
            }
        }

        // Resolve UI portrait cards
        val rawUiJobs = ArrayList<UnityJob>()
        if (options.includeUi && fromSkin.uiCard != null && toSkin.uiCard != null && fromSkin.uiCard != toSkin.uiCard) {
            val toUiRel = listOf(
                "UI/android/${toSkin.uiCard}.unity3d",
                "AstcInPack/UI/android/${toSkin.uiCard}.unity3d",
            ).firstOrNull { existsTarget(it) }
            if (toUiRel != null) {
                val fStem = fromSkin.uiCard.removeSuffix("_add")
                val tStem = toSkin.uiCard.removeSuffix("_add")
                val texMap = mapOf(tStem to fStem, "${tStem}_Mask" to "${fStem}_Mask")
                for (fUiRel in listOf(
                    "UI/android/${fromSkin.uiCard}.unity3d",
                    "AstcInPack/UI/android/${fromSkin.uiCard}.unity3d",
                )) {
                    if (existsTarget(fUiRel)) {
                        rawUiJobs.add(UnityJob("ui-card", toUiRel, fUiRel, texMap = texMap))
                    }
                }
            }
        }

        // Resolve Skill Icon Atlas groups (prefer AstcInPack ASTC_8x8 when present, else UI/android)
        fun resolveAtlasRel(atlasName: String): String? =
            listOf(
                "AstcInPack/UI/android/$atlasName.unity3d",
                "UI/android/$atlasName.unity3d",
            ).firstOrNull { existsTarget(it) }

        val skillAtlasGroups = LinkedHashMap<String, MutableList<Triple<String, String, String>>>()
        if (options.includeSkillIcons) {
            for (pair in skillIconPairs) {
                val dstRel = resolveAtlasRel(pair.dstAtlasName) ?: continue
                val srcRel = resolveAtlasRel(pair.srcAtlasName) ?: continue
                skillAtlasGroups.getOrPut(dstRel) { ArrayList() }
                    .add(Triple(pair.dstSpriteName, srcRel, pair.srcSpriteName))
            }
        }

        // Deduplicate Unity jobs by destination path
        val seenDst = HashSet<String>()
        fun dedup(jobs: List<UnityJob>): List<UnityJob> = jobs.filter { seenDst.add(it.dstRel) }
        val modelJobs = dedup(rawModelJobs)
        val vfxJobs = dedup(rawVfxJobs)
        val lobbyJobs = dedup(rawLobbyJobs)
        val uiJobs = dedup(rawUiJobs)
        val allUnityJobs = modelJobs + vfxJobs + lobbyJobs + uiJobs

        // Resolve Wwise audio banks
        val audioPlan = ArrayList<AudioJob>()
        if (options.includeAudio) {
            val ridsNeeded = LinkedHashSet<Int>()
            ridsNeeded.add(hero.defaultRid)
            ridsNeeded.add(fromSkin.rid)
            ridsNeeded.add(toSkin.rid)
            fromSkin.showEvent?.substringAfterLast('_')?.toIntOrNull()?.let { ridsNeeded.add(it) }
            toSkin.showEvent?.substringAfterLast('_')?.toIntOrNull()?.let { ridsNeeded.add(it) }

            val pats = ridsNeeded.sorted().map { "(sfx|vo|show|show_vo)_${it}(_|\\.)" }
            val phoneBnks = transport.listAudioMatching(pats).toSet()

            val fShEv = fromSkin.showEvent ?: "Play_show_${hero.defaultRid}"
            val tShEv = toSkin.showEvent ?: "Play_show_${hero.defaultRid}"
            val fShBnk = "Audio/android/${fShEv.removePrefix("Play_")}.2021.bnk"
            val tShBnk = "Audio/android/${tShEv.removePrefix("Play_")}.2021.bnk"
            if (fShBnk != tShBnk && tShBnk in phoneBnks && fShBnk in phoneBnks) {
                audioPlan.add(
                    AudioJob(
                        kind = "show",
                        srcRel = tShBnk,
                        dstList = listOf(fShBnk),
                        bankName = fShEv.removePrefix("Play_"),
                        eventRemap = mapOf(WwiseBnkPatcher.fnv1_32(tShEv) to WwiseBnkPatcher.fnv1_32(fShEv)),
                        cloneRefRel = null,
                    )
                )
            }

            val fSvoRid = if ("Audio/android/show_vo_${fromSkin.rid}.2021.bnk" in phoneBnks) fromSkin.rid else hero.defaultRid
            val tSvoRid = if ("Audio/android/show_vo_${toSkin.rid}.2021.bnk" in phoneBnks) toSkin.rid else hero.defaultRid
            if (fSvoRid != tSvoRid) {
                val tSvoSrc = "Audio/android/show_vo_${tSvoRid}.2021.bnk"
                val svoRx = Regex("^Audio/android/show_vo_${fSvoRid}(_m_[a-z-]+)?\\.2021\\.bnk$")
                val fSvoTargets = phoneBnks.filter { svoRx.matches(it) }.sorted()
                if (tSvoSrc in phoneBnks && fSvoTargets.isNotEmpty()) {
                    audioPlan.add(
                        AudioJob(
                            kind = "show_vo",
                            srcRel = tSvoSrc,
                            dstList = fSvoTargets,
                            bankName = "show_vo_$fSvoRid",
                            eventRemap = mapOf(
                                WwiseBnkPatcher.fnv1_32("Play_show_vo_$tSvoRid") to WwiseBnkPatcher.fnv1_32("Play_show_vo_$fSvoRid"),
                                WwiseBnkPatcher.fnv1_32("Play_show_vo_${tSvoRid}_01") to WwiseBnkPatcher.fnv1_32("Play_show_vo_${fSvoRid}_01"),
                            ),
                            cloneRefRel = null,
                        )
                    )
                }
            }

            val fSfxRid = if ("Audio/android/sfx_${fromSkin.rid}.2021.bnk" in phoneBnks) fromSkin.rid else hero.defaultRid
            val tSfxRid = if ("Audio/android/sfx_${toSkin.rid}.2021.bnk" in phoneBnks) toSkin.rid else hero.defaultRid
            if (fSfxRid != tSfxRid) {
                val tSfxSrc = "Audio/android/sfx_${tSfxRid}.2021.bnk"
                val fSfxDst = "Audio/android/sfx_${fSfxRid}.2021.bnk"
                if (tSfxSrc in phoneBnks && fSfxDst in phoneBnks) {
                    val sfxRemap = HashMap<Int, Int>()
                    for (k in fromSkin.gra.keys + toSkin.gra.keys) {
                        if (!k.startsWith("Play_") || k.startsWith("Play_vo_")) continue
                        val fEv = fromSkin.gra[k] ?: k
                        val tEv = toSkin.gra[k] ?: k
                        if (fEv != tEv) {
                            sfxRemap[WwiseBnkPatcher.fnv1_32(tEv)] = WwiseBnkPatcher.fnv1_32(fEv)
                            sfxRemap[WwiseBnkPatcher.fnv1_32("${tEv}_low")] = WwiseBnkPatcher.fnv1_32("${fEv}_low")
                        }
                    }
                    if (sfxRemap.isNotEmpty()) {
                        audioPlan.add(
                            AudioJob(
                                kind = "sfx",
                                srcRel = tSfxSrc,
                                dstList = listOf(fSfxDst),
                                bankName = "sfx_$fSfxRid",
                                eventRemap = sfxRemap,
                                cloneRefRel = null,
                            )
                        )
                    }
                }
            }

            val fVoRid = if ("Audio/android/vo_${fromSkin.rid}.2021.bnk" in phoneBnks) fromSkin.rid else hero.defaultRid
            val tVoRid = if ("Audio/android/vo_${toSkin.rid}.2021.bnk" in phoneBnks) toSkin.rid else hero.defaultRid
            if (fVoRid != tVoRid) {
                val tVoSrc = "Audio/android/vo_${tVoRid}.2021.bnk"
                val voRx = Regex("^Audio/android/vo_${fVoRid}(_m_[a-z-]+)?\\.2021\\.bnk$")
                val fVoTargets = phoneBnks.filter { voRx.matches(it) }.sorted()
                if (tVoSrc in phoneBnks && fVoTargets.isNotEmpty()) {
                    val voRemap = HashMap<Int, Int>()
                    for (k in fromSkin.gra.keys + toSkin.gra.keys) {
                        if (!k.startsWith("Play_vo_")) continue
                        val fEv = fromSkin.gra[k] ?: k
                        val tEv = toSkin.gra[k] ?: k
                        if (fEv != tEv) {
                            voRemap[WwiseBnkPatcher.fnv1_32(tEv)] = WwiseBnkPatcher.fnv1_32(fEv)
                        }
                    }
                    val canonical = listOf(
                        "move", "move_atk", "dead", "atk_short", "atkshort",
                        "ReleaseSkill", "skill01", "skill02", "skill03",
                        "respawn", "enterscene", "generickill", "backhome", "buyequip", "killlord",
                    )
                    for (suf in canonical) {
                        voRemap.putIfAbsent(
                            WwiseBnkPatcher.fnv1_32("Play_vo_${tVoRid}_$suf"),
                            WwiseBnkPatcher.fnv1_32("Play_vo_${fVoRid}_$suf"),
                        )
                    }
                    audioPlan.add(
                        AudioJob(
                            kind = "vo",
                            srcRel = tVoSrc,
                            dstList = fVoTargets,
                            bankName = "vo_$fVoRid",
                            eventRemap = voRemap,
                            cloneRefRel = fVoTargets.first(),
                        )
                    )
                }
            }
        }

        // 2. Pull originals & source files
        if (workDir.exists()) workDir.deleteRecursively()
        val workSrc = File(workDir, "src").apply { mkdirs() }
        val workCur = File(workDir, "cur").apply { mkdirs() }
        val workOut = File(workDir, "out").apply { mkdirs() }

        val overwrittenFiles = ArrayList<String>()
        val createdFiles = ArrayList<String>()
        val pullTotal = maxOf(1, allUnityJobs.size + skillAtlasGroups.size + audioPlan.sumOf { it.dstList.size + 1 })
        var pullDone = 0

        for (job in allUnityJobs) {
            if (job.synthMeta == null) {
                ensurePristineBackup(transport, job.dstRel)
                    ?: throw IllegalStateException("Failed to backup original file: ${job.dstRel}")
                overwrittenFiles.add(job.dstRel)
            } else {
                createdFiles.add(job.dstRel)
            }
            pullSourceFile(transport, job.srcRel, workSrc)
                ?: throw IllegalStateException("Failed to read target skin file: ${job.srcRel}")
            pullDone++
            onProgress(
                stepLabel(2, "Backing up originals", "Orijinaller yedekleniyor"),
                0.08f + 0.22f * (pullDone.toFloat() / pullTotal),
                "${job.dstRel.substringAfterLast('/')} ($pullDone/$pullTotal)",
            )
        }

        for (aj in audioPlan) {
            for (dstRel in aj.dstList) {
                ensurePristineBackup(transport, dstRel)
                    ?: throw IllegalStateException("Failed to backup original audio bank: $dstRel")
                overwrittenFiles.add(dstRel)
                pullDone++
            }
            pullSourceFile(transport, aj.srcRel, workSrc)
                ?: throw IllegalStateException("Failed to read target audio bank: ${aj.srcRel}")
            pullDone++
            onProgress(
                stepLabel(2, "Backing up originals", "Orijinaller yedekleniyor"),
                0.08f + 0.22f * (pullDone.toFloat() / pullTotal),
                aj.bankName,
            )
        }

        // 3. Transform UnityFS bundles
        var totalStrRewrites = 0
        for ((idx, job) in allUnityJobs.withIndex()) {
            val srcLocal = pullSourceFile(transport, job.srcRel, workSrc)
                ?: throw IllegalStateException("Source file missing: ${job.srcRel}")
            val dstOrigLocal = if (job.synthMeta == null) File(originalsDir, job.dstRel) else null
            val outLocal = File(workOut, job.dstRel)
            val (_, rw) = UnityFsEngine.swapUnityBundle(
                srcFile = srcLocal,
                dstOrigFile = dstOrigLocal,
                outFile = outLocal,
                extraTexRename = job.texMap,
                synthMeta = job.synthMeta,
                extraObjStrRepls = job.strRepls,
            )
            totalStrRewrites += rw
            onProgress(
                stepLabel(3, "Processing UnityFS bundles", "UnityFS paketleri işleniyor"),
                0.30f + 0.30f * ((idx + 1).toFloat() / maxOf(1, allUnityJobs.size)),
                "${idx + 1}/${allUnityJobs.size} ${job.dstRel.substringAfterLast('/')}",
            )
        }

        // 4. Patch custom skill icon atlases (lossless ASTC/ETC2 block blitting)
        var patchedSkillIcons = 0
        if (skillAtlasGroups.isNotEmpty()) {
            var idx = 0
            for ((dstAtlasRel, entries) in skillAtlasGroups) {
                idx++
                onProgress(
                    stepLabel(4, "Patching custom skill icons", "Özel beceri ikonları işleniyor"),
                    0.60f + 0.10f * (idx.toFloat() / skillAtlasGroups.size),
                    dstAtlasRel.substringAfterLast('/'),
                )
                ensurePristineBackup(transport, dstAtlasRel) ?: continue
                // Use current phone file as base so multi-hero swaps on shared atlases stack cleanly
                val dstBaseFile = pullCurrentPhoneFile(transport, dstAtlasRel, workCur)
                    ?: File(originalsDir, dstAtlasRel)
                val resolvedMappings = ArrayList<Triple<String, File, String>>(entries.size)
                for ((dstSprite, srcAtlasRel, srcSprite) in entries) {
                    val srcFile = pullSourceFile(transport, srcAtlasRel, workSrc) ?: continue
                    resolvedMappings.add(Triple(dstSprite, srcFile, srcSprite))
                }
                if (resolvedMappings.isEmpty()) continue
                val outAtlasFile = File(workOut, dstAtlasRel)
                val count = runCatching {
                    SkillIconAtlasPatcher.patchAtlasBundle(dstBaseFile, outAtlasFile, resolvedMappings)
                }.getOrDefault(0)
                if (count > 0 && outAtlasFile.isFile) {
                    patchedSkillIcons += count
                    overwrittenFiles.add(dstAtlasRel)
                }
            }
        }

        // 5. Patch Wwise audio banks
        var totalAudioFiles = 0
        for ((idx, aj) in audioPlan.withIndex()) {
            val srcLocal = pullSourceFile(transport, aj.srcRel, workSrc)
                ?: throw IllegalStateException("Source audio bank missing: ${aj.srcRel}")
            val outLocals = aj.dstList.map { File(workOut, it) }
            var clones: List<Pair<Int, Int>>? = null
            if (aj.kind == "vo" && aj.cloneRefRel != null) {
                val srcEvs = WwiseBnkPatcher.readEvents(srcLocal)
                val origEvs = WwiseBnkPatcher.readEvents(File(originalsDir, aj.cloneRefRel))
                if (srcEvs.isNotEmpty() && origEvs.isNotEmpty()) {
                    val tplSkill = srcEvs.firstOrNull {
                        it == WwiseBnkPatcher.fnv1_32("Play_vo_${toSkin.rid}_ReleaseSkill") ||
                            it == WwiseBnkPatcher.fnv1_32("Play_vo_${toSkin.rid}_skill01")
                    } ?: srcEvs.first()
                    val tplMove = srcEvs.firstOrNull {
                        it == WwiseBnkPatcher.fnv1_32("Play_vo_${toSkin.rid}_move") ||
                            it == WwiseBnkPatcher.fnv1_32("Play_vo_${toSkin.rid}_move_01")
                    } ?: srcEvs.first()
                    val mappedTargets = aj.eventRemap.values.toSet()
                    val skillHashes = setOf(
                        WwiseBnkPatcher.fnv1_32("Play_vo_${hero.defaultRid}_skill01"),
                        WwiseBnkPatcher.fnv1_32("Play_vo_${hero.defaultRid}_skill02"),
                        WwiseBnkPatcher.fnv1_32("Play_vo_${hero.defaultRid}_skill03"),
                    )
                    clones = origEvs.filter { it !in mappedTargets }.map { oid ->
                        oid to if (oid in skillHashes) tplSkill else tplMove
                    }
                }
            }
            WwiseBnkPatcher.patchBnk(srcLocal, outLocals, aj.bankName, aj.eventRemap, clones)
            totalAudioFiles += aj.dstList.size
            onProgress(
                stepLabel(5, "Patching Wwise audio banks", "Ses bankaları yamalanıyor"),
                0.70f + 0.10f * ((idx + 1).toFloat() / maxOf(1, audioPlan.size)),
                aj.bankName,
            )
        }

        // 6. Push to MLBB assets folder
        val allOutRels = (overwrittenFiles + createdFiles).distinct().sorted()
        for ((idx, rel) in allOutRels.withIndex()) {
            transport.pushFile(File(workOut, rel), rel)
            onProgress(
                stepLabel(6, "Writing to MLBB assets", "Oyun klasörüne yazılıyor"),
                0.80f + 0.18f * ((idx + 1).toFloat() / maxOf(1, allOutRels.size)),
                "${idx + 1}/${allOutRels.size} ${rel.substringAfterLast('/')}",
            )
        }

        if (options.forceStopMlbb) {
            transport.forceStopMlbb()
        }

        val swapId = "${hero.nameEn.lowercase(Locale.ROOT).replace(" ", "_")}_${fromSkin.rid}_to_${toSkin.rid}"
        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        val existing = loadActiveSwaps().filterNot { it.heroId == hero.heroId && it.fromRid == fromSkin.rid }
        val updated = existing + ActiveSwapRecord(
            id = swapId,
            timestamp = nowStr,
            heroId = hero.heroId,
            heroName = heroLabel,
            fromRid = fromSkin.rid,
            fromName = fromLabel,
            toRid = toSkin.rid,
            toName = toLabel,
            overwrittenFiles = overwrittenFiles.distinct().sorted(),
            createdFiles = createdFiles.distinct().sorted(),
        )
        saveActiveSwaps(updated)
        workDir.deleteRecursively()

        onProgress(
            if (isTurkish) "Tamamlandı" else "Completed",
            1f,
            if (isTurkish) "${allOutRels.size} dosya uygulandı" else "${allOutRels.size} files applied",
        )
        return SwapResult(
            swapId = swapId,
            modelCount = modelJobs.size,
            vfxCount = vfxJobs.size,
            skillIconCount = patchedSkillIcons,
            lobbyCount = lobbyJobs.size,
            uiCount = uiJobs.size,
            audioCount = totalAudioFiles,
            stringRewrites = totalStrRewrites,
            totalFilesPushed = allOutRels.size,
        )
    }

    suspend fun restoreSwaps(
        transport: PrivilegedTransport,
        targetSwapId: String?,
        restoreAll: Boolean,
        isTurkish: Boolean,
        onProgress: (step: String, progress: Float, detail: String) -> Unit,
    ): Pair<Int, Int> {
        val swaps = loadActiveSwaps()
        if (swaps.isEmpty()) return 0 to 0

        val (toRemove, remaining) = if (restoreAll) {
            swaps to emptyList()
        } else {
            val match = swaps.filter { it.id == targetSwapId }
            require(match.size == 1) {
                if (isTurkish) "Geri yüklenecek kayıt bulunamadı." else "Swap record not found."
            }
            match to swaps.filterNot { it.id == targetSwapId }
        }

        val stillNeeded = HashSet<String>()
        for (s in remaining) {
            stillNeeded.addAll(s.overwrittenFiles)
            stillNeeded.addAll(s.createdFiles)
        }

        val opsTotal = maxOf(1, toRemove.sumOf { it.totalFileCount })
        var opsDone = 0
        var restored = 0
        var deleted = 0

        for (s in toRemove) {
            for (rel in s.overwrittenFiles) {
                opsDone++
                if (rel in stillNeeded) continue
                val orig = File(originalsDir, rel)
                if (orig.isFile) {
                    transport.pushFile(orig, rel)
                    restored++
                }
                onProgress(
                    if (isTurkish) "Orijinaller geri yükleniyor" else "Restoring originals",
                    opsDone.toFloat() / opsTotal,
                    rel.substringAfterLast('/'),
                )
            }
            for (rel in s.createdFiles) {
                opsDone++
                if (rel in stillNeeded) continue
                transport.deleteFile(rel)
                deleted++
                onProgress(
                    if (isTurkish) "Ek dosyalar temizleniyor" else "Cleaning extra files",
                    opsDone.toFloat() / opsTotal,
                    rel.substringAfterLast('/'),
                )
            }
        }

        transport.forceStopMlbb()
        saveActiveSwaps(remaining)
        onProgress(
            if (isTurkish) "Geri yükleme tamamlandı" else "Restore completed",
            1f,
            if (isTurkish) "$restored orijinal, $deleted ek dosya temizlendi" else "$restored originals restored, $deleted extra files removed",
        )
        return restored to deleted
    }
}
