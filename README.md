<p align="center">
  <img src="docs/screenshots/banner.png" alt="LeonPin · 来拼 — Offline Android Collage & ONNX Auto-Cutout" width="100%" />
</p>

<h1 align="center">来拼 · LeonPin</h1>

<p align="center">
  <strong>100% 本地离线、零联网权限的安卓快速拼图与主体抠图应用</strong><br />
  <em>An open-source, 100% offline Android photo &amp; live collage + ONNX auto-cutout app (inspired by iOS's Pinple).</em>
</p>

<p align="center">
  <a href="https://github.com/xiaoAChenn/LeonPin/releases/latest">
    <img src="https://img.shields.io/badge/Download-APK%20Release-2E523D?style=for-the-badge&logo=android&logoColor=white" alt="Download APK" />
  </a>
  <img src="https://img.shields.io/badge/INTERNET%20Permission-0%20(100%25%20Offline)-4A7C59?style=for-the-badge" alt="Zero Internet Permission" />
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-DCE5DA?style=for-the-badge&labelColor=2E523D" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin Compose" />
</p>

---

## 实机效果 / Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01_home.png" width="210" alt="Launch Editor" /><br /><sub>极简奶白鼠尾草画布</sub></td>
    <td align="center"><img src="docs/screenshots/02_cutout.png" width="210" alt="Offline ONNX Cutout" /><br /><sub>离线 ONNX 抠图 + 手账白边</sub></td>
    <td align="center"><img src="docs/screenshots/03_grid_text.png" width="210" alt="Grid Adjust & Subject Occlusion" /><br /><sub>自由拖拽网格 + 人物遮挡文字</sub></td>
    <td align="center"><img src="docs/screenshots/04_seams_watermark.png" width="210" alt="Binder Seams & EXIF Watermark" /><br /><sub>活页金属环 + EXIF 相机水印</sub></td>
  </tr>
</table>

---

## 快速安装 / Download

前往 [**Releases 页面**](https://github.com/xiaoAChenn/LeonPin/releases/latest) 直接下载安装：
- **绝大多数现代安卓手机**：下载 `LeonPin-v*-arm64-v8a.apk`（体积更小，推荐）
- **模拟器或其他架构设备**：下载 `LeonPin-v*-universal.apk`

> 安装包已内置开源离线抠图模型 `u2netp.onnx`，**无需 Google Play 服务、无需联网、无广告无订阅**。

---

## 核心特性 / Features

- **多套拼图模板与自由网格调整**：内置 9 套模板（单图、四格、上下、左右、三格、五格、宽幅、胶片、九格），底层基于 BSP 递归切分树；进入「网格调整」可直接拖拽画布分割线实时调整比例，并支持横切、竖切与删格。
- **纯离线通用主体抠图（On-Device ONNX）**：内置开源 `u2netp.onnx` + ONNX Runtime Android，自动识别人物、宠物与物体，全流程端侧推理，不上传任何图片。
- **动态照片（Motion Photo）与短视频实况拼图**：自动解析安卓动态照片内嵌 MP4 与短视频，背景格与前景抠图贴纸均支持动态（上限 3 秒、12fps 逐帧离线抠像、最多同时 3 个动态层）。
- **手账质感与图层遮挡**：
  - 抠图贴纸支持手账白色描边、柔和投影，以及贴边、柔光残影、光丝、ASCII 点阵特效；
  - 统一 Z 轴图层队列，支持上移/下移调整层级，轻松做出「人物遮挡文字」效果；
  - 7 种接缝（无、细白、宽边、细黑、黑边、程序化活页金属环、手撕纸边）与 6 种纸质背景（纯白、米白纸、方格纸、点阵纸、鼠尾草、墨黑），支持 `3:4`、`1:1`、`9:16`、`4:3` 比例；
  - 文字图层支持 5 种风格、背景高亮条、直线/环形路径排版及 7 种循环动效（呼吸、轻摆、浮光、微抖、水光、残影、环绕）；
  - 支持单图多原片叠拼、`Now Playing` 播放器浮窗卡片，以及自动读取照片参数的底部 EXIF 水印栏。
- **高清多格式导出**：静态支持高清 JPG（长边 2160px，96% 画质）与无损 PNG；动态支持 720p H.264 MP4 与 480p 无限循环 GIF（纯 Kotlin GIF89a 编码），直存系统相册 `Pictures/LeonPin` 与 `Movies/LeonPin`。

## 隐私与权限 / Privacy

- **Zero `INTERNET` Permission**：`AndroidManifest.xml` 未声明任何网络权限，断网/飞行模式下全功能照常使用。
- 仅使用系统 `PhotoPicker` 选图与 `MediaStore` 写入相册（Android 10+ 无需存储权限，Android 8–9 仅申请 `WRITE_EXTERNAL_STORAGE`）。

## 项目结构 / Architecture

```text
LeonPin/
├── core/                         # 纯 Kotlin JVM 核心模块（零 Android 依赖，可独立单测）
│   └── src/main/kotlin/com/leonpin/core/
│       ├── model/                # CanvasDocument 不可变状态与 UndoStack
│       ├── layout/               # SplitTreeLayout（BSP 自由网格树与 9 套预设）
│       ├── media/                # MotionPhotoExtractor（安卓动态照片内嵌 MP4 解析）
│       ├── text/                 # TextAnimationEvaluator（7 种循环文字动效）
│       └── export/               # GifEncoder（纯 Kotlin GIF89a + LZW 编码器）
├── app/                          # Android Jetpack Compose 应用模块（minSdk 26 / targetSdk 35）
│   └── src/main/kotlin/com/leonpin/app/
│       ├── cutout/               # OnnxCutoutEngine（u2netp.onnx 单帧与逐帧抠像）
│       ├── media/                # MediaImportService 与防 OOM 磁盘+LRU AssetStore
│       ├── render/               # CanvasCompositor（预览与导出统一所见即所得管线）
│       ├── export/               # MediaExporter（JPG / PNG / MediaCodec MP4 / GIF）
│       └── ui/                   # 奶白鼠尾草主题、手势画布、网格调整与双 Tab 面板
└── .github/workflows/
    └── build-apk.yml             # 云端自动校验下载模型、跑单测并输出分架构 APK
```

## 构建与测试 / Build from Source

### 1. 运行核心单元测试（仅需 JDK 21）

```bash
./gradlew :core:test
```

> Windows 提示：若项目路径包含非 ASCII 中文字符，建议先用 `subst Q: "<项目路径>"` 映射到纯英文盘符后再执行 `.\gradlew.bat :core:test`。

### 2. 本地打包 APK（需 Android SDK 35 + JDK 21）

模型文件未直接提交到 Git，本地打包前请先下载 `u2netp.onnx` 到 `app/src/main/assets/models/u2netp.onnx`（GitHub Actions 会自动下载并校验 SHA-256）：

```bash
mkdir -p app/src/main/assets/models
curl -L -o app/src/main/assets/models/u2netp.onnx \
  https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```

产物位于 `app/build/outputs/apk/debug/`（含 `arm64-v8a`、`x86_64` 与 `universal` APK）。

## 技术栈 / Tech Stack

- **语言与界面**：Kotlin 2.0.21 · Jetpack Compose（BOM 2024.12.01）· Material 3
- **构建**：Gradle 8.10.2 · AGP 8.7.3 · JDK 21（JVM Target 17）
- **端侧推理**：`onnxruntime-android 1.20.0` + `U²-Net-P`（Apache-2.0）
- **图像与音视频**：Android `Canvas` / `Bitmap` · `ExifInterface` · `MediaMetadataRetriever` · `MediaCodec` + `MediaMuxer`
