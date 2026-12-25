# 来拼（LeonPin）

一款 **100% 本地离线运行、零联网权限** 的安卓快速拼图与自动抠图应用（原生 Kotlin + Jetpack Compose）。灵感参考 iOS 独立应用 Pinple，主打「选模板填图 → 一键离线抠主体叠拼 → 高清静态/实况导出」的三步出图体验。

## 核心功能

- **多套拼图模板与自由网格调整**：内置 9 套模板（单图、四格、上下、左右、三格、五格、宽幅、胶片、九格），底层基于 BSP 递归切分树；进入「网格调整」可直接拖拽画布分割线实时调整比例，并支持横切、竖切与删格。
- **纯离线通用主体抠图**：内置开源 `u2netp.onnx` + ONNX Runtime Android，自动识别人物、宠物与物体，**不依赖 Google Play Services**，国内各类安卓机型开箱即用。
- **动态照片（Motion Photo）与短视频实况拼图**：自动识别安卓动态照片内嵌 MP4 及短视频，背景格与前景抠图贴纸均支持动态（上限 3 秒、12fps 逐帧离线抠像、最多同时 3 个动态层）。
- **图层遮挡与手账风格装饰**：
  - 抠图贴纸支持手账白色描边、柔和投影，以及贴边、柔光残影、光丝、ASCII 点阵特效；
  - 统一 Z 轴图层队列，支持上移/下移调整层级，轻松实现「人物遮挡文字」效果；
  - 7 种接缝（无、细白、宽边、细黑、黑边、程序化活页金属环、手撕纸边）与 6 种纸质背景（纯白、米白纸、方格纸、点阵纸、鼠尾草、墨黑），支持 `3:4`、`1:1`、`9:16`、`4:3` 比例；
  - 文字图层支持 5 种风格、背景高亮条、直线/环形路径排版及 7 种循环动效（呼吸、轻摆、浮光、微抖、水光、残影、环绕）；
  - 支持单图多原片叠拼、`Now Playing` 播放器浮窗卡片，以及自动读取照片参数的底部 EXIF 水印栏。
- **多格式高清导出**：静态支持高清 JPG（长边 2160px，96% 画质）与无损 PNG；动态支持 720p H.264 MP4 与 480p 无限循环 GIF（纯 Kotlin GIF89a 编码），直存系统相册 `Pictures/LeonPin` 与 `Movies/LeonPin`。

## 隐私与权限

- **零 `INTERNET` 权限**：应用清单未申请任何网络权限，所有照片、视频解析、AI 抠图与渲染导出均在手机本地完成。
- 仅使用系统 `PhotoPicker` 选图与 `MediaStore` 写入相册（Android 10+ 无需存储权限，Android 8–9 仅申请 `WRITE_EXTERNAL_STORAGE`）。

## 项目结构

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
    └── build-apk.yml             # 云端自动校验下载模型、跑单测并输出 Debug APK
```

## 构建与测试

### 1. 运行核心单元测试（仅需 JDK 21）

```bash
./gradlew :core:test
```

> Windows 提示：若项目路径包含非 ASCII 中文字符，建议先用 `subst Q: "<项目路径>"` 映射到纯英文盘符后再执行 `.\gradlew.bat :core:test`。

### 2. 本地打包完整 APK（需 Android SDK 35 + JDK 21）

模型文件未直接提交到 Git，本地打包前请先下载 `u2netp.onnx` 到 `app/src/main/assets/models/u2netp.onnx`（GitHub Actions 会自动下载并校验 SHA-256）：

```bash
mkdir -p app/src/main/assets/models
curl -L -o app/src/main/assets/models/u2netp.onnx \
  https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。也可直接从仓库的 **GitHub Actions → Build Debug APK** 下载最新构建产物 `LeonPin-debug-apk`。

## 技术栈

- **语言与界面**：Kotlin 2.0.21 · Jetpack Compose（BOM 2024.12.01）· Material 3
- **构建**：Gradle 8.10.2 · AGP 8.7.3 · JDK 21（JVM Target 17）
- **端侧推理**：`onnxruntime-android 1.20.0` + `U²-Net-P`（Apache-2.0）
- **图像与音视频**：Android `Canvas` / `Bitmap` · `ExifInterface` · `MediaMetadataRetriever` · `MediaCodec` + `MediaMuxer`
