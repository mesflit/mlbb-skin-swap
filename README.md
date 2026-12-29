# MLBB Skin Swap

A client-side Mobile Legends: Bang Bang skin swapper for Android (`com.mesflit.mlbbskinswap`), powered by **Shizuku** or **ADB Wi-Fi**.

Changes are strictly local (visible only on your device). Integrity-checked system files (`Document.unity3d`, `PatchFileList.xml`, `comlibs/`) are never modified.

## Screenshots

<table>
  <tr>
    <td align="center"><b>Swap (Dark)</b></td>
    <td align="center"><b>Swap (Light)</b></td>
    <td align="center"><b>Connect</b></td>
    <td align="center"><b>About</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/swap-dark.png" alt="Swap Dark" width="210" /></td>
    <td><img src="docs/screenshots/swap-light.png" alt="Swap Light" width="210" /></td>
    <td><img src="docs/screenshots/connect-dark.png" alt="Connect" width="210" /></td>
    <td><img src="docs/screenshots/about-dark.png" alt="About" width="210" /></td>
  </tr>
</table>

## Features

- **Universal Hero & Skin Catalog:** Reads live game tables directly from your device (all playable heroes and skins, English and Turkish search).
- **3D Models & Shadows:** Repacks UnityFS bundles (battle, high-poly lobby, shadow) with valid Unity 2019.4 LZMA1 + LZ4 headers and round-trip verification.
- **Full Battle VFX:** Swaps primary and split LOD bundles (`zzp1`, `zzp2`) and rewrites `ParticleSysMgr` and `AnimationClip` internal paths.
- **Custom Skill Icons:** Lossless ASTC/ETC2 block-level UI atlas patcher that applies custom HUD skill icons without altering any other hero's icons.
- **Wwise Audio & Voiceovers:** Remaps `BKHD` bank IDs and `HIRC` FNV-1 event hashes for battle SFX, voiceovers, and lobby showcase banks.
- **Safe Backups & One-Tap Restore:** Preserves pristine originals automatically and lets you restore individual swaps or all swaps at once.
- **No Root Required:** Works on Android 8 through Android 16 via Shizuku (`UserService` + `ParcelFileDescriptor`) or built-in pure-Kotlin ADB Wi-Fi (`sync:` + RSA-2048).
- **Global UI:** English and Turkish localization (system auto-detect or manual toggle) plus Light and Dark themes.

## Setup

### Option 1: Shizuku (Recommended)
1. Install and open [Shizuku](https://shizuku.rikka.app/).
2. Start Shizuku via Wireless Debugging.
3. Open **MLBB Skin Swap**, open the **Connect** tab, select **Shizuku**, grant permission, and tap **Connect and Test**.

### Option 2: ADB Wi-Fi
1. Enable TCP/IP ADB once from a computer (`adb tcpip 5555`) or use Wireless Debugging.
2. Open the **Connect** tab, select **ADB Wi-Fi**, enter `127.0.0.1` and `5555` (or your device IP/port), and tap **Connect and Test**.
3. Accept the Android debugging prompt on first connect.

## Building Locally

```bash
./gradlew assembleDebug
```

## Automated Signed GitHub Releases

This repository includes `.github/workflows/release.yml` to build, sign, verify (`apksigner`), and publish release APKs automatically whenever you push a version tag (for example `v1.1.0`) or run the workflow manually.

### 1. Generate a Release Keystore (once)

```bash
keytool -genkeypair -v \
  -keystore release.keystore \
  -alias mlbbskinswap \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

Encode the keystore to base64:

```bash
base64 -w 0 release.keystore > keystore.b64
```

### 2. Add Repository Secrets

In GitHub, open **Settings > Secrets and variables > Actions** and add:

| Secret Name | Value |
| --- | --- |
| `KEYSTORE_BASE64` | Single-line base64 string from `keystore.b64` |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias (e.g. `mlbbskinswap`) |
| `KEY_PASSWORD` | Key password |

### 3. Publish a Release

```bash
git tag v1.1.0
git push origin v1.1.0
```

GitHub Actions will compile the signed release APK, verify its signature, generate `SHA256SUMS.txt`, and attach both to the GitHub Release.

## License

MIT License. Copyright (c) 2026 mesflit.
