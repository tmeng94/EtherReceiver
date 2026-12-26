# EtherReceiver

[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | **日本語**

**Android 4.0 以降の古い端末**（WM-PORT ドックスピーカーと組み合わせた Sony Walkman **NW-F805 / NW-F885** など）をワイヤレススピーカーとして活用するための、超軽量・依存関係ゼロ・純 Java の **AirPlay 1 (RAOP / AirTunes)** オーディオレシーバーです。最新の Android（**API 14 ～ 34+**）でも動作します。

ライセンス：[MIT License](LICENSE)

---

## スクリーンショット（Sony Walkman NW-F885 / Android 4.1.1 実機）

<table>
  <tr>
    <td align="center"><b>停止中</b></td>
    <td align="center"><b>待機中 (et=0)</b></td>
    <td align="center"><b>カスタムバッファ</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/main_idle.png" width="220" alt="EtherReceiver 停止画面" /></td>
    <td><img src="docs/screenshots/listening.png" width="220" alt="EtherReceiver 待機画面" /></td>
    <td><img src="docs/screenshots/custom_buffer.png" width="220" alt="EtherReceiver カスタムバッファ" /></td>
  </tr>
  <tr>
    <td align="center"><b>初回起動案内</b></td>
    <td align="center"><b>10 言語切り替え</b></td>
    <td></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/welcome.png" width="220" alt="EtherReceiver 初回案内" /></td>
    <td><img src="docs/screenshots/languages.png" width="220" alt="EtherReceiver 言語選択ダイアログ" /></td>
    <td></td>
  </tr>
</table>

---

## 主な機能

- **超軽量・外部依存ゼロ**：APK 約 **78 KB**。Google Play 開発者サービス・AndroidX・AppCompat を一切使わないため、旧 OS での Play Billing / GMS 起因のクラッシュを防ぎます。
- **幅広い Android バージョン対応**：`minSdkVersion = 14`（Android 4.0+）、`targetSdkVersion = 34`（Android 14+）。API 17+/19+/21+/26+/29+/33+ の呼び出しをバージョン別に分離しています。
- **AirPlay 1 (RAOP) プロトコル実装**：
  - 純 Java mDNS レスポンダー（`_raop._tcp.local.`）により、Android 4.0/4.1 の `NsdManager` の TXT レコード制限を回避。
  - RTSP/1.0 サーバー（TCP `5000`）：`OPTIONS`（`Apple-Challenge` RSA 署名対応）、`ANNOUNCE`、`SETUP`、`RECORD`、`SET_PARAMETER`（音量・アートワーク/メタデータ処理）、`GET_PARAMETER`、`FLUSH`、`TEARDOWN`。
  - 純 Java **ALAC デコーダー**（verbatim・適応型 Rice・zero-run 無音処理・適応型 FIR 予測・ステレオ mid/side 復号）および **L16 PCM** 対応。
  - **同一リポジトリでのデュアルバリアント BYOK 設計**：リポジトリにプロプライエタリな鍵は一切含みません。FOSS 版は平文 RAOP（`et=0`）で動作し、ユーザー任意の 2048-bit RSA 秘密鍵（PKCS#1 / PKCS#8 PEM）インポートに対応。ビルド時に `BUNDLE_KEY_FILE`（または GitHub Secret `AIRPLAY_RSA_KEY_PEM`）を指定すると `assets/default_rsa.pem` を組み込んだ即戦力版をビルドできます。
- **音飛び対策とカスタムバッファ**：
  - 512 スロット事前確保リングジッターバッファ（`SLOT_BYTES = 2048`、合計約 **1 MB**。512 MB RAM 端末にも優しい設計）。
  - ホットパスのゼロアロケーション、`THREAD_PRIORITY_URGENT_AUDIO` 優先度、デコード排他制御、パケット再送要求（`0xD5` / `0xD6`）、明示的 `FLUSH` 時のクリーンな一時停止によりビープ音を解消。
  - 1 行クイックボタン（`150` / `300` / `500` / `800`）と **`カスタム`** ダイアログ（**80 – 2000 ms**、即時反映・保存）。
- **端末名の自動取得**：初回起動時に `Settings.Global.device_name`（API 17+）→ `Settings.Secure.bluetooth_name` → `Settings.System.device_name` → `Build.MODEL` → `"EtherReceiver"` の順で自動設定（手動変更・保存可）。
- **10 言語対応（アプリ内切替）**：デフォルトでシステム言語に従い、上部の地球儀アイコン（`Canvas` 描画）から **English / Deutsch / Español / Français / 日本語 / 한국어 / Português (Brasil) / Русский / 简体中文 / 繁體中文** を即時切り替え可能。
- **安定したバックグラウンド再生**：フォアグラウンドサービスで `PARTIAL_WAKE_LOCK`、`WIFI_MODE_FULL_HIGH_PERF`、`MulticastLock` を保持。

---

## ダウンロードとインストール

### 1. バリアントの選び方
| バリアント | ファイル名 | 説明 |
|---|---|---|
| **同梱版（Bundled / 即戦力）** | `EtherReceiver-vX-bundled.apk` | 同じソースから `BUNDLE_KEY_FILE` / GitHub Secret `AIRPLAY_RSA_KEY_PEM` でビルド時に鍵を組み込み、インストール直後から iOS / macOS で利用できます。 |
| **FOSS 版（BYOK）** | `EtherReceiver-vX-foss.apk` | 鍵同梱なし。平文モード（`et=0`）で動作し、任意のタイミングで自分の RSA PEM 鍵をインポートして Apple AirPlay 1 を有効化できます。 |

- **GitHub Releases**：[Releases (latest)](https://github.com/tmeng94/EtherReceiver/releases/latest) から直接ダウンロードできます。
- **Obtainium ワンクリック追加**（GitHub Releases から自動更新）：
  - [**同梱版** を Obtainium に追加（`bundled\.apk$`）](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22bundled%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)
  - [**FOSS 版（BYOK）** を Obtainium に追加（`foss\.apk$`）](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22foss%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)

### 2. クイックスタート
1. 送信側と受信側を**同じ Wi-Fi ネットワーク**に接続します（ルーターの AP 分離/プライバシーセパレーターは無効）。
2. **EtherReceiver** を起動します。FOSS 版では初回に案内ダイアログが表示されるため、平文で使う場合は **このまま使う**、Apple 端末と接続する場合は **鍵をインポート** を選びます。
   - 後からでも `ログ` 行右側の **`鍵: 平文` / `鍵: RSA`** ボタンから **PEM テキスト貼り付け**・**ローカルファイル選択**（Android 4.4+ は SAF、4.0–4.3 は `ACTION_GET_CONTENT`）・**鍵の削除** が可能です。
3. 右上の **開始** をタップします（左の**地球儀アイコン**でいつでも言語変更可能）。
4. 送信側デバイスからレシーバー名を選択します：
   - **iOS / iPadOS / macOS**：標準の **AirPlay** メニュー（`鍵: RSA` または同梱版が必要）。
   - **Android 10+**：**AirMusic** またはオープンソースの **AirTone**（AirPlay 出力を選択）。
   - **Windows**：**TuneBlade**（システム音声を AirPlay へ送信）。
5. **バッファと音量のコツ**：
   - まずは `300 ms` を推奨。Wi-Fi が不安定なら `500`–`800 ms`（またはカスタム）、動画の低遅延重視なら `150 ms`。
   - WM-PORT ドックスピーカーや Line-Out 接続時は、Walkman 側のメディア音量を大きめ（音割れしない範囲）に固定し、スピーカー側または送信側で音量を調整するとノイズフロアを抑えられます。

---

## デュアルバリアントのビルド

### ローカルビルド（Windows PowerShell）
```powershell
# FOSS 版（鍵なし）
powershell -ExecutionPolicy Bypass -File .\build.ps1

# 鍵同梱版（鍵ファイルはリポジトリ外に配置）
powershell -ExecutionPolicy Bypass -File .\build.ps1 `
    -BundleKeyFile C:\path\to\your_rsa.pem `
    -OutputApk build\EtherReceiver-bundled.apk
```

### ローカルビルド（Linux / macOS）
```bash
# 未署名 FOSS 版
ANDROID_HOME=/path/to/sdk UNSIGNED=1 ./build.sh

# リリース署名 + 鍵同梱版
ANDROID_HOME=/path/to/sdk \
  BUNDLE_KEY_FILE=/path/to/your_rsa.pem \
  KEYSTORE_PATH=/path/to/release.jks \
  KEYSTORE_PASS=... KEY_ALIAS=... KEY_PASS=... \
  OUTPUT_APK=build/EtherReceiver-bundled.apk \
  ./build.sh
```

### GitHub Actions 自動リリース
`v*` タグをプッシュすると [`.github/workflows/release.yml`](.github/workflows/release.yml) が自動実行されます：
- 常に `EtherReceiver-<tag>-foss.apk` をビルドします。
- Secret **`AIRPLAY_RSA_KEY_PEM`** が設定されている場合、`EtherReceiver-<tag>-bundled.apk` も同時ビルドします（鍵はリポジトリに保存されません）。
- **`RELEASE_KEYSTORE_BASE64`** / **`KEYSTORE_PASS`** / **`KEY_ALIAS`** / **`KEY_PASS`** を設定すると、リリースキーストアで署名されます。

---

## テストスクリプト（任意）
同梱の [test_airplay_sender.py](test_airplay_sender.py) で、mDNS 検出・RTSP ハンドシェイク・`Apple-Challenge` 署名検証・NTP 時刻同期・音量制御・PCM / ALAC 送信を確認できます：

```bash
python test_airplay_sender.py <端末IP> 5000
```

---

## プロジェクト構成

| パス | 内容 |
|---|---|
| `AndroidManifest.xml` | パッケージ `com.tmeng94.etherreceiver`、`minSdkVersion=14`、`targetSdkVersion=34` |
| `LICENSE` | MIT ライセンス |
| `build.ps1` / `build.sh` | Gradle 不要のビルドスクリプト（FOSS 版 / `BUNDLE_KEY_FILE` 同梱版両対応） |
| `.github/workflows/release.yml` | デュアルバリアント自動ビルド & GitHub Release 公開 |
| `res/values*/strings.xml` | 10 言語リソース |
| `src/.../MainActivity.java` | 依存ゼロのダーク UI（地球儀、開始/停止、端末名、バッファ、鍵ボタン、状態、ログ） |
| `src/.../LocaleHelper.java` | API 14–34 互換のアプリ内言語切替ヘルパー |
| `src/.../AirPlayService.java` | フォアグラウンドサービス、ロック管理、IP/MAC/端末名取得、設定即時反映 |
| `src/.../NotificationHelper.java` | API 分離済みの通知チャンネル・フォアグラウンド通知生成 |
| `src/.../MdnsResponder.java` | 純 Java mDNS 広告（`_raop._tcp.local.`、`et=0` / `et=0,1` 動的切替） |
| `src/.../RtspServer.java` | TCP 5000 RTSP/1.0 サーバー |
| `src/.../RaopAudioSession.java` | UDP 音声/制御/時刻同期、512 スロットバッファ、再送、`AudioTrack` 再生 |
| `src/.../AlacDecoder.java` | 純 Java ゼロアロケーション ALAC デコーダー |
| `src/.../AirPlayCrypto.java` | PKCS#1/PKCS#8 PEM パーサー、任意 `assets/default_rsa.pem` 読込、RSA/AES 処理 |
| `src/.../BufferConfig.java` | カスタムバッファパラメータ計算（80 – 2000 ms） |
| `src/.../Base64Util.java` | 自前 Base64 ユーティリティ |

---

## AI 支援開発に関する表記

本プロジェクトは、人間による設計・判断および実機検証（Sony Walkman NW-F885）のもとで、コード実装・デバッグ・ドキュメント作成・多言語対応に AI アシスタントを広く活用して開発されました。コードベースは意図的に小さく、依存関係ゼロの純 Java で構成されており、[MIT License](LICENSE) のもとで誰でも容易に内容を確認・監査・ソースからビルドできます。
