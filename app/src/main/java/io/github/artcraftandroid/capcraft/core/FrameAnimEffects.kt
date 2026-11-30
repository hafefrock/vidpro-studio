package io.github.artcraftandroid.capcraft.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class AnimLayerEffect(
    val id: String,
    val label: String,
) {
    NONE("none", "Polos"),
    SHADOW("shadow", "Bayangan"),
    GLOW("glow", "Cahaya");

    companion object {
        fun fromId(id: String?): AnimLayerEffect =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

enum class AnimFxPreset(
    val id: String,
    val label: String,
    val shortLabel: String,
) {
    NONE("none", "Tanpa FX", "Off"),
    SPEEDLINES("speedlines", "Speedlines Anime", "Speed"),
    RAIN("rain", "Hujan Deras", "Hujan"),
    SNOW("snow", "Salju Lembut", "Salju"),
    SPARKLE("sparkle", "Kilau Bintang", "Kilau");

    companion object {
        fun fromId(id: String?): AnimFxPreset =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

/**
 * Lightweight, allocation-free 2D Layer Effects (Drop Shadow / Outer Glow)
 * and Procedural Animated FX Overlays (Speedlines, Rain, Snow, Sparkle).
 */
object FrameAnimEffects {
    private val shadowFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
    private val glowFilter = PorterDuffColorFilter(Color.rgb(92, 238, 255), PorterDuff.Mode.SRC_IN)
    private val effectPaintTL = ThreadLocal.withInitial {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }

    fun drawLayerWithEffect(
        canvas: Canvas,
        bmp: Bitmap,
        dstRect: RectF,
        layerPaint: Paint,
        effect: AnimLayerEffect,
    ) {
        val baseAlpha = layerPaint.alpha
        if (effect != AnimLayerEffect.NONE && baseAlpha > 4) {
            val effectPaint = effectPaintTL.get()!!
            val unit = min(dstRect.width(), dstRect.height()).coerceAtLeast(32f)
            when (effect) {
                AnimLayerEffect.SHADOW -> {
                    effectPaint.blendMode = BlendMode.SRC_OVER
                    effectPaint.colorFilter = shadowFilter
                    val dx1 = unit * 0.018f
                    val dy1 = unit * 0.024f
                    effectPaint.alpha = (baseAlpha * 0.42f).roundToInt().coerceIn(0, 255)
                    canvas.save()
                    canvas.translate(dx1, dy1)
                    canvas.drawBitmap(bmp, null, dstRect, effectPaint)
                    canvas.restore()

                    val dx2 = unit * 0.032f
                    val dy2 = unit * 0.040f
                    effectPaint.alpha = (baseAlpha * 0.22f).roundToInt().coerceIn(0, 255)
                    canvas.save()
                    canvas.translate(dx2, dy2)
                    canvas.drawBitmap(bmp, null, dstRect, effectPaint)
                    canvas.restore()
                }
                AnimLayerEffect.GLOW -> {
                    effectPaint.blendMode = BlendMode.PLUS
                    effectPaint.colorFilter = glowFilter
                    val spread = unit * 0.016f
                    effectPaint.alpha = (baseAlpha * 0.34f).roundToInt().coerceIn(0, 255)
                    val offsets = arrayOf(
                        -spread to 0f,
                        spread to 0f,
                        0f to -spread,
                        0f to spread,
                    )
                    for ((ox, oy) in offsets) {
                        canvas.save()
                        canvas.translate(ox, oy)
                        canvas.drawBitmap(bmp, null, dstRect, effectPaint)
                        canvas.restore()
                    }
                    effectPaint.blendMode = BlendMode.SRC_OVER
                }
                AnimLayerEffect.NONE -> Unit
            }
        }
        canvas.drawBitmap(bmp, null, dstRect, layerPaint)
    }

    /**
     * Draws deterministic looping FX overlays inside [rect] for the normalized loop phase [progress01] (0..1).
     */
    fun drawFxOverlay(
        canvas: Canvas,
        rect: RectF,
        preset: AnimFxPreset,
        intensity: Float,
        progress01: Float,
    ) {
        if (preset == AnimFxPreset.NONE) return
        val inten = intensity.coerceIn(0.15f, 1.0f)
        val p = ((progress01 % 1f) + 1f) % 1f
        val rw = rect.width()
        val rh = rect.height()
        val cx = rect.centerX()
        val cy = rect.centerY()
        val unit = min(rw, rh)

        canvas.save()
        canvas.clipRect(rect)

        when (preset) {
            AnimFxPreset.SPEEDLINES -> {
                val count = (26 + (inten * 26).roundToInt()).coerceIn(20, 56)
                val step = (p * 12f).toInt()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                }
                val outerR = max(rw, rh) * 0.78f
                for (i in 0 until count) {
                    val hash = ((i * 73 + step * 37) % 100) / 100f
                    val angle = (i.toFloat() / count.toFloat()) * (PI.toFloat() * 2f) + (hash - 0.5f) * 0.07f
                    val innerFrac = 0.28f + hash * 0.17f - inten * 0.08f
                    val innerR = unit * innerFrac.coerceAtLeast(0.18f)
                    val sx = cx + cos(angle) * innerR
                    val sy = cy + sin(angle) * innerR
                    val ex = cx + cos(angle) * outerR
                    val ey = cy + sin(angle) * outerR
                    paint.color = if (i % 4 == 0) Color.rgb(165, 245, 255) else Color.WHITE
                    paint.alpha = (75 + hash * 125 * inten).roundToInt().coerceIn(40, 220)
                    paint.strokeWidth = max(1.5f, unit * (0.004f + hash * 0.007f * inten))
                    canvas.drawLine(sx, sy, ex, ey, paint)
                }
            }
            AnimFxPreset.RAIN -> {
                val count = (28 + (inten * 34).roundToInt()).coerceIn(20, 68)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    color = Color.rgb(192, 236, 255)
                }
                val streakLen = unit * (0.075f + 0.06f * inten)
                val dx = -streakLen * 0.24f
                val dy = streakLen
                for (i in 0 until count) {
                    val xSeed = ((i * 197 + 31) % 997) / 997f
                    val ySeed = ((i * 313 + 79) % 991) / 991f
                    val speedMul = 1 + (i % 2)
                    val yFrac = ((ySeed + p * speedMul) % 1f)
                    val xFrac = ((xSeed - p * 0.12f * speedMul) % 1f + 1f) % 1f
                    val sx = rect.left + xFrac * rw
                    val sy = rect.top - streakLen * 0.5f + yFrac * (rh + streakLen)
                    paint.alpha = (85 + (i % 3) * 45 * inten).roundToInt().coerceIn(50, 210)
                    paint.strokeWidth = max(1.4f, unit * (0.0038f + (i % 2) * 0.002f))
                    canvas.drawLine(sx, sy, sx + dx, sy + dy, paint)
                }
            }
            AnimFxPreset.SNOW -> {
                val count = (22 + (inten * 28).roundToInt()).coerceIn(16, 54)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.WHITE
                }
                for (i in 0 until count) {
                    val xSeed = ((i * 149 + 17) % 997) / 997f
                    val ySeed = ((i * 277 + 53) % 991) / 991f
                    val yFrac = (ySeed + p) % 1f
                    val sway = sin((p * 2f * PI + i).toDouble()).toFloat() * unit * 0.03f
                    val px = rect.left + xSeed * rw + sway
                    val py = rect.top + yFrac * rh
                    val rad = unit * (0.006f + (i % 4) * 0.0035f) * (0.75f + 0.4f * inten)
                    paint.alpha = (115 + (i % 3) * 42).coerceIn(90, 235)
                    canvas.drawCircle(px, py, rad, paint)
                }
            }
            AnimFxPreset.SPARKLE -> {
                val count = (10 + (inten * 14).roundToInt()).coerceIn(8, 26)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                val starPath = Path()
                for (i in 0 until count) {
                    val xSeed = 0.08f + (((i * 211 + 43) % 840) / 1000f)
                    val ySeed = 0.08f + (((i * 359 + 89) % 840) / 1000f)
                    val pulse = 0.25f + 0.75f * kotlin.math.abs(sin((p * PI * 2.0 + i * 0.9)).toFloat())
                    val px = rect.left + xSeed * rw
                    val py = rect.top + ySeed * rh
                    val r = unit * (0.022f + (i % 3) * 0.011f) * pulse * (0.65f + 0.45f * inten)
                    val inner = r * 0.24f
                    paint.color = if (i % 2 == 0) Color.rgb(255, 238, 130) else Color.rgb(160, 245, 255)
                    paint.alpha = (110 + 135 * pulse).roundToInt().coerceIn(70, 245)
                    starPath.reset()
                    starPath.moveTo(px, py - r)
                    starPath.lineTo(px + inner, py - inner)
                    starPath.lineTo(px + r, py)
                    starPath.lineTo(px + inner, py + inner)
                    starPath.lineTo(px, py + r)
                    starPath.lineTo(px - inner, py + inner)
                    starPath.lineTo(px - r, py)
                    starPath.lineTo(px - inner, py - inner)
                    starPath.close()
                    canvas.drawPath(starPath, paint)
                }
            }
            AnimFxPreset.NONE -> Unit
        }
        canvas.restore()
    }
}

/**
 * Rotoscoping Reference Importer: extracts up to [targetFrames] frames from a user-selected
 * video clip (`MediaMetadataRetriever`) or animated GIF (`Movie` / fallback image) onto disk.
 */
object FrameAnimRoto {
    fun importReferenceMedia(
        context: Context,
        uri: Uri,
        spec: FrameAnimSpec,
        targetFrames: Int,
    ): Int {
        val countGoal = targetFrames.coerceIn(4, 24)
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val cw = spec.canvasW
        val ch = spec.canvasH
        FrameAnimEngine.clearRotoFrames(context, spec.animDirId)

        if (mime.contains("gif") || uri.toString().lowercase().endsWith(".gif")) {
            return importGifFrames(context, uri, spec.animDirId, cw, ch, countGoal)
        }
        val videoCount = importVideoFrames(context, uri, spec.animDirId, cw, ch, countGoal)
        if (videoCount > 0) return videoCount
        return importGifFrames(context, uri, spec.animDirId, cw, ch, countGoal)
    }

    private fun saveFittedJpeg(src: Bitmap, dest: File, cw: Int, ch: Int): Boolean {
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(20, 24, 34))
        val sc = min(cw / src.width.toFloat().coerceAtLeast(1f), ch / src.height.toFloat().coerceAtLeast(1f))
        val dw = src.width * sc
        val dh = src.height * sc
        val l = (cw - dw) * 0.5f
        val t = (ch - dh) * 0.5f
        c.drawBitmap(src, null, RectF(l, t, l + dw, t + dh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        val ok = runCatching {
            dest.parentFile?.mkdirs()
            FileOutputStream(dest).use { fos -> out.compress(Bitmap.CompressFormat.JPEG, 86, fos) }
            FrameAnimEngine.invalidate(dest.absolutePath)
            true
        }.getOrDefault(false)
        out.recycle()
        return ok
    }

    private fun importVideoFrames(
        context: Context,
        uri: Uri,
        animDirId: String,
        cw: Int,
        ch: Int,
        targetCount: Int,
    ): Int {
        val mmr = MediaMetadataRetriever()
        var saved = 0
        try {
            mmr.setDataSource(context, uri)
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(200L) ?: 2_000L
            // Sample up to ~6 seconds so action clips match loop speed nicely
            val usableDurUs = min(durMs, 6_000L) * 1_000L
            for (i in 0 until targetCount) {
                val frac = if (targetCount <= 1) 0.0 else i.toDouble() / (targetCount - 1).toDouble()
                val timeUs = (frac * usableDurUs).toLong().coerceAtLeast(0L)
                val frameBmp = mmr.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, cw, ch)
                    ?: mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frameBmp != null) {
                    val dest = FrameAnimEngine.rotoFrameFile(context, animDirId, saved)
                    if (saveFittedJpeg(frameBmp, dest, cw, ch)) saved++
                    if (!frameBmp.isRecycled) frameBmp.recycle()
                }
            }
        } catch (_: Throwable) {
            return saved
        } finally {
            runCatching { mmr.release() }
        }
        return saved
    }

    @Suppress("DEPRECATION")
    private fun importGifFrames(
        context: Context,
        uri: Uri,
        animDirId: String,
        cw: Int,
        ch: Int,
        targetCount: Int,
    ): Int {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching 0
            val movie = Movie.decodeByteArray(bytes, 0, bytes.size)
            if (movie != null && movie.duration() > 0 && movie.width() > 0 && movie.height() > 0) {
                val mw = movie.width()
                val mh = movie.height()
                val raw = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
                val rawCanvas = Canvas(raw)
                val dur = movie.duration().coerceAtLeast(100)
                var saved = 0
                for (i in 0 until targetCount) {
                    rawCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    val ts = ((i.toFloat() / targetCount.toFloat()) * dur).roundToInt().coerceIn(0, dur)
                    movie.setTime(ts)
                    movie.draw(rawCanvas, 0f, 0f)
                    val dest = FrameAnimEngine.rotoFrameFile(context, animDirId, saved)
                    if (saveFittedJpeg(raw, dest, cw, ch)) saved++
                }
                if (!raw.isRecycled) raw.recycle()
                return@runCatching saved
            }
            val single = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching 0
            val ok = saveFittedJpeg(single, FrameAnimEngine.rotoFrameFile(context, animDirId, 0), cw, ch)
            if (!single.isRecycled) single.recycle()
            if (ok) 1 else 0
        }.getOrDefault(0)
    }
}

/**
 * Converts an animated Puppet/Bone [CharacterSpec] into editable Frame-by-Frame raster layers
 * so users can paint smear frames, FX, or hand-drawn adjustments over any rig animation.
 */
object FrameAnimRigBaker {
    fun bakeRigToFrameAnim(
        context: Context,
        rigSpec: CharacterSpec,
        frameCount: Int = 12,
        fps: Int = 12,
    ): CharacterSpec {
        val count = frameCount.coerceIn(4, 24)
        val safeFps = fps.coerceIn(6, 24)
        val animDirId = "fa-${UUID.randomUUID().toString().take(8)}"
        val animDir = FrameAnimEngine.animDir(context, animDirId)
        val canvasSize = FrameAnimEngine.CANVAS_PX
        val dur = rigSpec.loopDurationSec.coerceIn(0.6f, 12f)
        val layerId = "l1"

        val frames = List(count) { AnimFrameSpec(id = "f-${UUID.randomUUID().toString().take(6)}", holdFrames = 1) }
        val bmp = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        frames.forEachIndexed { idx, frame ->
            canvas.drawColor(0, PorterDuff.Mode.CLEAR)
            val tSec = (idx.toDouble() / count.toDouble()) * dur.toDouble()
            CharacterRig.drawCharacter(
                canvas = canvas,
                spec = rigSpec.copy(mode = "rig", frameAnim = null),
                w = canvasSize.toFloat(),
                h = canvasSize.toFloat(),
                timeSec = tSec,
                showRig = false,
            )
            val dest = FrameAnimEngine.layerFile(context, animDirId, frame.id, layerId)
            FrameAnimEngine.saveBitmap(bmp, dest)
        }
        if (!bmp.isRecycled) bmp.recycle()

        var copiedAudioPath = ""
        var copiedAudioTitle = ""
        if (rigSpec.hasRigAudio) {
            val srcAudio = File(rigSpec.rigAudioPath)
            val ext = srcAudio.extension.ifBlank { "mp3" }
            val dstAudio = File(animDir, "audio_track_${System.currentTimeMillis()}.$ext")
            runCatching {
                srcAudio.copyTo(dstAudio, overwrite = true)
                copiedAudioPath = dstAudio.absolutePath
                copiedAudioTitle = rigSpec.rigAudioTitle
            }
        }

        val frameAnimSpec = FrameAnimSpec(
            animDirId = animDirId,
            animDirPath = animDir.absolutePath,
            ratioId = AnimCanvasRatio.SQUARE.id,
            fps = safeFps,
            paperColor = "transparent",
            audioPath = copiedAudioPath,
            audioTitle = copiedAudioTitle,
            layers = listOf(AnimLayerSpec(id = layerId, name = "Puppet Bake")),
            frames = frames,
        )
        FrameAnimEngine.rebuildAllComposites(context, frameAnimSpec)

        return CharacterSpec(
            id = "char-${UUID.randomUUID().toString().take(8)}",
            name = "${rigSpec.name} Frame".take(26),
            mode = "frame_anim",
            frameAnim = frameAnimSpec,
            appearance = CharacterAppearance(archetype = "custom", faceOverlayMode = "none"),
        )
    }
}
