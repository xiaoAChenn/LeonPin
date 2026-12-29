<h1 align="center">来拼 · LeonPin</h1>

<p align="center">
  <strong>100% 本地离线、零联网权限的安卓快速拼图与主体抠图应用</strong><br />
  <em>An open-source, 100% offline Android photo &amp; live collage + on-device ONNX cutout app.</em>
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

## 实拍成品展示 / Real Exports

以下均为 **LeonPin 安卓真机直接导出** 的实际成品，全程离线完成，无任何后期修饰：

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/showcase/01_cutout_walnuts.jpg" width="260" alt="4-grid walnut collection with dual foreground cutouts" /><br /><sub>四格无缝拼图 + 双主体离线抠图与柔光残影</sub></td>
    <td align="center" width="33%"><img src="docs/showcase/02_cutout_cinema.jpg" width="260" alt="9-grid cinema collage with center hero cutout" /><br /><sub>九格观影记录 + 中心人物抠图破框叠层</sub></td>
    <td align="center" width="33%"><img src="docs/showcase/03_cutout_coast.jpg" width="260" alt="4-grid coastal travel collage with portrait cutout" /><br /><sub>四格海边旅行 + 跨格人像主体抠图</sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="50%"><img src="docs/showcase/04_grid_tianjin.jpg" width="320" alt="9-grid Tianjin city walk collage" /><br /><sub>九格城市漫游无缝拼图（本地相册批量选图）</sub></td>
    <td align="center" width="50%"><img src="docs/showcase/05_grid_daily.jpg" width="320" alt="9-grid daily lifestyle collage" /><br /><sub>九格日常碎片快速排版导出</sub></td>
  </tr>
</table>

---

## 快速安装 / Download

前往 [**Releases 页面**](https://github.com/xiaoAChenn/LeonPin/releases/latest) 直接下载安装：
- **绝大多数现代安卓手机**：下载 `LeonPin-v*-arm64-v8a.apk`（**仅约 11.6 MB**，R8 压缩与固定签名，支持后续版本直接覆盖升级，推荐）
- **x86_64 模拟器或平板设备**：下载 `LeonPin-v*-x86_64.apk`（约 12.4 MB）

> 安装包已内置开源离线抠图模型 `u2netp.onnx`，**无需 Google Play 服务、无需联网、无广告无订阅**。

---

## 核心特性 / Features

- **128 张自由拼图墙（懒人相册模式）**：单次批量选入最多 128 张照片（支持最多 4 张实况同播），一键切换 5 种布局（规整、自适应、主角大图、瀑布流、胶片）、6 种接缝/圆角，以及 **明度渐变 / 色调彩虹 / 拍摄时间 / 随机** 智能排序；预览走 256px 轻量缓存、2160px 导出按格流式解码防 OOM。
- **直连本地相册批量选图 & 系统分享直达**：内置全相册网格选择器，支持相册切换与多选序号标记，也支持从系统相册通过分享菜单直接多图发送到 LeonPin 自动匹配模板。
- **一键原位「抠主体」+ 纯离线 ONNX 抠图与静/动态精修**：内置开源 `u2netp.onnx` + ONNX Runtime Android，自动识别人物、宠物与物体；单图画布右下角一键原位抠出主体叠层（自然配合文字做景深遮挡），静态与动态抠图均支持缩放画笔精修及 3 帧时序防抖 + 关键帧传播。
- **创意文字全家桶（静图秒变 Live）**：
  - **文字笔画填图**：选 1~36 张照片直接填进大字笔画内部（支持规整/错落/洗牌）；
  - **画布吸管取色**：拖动放大镜实时吸取画布任意颜色，自动推荐同区 3 个和谐色；
  - **多路径排版**：横排、竖排、弧形、波浪以及手指在画布上随手画线的 **手绘轨迹**；
  - **质感与动效**：纯色/双色渐变、8 种质感样式（描边、空心、阴影、透图、油墨印、RGB 色散光、亮光）与 10 种循环动效（含渐显、弹动、字重波）。
- **多套拼图模板、背景质感滤镜与手账元素**：
  - 9 套 BSP 自由网格模板（支持 `3:4 / 1:1 / 9:16 / 4:3 / 16:9 / 3:2` 竖横比例），支持单指拖拽换位/上拖删除、双指槽内缩放移动、自由拖线与 **Live 实况自选封面帧**；
  - 纸张与 **透明底** 背景 + **5 套弥散 Motion 动态渐变背景**（冰蓝雾/落日橘/薄荷雾/薰衣草/黑金光）；
  - 6 种背景质感滤镜（焦焦虚化、磨砂、长虹玻璃、粗野黑白、粗野紫、**4 色带伪彩**）+ 四周暗角；
  - 贴纸支持白边、布贴、手撕纸、柔光/光丝残影、**像素拉伸拖尾**、**4 色带伪彩**，以及 4 模式可调 ASCII（经典、星点、数字、波点 + 密度/反相/染色）；
  - 5 种照片浮层画框（极简、窄边框、拍立得、35mm 胶片、`Now Playing` 播放器）与 3 种相机印记（底栏、胶片橙红光戳、浮字）。
- **高清多格式导出 & 九宫格切图**：静态支持高清 JPG（长边 2160px）、**透明背景无损 PNG** 与 **一键九宫格切图（3×3 倒序入库）**；动态支持 720p H.264 MP4（竖/横屏自适应）与 480p 无限循环 GIF（纯 Kotlin GIF89a 编码），直存系统相册 `Pictures/LeonPin` 与 `Movies/LeonPin`。

## 隐私与权限 / Privacy

- **Zero `INTERNET` Permission**：`AndroidManifest.xml` 未声明任何网络权限，断网/飞行模式下全功能照常使用，不上传任何图片。
- 仅申请本地只读媒体权限用于应用内批量选图，以及通过 `MediaStore` 将成品写入系统相册（拒绝权限时仍可降级使用系统 `PhotoPicker`）。

## 项目结构 / Architecture

```text
LeonPin/
├── core/                         # 纯 Kotlin JVM 核心模块（零 Android 依赖，可独立单测）
│   └── src/main/kotlin/com/leonpin/core/
│       ├── model/                # CanvasDocument 不可变状态与 UndoStack
│       ├── layout/               # SplitTreeLayout（BSP 网格树）与 BatchSlotPlanner
│       ├── cutout/               # TemporalMaskStabilizer（动态时序防抖与关键帧传播）
│       ├── media/                # MotionPhotoExtractor（安卓动态照片内嵌 MP4 解析）
│       ├── text/                 # TextAnimationEvaluator（7 种循环文字动效）
│       └── export/               # GifEncoder（纯 Kotlin GIF89a + LZW 编码器）
├── app/                          # Android Jetpack Compose 应用模块（minSdk 26 / targetSdk 35）
│   └── src/main/kotlin/com/leonpin/app/
│       ├── cutout/               # OnnxCutoutEngine（u2netp.onnx 单帧与逐帧抠像）
│       ├── media/                # LocalGalleryRepository、MediaImportService 与 AssetStore
│       ├── render/               # CanvasCompositor（预览与导出统一所见即所得管线）
│       ├── export/               # MediaExporter（JPG / PNG / MediaCodec MP4 / GIF）
│       └── ui/                   # 手势画布、本地批量相册、静/动态主体精修与编辑器面板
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
