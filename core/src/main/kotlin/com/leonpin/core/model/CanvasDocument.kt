package com.leonpin.core.model

import com.leonpin.core.layout.SplitTreeLayout

const val MAX_DYNAMIC_LAYERS = 4
const val MAX_DYNAMIC_DURATION_MS = 3000L
const val TARGET_DYNAMIC_FPS = 12

enum class CanvasAspect(
    val label: String,
    val ratioWidth: Float,
    val ratioHeight: Float,
) {
    RATIO_3_4("3:4", 3f, 4f),
    RATIO_1_1("1:1", 1f, 1f),
    RATIO_9_16("9:16", 9f, 16f),
    RATIO_4_3("4:3", 4f, 3f),
    RATIO_16_9("16:9", 16f, 9f),
    RATIO_3_2("3:2", 3f, 2f),
}

enum class SeamStyle(val label: String) {
    NONE("无"),
    THIN_WHITE("细白"),
    WIDE_WHITE("宽边"),
    THIN_BLACK("细黑"),
    WIDE_BLACK("黑边"),
    BINDER_RINGS("活页"),
    TORN_PAPER("手撕"),
}

enum class PaperBackground(
    val label: String,
    val colorArgb: Long,
) {
    SOLID_WHITE("纯白", 0xFFFDFDFB),
    CREAM_PAPER("米白纸", 0xFFF5F1E6),
    GRID_PAPER("方格纸", 0xFFF2EFE5),
    DOT_PAPER("点阵纸", 0xFFF3F4EE),
    SAGE_TINT("鼠尾草", 0xFFE6EDE6),
    CHARCOAL("墨黑", 0xFF1E2220),
    TRANSPARENT("透明", 0x00000000),
}

enum class DiffuseMotionPreset(val label: String) {
    NONE("关"),
    ICE_BLUE("冰蓝雾"),
    SUNSET_GLOW("落日橘"),
    SAGE_MIST("薄荷雾"),
    LAVENDER_DREAM("薰衣草"),
    AURORA_DARK("黑金光"),
}

enum class FalseColorPreset(val label: String) {
    COBALT_VIOLET("蓝紫"),
    THERMAL("热成像"),
    DUOTONE_ROSE("复古红蓝"),
    CYBER_ACID("赛博青粉"),
}

enum class SplitAxis {
    HORIZONTAL,
    VERTICAL,
}

sealed interface SplitNode {
    val id: String

    data class Leaf(
        override val id: String,
        val slotId: String,
    ) : SplitNode

    data class Split(
        override val id: String,
        val axis: SplitAxis,
        val ratio: Float,
        val first: SplitNode,
        val second: SplitNode,
    ) : SplitNode
}

enum class TemplatePreset(
    val id: String,
    val label: String,
) {
    SINGLE("single", "单图"),
    QUAD("quad", "四格"),
    H_DUO("h_duo", "上下"),
    V_DUO("v_duo", "左右"),
    TRIPLE_TOP("triple", "三格"),
    FIVE_GRID("five", "五格"),
    WIDE("wide", "宽幅"),
    FILMSTRIP("film", "胶片"),
    NINE_GRID("nine", "九格"),
}

data class SlotMedia(
    val assetId: String,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val zoom: Float = 1f,
    val isDynamic: Boolean = false,
    val frameCount: Int = 1,
    val coverFrameIndex: Int = 0,
)

enum class BackgroundPhotoFilter(val label: String) {
    NONE("原图"),
    BLUR("焦焦"),
    FROSTED("磨砂"),
    FLUTED_GLASS("长虹"),
    BRUTAL_BW("粗野黑白"),
    BRUTAL_PURPLE("粗野紫"),
    FALSE_COLOR("伪彩"),
}

enum class StickerBorderStyle(val label: String) {
    NONE("无"),
    WHITE("白边"),
    PATCH_STITCH("布贴"),
    TORN_PAPER("手撕纸"),
}

enum class AsciiStyle(val label: String) {
    CLASSIC("经典"),
    STAR("星点"),
    DIGITS("数字"),
    DOTS("波点"),
}

enum class WatermarkStyle(val label: String) {
    BOTTOM_BAR("底栏"),
    FILM_STAMP("光戳"),
    FLOAT_TEXT("浮字"),
}

enum class StickerEffectType(val label: String) {
    NONE("关"),
    EDGE_FIT("贴边"),
    AFTERIMAGE_SOFT("柔光"),
    AFTERIMAGE_STREAK("光丝"),
    PIXEL_STRETCH("拉伸"),
    FALSE_COLOR("伪彩"),
    ASCII("ASCII"),
}

enum class PhotoCardStyle(val label: String) {
    MINIMAL("极简"),
    THIN_BORDER("窄边框"),
    POLAROID("拍立得"),
    FILM("胶片"),
    NOW_PLAYING("播放器"),
}

data class NormalizedPoint(
    val x: Float,
    val y: Float,
)

enum class TextPathMode(val label: String) {
    STRAIGHT("横排"),
    VERTICAL("竖排"),
    CIRCULAR_ARC("弧形"),
    WAVE("波浪"),
    FREEHAND_PATH("轨迹"),
}

enum class TextFillMode(val label: String) {
    SOLID("纯色"),
    GRADIENT("渐变"),
    PHOTO_FILL("填图"),
}

enum class PhotoFillLayout(val label: String) {
    GRID("规整"),
    STAGGERED("错落"),
}

enum class TextVisualStyle(val label: String) {
    NONE("无效果"),
    STROKE("描边"),
    OUTLINE("空心"),
    SHADOW("阴影"),
    SEE_THROUGH("透图"),
    INK_STAMP("油墨印"),
    CHROMATIC_GLOW("色散光"),
    BRIGHT_GLOW("亮光"),
}

enum class TextFontStyle(val label: String) {
    SANS("圆体"),
    SERIF("宋体"),
    MONO("等宽"),
    CURSIVE("手写"),
    PIXEL("像素"),
}

enum class TextAlignMode(val label: String) {
    LEFT("左对齐"),
    CENTER("居中"),
    RIGHT("右对齐"),
}

enum class TextMotionEffect(val label: String) {
    NONE("无"),
    FADE_IN("渐显"),
    BOUNCE("弹动"),
    WEIGHT_WAVE("字重波"),
    BREATHE("呼吸"),
    SWAY("轻摆"),
    GLOW("浮光"),
    JITTER("微抖"),
    RIPPLE("水光"),
    TRAIL("残影"),
    ORBIT("环绕"),
}

sealed interface LayerItem {
    val id: String
    val x: Float
    val y: Float
    val scale: Float
    val rotationDeg: Float
    val isDynamic: Boolean
}

data class CutoutStickerLayer(
    override val id: String,
    val assetId: String,
    val label: String = "贴纸",
    override val x: Float = 0.5f,
    override val y: Float = 0.5f,
    override val scale: Float = 0.48f,
    override val rotationDeg: Float = 0f,
    val borderEnabled: Boolean = true,
    val borderStyle: StickerBorderStyle = StickerBorderStyle.WHITE,
    val borderWidthRatio: Float = 0.035f,
    val borderColorArgb: Long = 0xFFFFFFFF,
    val shadowEnabled: Boolean = true,
    val effect: StickerEffectType = StickerEffectType.NONE,
    val effectAngleDeg: Float = 0f,
    val effectIntensity: Float = 0.35f,
    val asciiStyle: AsciiStyle = AsciiStyle.CLASSIC,
    val asciiDensity: Float = 0.55f,
    val asciiInvert: Boolean = false,
    val asciiTintArgb: Long? = null,
    val falseColorPreset: FalseColorPreset = FalseColorPreset.COBALT_VIOLET,
    override val isDynamic: Boolean = false,
    val frameCount: Int = 1,
    val coverFrameIndex: Int = 0,
) : LayerItem {
    fun effectiveBorderStyle(): StickerBorderStyle =
        if (!borderEnabled) StickerBorderStyle.NONE else borderStyle
}

data class PhotoCardLayer(
    override val id: String,
    val assetId: String,
    val style: PhotoCardStyle = PhotoCardStyle.THIN_BORDER,
    val cardTitle: String = "Now Playing",
    val cardSubtitle: String = "LeonPin Live",
    val progress: Float = 0.58f,
    override val x: Float = 0.5f,
    override val y: Float = 0.45f,
    override val scale: Float = 0.52f,
    override val rotationDeg: Float = 0f,
    val shadowEnabled: Boolean = true,
    override val isDynamic: Boolean = false,
    val frameCount: Int = 1,
    val coverFrameIndex: Int = 0,
) : LayerItem

data class TextLayer(
    override val id: String,
    val text: String,
    val fontStyle: TextFontStyle = TextFontStyle.SANS,
    val fontSizeSp: Float = 36f,
    val letterSpacingRatio: Float = 0f,
    val align: TextAlignMode = TextAlignMode.CENTER,
    val textColorArgb: Long = 0xFF1F2722,
    val fillMode: TextFillMode = TextFillMode.SOLID,
    val gradientEndColorArgb: Long = 0xFFE8C547,
    val gradientAngleDeg: Float = 0f,
    val fillPhotoAssetIds: List<String> = emptyList(),
    val fillPhotoLayout: PhotoFillLayout = PhotoFillLayout.GRID,
    val fillPhotoSeed: Int = 0,
    val bgColorArgb: Long? = null,
    val pathMode: TextPathMode = TextPathMode.STRAIGHT,
    val arcSweepDeg: Float = 240f,
    val arcRadiusRatio: Float = 0.28f,
    val freehandPoints: List<NormalizedPoint> = emptyList(),
    val visualStyle: TextVisualStyle = TextVisualStyle.NONE,
    val visualStyleIntensity: Float = 0.55f,
    val motionEffect: TextMotionEffect = TextMotionEffect.NONE,
    val motionIntensity: Float = 0.5f,
    override val x: Float = 0.5f,
    override val y: Float = 0.5f,
    override val scale: Float = 1f,
    override val rotationDeg: Float = 0f,
) : LayerItem {
    override val isDynamic: Boolean
        get() = motionEffect != TextMotionEffect.NONE
}

enum class WallLayoutType(val label: String) {
    UNIFORM("规整"),
    ADAPTIVE("自适应"),
    HERO("主角"),
    MASONRY("瀑布流"),
    FILMSTRIP("胶片"),
}

enum class WallSeamStyle(val label: String) {
    NONE("无缝"),
    THIN_WHITE("细白"),
    WIDE_WHITE("宽白"),
    THIN_BLACK("细黑"),
    WIDE_BLACK("宽黑"),
    ROUNDED("圆角"),
}

enum class WallSortMode(val label: String) {
    DEFAULT("默认"),
    LUMINANCE("明度"),
    HUE("色调"),
    TIME("时间"),
    RANDOM("随机"),
}

data class WallItem(
    val id: String,
    val uriString: String,
    val thumbAssetId: String,
    val liveAssetId: String? = null,
    val aspectRatio: Float = 1f,
    val luminance: Float = 0.5f,
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val dateTakenMs: Long = 0L,
    val isDynamic: Boolean = false,
    val frameCount: Int = 1,
)

data class WallModeConfig(
    val enabled: Boolean = false,
    val items: List<WallItem> = emptyList(),
    val layout: WallLayoutType = WallLayoutType.UNIFORM,
    val seam: WallSeamStyle = WallSeamStyle.THIN_WHITE,
    val sort: WallSortMode = WallSortMode.DEFAULT,
    val densityDelta: Int = 0,
    val randomSeed: Int = 0,
)

data class ExifWatermarkConfig(
    val enabled: Boolean = false,
    val style: WatermarkStyle = WatermarkStyle.FLOAT_TEXT,
    val coordinates: String = "39.91°N  116.39°E",
    val dateTime: String = "2026.12.25  16:50",
    val focalLength: String = "24 MM",
    val locationTitle: String = "BEIJING",
    val customCaption: String = "",
    val textColorArgb: Long = 0xFFFDFDFB,
)

data class CanvasDocument(
    val template: TemplatePreset = TemplatePreset.QUAD,
    val splitRoot: SplitNode = SplitTreeLayout.preset(TemplatePreset.QUAD),
    val aspect: CanvasAspect = CanvasAspect.RATIO_3_4,
    val seam: SeamStyle = SeamStyle.THIN_WHITE,
    val background: PaperBackground = PaperBackground.GRID_PAPER,
    val slotMedia: Map<String, SlotMedia> = emptyMap(),
    val layers: List<LayerItem> = emptyList(),
    val exifWatermark: ExifWatermarkConfig = ExifWatermarkConfig(),
    val dynamicDurationMs: Long = MAX_DYNAMIC_DURATION_MS,
    val vignetteIntensity: Float = 0f,
    val backgroundBlurIntensity: Float = 0f,
    val backgroundFilter: BackgroundPhotoFilter = BackgroundPhotoFilter.NONE,
    val backgroundFilterIntensity: Float = 0.55f,
    val backgroundFalseColor: FalseColorPreset = FalseColorPreset.COBALT_VIOLET,
    val diffuseMotion: DiffuseMotionPreset = DiffuseMotionPreset.NONE,
    val wallMode: WallModeConfig = WallModeConfig(),
) {
    fun effectiveBackgroundFilter(): BackgroundPhotoFilter = when {
        backgroundFilter != BackgroundPhotoFilter.NONE -> backgroundFilter
        backgroundBlurIntensity > 0.01f -> BackgroundPhotoFilter.BLUR
        else -> BackgroundPhotoFilter.NONE
    }

    fun effectiveBackgroundFilterIntensity(): Float = when {
        backgroundFilter != BackgroundPhotoFilter.NONE -> backgroundFilterIntensity.coerceIn(0f, 1f)
        backgroundBlurIntensity > 0.01f -> backgroundBlurIntensity.coerceIn(0f, 1f)
        else -> 0f
    }
    fun swapSlotMedia(fromSlotId: String, toSlotId: String): CanvasDocument {
        if (fromSlotId == toSlotId) return this
        val fromMedia = slotMedia[fromSlotId]
        val toMedia = slotMedia[toSlotId]
        if (fromMedia == null && toMedia == null) return this
        val next = LinkedHashMap(slotMedia)
        if (fromMedia != null) next[toSlotId] = fromMedia else next.remove(toSlotId)
        if (toMedia != null) next[fromSlotId] = toMedia else next.remove(fromSlotId)
        return copy(slotMedia = next)
    }
    fun dynamicMediaCount(): Int {
        val dynamicSlots = if (wallMode.enabled) {
            wallMode.items.count { it.isDynamic }
        } else {
            slotMedia.values.count { it.isDynamic }
        }
        val dynamicLayers = layers.count { layer ->
            (layer is CutoutStickerLayer || layer is PhotoCardLayer) && layer.isDynamic
        }
        return dynamicSlots + dynamicLayers
    }

    fun hasAnyAnimation(): Boolean =
        diffuseMotion != DiffuseMotionPreset.NONE ||
            dynamicMediaCount() > 0 ||
            layers.any { it.isDynamic }

    fun canAddDynamicMedia(): Boolean =
        dynamicMediaCount() < MAX_DYNAMIC_LAYERS

    fun maxDynamicFrameCount(): Int {
        var maxFrames = 1
        if (diffuseMotion != DiffuseMotionPreset.NONE) {
            val diffuseFrames = ((dynamicDurationMs * TARGET_DYNAMIC_FPS) / 1000L)
                .toInt()
                .coerceAtLeast(12)
            if (diffuseFrames > maxFrames) {
                maxFrames = diffuseFrames
            }
        }
        if (wallMode.enabled) {
            for (item in wallMode.items) {
                if (item.isDynamic && item.frameCount > maxFrames) {
                    maxFrames = item.frameCount
                }
            }
        } else {
            for (media in slotMedia.values) {
                if (media.isDynamic && media.frameCount > maxFrames) {
                    maxFrames = media.frameCount
                }
            }
        }
        for (layer in layers) {
            when (layer) {
                is CutoutStickerLayer -> if (layer.isDynamic && layer.frameCount > maxFrames) {
                    maxFrames = layer.frameCount
                }
                is PhotoCardLayer -> if (layer.isDynamic && layer.frameCount > maxFrames) {
                    maxFrames = layer.frameCount
                }
                is TextLayer -> if (layer.isDynamic) {
                    val textFrames = ((dynamicDurationMs * TARGET_DYNAMIC_FPS) / 1000L)
                        .toInt()
                        .coerceAtLeast(1)
                    if (textFrames > maxFrames) {
                        maxFrames = textFrames
                    }
                }
            }
        }
        return maxFrames
    }
}
