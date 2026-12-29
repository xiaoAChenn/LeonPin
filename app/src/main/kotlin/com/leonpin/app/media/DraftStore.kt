package com.leonpin.app.media

import android.content.Context
import com.leonpin.core.layout.SplitTreeLayout
import com.leonpin.core.model.AsciiStyle
import com.leonpin.core.model.BackgroundPhotoFilter
import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.CutoutStickerLayer
import com.leonpin.core.model.DiffuseMotionPreset
import com.leonpin.core.model.ExifWatermarkConfig
import com.leonpin.core.model.FalseColorPreset
import com.leonpin.core.model.LayerItem
import com.leonpin.core.model.MAX_DYNAMIC_DURATION_MS
import com.leonpin.core.model.NormalizedPoint
import com.leonpin.core.model.PaperBackground
import com.leonpin.core.model.PhotoCardLayer
import com.leonpin.core.model.PhotoCardStyle
import com.leonpin.core.model.PhotoFillLayout
import com.leonpin.core.model.SeamStyle
import com.leonpin.core.model.SlotMedia
import com.leonpin.core.model.SplitAxis
import com.leonpin.core.model.SplitNode
import com.leonpin.core.model.StickerBorderStyle
import com.leonpin.core.model.StickerEffectType
import com.leonpin.core.model.TemplatePreset
import com.leonpin.core.model.TextAlignMode
import com.leonpin.core.model.TextFillMode
import com.leonpin.core.model.TextFontStyle
import com.leonpin.core.model.TextLayer
import com.leonpin.core.model.TextMotionEffect
import com.leonpin.core.model.TextPathMode
import com.leonpin.core.model.TextVisualStyle
import com.leonpin.core.model.WallItem
import com.leonpin.core.model.WallLayoutType
import com.leonpin.core.model.WallModeConfig
import com.leonpin.core.model.WallSeamStyle
import com.leonpin.core.model.WallSortMode
import com.leonpin.core.model.WatermarkStyle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class SavedDraft(
    val document: CanvasDocument,
    val assetMetadataJson: String,
)

class DraftStore(context: Context) {

    private val appContext = context.applicationContext
    private val draftFile: File
        get() = File(appContext.filesDir, DRAFT_FILE_NAME)
    private val tmpFile: File
        get() = File(appContext.filesDir, "$DRAFT_FILE_NAME.tmp")

    @Synchronized
    fun save(doc: CanvasDocument, assetMetadataJson: String): Boolean = runCatching {
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("savedAtMs", System.currentTimeMillis())
            put("assetMetadataJson", assetMetadataJson)
            put("document", serializeDocument(doc))
        }
        val payload = root.toString().toByteArray(Charsets.UTF_8)
        val tmp = tmpFile
        val target = draftFile
        target.parentFile?.mkdirs()
        FileOutputStream(tmp).use { out ->
            out.write(payload)
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
        true
    }.getOrDefault(false)

    @Synchronized
    fun load(): SavedDraft? = runCatching {
        val file = draftFile
        if (!file.isFile || file.length() <= 0L) return null
        val text = file.readText(Charsets.UTF_8)
        if (text.isBlank()) return null
        val root = JSONObject(text)
        val docObj = root.optJSONObject("document") ?: return null
        val assetMeta = root.optString("assetMetadataJson", "")
        val doc = deserializeDocument(docObj)
        SavedDraft(document = doc, assetMetadataJson = assetMeta)
    }.getOrNull()

    @Synchronized
    fun clear() {
        runCatching {
            if (draftFile.exists()) draftFile.delete()
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    private fun serializeDocument(doc: CanvasDocument): JSONObject = JSONObject().apply {
        put("template", doc.template.name)
        put("splitRoot", serializeSplitNode(doc.splitRoot))
        put("aspect", doc.aspect.name)
        put("seam", doc.seam.name)
        put("background", doc.background.name)
        put("slotMedia", JSONObject().apply {
            doc.slotMedia.forEach { (slotId, media) ->
                put(slotId, serializeSlotMedia(media))
            }
        })
        put("layers", JSONArray().apply {
            doc.layers.forEach { put(serializeLayer(it)) }
        })
        put("exifWatermark", serializeWatermark(doc.exifWatermark))
        put("dynamicDurationMs", doc.dynamicDurationMs)
        put("vignetteIntensity", doc.vignetteIntensity.toDouble())
        put("backgroundBlurIntensity", doc.backgroundBlurIntensity.toDouble())
        put("backgroundFilter", doc.backgroundFilter.name)
        put("backgroundFilterIntensity", doc.backgroundFilterIntensity.toDouble())
        put("backgroundFalseColor", doc.backgroundFalseColor.name)
        put("diffuseMotion", doc.diffuseMotion.name)
        put("wallMode", serializeWallMode(doc.wallMode))
    }

    private fun deserializeDocument(obj: JSONObject): CanvasDocument {
        val template = enumOrDefault(obj.optString("template"), TemplatePreset.QUAD)
        val splitRoot = obj.optJSONObject("splitRoot")?.let { deserializeSplitNode(it) }
            ?: SplitTreeLayout.preset(template)
        val aspect = enumOrDefault(obj.optString("aspect"), CanvasAspect.RATIO_3_4)
        val seam = enumOrDefault(obj.optString("seam"), SeamStyle.THIN_WHITE)
        val background = enumOrDefault(obj.optString("background"), PaperBackground.GRID_PAPER)

        val slotMedia = LinkedHashMap<String, SlotMedia>()
        val slotObj = obj.optJSONObject("slotMedia")
        if (slotObj != null) {
            val keys = slotObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val itemObj = slotObj.optJSONObject(key) ?: continue
                deserializeSlotMedia(itemObj)?.let { slotMedia[key] = it }
            }
        }

        val layers = ArrayList<LayerItem>()
        val layersArr = obj.optJSONArray("layers")
        if (layersArr != null) {
            for (i in 0 until layersArr.length()) {
                val layerObj = layersArr.optJSONObject(i) ?: continue
                deserializeLayer(layerObj)?.let { layers.add(it) }
            }
        }

        val watermark = obj.optJSONObject("exifWatermark")?.let { deserializeWatermark(it) }
            ?: ExifWatermarkConfig()
        val dynamicDurationMs = obj.optLong("dynamicDurationMs", MAX_DYNAMIC_DURATION_MS)
            .coerceAtLeast(1000L)
        val vignetteIntensity = obj.optDouble("vignetteIntensity", 0.0).toFloat().coerceIn(0f, 1f)
        val backgroundBlurIntensity = obj.optDouble("backgroundBlurIntensity", 0.0).toFloat().coerceIn(0f, 1f)
        val backgroundFilter = enumOrDefault(obj.optString("backgroundFilter"), BackgroundPhotoFilter.NONE)
        val backgroundFilterIntensity = obj.optDouble("backgroundFilterIntensity", 0.55).toFloat().coerceIn(0f, 1f)
        val backgroundFalseColor = enumOrDefault(obj.optString("backgroundFalseColor"), FalseColorPreset.COBALT_VIOLET)
        val diffuseMotion = enumOrDefault(obj.optString("diffuseMotion"), DiffuseMotionPreset.NONE)
        val wallMode = obj.optJSONObject("wallMode")?.let { deserializeWallMode(it) }
            ?: WallModeConfig()

        return CanvasDocument(
            template = template,
            splitRoot = splitRoot,
            aspect = aspect,
            seam = seam,
            background = background,
            slotMedia = slotMedia,
            layers = layers,
            exifWatermark = watermark,
            dynamicDurationMs = dynamicDurationMs,
            vignetteIntensity = vignetteIntensity,
            backgroundBlurIntensity = backgroundBlurIntensity,
            backgroundFilter = backgroundFilter,
            backgroundFilterIntensity = backgroundFilterIntensity,
            backgroundFalseColor = backgroundFalseColor,
            diffuseMotion = diffuseMotion,
            wallMode = wallMode,
        )
    }

    private fun serializeSplitNode(node: SplitNode): JSONObject = when (node) {
        is SplitNode.Leaf -> JSONObject().apply {
            put("type", "leaf")
            put("id", node.id)
            put("slotId", node.slotId)
        }
        is SplitNode.Split -> JSONObject().apply {
            put("type", "split")
            put("id", node.id)
            put("axis", node.axis.name)
            put("ratio", node.ratio.toDouble())
            put("first", serializeSplitNode(node.first))
            put("second", serializeSplitNode(node.second))
        }
    }

    private fun deserializeSplitNode(obj: JSONObject): SplitNode? {
        val id = obj.optString("id", "").ifBlank { return null }
        return when (obj.optString("type")) {
            "leaf" -> {
                val slotId = obj.optString("slotId", "").ifBlank { return null }
                SplitNode.Leaf(id = id, slotId = slotId)
            }
            "split" -> {
                val axis = enumOrDefault(obj.optString("axis"), SplitAxis.VERTICAL)
                val ratio = obj.optDouble("ratio", 0.5).toFloat().coerceIn(0.1f, 0.9f)
                val first = obj.optJSONObject("first")?.let { deserializeSplitNode(it) } ?: return null
                val second = obj.optJSONObject("second")?.let { deserializeSplitNode(it) } ?: return null
                SplitNode.Split(
                    id = id,
                    axis = axis,
                    ratio = ratio,
                    first = first,
                    second = second,
                )
            }
            else -> null
        }
    }

    private fun serializeSlotMedia(media: SlotMedia): JSONObject = JSONObject().apply {
        put("assetId", media.assetId)
        put("panX", media.panX.toDouble())
        put("panY", media.panY.toDouble())
        put("zoom", media.zoom.toDouble())
        put("isDynamic", media.isDynamic)
        put("frameCount", media.frameCount)
        put("coverFrameIndex", media.coverFrameIndex)
    }

    private fun deserializeSlotMedia(obj: JSONObject): SlotMedia? {
        val assetId = obj.optString("assetId", "").ifBlank { return null }
        return SlotMedia(
            assetId = assetId,
            panX = obj.optDouble("panX", 0.0).toFloat(),
            panY = obj.optDouble("panY", 0.0).toFloat(),
            zoom = obj.optDouble("zoom", 1.0).toFloat().coerceIn(0.5f, 5f),
            isDynamic = obj.optBoolean("isDynamic", false),
            frameCount = obj.optInt("frameCount", 1).coerceAtLeast(1),
            coverFrameIndex = obj.optInt("coverFrameIndex", 0).coerceAtLeast(0),
        )
    }

    private fun serializeLayer(layer: LayerItem): JSONObject = when (layer) {
        is CutoutStickerLayer -> JSONObject().apply {
            put("type", "cutout_sticker")
            put("id", layer.id)
            put("assetId", layer.assetId)
            put("label", layer.label)
            put("x", layer.x.toDouble())
            put("y", layer.y.toDouble())
            put("scale", layer.scale.toDouble())
            put("rotationDeg", layer.rotationDeg.toDouble())
            put("borderEnabled", layer.borderEnabled)
            put("borderStyle", layer.borderStyle.name)
            put("borderWidthRatio", layer.borderWidthRatio.toDouble())
            put("borderColorArgb", layer.borderColorArgb)
            put("shadowEnabled", layer.shadowEnabled)
            put("effect", layer.effect.name)
            put("effectAngleDeg", layer.effectAngleDeg.toDouble())
            put("effectIntensity", layer.effectIntensity.toDouble())
            put("asciiStyle", layer.asciiStyle.name)
            put("asciiDensity", layer.asciiDensity.toDouble())
            put("asciiInvert", layer.asciiInvert)
            if (layer.asciiTintArgb != null) put("asciiTintArgb", layer.asciiTintArgb)
            put("falseColorPreset", layer.falseColorPreset.name)
            put("isDynamic", layer.isDynamic)
            put("frameCount", layer.frameCount)
            put("coverFrameIndex", layer.coverFrameIndex)
        }
        is PhotoCardLayer -> JSONObject().apply {
            put("type", "photo_card")
            put("id", layer.id)
            put("assetId", layer.assetId)
            put("style", layer.style.name)
            put("cardTitle", layer.cardTitle)
            put("cardSubtitle", layer.cardSubtitle)
            put("progress", layer.progress.toDouble())
            put("x", layer.x.toDouble())
            put("y", layer.y.toDouble())
            put("scale", layer.scale.toDouble())
            put("rotationDeg", layer.rotationDeg.toDouble())
            put("shadowEnabled", layer.shadowEnabled)
            put("isDynamic", layer.isDynamic)
            put("frameCount", layer.frameCount)
            put("coverFrameIndex", layer.coverFrameIndex)
        }
        is TextLayer -> JSONObject().apply {
            put("type", "text")
            put("id", layer.id)
            put("text", layer.text)
            put("fontStyle", layer.fontStyle.name)
            put("fontSizeSp", layer.fontSizeSp.toDouble())
            put("letterSpacingRatio", layer.letterSpacingRatio.toDouble())
            put("align", layer.align.name)
            put("textColorArgb", layer.textColorArgb)
            put("fillMode", layer.fillMode.name)
            put("gradientEndColorArgb", layer.gradientEndColorArgb)
            put("gradientAngleDeg", layer.gradientAngleDeg.toDouble())
            put("fillPhotoAssetIds", JSONArray().apply {
                layer.fillPhotoAssetIds.forEach { put(it) }
            })
            put("fillPhotoLayout", layer.fillPhotoLayout.name)
            put("fillPhotoSeed", layer.fillPhotoSeed)
            if (layer.bgColorArgb != null) put("bgColorArgb", layer.bgColorArgb)
            put("pathMode", layer.pathMode.name)
            put("arcSweepDeg", layer.arcSweepDeg.toDouble())
            put("arcRadiusRatio", layer.arcRadiusRatio.toDouble())
            put("freehandPoints", JSONArray().apply {
                layer.freehandPoints.forEach { pt ->
                    put(JSONObject().apply {
                        put("x", pt.x.toDouble())
                        put("y", pt.y.toDouble())
                    })
                }
            })
            put("visualStyle", layer.visualStyle.name)
            put("visualStyleIntensity", layer.visualStyleIntensity.toDouble())
            put("motionEffect", layer.motionEffect.name)
            put("motionIntensity", layer.motionIntensity.toDouble())
            put("x", layer.x.toDouble())
            put("y", layer.y.toDouble())
            put("scale", layer.scale.toDouble())
            put("rotationDeg", layer.rotationDeg.toDouble())
        }
    }

    private fun deserializeLayer(obj: JSONObject): LayerItem? {
        val id = obj.optString("id", "").ifBlank { return null }
        return when (obj.optString("type")) {
            "cutout_sticker" -> {
                val assetId = obj.optString("assetId", "").ifBlank { return null }
                CutoutStickerLayer(
                    id = id,
                    assetId = assetId,
                    label = obj.optString("label", "贴纸"),
                    x = obj.optDouble("x", 0.5).toFloat(),
                    y = obj.optDouble("y", 0.5).toFloat(),
                    scale = obj.optDouble("scale", 0.48).toFloat(),
                    rotationDeg = obj.optDouble("rotationDeg", 0.0).toFloat(),
                    borderEnabled = obj.optBoolean("borderEnabled", true),
                    borderStyle = enumOrDefault(obj.optString("borderStyle"), StickerBorderStyle.WHITE),
                    borderWidthRatio = obj.optDouble("borderWidthRatio", 0.035).toFloat(),
                    borderColorArgb = obj.optLong("borderColorArgb", 0xFFFFFFFFL),
                    shadowEnabled = obj.optBoolean("shadowEnabled", true),
                    effect = enumOrDefault(obj.optString("effect"), StickerEffectType.NONE),
                    effectAngleDeg = obj.optDouble("effectAngleDeg", 0.0).toFloat(),
                    effectIntensity = obj.optDouble("effectIntensity", 0.35).toFloat(),
                    asciiStyle = enumOrDefault(obj.optString("asciiStyle"), AsciiStyle.CLASSIC),
                    asciiDensity = obj.optDouble("asciiDensity", 0.55).toFloat(),
                    asciiInvert = obj.optBoolean("asciiInvert", false),
                    asciiTintArgb = if (obj.has("asciiTintArgb") && !obj.isNull("asciiTintArgb")) {
                        obj.optLong("asciiTintArgb")
                    } else null,
                    falseColorPreset = enumOrDefault(obj.optString("falseColorPreset"), FalseColorPreset.COBALT_VIOLET),
                    isDynamic = obj.optBoolean("isDynamic", false),
                    frameCount = obj.optInt("frameCount", 1).coerceAtLeast(1),
                    coverFrameIndex = obj.optInt("coverFrameIndex", 0).coerceAtLeast(0),
                )
            }
            "photo_card" -> {
                val assetId = obj.optString("assetId", "").ifBlank { return null }
                PhotoCardLayer(
                    id = id,
                    assetId = assetId,
                    style = enumOrDefault(obj.optString("style"), PhotoCardStyle.THIN_BORDER),
                    cardTitle = obj.optString("cardTitle", "Now Playing"),
                    cardSubtitle = obj.optString("cardSubtitle", "LeonPin Live"),
                    progress = obj.optDouble("progress", 0.58).toFloat(),
                    x = obj.optDouble("x", 0.5).toFloat(),
                    y = obj.optDouble("y", 0.45).toFloat(),
                    scale = obj.optDouble("scale", 0.52).toFloat(),
                    rotationDeg = obj.optDouble("rotationDeg", 0.0).toFloat(),
                    shadowEnabled = obj.optBoolean("shadowEnabled", true),
                    isDynamic = obj.optBoolean("isDynamic", false),
                    frameCount = obj.optInt("frameCount", 1).coerceAtLeast(1),
                    coverFrameIndex = obj.optInt("coverFrameIndex", 0).coerceAtLeast(0),
                )
            }
            "text" -> {
                val fillIds = ArrayList<String>()
                val fillArr = obj.optJSONArray("fillPhotoAssetIds")
                if (fillArr != null) {
                    for (i in 0 until fillArr.length()) {
                        val s = fillArr.optString(i, "")
                        if (s.isNotBlank()) fillIds.add(s)
                    }
                }
                val pts = ArrayList<NormalizedPoint>()
                val ptsArr = obj.optJSONArray("freehandPoints")
                if (ptsArr != null) {
                    for (i in 0 until ptsArr.length()) {
                        val ptObj = ptsArr.optJSONObject(i) ?: continue
                        pts.add(
                            NormalizedPoint(
                                x = ptObj.optDouble("x", 0.5).toFloat(),
                                y = ptObj.optDouble("y", 0.5).toFloat(),
                            ),
                        )
                    }
                }
                TextLayer(
                    id = id,
                    text = obj.optString("text", ""),
                    fontStyle = enumOrDefault(obj.optString("fontStyle"), TextFontStyle.SANS),
                    fontSizeSp = obj.optDouble("fontSizeSp", 36.0).toFloat(),
                    letterSpacingRatio = obj.optDouble("letterSpacingRatio", 0.0).toFloat(),
                    align = enumOrDefault(obj.optString("align"), TextAlignMode.CENTER),
                    textColorArgb = obj.optLong("textColorArgb", 0xFF1F2722L),
                    fillMode = enumOrDefault(obj.optString("fillMode"), TextFillMode.SOLID),
                    gradientEndColorArgb = obj.optLong("gradientEndColorArgb", 0xFFE8C547L),
                    gradientAngleDeg = obj.optDouble("gradientAngleDeg", 0.0).toFloat(),
                    fillPhotoAssetIds = fillIds,
                    fillPhotoLayout = enumOrDefault(obj.optString("fillPhotoLayout"), PhotoFillLayout.GRID),
                    fillPhotoSeed = obj.optInt("fillPhotoSeed", 0),
                    bgColorArgb = if (obj.has("bgColorArgb") && !obj.isNull("bgColorArgb")) {
                        obj.optLong("bgColorArgb")
                    } else null,
                    pathMode = enumOrDefault(obj.optString("pathMode"), TextPathMode.STRAIGHT),
                    arcSweepDeg = obj.optDouble("arcSweepDeg", 240.0).toFloat(),
                    arcRadiusRatio = obj.optDouble("arcRadiusRatio", 0.28).toFloat(),
                    freehandPoints = pts,
                    visualStyle = enumOrDefault(obj.optString("visualStyle"), TextVisualStyle.NONE),
                    visualStyleIntensity = obj.optDouble("visualStyleIntensity", 0.55).toFloat(),
                    motionEffect = enumOrDefault(obj.optString("motionEffect"), TextMotionEffect.NONE),
                    motionIntensity = obj.optDouble("motionIntensity", 0.5).toFloat(),
                    x = obj.optDouble("x", 0.5).toFloat(),
                    y = obj.optDouble("y", 0.5).toFloat(),
                    scale = obj.optDouble("scale", 1.0).toFloat(),
                    rotationDeg = obj.optDouble("rotationDeg", 0.0).toFloat(),
                )
            }
            else -> null
        }
    }

    private fun serializeWatermark(wm: ExifWatermarkConfig): JSONObject = JSONObject().apply {
        put("enabled", wm.enabled)
        put("style", wm.style.name)
        put("coordinates", wm.coordinates)
        put("dateTime", wm.dateTime)
        put("focalLength", wm.focalLength)
        put("locationTitle", wm.locationTitle)
        put("customCaption", wm.customCaption)
        put("textColorArgb", wm.textColorArgb)
    }

    private fun deserializeWatermark(obj: JSONObject): ExifWatermarkConfig = ExifWatermarkConfig(
        enabled = obj.optBoolean("enabled", false),
        style = enumOrDefault(obj.optString("style"), WatermarkStyle.FLOAT_TEXT),
        coordinates = obj.optString("coordinates", "39.91°N  116.39°E"),
        dateTime = obj.optString("dateTime", "2026.12.25  16:50"),
        focalLength = obj.optString("focalLength", "24 MM"),
        locationTitle = obj.optString("locationTitle", "BEIJING"),
        customCaption = obj.optString("customCaption", ""),
        textColorArgb = obj.optLong("textColorArgb", 0xFFFDFDFBL),
    )

    private fun serializeWallMode(wall: WallModeConfig): JSONObject = JSONObject().apply {
        put("enabled", wall.enabled)
        put("layout", wall.layout.name)
        put("seam", wall.seam.name)
        put("sort", wall.sort.name)
        put("densityDelta", wall.densityDelta)
        put("randomSeed", wall.randomSeed)
        put("items", JSONArray().apply {
            wall.items.forEach { item ->
                put(JSONObject().apply {
                    put("id", item.id)
                    put("uriString", item.uriString)
                    put("thumbAssetId", item.thumbAssetId)
                    if (item.liveAssetId != null) put("liveAssetId", item.liveAssetId)
                    put("aspectRatio", item.aspectRatio.toDouble())
                    put("luminance", item.luminance.toDouble())
                    put("hue", item.hue.toDouble())
                    put("saturation", item.saturation.toDouble())
                    put("dateTakenMs", item.dateTakenMs)
                    put("isDynamic", item.isDynamic)
                    put("frameCount", item.frameCount)
                })
            }
        })
    }

    private fun deserializeWallMode(obj: JSONObject): WallModeConfig {
        val items = ArrayList<WallItem>()
        val arr = obj.optJSONArray("items")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val itObj = arr.optJSONObject(i) ?: continue
                val id = itObj.optString("id", "")
                if (id.isBlank()) continue
                val thumbAssetId = itObj.optString("thumbAssetId", "")
                if (thumbAssetId.isBlank()) continue
                val liveAssetId = if (itObj.has("liveAssetId") && !itObj.isNull("liveAssetId")) {
                    itObj.optString("liveAssetId", "").takeIf { it.isNotBlank() }
                } else null
                items.add(
                    WallItem(
                        id = id,
                        uriString = itObj.optString("uriString", ""),
                        thumbAssetId = thumbAssetId,
                        liveAssetId = liveAssetId,
                        aspectRatio = itObj.optDouble("aspectRatio", 1.0).toFloat().coerceIn(0.1f, 10f),
                        luminance = itObj.optDouble("luminance", 0.5).toFloat(),
                        hue = itObj.optDouble("hue", 0.0).toFloat(),
                        saturation = itObj.optDouble("saturation", 0.0).toFloat(),
                        dateTakenMs = itObj.optLong("dateTakenMs", 0L),
                        isDynamic = itObj.optBoolean("isDynamic", false),
                        frameCount = itObj.optInt("frameCount", 1).coerceAtLeast(1),
                    ),
                )
            }
        }
        return WallModeConfig(
            enabled = obj.optBoolean("enabled", false),
            items = items,
            layout = enumOrDefault(obj.optString("layout"), WallLayoutType.UNIFORM),
            seam = enumOrDefault(obj.optString("seam"), WallSeamStyle.THIN_WHITE),
            sort = enumOrDefault(obj.optString("sort"), WallSortMode.DEFAULT),
            densityDelta = obj.optInt("densityDelta", 0).coerceIn(-2, 2),
            randomSeed = obj.optInt("randomSeed", 0),
        )
    }

    private inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E {
        if (name.isNullOrBlank()) return default
        return enumValues<E>().firstOrNull { it.name == name } ?: default
    }

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val DRAFT_FILE_NAME = "leonpin_draft.json"

        fun collectReferencedAssetIds(docs: Iterable<CanvasDocument>): Set<String> {
            val ids = LinkedHashSet<String>()
            for (doc in docs) {
                for (media in doc.slotMedia.values) {
                    if (media.assetId.isNotBlank()) ids.add(media.assetId)
                }
                for (item in doc.wallMode.items) {
                    if (item.thumbAssetId.isNotBlank()) ids.add(item.thumbAssetId)
                    item.liveAssetId?.takeIf { it.isNotBlank() }?.let { ids.add(it) }
                }
                for (layer in doc.layers) {
                    when (layer) {
                        is CutoutStickerLayer -> if (layer.assetId.isNotBlank()) ids.add(layer.assetId)
                        is PhotoCardLayer -> if (layer.assetId.isNotBlank()) ids.add(layer.assetId)
                        is TextLayer -> layer.fillPhotoAssetIds.forEach { id ->
                            if (id.isNotBlank()) ids.add(id)
                        }
                    }
                }
            }
            return ids
        }
    }
}
