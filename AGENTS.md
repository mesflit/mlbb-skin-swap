# AGENTS.md

Guidance for coding agents and contributors working on **MLBB Skin Swap** (`com.mesflit.mlbbskinswap`).

## Project Overview

MLBB Skin Swap is a native Android application (Kotlin, Jetpack Compose, Material 3) that performs client-side Mobile Legends: Bang Bang skin swaps directly on-device via **Shizuku** or **ADB Wi-Fi**.

It converts 3D models (battle, high-poly lobby, shadows), battle skill VFX (`n/`, `zzp1_*`, `zzp2_*`), custom HUD skill icons (`UIAtlas`), lobby showcase effects, hero portrait cards, and Wwise `.bnk` audio/voiceover banks while preserving pristine original backups for one-tap restoration.

## Safety & Scope Boundaries

- **Never modify integrity-checked MLBB files on-device:** `Document.unity3d`, `PatchFileList.xml`, and `comlibs/` are strictly read-only or untouched.
- **Never overwrite an existing pristine backup** in `files/skin_swap_data/originals/`. Originals must be captured once before the first modification of any path.
- **Never commit secrets or build outputs:** `local.properties`, `*.keystore`, `*.jks`, `*.apk`, and `app/build/` are excluded via `.gitignore`.

## Repository Map

- `app/src/main/java/com/mesflit/mlbbskinswap/engine/`
  - `Lz4Codec.kt`: Pure-Kotlin LZ4 block decompressor and greedy longest-match compressor (must produce `cInfoSize < uInfoSize` for UnityFS headers).
  - `UnityFsEngine.kt`: UnityFS (v6/v7) and SerializedFile (v17/v21/v22) parser, rewriter, and round-trip verifier.
  - `SkillIconAtlasPatcher.kt`: Lossless NGUI `UIAtlas` patcher using hardware block blitting (`ASTC_8x8` / `ETC2`) with power-of-2 canvas expansion so other heroes in shared atlases are untouched.
  - `WwiseBnkPatcher.kt`: Wwise `BKHD` bank ID and `HIRC` type-4 Event FNV-1 hash remapper + VO event cloner.
  - `MlbbDatabase.kt`: Streaming parser for `Document.unity3d` (`MLBB` pack), `GameResAlternative.unity3d`, and optional `AllLanguageTurkish.unity3d` using BKDR-31 hash seeds (`HERO_NAME_SEED = 0xB250EA8C`, `SKIN_NAME_SEED = 0x1BE1B8C0`).
  - `SkinSwapManager.kt`: End-to-end swap planner, backup manager, multi-swap `state.json` store, and restore executor.
- `app/src/main/java/com/mesflit/mlbbskinswap/transport/`
  - `PrivilegedTransport.kt`: Common async filesystem & package-stop transport contract targeting `/sdcard/Android/data/com.mobile.legends/files/dragon2017/assets`.
  - `PrivilegedFsService.kt` + `app/src/main/aidl/com/mesflit/mlbbskinswap/IPrivilegedFsService.aidl`: Shizuku `UserService` running as UID 2000 (`shell`) transferring files over `ParcelFileDescriptor` (avoids the 1 MB Binder limit).
  - `ShizukuTransport.kt`: Shizuku lifecycle, permission handling, and chunked existence checks.
  - `AdbWifiTransport.kt`: Pure-Kotlin ADB over TCP client with persistent RSA-2048 keys, `shell:`, and binary `sync:` (`RECV` / `SEND`).
- `app/src/main/java/com/mesflit/mlbbskinswap/ui/`
  - `AppStrings.kt`: Global English (default) and Turkish localization dictionary with `SYSTEM`, `ENGLISH`, and `TURKISH` modes.
  - `MainViewModel.kt`: State management, Shizuku listeners, transport switching, catalog loading, and swap/restore coroutines.
  - `AppScreens.kt`: 4-tab Jetpack Compose UI (`Swap`, `Active`, `Connect`, `About`) with searchable hero/skin bottom sheets.
  - `theme/Theme.kt`: WCAG AA Charcoal + Warm Amber Dark and Light themes.
- `.github/workflows/`
  - `ci.yml`: Debug build verification on pushes and pull requests.
  - `release.yml`: Signed release APK build, `apksigner verify`, `SHA256SUMS.txt`, and GitHub Release publication on `v*` tags or manual dispatch.

## Critical Binary & Protocol Invariants

Preserve these invariants when modifying engine or transport code:

1. **UnityFS LZMA1 + LZ4 Header (`UnityFsEngine.kt`):**
   - Always call `lis.enableRelaxedEndCondition()` on `org.tukaani.xz.LZMAInputStream` because MLBB's original UnityFS bundles include LZMA End-Of-Payload Markers (EOPM) alongside explicit uncompressed sizes.
   - Always compress with `LZMAOutputStream(baos, opts, true)` (`lc=3, lp=0, pb=2, dictSize=512 KiB`, EOPM enabled, 5-byte props `5d 00 00 08 00`), block flags `0x0041` (`kStreamed | LZMA1`), and archive flags `0x43` (real compressed LZ4 blockInfo with `cInfoSize < uInfoSize`, fallback `0x40` uncompressed).
   - Keep `CAB-*` replacement strings the exact same byte length so `archive:/CAB-.../CAB-....resS` stream offsets never shift.
2. **Battle VFX Internal Path Rewriting (`UnityFsEngine.kt`, `SkinSwapManager.kt`):**
   - Rewrite Unity 4-byte-aligned length-prefixed strings inside `ParticleSysMgr` (`cid=114`) and `AnimationClip` (`cid=74`) so preloaded battle pools resolve split nodes (`zzp1_*`, `zzp2_*`).
   - Exclude shared global recall resources (`jianglin_loop`, `jianglin_end`, `huicheng_loop`, `huicheng_end`) from hero VFX swaps.
   - For starter heroes whose default bundles reside inside the MLBB APK, synthesize override bundles with `makeSynthMeta` and track them in `created_files` for clean deletion on restore.
3. **Lossless Skill Icon Atlases (`SkillIconAtlasPatcher.kt`):**
   - Original destination atlas pixels are copied into the top rows (`[extraRows .. newRows)`) of the power-of-2 expanded texture so all existing NGUI top-down `UISpriteData` coordinates remain valid without touching other heroes.
   - Target skin skill icons are blitted as raw compressed hardware blocks into the bottom rows (`[0 .. extraRows)`), preserving exact sub-block pixel offsets `(sx % bw, srcBotY % bh)` for both `_main` and `_mask` textures (inline and `.resS`).
4. **ADB Wi-Fi RSA Auth (`AdbWifiTransport.kt`):**
   - Android `adbd` sends a raw 20-byte `AUTH_TOKEN` and verifies PKCS#1 v1.5 with a SHA-1 DigestInfo prefix directly on those bytes (do not double-hash with SHA-1 before RSA signing).
   - ADB packet `data_crc32` is the unsigned byte sum of payload bytes, not IEEE CRC32.

## Build & Release Commands

```bash
# Build debug APK
./gradlew assembleDebug

# Build release APK (uses debug signing locally unless signing env vars are set)
./gradlew assembleRelease

# Publish a signed GitHub Release (requires KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD repo secrets)
git tag -a v1.1.1 -m "MLBB Skin Swap v1.1.1"
git push origin v1.1.1
```

## UI & Localization Guidelines

- Keep all user-facing strings defined in `AppStrings.kt` for both English and Turkish (never hardcode user-visible strings in composables).
- Maintain WCAG AA contrast (`>= 4.5:1` text, `>= 3.0:1` interactive borders) in both Light and Dark themes.
- Keep interactive controls at `>= 48dp` touch height with clear text + icon status indicators (never color-only).
- Avoid decorative emojis and em dashes in UI copy.
