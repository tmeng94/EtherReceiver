# EtherReceiver

[English](README.md) | [简体中文](README.zh-CN.md) | **繁體中文** | [日本語](README.ja.md)

極簡、零相依、純 Java 原生的 **AirPlay 1 (RAOP / AirTunes)** 音訊接收端，專為讓 **Android 4.0+ 舊裝置**（如 Sony Walkman **NW-F805 / NW-F885** 搭配 WM-PORT 底座喇叭）重新作為區域網路無線喇叭使用而設計，同時相容現代 Android 版本（**API 14 ～ 34+**）。

採用 [MIT 授權條款](LICENSE)。

---

## 介面截圖（Sony Walkman NW-F885 / Android 4.1.1 實機）

<table>
  <tr>
    <td align="center"><b>待機狀態</b></td>
    <td align="center"><b>監聽執行中 (et=0)</b></td>
    <td align="center"><b>自訂緩衝</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/main_idle.png" width="220" alt="EtherReceiver 待機畫面" /></td>
    <td><img src="docs/screenshots/listening.png" width="220" alt="EtherReceiver 監聽畫面" /></td>
    <td><img src="docs/screenshots/custom_buffer.png" width="220" alt="EtherReceiver 自訂緩衝對話框" /></td>
  </tr>
  <tr>
    <td align="center"><b>首次啟動歡迎引導</b></td>
    <td align="center"><b>10 種語言切換</b></td>
    <td></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/welcome.png" width="220" alt="EtherReceiver 歡迎引導" /></td>
    <td><img src="docs/screenshots/languages.png" width="220" alt="EtherReceiver 語言選擇對話框" /></td>
    <td></td>
  </tr>
</table>

---

## 核心特色

- **極小體積、零第三方相依**：APK 約 **78 KB**，不依賴 Google Play 服務、AndroidX 或 AppCompat，避免舊系統上的 Play Billing / GMS 相容閃退。
- **廣泛系統相容**：`minSdkVersion = 14`（Android 4.0+），`targetSdkVersion = 34`（Android 14+），針對 API 17+/19+/21+/26+/29+/33+ 做了版本隔離封裝。
- **完整 AirPlay 1 (RAOP) 協定堆疊**：
  - 純 Java mDNS 服務廣播（`_raop._tcp.local.`），解決 Android 4.0/4.1 `NsdManager` 不支援 TXT 記錄的問題。
  - RTSP/1.0 信令（TCP `5000`）：`OPTIONS`（含 `Apple-Challenge` RSA 簽章）、`ANNOUNCE`、`SETUP`、`RECORD`、`SET_PARAMETER`（音量與封面/中繼資料處理）、`GET_PARAMETER`、`FLUSH`、`TEARDOWN`。
  - 純 Java **ALAC 解碼器**（verbatim、自適應 Rice、zero-run 靜音游程、自適應 FIR 預測、立體聲 mid/side 反混）與 **L16 PCM** 支援。
  - **同儲存庫雙版本 BYOK 設計**：儲存庫內不存放任何專有金鑰。FOSS 純淨版預設明文 RAOP（`et=0`），支援使用者自行匯入 2048 位元 RSA 私鑰（PKCS#1 或 PKCS#8 PEM）；亦可透過建置參數（`BUNDLE_KEY_FILE` 或 GitHub Secret `AIRPLAY_RSA_KEY_PEM`）在打包時注入 `assets/default_rsa.pem`，產出隨插即用的 GitHub Release 版本。
- **低卡頓最佳化與自訂緩衝**：
  - 512 槽預先配置環形抖動緩衝（`SLOT_BYTES = 2048`，總計約 **1 MB**，對 512 MB RAM 舊裝置友善）。
  - 熱路徑零記憶體配置 + `THREAD_PRIORITY_URGENT_AUDIO` 即時音訊優先權 + 解碼互斥鎖 + 主動重傳（`0xD5` / `0xD6`）+ 明確 `FLUSH` 乾淨暫停（消除暫停/連線時的嗶聲）。
  - 單行快捷檔位（`150` / `300` / `500` / `800`）與 **`Custom`** 對話框（**80 – 2000 ms**，即時生效並自動儲存）。
- **自動讀取裝置名稱**：首次啟動自動依 `Settings.Global.device_name`（API 17+）→ `Settings.Secure.bluetooth_name` → `Settings.System.device_name` → `Build.MODEL` → `"EtherReceiver"` 順序取得，支援手動修改儲存。
- **10 種語言應用程式內切換**：預設跟隨系統，右上角提供抗鋸齒 `Canvas` 地球儀圖示按鈕：**English、Deutsch、Español、Français、日本語、한국어、Português (Brasil)、Русский、简体中文、繁體中文**。
- **穩定背景執行**：前景服務持有 `PARTIAL_WAKE_LOCK`、`WIFI_MODE_FULL_HIGH_PERF` 與 `MulticastLock`。

---

## 下載與安裝

### 1. 版本選擇
| 版本 | 檔名 | 說明 |
|---|---|---|
| **隨插即用版（Bundled）** | `EtherReceiver-vX-bundled.apk` | 由同一份原始碼透過 `BUNDLE_KEY_FILE` / GitHub Secret `AIRPLAY_RSA_KEY_PEM` 建置時注入金鑰，裝完直連 iOS / macOS。 |
| **FOSS 純淨版（BYOK）** | `EtherReceiver-vX-foss.apk` | 不內建金鑰。預設明文模式（`et=0`），可隨時匯入自己的 RSA PEM 私鑰啟用 Apple AirPlay 1。 |

- **GitHub Releases**：前往 [Releases (latest)](https://github.com/tmeng94/EtherReceiver/releases/latest) 直接下載 APK。
- **Obtainium 一鍵匯入**（直接追蹤 GitHub Releases 自動更新）：
  - [新增 **隨插即用版** 至 Obtainium（篩選 `bundled\.apk$`）](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22bundled%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)
  - [新增 **FOSS 純淨版** 至 Obtainium（篩選 `foss\.apk$`）](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22foss%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)

### 2. 快速上手
1. 確保傳送端與接收端位於**同一區域網路**（關閉路由器 AP 隔離/用戶端隔離）。
2. 開啟 **EtherReceiver**。FOSS 版首次啟動會彈出歡迎引導：點選 **直接使用** 進入明文模式（`et=0`），或點選 **匯入金鑰** 載入 2048 位元 RSA 私鑰（PKCS#1 / PKCS#8 PEM）。
   - 之後隨時可點選 `Logs` 列右側的 **`金鑰：明文` / `金鑰：RSA`** 按鈕：**貼上 PEM 文字**、**選擇本機檔案**（Android 4.4+ 使用 SAF，4.0–4.3 使用 `ACTION_GET_CONTENT`）或**清除金鑰**。
3. 點選右上角 **啟動**（左側**地球儀按鈕**可隨時切換語言）。
4. 在傳送端選擇本機裝置名稱：
   - **iOS / iPadOS / macOS**：系統內建 **AirPlay** 選單（需 `金鑰：RSA` 或隨插即用版）。
   - **Android 10+**：**AirMusic** 或開源的 **AirTone**（選擇 AirPlay 輸出）。
   - **Windows**：**TuneBlade**（擷取系統音訊推送至 AirPlay）。
5. **緩衝與音量建議**：
   - 預設 `300 ms`；Wi-Fi 有波動時建議 `500`–`800 ms`（或自訂），看影片可試 `150 ms`。
   - 接 WM-PORT 底座喇叭或類比 Line-Out 時，建議將 Walkman 媒體音量固定在較高檔位（無破音即可），日常由喇叭/傳送端調整音量以降低底噪。

---

## 建置雙版本

### 本機建置（Windows PowerShell）
```powershell
# FOSS 純淨版（無內建金鑰）
powershell -ExecutionPolicy Bypass -File .\build.ps1

# 隨插即用版（金鑰檔案放在儲存庫外）
powershell -ExecutionPolicy Bypass -File .\build.ps1 `
    -BundleKeyFile C:\path\to\your_rsa.pem `
    -OutputApk build\EtherReceiver-bundled.apk
```

### 本機建置（Linux / macOS）
```bash
# FOSS 未簽章純淨版
ANDROID_HOME=/path/to/sdk UNSIGNED=1 ./build.sh

# 含正式簽章與金鑰注入的隨插即用版
ANDROID_HOME=/path/to/sdk \
  BUNDLE_KEY_FILE=/path/to/your_rsa.pem \
  KEYSTORE_PATH=/path/to/release.jks \
  KEYSTORE_PASS=... KEY_ALIAS=... KEY_PASS=... \
  OUTPUT_APK=build/EtherReceiver-bundled.apk \
  ./build.sh
```

### GitHub Actions 自動雙版本發佈
推送 `v*` 標籤會觸發 [`.github/workflows/release.yml`](.github/workflows/release.yml) 自動建置並發佈 Release：
- 始終產出 `EtherReceiver-<tag>-foss.apk`。
- 若儲存庫設定了 Secret **`AIRPLAY_RSA_KEY_PEM`**，同時自動產出 `EtherReceiver-<tag>-bundled.apk`（金鑰不會進入儲存庫歷史）。
- 若設定了 **`RELEASE_KEYSTORE_BASE64`**、**`KEYSTORE_PASS`**、**`KEY_ALIAS`**、**`KEY_PASS`**，自動使用正式發佈憑證簽章。

---

## 測試腳本（選用）
專案內建 [test_airplay_sender.py](test_airplay_sender.py)，可在 PC 端測試 mDNS 探索、RTSP 交握、`Apple-Challenge` 驗簽、NTP 對時、音量控制以及 PCM / ALAC 音訊傳送：

```bash
python test_airplay_sender.py <裝置IP> 5000
```

---

## 專案結構

| 路徑 | 說明 |
|---|---|
| `AndroidManifest.xml` | 套件名稱 `com.tmeng94.etherreceiver`，`minSdkVersion=14`，`targetSdkVersion=34` |
| `LICENSE` | MIT 開源授權條款 |
| `build.ps1` / `build.sh` | 無 Gradle 建置腳本，支援純淨版與 `BUNDLE_KEY_FILE` 雙版本 |
| `.github/workflows/release.yml` | 雙版本自動建置與 GitHub Release 發佈工作流程 |
| `res/values*/strings.xml` | 10 語系介面字串資源 |
| `src/.../MainActivity.java` | 無相依深色介面（地球儀圖示、啟停、裝置名稱、緩衝檔位與對話框、金鑰按鈕、狀態欄、日誌） |
| `src/.../LocaleHelper.java` | API 14–34 相容的應用程式內語言切換管理 |
| `src/.../AirPlayService.java` | 前景服務、鎖管理、IP/MAC/預設裝置名稱偵測、金鑰/緩衝/語言即時重載 |
| `src/.../NotificationHelper.java` | API 版本隔離的通知頻道與前景通知建置器 |
| `src/.../MdnsResponder.java` | 純 Java mDNS 廣播（`_raop._tcp.local.`，動態切換 `et=0` / `et=0,1`） |
| `src/.../RtspServer.java` | TCP 5000 RTSP/1.0 伺服器 |
| `src/.../RaopAudioSession.java` | UDP 音訊/控制/對時執行緒、512 槽環形緩衝、重傳、`AudioTrack` 播放 |
| `src/.../AlacDecoder.java` | 純 Java 零配置 ALAC 解碼器 |
| `src/.../AirPlayCrypto.java` | PKCS#1/PKCS#8 PEM 解析、選用 `assets/default_rsa.pem` 載入、RSA/AES 加解密 |
| `src/.../BufferConfig.java` | 自訂緩衝參數計算（80 – 2000 ms） |
| `src/.../Base64Util.java` | 自包含 Base64 工具 |

---

## AI 輔助開發聲明

本專案在人工主導設計、決策與實機測試（Sony Walkman NW-F885）的基礎上，大量借助 AI 輔助完成了程式碼撰寫、除錯、文件編寫與多語言在地化。整個程式碼庫保持精簡、純 Java 且零第三方相依，方便任何人依據 [MIT 授權條款](LICENSE) 自行檢視、驗證或從原始碼建置。
