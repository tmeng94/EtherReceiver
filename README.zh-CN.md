# EtherReceiver

[English](README.md) | **简体中文** | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md)

极简、零依赖、纯 Java 原生的 **AirPlay 1 (RAOP / AirTunes)** 音频接收端，专为让 **Android 4.0+ 老设备**（如 Sony Walkman **NW-F805 / NW-F885** 配合 WM-PORT 底座音箱）重新作为局域网无线音箱使用而设计，同时兼容现代 Android 版本（**API 14 ～ 34+**）。

采用 [MIT 开源协议](LICENSE)。

---

## 界面截图（Sony Walkman NW-F885 / Android 4.1.1 实机）

<table>
  <tr>
    <td align="center"><b>待机状态</b></td>
    <td align="center"><b>监听运行中 (et=0)</b></td>
    <td align="center"><b>自定义缓冲</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/main_idle.png" width="220" alt="EtherReceiver 待机界面" /></td>
    <td><img src="docs/screenshots/listening.png" width="220" alt="EtherReceiver 监听界面" /></td>
    <td><img src="docs/screenshots/custom_buffer.png" width="220" alt="EtherReceiver 自定义缓冲弹窗" /></td>
  </tr>
  <tr>
    <td align="center"><b>首次启动欢迎引导</b></td>
    <td align="center"><b>10 种语言切换</b></td>
    <td></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/welcome.png" width="220" alt="EtherReceiver 欢迎引导" /></td>
    <td><img src="docs/screenshots/languages.png" width="220" alt="EtherReceiver 语言选择弹窗" /></td>
    <td></td>
  </tr>
</table>

---

## 核心特性

- **极小体积、零第三方依赖**：APK 约 **78 KB**，无需 Google Play 服务、AndroidX 或 AppCompat，避免老系统上的 Play Billing / GMS 兼容闪退。
- **广泛系统兼容**：`minSdkVersion = 14`（Android 4.0+），`targetSdkVersion = 34`（Android 14+），针对 API 17+/19+/21+/26+/29+/33+ 做了版本隔离封装。
- **完整 AirPlay 1 (RAOP) 协议栈**：
  - 纯 Java mDNS 服务广播（`_raop._tcp.local.`），解决 Android 4.0/4.1 `NsdManager` 不支持 TXT 记录的问题。
  - RTSP/1.0 信令（TCP `5000`）：`OPTIONS`（含 `Apple-Challenge` RSA 签名）、`ANNOUNCE`、`SETUP`、`RECORD`、`SET_PARAMETER`（音量与封面/元数据消费）、`GET_PARAMETER`、`FLUSH`、`TEARDOWN`。
  - 纯 Java **ALAC 解码器**（verbatim、自适应 Rice、zero-run 静音游程、自适应 FIR 预测、立体声 mid/side 反混）与 **L16 PCM** 支持。
  - **同仓库双版本 BYOK 设计**：仓库内不存放任何专有密钥。FOSS 纯净版默认明文 RAOP（`et=0`），支持用户自行导入 2048 位 RSA 私钥（PKCS#1 或 PKCS#8 PEM）；也可通过构建参数（`BUNDLE_KEY_FILE` 或 GitHub Secret `AIRPLAY_RSA_KEY_PEM`）在打包时注入 `assets/default_rsa.pem`，产出即插即用的 GitHub Release 版本。
- **低卡顿优化与自定义缓冲**：
  - 512 槽预分配环形抖动缓冲（`SLOT_BYTES = 2048`，总计约 **1 MB**，对 512 MB RAM 老设备友好）。
  - 热路径零内存分配 + `THREAD_PRIORITY_URGENT_AUDIO` 实时音频优先级 + 解码互斥锁 + 主动丢包重传（`0xD5` / `0xD6`）+ 显式 `FLUSH` 干净暂停（消除暂停/连接时的哔声）。
  - 单行快捷档位（`150` / `300` / `500` / `800`）与 **`Custom`** 弹窗（**80 – 2000 ms**，实时生效并自动保存）。
- **自动读取设备名**：首次启动自动按 `Settings.Global.device_name`（API 17+）→ `Settings.Secure.bluetooth_name` → `Settings.System.device_name` → `Build.MODEL` → `"EtherReceiver"` 顺序获取，支持手动修改保存。
- **10 种语言应用内切换**：默认跟随系统，右上角提供抗锯齿 `Canvas` 地球仪图标按钮：**English、Deutsch、Español、Français、日本語、한국어、Português (Brasil)、Русский、简体中文、繁體中文**。
- **稳定后台运行**：前台服务持有 `PARTIAL_WAKE_LOCK`、`WIFI_MODE_FULL_HIGH_PERF` 与 `MulticastLock`。

---

## 下载与安装

### 1. 版本选择
| 版本 | 文件名 | 说明 |
|---|---|---|
| **即插即用版（Bundled）** | `EtherReceiver-vX-bundled.apk` | 由同一份源码通过 `BUNDLE_KEY_FILE` / GitHub Secret `AIRPLAY_RSA_KEY_PEM` 构建时注入密钥，装完直连 iOS / macOS。 |
| **FOSS 纯净版（BYOK）** | `EtherReceiver-vX-foss.apk` | 不内置密钥。默认明文模式（`et=0`），可随时导入自己的 RSA PEM 私钥启用 Apple AirPlay 1。 |

- **GitHub Releases**：前往 [Releases (latest)](https://github.com/tmeng94/EtherReceiver/releases/latest) 直接下载 APK。
- **Obtainium 一键导入**（直接追踪 GitHub Releases 自动更新）：
  - [添加 **即插即用版** 到 Obtainium（筛选 `bundled\.apk$`）](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22bundled%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)
  - [添加 **FOSS 纯净版** 到 Obtainium（筛选 `foss\.apk$`）](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tmeng94.etherreceiver%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftmeng94%2FEtherReceiver%22%2C%22author%22%3A%22tmeng94%22%2C%22name%22%3A%22EtherReceiver%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22foss%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D)

### 2. 快速上手
1. 确保发射端和接收端处于**同一局域网**（关闭路由器 AP 隔离/客户端隔离）。
2. 打开 **EtherReceiver**。FOSS 版首次启动会弹出欢迎引导：点击 **直接使用** 进入明文模式（`et=0`），或点击 **导入密钥** 加载 2048 位 RSA 私钥（PKCS#1 / PKCS#8 PEM）。
   - 之后随时可点击 `Logs` 行右侧的 **`密钥：明文` / `密钥：RSA`** 按钮：**粘贴 PEM 文本**、**选择本地文件**（Android 4.4+ 走 SAF，4.0–4.3 走 `ACTION_GET_CONTENT`）或**清除密钥**。
3. 点击右上角 **启动**（左侧**地球仪按钮**可随时切换语言）。
4. 在发射端选择本机设备名：
   - **iOS / iPadOS / macOS**：系统自带 **AirPlay** 菜单（需 `密钥：RSA` 或即插即用版）。
   - **Android 10+**：**AirMusic** 或开源的 **AirTone**（选择 AirPlay 输出）。
   - **Windows**：**TuneBlade**（捕获系统音频推送至 AirPlay）。
5. **缓冲与音量建议**：
   - 默认 `300 ms`；Wi-Fi 有波动时建议 `500`–`800 ms`（或自定义），看视频可试 `150 ms`。
   - 接 WM-PORT 底座音箱或模拟 Line-Out 时，建议将 Walkman 媒体音量固定在较高档位（无爆音即可），日常由音箱/发射端调音量以降低底噪。

---

## 构建双版本

### 本地构建（Windows PowerShell）
```powershell
# FOSS 纯净版（无内置密钥）
powershell -ExecutionPolicy Bypass -File .\build.ps1

# 即插即用版（密钥文件放在仓库外）
powershell -ExecutionPolicy Bypass -File .\build.ps1 `
    -BundleKeyFile C:\path\to\your_rsa.pem `
    -OutputApk build\EtherReceiver-bundled.apk
```

### 本地构建（Linux / macOS）
```bash
# FOSS 未签名纯净版
ANDROID_HOME=/path/to/sdk UNSIGNED=1 ./build.sh

# 带正式签名与密钥注入的即插即用版
ANDROID_HOME=/path/to/sdk \
  BUNDLE_KEY_FILE=/path/to/your_rsa.pem \
  KEYSTORE_PATH=/path/to/release.jks \
  KEYSTORE_PASS=... KEY_ALIAS=... KEY_PASS=... \
  OUTPUT_APK=build/EtherReceiver-bundled.apk \
  ./build.sh
```

### GitHub Actions 自动双版本发版
推送 `v*` 标签会触发 [`.github/workflows/release.yml`](.github/workflows/release.yml) 自动构建并发布 Release：
- 始终产出 `EtherReceiver-<tag>-foss.apk`。
- 若仓库配置了 Secret **`AIRPLAY_RSA_KEY_PEM`**，同时自动产出 `EtherReceiver-<tag>-bundled.apk`（密钥不会进入仓库历史）。
- 若配置了 **`RELEASE_KEYSTORE_BASE64`**、**`KEYSTORE_PASS`**、**`KEY_ALIAS`**、**`KEY_PASS`**，自动使用你的正式发布证书签名。

---

## 测试脚本（可选）
项目内置 [test_airplay_sender.py](test_airplay_sender.py)，可在 PC 端测试 mDNS 发现、RTSP 握手、`Apple-Challenge` 验签、NTP 对时、音量控制以及 PCM / ALAC 音频发送：

```bash
python test_airplay_sender.py <设备IP> 5000
```

---

## 项目结构

| 路径 | 说明 |
|---|---|
| `AndroidManifest.xml` | 包名 `com.tmeng94.etherreceiver`，`minSdkVersion=14`，`targetSdkVersion=34` |
| `LICENSE` | MIT 开源协议 |
| `build.ps1` / `build.sh` | 无 Gradle 构建脚本，支持纯净版与 `BUNDLE_KEY_FILE` 双版本 |
| `.github/workflows/release.yml` | 双版本自动构建与 GitHub Release 发布工作流 |
| `res/values*/strings.xml` | 10 语种界面字符串资源 |
| `src/.../MainActivity.java` | 无依赖深色界面（地球仪图标、启停、设备名、缓冲档位与弹窗、密钥按钮、状态栏、日志） |
| `src/.../LocaleHelper.java` | API 14–34 兼容的应用内语言切换管理 |
| `src/.../AirPlayService.java` | 前台服务、锁管理、IP/MAC/默认设备名探测、密钥/缓冲/语言实时重载 |
| `src/.../NotificationHelper.java` | API 版本隔离的通知渠道与前台通知构建器 |
| `src/.../MdnsResponder.java` | 纯 Java mDNS 广播（`_raop._tcp.local.`，动态切换 `et=0` / `et=0,1`） |
| `src/.../RtspServer.java` | TCP 5000 RTSP/1.0 服务端 |
| `src/.../RaopAudioSession.java` | UDP 音频/控制/对时线程、512 槽环形缓冲、重传、`AudioTrack` 播放 |
| `src/.../AlacDecoder.java` | 纯 Java 零分配 ALAC 解码器 |
| `src/.../AirPlayCrypto.java` | PKCS#1/PKCS#8 PEM 解析、可选 `assets/default_rsa.pem` 加载、RSA/AES 加解密 |
| `src/.../BufferConfig.java` | 自定义缓冲参数计算（80 – 2000 ms） |
| `src/.../Base64Util.java` | 自包含 Base64 工具 |

---

## AI 辅助开发声明

本项目在人工主导设计、决策与实机测试（Sony Walkman NW-F885）的基础上，大量借助 AI 辅助完成了代码编写、调试、文档撰写与多语言本地化。整个代码库保持精简、纯 Java 且零第三方依赖，方便任何人依据 [MIT 开源协议](LICENSE) 自行审阅、验证或从源码构建。
