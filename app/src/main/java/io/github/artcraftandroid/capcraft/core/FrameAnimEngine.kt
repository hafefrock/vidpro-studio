package io.github.artcraftandroid.capcraft.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

enum class AnimCanvasRatio(
    val id: String,
    val label: String,
    val widthPx: Int,
    val heightPx: Int,
) {
    SQUARE("1:1", "1:1 Square", 512, 512),
    PORTRAIT("9:16", "9:16 Reels", 360, 640),
    LANDSCAPE("16:9", "16:9 Wide", 640, 360);

    companion object {
        fun fromId(id: String?): AnimCanvasRatio =
            entries.firstOrNull { it.id == id } ?: SQUARE
    }
}

enum class AnimBlendMode(
    val id: String,
    val label: String,
    val androidBlendMode: BlendMode,
) {
    NORMAL("normal", "Normal", BlendMode.SRC_OVER),
    MULTIPLY("multiply", "Multiply", BlendMode.MULTIPLY),
    ADD("add", "Glow", BlendMode.PLUS);

    companion object {
        fun fromId(id: String?): AnimBlendMode =
            entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class AnimCameraPreset(
    val id: String,
    val label: String,
    val shortLabel: String,
) {
    NONE("none", "Diam", "Off"),
    ZOOM_IN("zoom_in", "Zoom In", "Zoom+"),
    ZOOM_OUT("zoom_out", "Zoom Out", "Zoom-"),
    PAN_LEFT("pan_left", "Geser Kiri", "Pan ←"),
    PAN_RIGHT("pan_right", "Geser Kanan", "Pan →"),
    SHAKE("shake", "Goyang / Shake", "Shake"),
    DOLLY_SHAKE("dolly_shake", "Zoom + Shake", "Action");

    companion object {
        fun fromId(id: String?): AnimCameraPreset =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

data class AnimCameraSample(
    val scale: Float = 1f,
    val panXFrac: Float = 0f,
    val panYFrac: Float = 0f,
)

data class AnimLayerSpec(
    val id: String = "l-${UUID.randomUUID().toString().take(6)}",
    val name: String = "Layer 1",
    val visible: Boolean = true,
    val opacity: Float = 1.0f,
    val alphaLock: Boolean = false,
    val blendModeId: String = "normal",
    val effectId: String = "none",
) {
    val blendMode: AnimBlendMode get() = AnimBlendMode.fromId(blendModeId)
    val effect: AnimLayerEffect get() = AnimLayerEffect.fromId(effectId)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("visible", visible)
        .put("opacity", opacity.toDouble())
        .put("alphaLock", alphaLock)
        .put("blendModeId", blendMode.id)
        .put("effectId", effect.id)

    companion object {
        fun fromJson(o: JSONObject): AnimLayerSpec = AnimLayerSpec(
            id = o.optString("id").ifBlank { "l-${UUID.randomUUID().toString().take(6)}" },
            name = o.optString("name", "Layer"),
            visible = o.optBoolean("visible", true),
            opacity = o.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
            alphaLock = o.optBoolean("alphaLock", false),
            blendModeId = AnimBlendMode.fromId(o.optString("blendModeId", "normal")).id,
            effectId = AnimLayerEffect.fromId(o.optString("effectId", "none")).id,
        )
    }
}

data class AnimFrameSpec(
    val id: String = "f-${UUID.randomUUID().toString().take(6)}",
    val holdFrames: Int = 1,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("holdFrames", holdFrames.coerceIn(1, 12))

    companion object {
        fun fromJson(o: JSONObject): AnimFrameSpec = AnimFrameSpec(
            id = o.optString("id").ifBlank { "f-${UUID.randomUUID().toString().take(6)}" },
            holdFrames = o.optInt("holdFrames", 1).coerceIn(1, 12),
        )
    }
}

data class FrameAnimSpec(
    val animDirId: String = "fa-${UUID.randomUUID().toString().take(8)}",
    val animDirPath: String = "",
    val ratioId: String = "1:1",
    val fps: Int = 12,
    val paperColor: String = "transparent", // transparent, #ffffff, #141824, #00d048
    val staticBgEnabled: Boolean = false,
    val staticBgVisible: Boolean = true,
    val staticBgOpacity: Float = 1.0f,
    val rotoEnabled: Boolean = false,
    val rotoVisible: Boolean = true,
    val rotoOpacity: Float = 0.42f,
    val rotoFrameCount: Int = 0,
    val audioPath: String = "",
    val audioTitle: String = "",
    val audioVolume: Float = 1.0f,
    val audioMuted: Boolean = false,
    val audioOffsetSec: Float = 0.0f,
    val cameraPresetId: String = "none",
    val cameraIntensity: Float = 0.6f,
    val fxPresetId: String = "none",
    val fxIntensity: Float = 0.65f,
    val layers: List<AnimLayerSpec> = listOf(AnimLayerSpec(id = "l1", name = "Layer 1")),
    val frames: List<AnimFrameSpec> = listOf(AnimFrameSpec(id = "f1")),
) {
    val canvasRatio: AnimCanvasRatio get() = AnimCanvasRatio.fromId(ratioId)
    val canvasW: Int get() = canvasRatio.widthPx
    val canvasH: Int get() = canvasRatio.heightPx
    val audioEnabled: Boolean get() = audioPath.isNotBlank() && File(audioPath).exists()
    val cameraPreset: AnimCameraPreset get() = AnimCameraPreset.fromId(cameraPresetId)
    val fxPreset: AnimFxPreset get() = AnimFxPreset.fromId(fxPresetId)

    fun totalTicks(): Int = frames.sumOf { it.holdFrames.coerceAtLeast(1) }.coerceAtLeast(1)

    fun totalDurationSec(): Float = (totalTicks().toFloat() / fps.coerceIn(2, 30).toFloat()).coerceAtLeast(0.1f)

    fun frameIndexAtTime(localSec: Double): Int {
        if (frames.isEmpty()) return 0
        val total = totalTicks()
        val rawTick = ((max(0.0, localSec) * fps.coerceIn(1, 30)).toInt() % total + total) % total
        var acc = 0
        for (i in frames.indices) {
            acc += frames[i].holdFrames.coerceAtLeast(1)
            if (rawTick < acc) return i
        }
        return frames.lastIndex
    }

    fun evaluateCamera(localSec: Double): AnimCameraSample {
        val preset = cameraPreset
        if (preset == AnimCameraPreset.NONE) return AnimCameraSample()
        val dur = totalDurationSec().toDouble().coerceAtLeast(0.1)
        val t = max(0.0, localSec)
        val loopPos = (t % dur) / dur
        val p = (0.5 - 0.5 * cos(loopPos * Math.PI)).toFloat().coerceIn(0f, 1f)
        val intens = cameraIntensity.coerceIn(0.1f, 1.0f)
        return when (preset) {
            AnimCameraPreset.NONE -> AnimCameraSample()
            AnimCameraPreset.ZOOM_IN -> {
                val zoom = 1f + (0.08f + 0.28f * intens) * p
                AnimCameraSample(scale = zoom)
            }
            AnimCameraPreset.ZOOM_OUT -> {
                val maxZ = 1f + (0.08f + 0.28f * intens)
                val zoom = maxZ - (maxZ - 1f) * p
                AnimCameraSample(scale = zoom)
            }
            AnimCameraPreset.PAN_LEFT -> {
                val amp = 0.05f + 0.07f * intens
                val zoom = 1f + amp * 2.2f
                val pan = amp * (0.5f - loopPos.toFloat()) * 2f
                AnimCameraSample(scale = zoom, panXFrac = pan)
            }
            AnimCameraPreset.PAN_RIGHT -> {
                val amp = 0.05f + 0.07f * intens
                val zoom = 1f + amp * 2.2f
                val pan = amp * (loopPos.toFloat() - 0.5f) * 2f
                AnimCameraSample(scale = zoom, panXFrac = pan)
            }
            AnimCameraPreset.SHAKE -> {
                val amp = 0.010f + 0.030f * intens
                val zoom = 1f + amp * 2.6f
                val px = (sin(t * 31.0) * 0.65 + cos(t * 19.0) * 0.35).toFloat() * amp
                val py = (cos(t * 27.0) * 0.65 + sin(t * 17.0) * 0.35).toFloat() * amp
                AnimCameraSample(scale = zoom, panXFrac = px, panYFrac = py)
            }
            AnimCameraPreset.DOLLY_SHAKE -> {
                val amp = 0.008f + 0.022f * intens
                val zoom = 1f + (0.08f + 0.20f * intens) * p + amp * 2.4f
                val px = sin(t * 33.0).toFloat() * amp
                val py = cos(t * 29.0).toFloat() * amp
                AnimCameraSample(scale = zoom, panXFrac = px, panYFrac = py)
            }
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("animDirId", animDirId)
        .put("animDirPath", animDirPath)
        .put("ratioId", canvasRatio.id)
        .put("fps", fps.coerceIn(2, 30))
        .put("paperColor", paperColor)
        .put("staticBgEnabled", staticBgEnabled)
        .put("staticBgVisible", staticBgVisible)
        .put("staticBgOpacity", staticBgOpacity.toDouble())
        .put("rotoEnabled", rotoEnabled)
        .put("rotoVisible", rotoVisible)
        .put("rotoOpacity", rotoOpacity.toDouble())
        .put("rotoFrameCount", rotoFrameCount)
        .put("audioPath", audioPath)
        .put("audioTitle", audioTitle)
        .put("audioVolume", audioVolume.toDouble())
        .put("audioMuted", audioMuted)
        .put("audioOffsetSec", audioOffsetSec.toDouble())
        .put("cameraPresetId", cameraPreset.id)
        .put("cameraIntensity", cameraIntensity.toDouble())
        .put("fxPresetId", fxPreset.id)
        .put("fxIntensity", fxIntensity.toDouble())
        .put("layers", JSONArray().apply { layers.forEach { put(it.toJson()) } })
        .put("frames", JSONArray().apply { frames.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject?): FrameAnimSpec? {
            o ?: return null
            val layersArr = o.optJSONArray("layers")
            val layers = if (layersArr != null && layersArr.length() > 0) {
                (0 until layersArr.length()).mapNotNull { layersArr.optJSONObject(it)?.let(AnimLayerSpec::fromJson) }
            } else {
                listOf(AnimLayerSpec(id = "l1", name = "Layer 1"))
            }
            val framesArr = o.optJSONArray("frames")
            val frames = if (framesArr != null && framesArr.length() > 0) {
                (0 until framesArr.length()).mapNotNull { framesArr.optJSONObject(it)?.let(AnimFrameSpec::fromJson) }
            } else {
                listOf(AnimFrameSpec(id = "f1"))
            }
            return FrameAnimSpec(
                animDirId = o.optString("animDirId").ifBlank { "fa-${UUID.randomUUID().toString().take(8)}" },
                animDirPath = o.optString("animDirPath", ""),
                ratioId = AnimCanvasRatio.fromId(o.optString("ratioId", "1:1")).id,
                fps = o.optInt("fps", 12).coerceIn(2, 30),
                paperColor = o.optString("paperColor", "transparent").ifBlank { "transparent" },
                staticBgEnabled = o.optBoolean("staticBgEnabled", false),
                staticBgVisible = o.optBoolean("staticBgVisible", true),
                staticBgOpacity = o.optDouble("staticBgOpacity", 1.0).toFloat().coerceIn(0f, 1f),
                rotoEnabled = o.optBoolean("rotoEnabled", false),
                rotoVisible = o.optBoolean("rotoVisible", true),
                rotoOpacity = o.optDouble("rotoOpacity", 0.42).toFloat().coerceIn(0.05f, 0.9f),
                rotoFrameCount = o.optInt("rotoFrameCount", 0).coerceAtLeast(0),
                audioPath = o.optString("audioPath", ""),
                audioTitle = o.optString("audioTitle", ""),
                audioVolume = o.optDouble("audioVolume", 1.0).toFloat().coerceIn(0f, 1f),
                audioMuted = o.optBoolean("audioMuted", false),
                audioOffsetSec = o.optDouble("audioOffsetSec", 0.0).toFloat().coerceAtLeast(0f),
                cameraPresetId = AnimCameraPreset.fromId(o.optString("cameraPresetId", "none")).id,
                cameraIntensity = o.optDouble("cameraIntensity", 0.6).toFloat().coerceIn(0.1f, 1f),
                fxPresetId = AnimFxPreset.fromId(o.optString("fxPresetId", "none")).id,
                fxIntensity = o.optDouble("fxIntensity", 0.65).toFloat().coerceIn(0.15f, 1f),
                layers = layers,
                frames = frames,
            )
        }
    }
}

/**
 * Pure-Kotlin Frame-by-Frame Multi-Layer Animation disk manager, compositor, and LRU cache.
 * Supports 1:1, 9:16, and 16:9 ratios, static background across all frames, layer blend modes,
 * and pre-flattened frame composites for O(1) playback & export.
 */
object FrameAnimEngine {
    const val CANVAS_PX = 512
    val cacheVersion = mutableIntStateOf(0)

    @Volatile
    private var rootDir: File? = null

    private val lru = object : LruCache<String, Bitmap>(72) {}

    fun init(context: Context) {
        if (rootDir == null) {
            rootDir = File(context.applicationContext.filesDir, "frame_anims").apply { mkdirs() }
        }
    }

    fun animDir(context: Context, animDirId: String): File {
        init(context)
        return File(rootDir!!, animDirId).apply { mkdirs() }
    }

    fun resolveDir(spec: FrameAnimSpec): File? {
        if (spec.animDirPath.isNotBlank()) return File(spec.animDirPath)
        val root = rootDir ?: return null
        return File(root, spec.animDirId)
    }

    fun layerFile(context: Context, animDirId: String, frameId: String, layerId: String): File =
        File(animDir(context, animDirId), "layer_${frameId}_$layerId.png")

    fun staticBgFile(context: Context, animDirId: String): File =
        File(animDir(context, animDirId), "static_bg.png")

    fun rotoFrameFile(context: Context, animDirId: String, index: Int): File =
        File(animDir(context, animDirId), "roto_$index.jpg")

    fun getRotoBitmap(context: Context, spec: FrameAnimSpec, frameIndex: Int): Bitmap? {
        if (!spec.rotoEnabled || !spec.rotoVisible || spec.rotoFrameCount <= 0) return null
        val mapped = ((frameIndex % spec.rotoFrameCount) + spec.rotoFrameCount) % spec.rotoFrameCount
        return getBitmap(rotoFrameFile(context, spec.animDirId, mapped))
    }

    fun clearRotoFrames(context: Context, animDirId: String) {
        val dir = animDir(context, animDirId)
        dir.listFiles()?.filter { it.name.startsWith("roto_") }?.forEach { f ->
            runCatching { f.delete() }
            invalidate(f.absolutePath)
        }
    }

    fun onionFile(context: Context, animDirId: String, frameId: String): File =
        File(animDir(context, animDirId), "fg_$frameId.png")

    fun compositeFile(context: Context, animDirId: String, frameId: String): File =
        File(animDir(context, animDirId), "comp_$frameId.png")

    fun compositeFile(spec: FrameAnimSpec, frameId: String): File? =
        resolveDir(spec)?.let { File(it, "comp_$frameId.png") }

    fun getOnionBitmap(context: Context, spec: FrameAnimSpec, frameId: String): Bitmap? {
        val fg = onionFile(context, spec.animDirId, frameId)
        if (fg.exists()) {
            getBitmap(fg)?.let { return it }
        }
        return getBitmap(compositeFile(context, spec.animDirId, frameId))
    }

    fun deleteAnimDir(context: Context, animDirId: String) {
        init(context)
        val d = File(rootDir!!, animDirId)
        if (d.exists()) runCatching { d.deleteRecursively() }
    }

    fun copyAnimDir(context: Context, fromId: String, toId: String) {
        val src = animDir(context, fromId)
        val dst = animDir(context, toId)
        src.listFiles()?.forEach { f ->
            if (f.isFile) runCatching { f.copyTo(File(dst, f.name), overwrite = true) }
        }
    }

    fun invalidate(path: String) {
        val prefix = "$path|"
        lru.snapshot().keys.filter { it.startsWith(prefix) }.forEach { lru.remove(it) }
        cacheVersion.intValue++
    }

    fun getBitmap(file: File): Bitmap? {
        if (!file.exists()) return null
        val key = "${file.absolutePath}|${file.lastModified()}"
        lru.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() ?: return null
        lru.put(key, bmp)
        return bmp
    }

    fun saveBitmap(bmp: Bitmap, dest: File): Boolean {
        dest.parentFile?.mkdirs()
        return runCatching {
            FileOutputStream(dest).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 100, fos) }
            invalidate(dest.absolutePath)
            true
        }.getOrDefault(false)
    }

    /** Flattens paper + static background + all visible blended layers of [frameId] into `comp_<frameId>.png`. */
    fun rebuildComposite(context: Context, spec: FrameAnimSpec, frameId: String) {
        val cw = spec.canvasW
        val ch = spec.canvasH
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (spec.paperColor != "transparent") {
            runCatching { Color.parseColor(spec.paperColor) }.getOrNull()?.let { bg ->
                canvas.drawColor(bg)
            }
        }
        val bgFile = staticBgFile(context, spec.animDirId)
        val hasStaticBg = spec.staticBgEnabled && spec.staticBgVisible && spec.staticBgOpacity > 0.01f && bgFile.exists()
        if (hasStaticBg) {
            getBitmap(bgFile)?.let { bgBmp ->
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (spec.staticBgOpacity * 255f).roundToInt().coerceIn(0, 255)
                }
                canvas.drawBitmap(bgBmp, null, RectF(0f, 0f, cw.toFloat(), ch.toFloat()), bgPaint)
            }
        }

        val needsSeparateOnionFg = hasStaticBg || spec.paperColor != "transparent"
        val fgOut = if (needsSeparateOnionFg) Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888) else null
        val fgCanvas = fgOut?.let(::Canvas)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dst = RectF(0f, 0f, cw.toFloat(), ch.toFloat())
        spec.layers.forEach { layer ->
            if (!layer.visible || layer.opacity <= 0.01f) return@forEach
            val lf = layerFile(context, spec.animDirId, frameId, layer.id)
            val bmp = getBitmap(lf) ?: return@forEach
            val alphaInt = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
            val bm = layer.blendMode.androidBlendMode
            paint.alpha = alphaInt
            paint.blendMode = bm
            FrameAnimEffects.drawLayerWithEffect(canvas, bmp, dst, paint, layer.effect)
            if (fgCanvas != null) {
                fgPaint.alpha = alphaInt
                fgPaint.blendMode = bm
                FrameAnimEffects.drawLayerWithEffect(fgCanvas, bmp, dst, fgPaint, layer.effect)
            }
        }
        if (spec.fxPreset != AnimFxPreset.NONE) {
            val frameIdx = spec.frames.indexOfFirst { it.id == frameId }.coerceAtLeast(0)
            val progress01 = (frameIdx + 0.5f) / spec.frames.size.coerceAtLeast(1).toFloat()
            FrameAnimEffects.drawFxOverlay(canvas, dst, spec.fxPreset, spec.fxIntensity, progress01)
        }
        saveBitmap(out, compositeFile(context, spec.animDirId, frameId))
        out.recycle()

        val fgDest = onionFile(context, spec.animDirId, frameId)
        if (fgOut != null) {
            saveBitmap(fgOut, fgDest)
            fgOut.recycle()
        } else if (fgDest.exists()) {
            runCatching { fgDest.delete() }
            invalidate(fgDest.absolutePath)
        }
    }

    fun rebuildAllComposites(context: Context, spec: FrameAnimSpec) {
        spec.frames.forEach { f -> rebuildComposite(context, spec, f.id) }
    }

    fun duplicateFrameFiles(context: Context, spec: FrameAnimSpec, srcFrameId: String, dstFrameId: String) {
        spec.layers.forEach { layer ->
            val src = layerFile(context, spec.animDirId, srcFrameId, layer.id)
            if (src.exists()) {
                val dst = layerFile(context, spec.animDirId, dstFrameId, layer.id)
                runCatching { src.copyTo(dst, overwrite = true) }
                invalidate(dst.absolutePath)
            }
        }
        val srcComp = compositeFile(context, spec.animDirId, srcFrameId)
        val dstComp = compositeFile(context, spec.animDirId, dstFrameId)
        if (srcComp.exists()) {
            runCatching { srcComp.copyTo(dstComp, overwrite = true) }
            invalidate(dstComp.absolutePath)
        }
        val srcFg = onionFile(context, spec.animDirId, srcFrameId)
        val dstFg = onionFile(context, spec.animDirId, dstFrameId)
        if (srcFg.exists()) {
            runCatching { srcFg.copyTo(dstFg, overwrite = true) }
            invalidate(dstFg.absolutePath)
        }
    }

    fun deleteFrameFiles(context: Context, spec: FrameAnimSpec, frameId: String) {
        spec.layers.forEach { layer ->
            val lf = layerFile(context, spec.animDirId, frameId, layer.id)
            if (lf.exists()) {
                runCatching { lf.delete() }
                invalidate(lf.absolutePath)
            }
        }
        val comp = compositeFile(context, spec.animDirId, frameId)
        if (comp.exists()) {
            runCatching { comp.delete() }
            invalidate(comp.absolutePath)
        }
        val fg = onionFile(context, spec.animDirId, frameId)
        if (fg.exists()) {
            runCatching { fg.delete() }
            invalidate(fg.absolutePath)
        }
    }

    fun shiftLayerBitmap(bmp: Bitmap, dx: Float, dy: Float) {
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
        val c = Canvas(bmp)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.drawBitmap(copy, dx, dy, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        if (!copy.isRecycled) copy.recycle()
    }

    /** Imports an image [uri] onto a specific layer file sized to ([targetW] x [targetH]). */
    fun importUriToLayer(
        context: Context,
        uri: Uri,
        dest: File,
        removeSolidBg: Boolean,
        targetW: Int = CANVAS_PX,
        targetH: Int = CANVAS_PX,
    ): Boolean {
        val ok = CharacterArtCache.importUriToPartPng(context, uri, dest, removeSolidBg)
        if (!ok || (targetW == CANVAS_PX && targetH == CANVAS_PX)) return ok
        val loaded = getBitmap(dest) ?: return ok
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val scale = min(targetW / loaded.width.toFloat(), targetH / loaded.height.toFloat())
        val dw = loaded.width * scale
        val dh = loaded.height * scale
        val left = (targetW - dw) * 0.5f
        val top = (targetH - dh) * 0.5f
        c.drawBitmap(loaded, null, RectF(left, top, left + dw, top + dh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        val saved = saveBitmap(out, dest)
        out.recycle()
        return saved
    }

    /** Decodes an image [uri] into a floating ARGB bitmap ready for Transform Box placement. */
    fun decodeUriForSelection(
        context: Context,
        uri: Uri,
        removeSolidBg: Boolean,
        targetW: Int,
        targetH: Int,
    ): Bitmap? {
        return runCatching {
            val tmpFile = File(context.cacheDir, "tmp_import_${System.currentTimeMillis()}.png")
            val ok = CharacterArtCache.importUriToPartPng(context, uri, tmpFile, removeSolidBg)
            if (!ok || !tmpFile.exists()) {
                runCatching { tmpFile.delete() }
                return null
            }
            val raw = BitmapFactory.decodeFile(tmpFile.absolutePath)
            runCatching { tmpFile.delete() }
            raw ?: return null
            // Tightly crop non-transparent pixels if possible, then fit within 82% of stage
            val rw = raw.width
            val rh = raw.height
            val row = IntArray(rw)
            var minX = rw; var minY = rh; var maxX = -1; var maxY = -1
            for (y in 0 until rh) {
                raw.getPixels(row, 0, rw, 0, y, rw, 1)
                for (x in 0 until rw) {
                    if ((row[x] ushr 24) > 8) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            val cropped = if (maxX >= minX && maxY >= minY) {
                val cw = (maxX - minX + 1).coerceAtLeast(1)
                val ch = (maxY - minY + 1).coerceAtLeast(1)
                Bitmap.createBitmap(raw, minX, minY, cw, ch).also {
                    if (it !== raw && !raw.isRecycled) raw.recycle()
                }
            } else {
                raw
            }
            val maxSideW = (targetW * 0.82f).coerceAtLeast(48f)
            val maxSideH = (targetH * 0.82f).coerceAtLeast(48f)
            val fitScale = min(maxSideW / cropped.width.toFloat(), maxSideH / cropped.height.toFloat()).coerceAtMost(1f)
            if (fitScale < 0.99f) {
                val nw = (cropped.width * fitScale).roundToInt().coerceAtLeast(16)
                val nh = (cropped.height * fitScale).roundToInt().coerceAtLeast(16)
                Bitmap.createScaledBitmap(cropped, nw, nh, true).also {
                    if (it !== cropped && !cropped.isRecycled) cropped.recycle()
                }
            } else {
                cropped
            }
        }.getOrNull()
    }

    /** Imports an image [uri] as a center-cropped Static Background sized to ([targetW] x [targetH]). */
    fun importUriToStaticBg(
        context: Context,
        uri: Uri,
        dest: File,
        targetW: Int,
        targetH: Int,
    ): Boolean {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1024) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return false
            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val scale = max(targetW / raw.width.toFloat(), targetH / raw.height.toFloat())
            val dw = raw.width * scale
            val dh = raw.height * scale
            val left = (targetW - dw) * 0.5f
            val top = (targetH - dh) * 0.5f
            c.drawBitmap(raw, null, RectF(left, top, left + dw, top + dh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            if (!raw.isRecycled) raw.recycle()
            val saved = saveBitmap(out, dest)
            out.recycle()
            saved
        }.getOrDefault(false)
    }

    /** Context-free aspect-preserving renderer used by CharacterRig in Compositor, GpuPreviewEngine, thumbnails, and timeline. */
    fun drawFrameAnimation(
        canvas: Canvas,
        spec: FrameAnimSpec,
        w: Float,
        h: Float,
        localSec: Double,
        flipX: Boolean = false,
        alphaScale: Float = 1f,
        tintColor: Int? = null,
    ) {
        if (spec.frames.isEmpty()) return
        val idx = spec.frameIndexAtTime(localSec)
        val frame = spec.frames[idx]
        val compFile = compositeFile(spec, frame.id) ?: return
        val bmp = getBitmap(compFile) ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (255f * alphaScale).roundToInt().coerceIn(0, 255)
            if (tintColor != null) {
                val r = Color.red(tintColor).toFloat()
                val g = Color.green(tintColor).toFloat()
                val b = Color.blue(tintColor).toFloat()
                colorFilter = ColorMatrixColorFilter(
                    ColorMatrix(
                        floatArrayOf(
                            0f, 0f, 0f, 0f, r,
                            0f, 0f, 0f, 0f, g,
                            0f, 0f, 0f, 0f, b,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    ),
                )
            }
        }
        val bw = bmp.width.toFloat().coerceAtLeast(1f)
        val bh = bmp.height.toFloat().coerceAtLeast(1f)
        val scale = min(w / bw, h / bh)
        val dw = bw * scale
        val dh = bh * scale
        val left = (w - dw) * 0.5f
        val top = (h - dh) * 0.5f
        val cam = spec.evaluateCamera(localSec)
        canvas.save()
        canvas.clipRect(left, top, left + dw, top + dh)
        if (cam.scale != 1f || cam.panXFrac != 0f || cam.panYFrac != 0f) {
            canvas.translate(cam.panXFrac * dw, cam.panYFrac * dh)
            canvas.scale(cam.scale, cam.scale, w * 0.5f, h * 0.5f)
        }
        if (flipX) {
            canvas.scale(-1f, 1f, w * 0.5f, h * 0.5f)
        }
        canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
        canvas.restore()
    }

    /** Copies an imported audio [uri] safely into the animation folder and returns (absolutePath, displayTitle). */
    fun importAudioToAnimDir(context: Context, uri: Uri, animDirId: String): Pair<String, String>? {
        return runCatching {
            val mime = context.contentResolver.getType(uri).orEmpty()
            val ext = when {
                mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "m4a"
                mime.contains("wav") -> "wav"
                mime.contains("ogg") -> "ogg"
                else -> "mp3"
            }
            val title = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Audio Track"

            val dir = animDir(context, animDirId)
            dir.listFiles()?.filter { it.name.startsWith("audio_track") }?.forEach { runCatching { it.delete() } }
            val dest = File(dir, "audio_track_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output, 16_384) }
            } ?: return null
            if (!dest.exists() || dest.length() < 64L) return null
            dest.absolutePath to title
        }.getOrNull()
    }

    fun removeAudioFromAnimDir(context: Context, animDirId: String) {
        val dir = animDir(context, animDirId)
        dir.listFiles()?.filter { it.name.startsWith("audio_track") }?.forEach { runCatching { it.delete() } }
    }

    /** Extracts lightweight normalized RMS waveform bars for the animation timeline strip. */
    fun computeWaveformPeaks(path: String, bars: Int = 64): FloatArray {
        if (path.isBlank() || !File(path).exists()) return FloatArray(0)
        return runCatching {
            val (rms, _) = MediaAnalyzer.decodeAudioMono(path, 0L, 120_000_000L, targetSampleRate = 30)
            if (rms.isEmpty()) return@runCatching FloatArray(0)
            val maxPeak = rms.maxOrNull()?.coerceAtLeast(0.02f) ?: 1f
            FloatArray(bars) { b ->
                val start = (b * rms.size) / bars
                val end = (((b + 1) * rms.size) / bars).coerceAtLeast(start + 1).coerceAtMost(rms.size)
                var peak = 0f
                for (i in start until end) if (rms[i] > peak) peak = rms[i]
                (peak / maxPeak).coerceIn(0.08f, 1f)
            }
        }.getOrDefault(FloatArray(0))
    }
}

/** Persistent user-saved character color swatches stored in SharedPreferences. */
object AnimPaletteManager {
    private const val PREF_NAME = "capcraft_anim_palette"
    private const val KEY_SWATCHES = "saved_argb_csv"
    private const val MAX_SWATCHES = 18

    fun loadSavedColors(context: Context): List<Int> {
        val raw = context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SWATCHES, "")
            .orEmpty()
        return parseCsv(raw)
    }

    fun addSavedColor(context: Context, argb: Int): List<Int> {
        val opaque = argb or (0xFF shl 24)
        val next = loadSavedColors(context).filter { it != opaque }.toMutableList()
        next.add(0, opaque)
        while (next.size > MAX_SWATCHES) next.removeAt(next.lastIndex)
        saveCsv(context, next)
        return next
    }

    fun removeSavedColor(context: Context, argb: Int): List<Int> {
        val opaque = argb or (0xFF shl 24)
        val next = loadSavedColors(context).filter { it != opaque }
        saveCsv(context, next)
        return next
    }

    fun parseCsv(raw: String): List<Int> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',')
            .mapNotNull { it.trim().toLongOrNull()?.toInt() }
            .distinct()
            .take(MAX_SWATCHES)
    }

    fun encodeCsv(colors: List<Int>): String =
        colors.take(MAX_SWATCHES).joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() }

    private fun saveCsv(context: Context, list: List<Int>) {
        context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SWATCHES, encodeCsv(list))
            .apply()
    }
}
