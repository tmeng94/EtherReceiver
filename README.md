# EtherReceiver

**English** | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md)

A minimal, zero-dependency, pure-Java **AirPlay 1 (RAOP / AirTunes)** audio receiver built to turn **Android 4.0+ legacy devices** (such as Sony Walkman **NW-F805 / NW-F885** paired with a WM-PORT speaker dock) into wireless LAN speakers, while remaining compatible with modern Android versions (**API 14 – 34+**).

Licensed under the [MIT License](LICENSE).

---

## Screenshots (Sony Walkman NW-F885 / Android 4.1.1)

<table>
  <tr>
    <td align="center"><b>Idle</b></td>
    <td align="center"><b>Listening (et=0)</b></td>
    <td align="center"><b>Custom Buffer</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/main_idle.png" width="220" alt="EtherReceiver idle screen" /></td>
    <td><img src="docs/screenshots/listening.png" width="220" alt="EtherReceiver listening screen" /></td>
    <td><img src="docs/screenshots/custom_buffer.png" width="220" alt="EtherReceiver custom buffer dialog" /></td>
  </tr>
  <tr>
    <td align="center"><b>First-Run Welcome</b></td>
    <td align="center"><b>10 Languages</b></td>
    <td></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/welcome.png" width="220" alt="EtherReceiver welcome dialog" /></td>
    <td><img src="docs/screenshots/languages.png" width="220" alt="EtherReceiver language picker" /></td>
    <td></td>
  </tr>
</table>

---

## Key Features

- **Tiny footprint, zero dependencies**: ~78 KB APK with no Google Play Services, AndroidX, or AppCompat — avoids Play Billing / GMS crashes on legacy Android.
- **Broad Android compatibility**: `minSdkVersion = 14` (Android 4.0+), `targetSdkVersion = 34` (Android 14+), with version-isolated helpers for API 17+/19+/21+/26+/29+/33+.
- **Full AirPlay 1 (RAOP) audio stack**:
  - Pure-Java mDNS responder (`_raop._tcp.local.`), bypassing Android 4.0/4.1 `NsdManager` TXT record limitations.
  - RTSP/1.0 server (TCP `5000`): `OPTIONS` (with `Apple-Challenge` RSA signing), `ANNOUNCE`, `SETUP`, `RECORD`, `SET_PARAMETER` (volume + artwork/metadata draining), `GET_PARAMETER`, `FLUSH`, `TEARDOWN`.
  - Pure-Java **ALAC decoder** (verbatim, adaptive Rice, zero-run silence handling, adaptive FIR predictor, stereo mid/side un-mixing) plus **L16 PCM** support.
  - **Dual-variant BYOK design**: No proprietary key is stored in this repository. The FOSS build defaults to plaintext RAOP (`et=0`) and lets users import a 2048-bit RSA private key (PKCS#1 or PKCS#8 PEM). An optional build-time flag (`BUNDLE_KEY_FILE` / GitHub Secret `AIRPLAY_RSA_KEY_PEM`) embeds `assets/default_rsa.pem` for a plug-and-play GitHub Release APK.
- **Stutter-free optimization & custom buffer**:
  - Pre-allocated 512-slot ring jitter buffer (`SLOT_BYTES = 2048`, ~1 MB total — friendly to 512 MB RAM devices like NW-F805).
  - Zero-allocation hot path, `THREAD_PRIORITY_URGENT_AUDIO` priority, synchronized decode lock, active resend requests (`0xD5` / `0xD6`), and clean pause on `FLUSH` to prevent pause/connect beeps.
  - Quick presets (`150` / `300` / `500` / `800`) plus **`Custom`** dialog (`80 – 2000 ms`, live-applied and persisted).
- **Auto-detected receiver name**: Resolves `Settings.Global.device_name` (API 17+) → `Settings.Secure.bluetooth_name` → `Settings.System.device_name` → `Build.MODEL` → `"EtherReceiver"`, editable and persisted.
- **10 languages with in-app switcher**: Defaults to system language, with a crisp `Canvas`-drawn globe button in the top bar: **English, Deutsch, Español, Français, 日本語, 한국어, Português (Brasil), Русский, 简体中文, 繁體中文**.
- **Reliable background service**: Foreground service holding `PARTIAL_WAKE_LOCK`, `WIFI_MODE_FULL_HIGH_PERF`, and `MulticastLock`.

---

## Download & Install

### 1. Choosing a Variant
| Variant | Filename | Description |
|---|---|---|
| **Bundled (Plug-and-Play)** | `EtherReceiver-vX-bundled.apk` | Built from the same source with a build-time key injected via `BUNDLE_KEY_FILE` / GitHub Secret `AIRPLAY_RSA_KEY_PEM`. Plug-and-play for iOS / macOS. |
| **FOSS (BYOK)** | `EtherReceiver-vX-foss.apk` | No embedded key. Works out of the box with plaintext RAOP (`et=0`). Import your own RSA PEM key anytime to enable Apple AirPlay 1. |

- **GitHub Releases**: Download directly from [Releases (latest)](https://github.com/tmeng94/EtherReceiver/releases/latest).
- **Obtainium** (auto-updates directly from GitHub Releases):
  - [Add **Bundled** variant to Obtainium (`bundled\.apk$`)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22bundled%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)
  - [Add **FOSS (BYOK)** variant to Obtainium (`foss\.apk$`)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22foss%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)

### 2. Quick Start
1. Connect both the sender and receiver to the **same Wi-Fi network** (ensure router AP/client isolation is disabled).
2. Open **EtherReceiver**. On first launch of the FOSS variant, tap **Continue** for plaintext mode (`et=0`), or **Import Key** to load a 2048-bit RSA private key (PKCS#1 or PKCS#8 PEM).
   - You can also tap the **`Key: Plain` / `Key: RSA`** button next to `Logs` anytime to **paste PEM text**, **pick a local file** (uses SAF on Android 4.4+, `ACTION_GET_CONTENT` on Android 4.0–4.3), or **clear the key**.
3. Tap the top-right **Start** button (the **globe icon** switches language anytime).
4. Pick your receiver from the sender:
   - **iOS / iPadOS / macOS**: Built-in **AirPlay** menu (requires `Key: RSA` or bundled variant).
   - **Android 10+**: **AirMusic** or open-source **AirTone** (select AirPlay output).
   - **Windows**: **TuneBlade** (system-wide audio capture to AirPlay).
5. **Buffer & volume tips**:
   - Start with `300 ms`; use `500`–`800 ms` (or `Custom`) if Wi-Fi is noisy, or `150 ms` for lower video latency.
   - When using a WM-PORT speaker dock or analog line-out, keep the Walkman media volume near maximum (no clipping) and control listening volume on the speaker/sender.

---

## Building Both Variants

### Local Build (Windows PowerShell)
```powershell
# FOSS variant (no embedded key)
powershell -ExecutionPolicy Bypass -File .\build.ps1

# Bundled plug-and-play variant (key stays outside the repo)
powershell -ExecutionPolicy Bypass -File .\build.ps1 `
    -BundleKeyFile C:\path\to\your_rsa.pem `
    -OutputApk build\EtherReceiver-bundled.apk
```

### Local Build (Linux / macOS)
```bash
# FOSS variant (unsigned)
ANDROID_HOME=/path/to/sdk UNSIGNED=1 ./build.sh

# Bundled variant with optional release keystore
ANDROID_HOME=/path/to/sdk \
  BUNDLE_KEY_FILE=/path/to/your_rsa.pem \
  KEYSTORE_PATH=/path/to/release.jks \
  KEYSTORE_PASS=... KEY_ALIAS=... KEY_PASS=... \
  OUTPUT_APK=build/EtherReceiver-bundled.apk \
  ./build.sh
```

### GitHub Actions Dual-Variant Releases
Pushing a `v*` tag triggers [`.github/workflows/release.yml`](.github/workflows/release.yml) to build and publish a GitHub Release automatically:
- Always builds `EtherReceiver-<tag>-foss.apk`.
- If repository secret **`AIRPLAY_RSA_KEY_PEM`** is set, also builds `EtherReceiver-<tag>-bundled.apk` without ever committing the key.
- If **`RELEASE_KEYSTORE_BASE64`**, **`KEYSTORE_PASS`**, **`KEY_ALIAS`**, and **`KEY_PASS`** are set, signs releases with your release keystore.

---

## Testing (Optional)
Run [test_airplay_sender.py](test_airplay_sender.py) from a PC to test mDNS discovery, RTSP handshake, `Apple-Challenge` signature verification, NTP timing, volume control, and PCM/ALAC streaming:

```bash
python test_airplay_sender.py <device_ip> 5000
```

---

## Project Structure

| Path | Description |
|---|---|
| `AndroidManifest.xml` | Package `com.tmeng94.etherreceiver`, `minSdkVersion=14`, `targetSdkVersion=34` |
| `LICENSE` | MIT License |
| `build.ps1` / `build.sh` | Gradle-free build scripts supporting FOSS and optional `BUNDLE_KEY_FILE` variants |
| `.github/workflows/release.yml` | Automated GitHub Release workflow for dual-variant APKs |
| `res/values*/strings.xml` | 10-language string resources |
| `src/.../MainActivity.java` | Dependency-free dark UI (globe icon, Start/Stop, name, buffer presets + dialog, Key button, status, logs) |
| `src/.../LocaleHelper.java` | API 14–34 compatible per-app locale manager |
| `src/.../AirPlayService.java` | Foreground service, locks, IP/MAC/device-name detection, live key/buffer/language reloads |
| `src/.../NotificationHelper.java` | API-isolated notification channel and foreground notification builder |
| `src/.../MdnsResponder.java` | Pure-Java mDNS responder (`_raop._tcp.local.`, dynamic `et=0` / `et=0,1`) |
| `src/.../RtspServer.java` | RTSP/1.0 server on TCP port 5000 |
| `src/.../RaopAudioSession.java` | UDP audio/control/timing threads, 512-slot jitter buffer, resend, `AudioTrack` output |
| `src/.../AlacDecoder.java` | Pure-Java zero-allocation ALAC decoder |
| `src/.../AirPlayCrypto.java` | PKCS#1/PKCS#8 PEM parser, optional `assets/default_rsa.pem` loader, RSA/AES crypto |
| `src/.../BufferConfig.java` | Custom buffer parameter mapping (80 – 2000 ms) |
| `src/.../Base64Util.java` | Self-contained Base64 helper |

---

## AI-Assisted Development Disclosure

This project was developed with substantial AI assistance for code generation, debugging, documentation, and localization, under human direction and verified on physical hardware (Sony Walkman NW-F885). The codebase is intentionally small, pure Java, and dependency-free so it remains straightforward to inspect, audit, and build from source under the [MIT License](LICENSE).
