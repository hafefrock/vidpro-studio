package io.github.artcraftandroid.capcraft.core

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.LruCache
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

/**
 * Software frame compositor and scene geometry evaluator for CapCraft timelines.
 */
internal object Compositor {
    private val typefaceCache = HashMap<String, Typeface>()
    private val bgBlurCache = LruCache<String, Bitmap>(4)

    fun trimMemory() {
        bgBlurCache.evictAll()
    }

    fun renderFrame(
        doc: JSONObject,
        projectPath: String,
        atUs: Long,
        outW: Int,
        outH: Int,
        motion: Motion,
        overridePkgId: String? = null,
    ): Picture {
        val out = renderFrameToBitmap(
            doc = doc,
            projectPath = projectPath,
            atUs = atUs,
            outW = outW,
            outH = outH,
            motion = motion,
            overridePkgId = overridePkgId,
            reusable = null,
            allowProxy = false,
        )
        val pic = MediaAnalyzer.bitmapToPicture(out)
        out.recycle()
        return pic
    }

    fun renderFrameToBitmap(
        doc: JSONObject,
        projectPath: String,
        atUs: Long,
        outW: Int,
        outH: Int,
        motion: Motion,
        overridePkgId: String? = null,
        reusable: Bitmap? = null,
        allowProxy: Boolean = true,
    ): Bitmap {
        val w = outW.coerceAtLeast(2)
        val h = outH.coerceAtLeast(2)
        val out = if (reusable != null && !reusable.isRecycled && reusable.isMutable && reusable.width == w && reusable.height == h) {
            reusable
        } else {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(out)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val isScrub = motion == Motion.SCRUBBING
        val isPlaying = motion == Motion.PLAYING

        val tracks = doc.optJSONArray("tracks") ?: JSONArray()
        val mainRow = findTrackByKind(tracks, "main")
        val mainClips = mainRow?.optJSONArray("clips") ?: JSONArray()
        val mainVisible = mainRow?.optBoolean("visible", true) != false

        // 1. Draw canvas background (or active main clip's custom background override)
        val activeMainIdx = findActiveMainIndex(mainClips, atUs)
        val activeMain = if (activeMainIdx >= 0) mainClips.optJSONObject(activeMainIdx) else null
        val bgSpec = activeMain?.optJSONObject("background") ?: doc.optJSONObject("background")
        drawBackground(canvas, w, h, bgSpec, activeMain, projectPath, atUs, allowProxy)

        // 2. Render active MAIN clip (+ transitionIn from previous clip if within overlap window)
        val globalEffects = collectActiveLayers(tracks, atUs)
        val bodyExtra = doc.optJSONObject("extra")?.optJSONObject("capcraftBody")
        if (mainVisible && activeMain != null) {
            val startUs = activeMain.optLong("startUs", 0L)
            val trans = activeMain.optJSONObject("transitionIn")
            val transId = trans?.optString("id").orEmpty()
            val transUs = ((trans?.optDouble("duration", 0.0) ?: 0.0) * 1_000_000.0).roundToLong()
            val prevClip = if (activeMainIdx > 0) mainClips.optJSONObject(activeMainIdx - 1) else null

            val renderedMain = renderVisualClipToFrame(
                activeMain, projectPath, atUs, w, h, isScrub, isPlaying, globalEffects,
                isMainClip = true, overridePkgId = overridePkgId,
                bodyKind = bodyExtra?.optJSONObject(activeMain.optString("id"))?.optString("kind").orEmpty(),
                allowProxy = allowProxy,
            )

            if (renderedMain != null) {
                if (prevClip != null && transId.isNotEmpty() && transUs > 0L && atUs < startUs + transUs) {
                    val t = ((atUs - startUs).toDouble() / transUs.toDouble()).toFloat().coerceIn(0f, 1f)
                    val prevAt = (prevClip.optLong("startUs", 0L) + prevClip.optLong("durationUs", 0L) - 34_000L).coerceAtLeast(0L)
                    val prevBmp = renderVisualClipToFrame(
                        prevClip, projectPath, prevAt, w, h, true, false, globalEffects,
                        isMainClip = true, overridePkgId = overridePkgId,
                        bodyKind = bodyExtra?.optJSONObject(prevClip.optString("id"))?.optString("kind").orEmpty(),
                        allowProxy = allowProxy,
                    )
                    if (prevBmp != null) {
                        drawTransition(canvas, prevBmp, renderedMain, transId, t, w.toFloat(), h.toFloat())
                        prevBmp.recycle()
                    } else {
                        canvas.drawBitmap(renderedMain, 0f, 0f, null)
                    }
                } else {
                    canvas.drawBitmap(renderedMain, 0f, 0f, null)
                }
                renderedMain.recycle()
            }
        } else if (!overridePkgId.isNullOrEmpty()) {
            // Apply preview filter onto blank/background if no main clip
            val pkgBmp = VisualEffects.applySingleEffect(out, overridePkgId, JSONObject(), atUs / 1e6, 3.0, true)
            if (pkgBmp !== out) {
                canvas.drawBitmap(pkgBmp, 0f, 0f, null)
                pkgBmp.recycle()
            }
        }

        // 3. Render OVERLAY and TEXT rows in order (index 0 at back, higher index in front)
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            val kind = row.optString("kind")
            if (kind != "overlay" && kind != "text") continue
            if (!row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val clip = clips.optJSONObject(ci) ?: continue
                val startUs = clip.optLong("startUs", 0L)
                val durUs = clip.optLong("durationUs", 0L)
                if (atUs < startUs || atUs >= startUs + durUs) continue
                drawNonMainClip(
                    canvas, clip, projectPath, atUs, w, h, isScrub, isPlaying, globalEffects, overridePkgId,
                    bodyKind = bodyExtra?.optJSONObject(clip.optString("id"))?.optString("kind").orEmpty(),
                    allowProxy = allowProxy,
                )
            }
        }

        // 4. Apply any global EFFECT / FILTER adjustment layers targeting the whole composition
        val globalPostEffects = globalEffects.filter { it.first.optBoolean("allVideos", false) }
        if (globalPostEffects.isNotEmpty()) {
            var composed = out
            for ((_, layerClip) in globalPostEffects) {
                val lStart = layerClip.optLong("startUs", 0L)
                val lDur = layerClip.optLong("durationUs", 1L).coerceAtLeast(1L)
                val localT = (atUs - lStart) / 1e6
                val next = VisualEffects.applyChain(
                    composed,
                    layerClip.optJSONArray("videoEffects"),
                    localT,
                    lDur / 1e6,
                    isScrub,
                )
                if (next !== composed) {
                    if (composed !== out) composed.recycle()
                    composed = next
                }
            }
            if (composed !== out) {
                canvas.drawBitmap(composed, 0f, 0f, null)
                composed.recycle()
            }
        }

        return out
    }

    internal fun findTrackByKind(tracks: JSONArray, kind: String): JSONObject? {
        for (i in 0 until tracks.length()) {
            val t = tracks.optJSONObject(i) ?: continue
            if (t.optString("kind") == kind) return t
        }
        return null
    }

    internal fun findActiveMainIndex(clips: JSONArray, atUs: Long): Int {
        for (i in 0 until clips.length()) {
            val c = clips.optJSONObject(i) ?: continue
            val s = c.optLong("startUs", 0L)
            val d = c.optLong("durationUs", 0L)
            if (atUs >= s && atUs < s + d) return i
        }
        return if (clips.length() > 0 && atUs >= 0) {
            var lastIdx = -1
            var maxEnd = -1L
            for (i in 0 until clips.length()) {
                val c = clips.optJSONObject(i) ?: continue
                val end = c.optLong("startUs", 0L) + c.optLong("durationUs", 0L)
                if (end >= maxEnd) {
                    maxEnd = end
                    lastIdx = i
                }
            }
            if (atUs >= maxEnd - 50_000L) lastIdx else -1
        } else {
            -1
        }
    }

    internal fun collectActiveLayers(tracks: JSONArray, atUs: Long): List<Pair<JSONObject, JSONObject>> {
        val list = ArrayList<Pair<JSONObject, JSONObject>>()
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            val kind = row.optString("kind")
            if ((kind != "effect" && kind != "filter") || !row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val clip = clips.optJSONObject(ci) ?: continue
                val s = clip.optLong("startUs", 0L)
                val d = clip.optLong("durationUs", 0L)
                if (atUs >= s && atUs < s + d) {
                    list.add(row to clip)
                }
            }
        }
        return list
    }

    internal fun renderNonMainOverlaysBitmap(
        doc: JSONObject,
        projectPath: String,
        atUs: Long,
        outW: Int,
        outH: Int,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
        reusable: Bitmap? = null,
    ): Bitmap {
        val w = outW.coerceAtLeast(2)
        val h = outH.coerceAtLeast(2)
        val out = if (reusable != null && !reusable.isRecycled && reusable.isMutable && reusable.width == w && reusable.height == h) {
            reusable
        } else {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(out)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val tracks = doc.optJSONArray("tracks") ?: JSONArray()
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            val kind = row.optString("kind")
            if (kind != "overlay" && kind != "text") continue
            if (!row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val clip = clips.optJSONObject(ci) ?: continue
                val startUs = clip.optLong("startUs", 0L)
                val durUs = clip.optLong("durationUs", 0L)
                if (atUs < startUs || atUs >= startUs + durUs) continue
                drawNonMainClip(canvas, clip, projectPath, atUs, w, h, isScrub = false, isPlaying = true, globalEffects = globalEffects, overridePkgId = null, allowProxy = true)
            }
        }
        return out
    }

    internal fun drawBackground(
        canvas: Canvas,
        w: Int,
        h: Int,
        bgSpec: JSONObject?,
        activeMain: JSONObject?,
        projectPath: String,
        atUs: Long,
        allowProxy: Boolean = true,
    ) {
        val kind = bgSpec?.optString("kind").orEmpty()
        when (kind) {
            "color" -> {
                val hex = bgSpec?.optString("color", "#000000") ?: "#000000"
                val color = runCatching { Color.parseColor(hex) }.getOrDefault(Color.BLACK)
                canvas.drawColor(color)
            }
            "image" -> {
                val path = resolveMediaPath(projectPath, bgSpec?.optString("path").orEmpty())
                val bmp = if (path.isNotEmpty()) MediaAnalyzer.decodeSourceBitmap(path, 0L, max(w, h), false) else null
                if (bmp != null) {
                    drawCoverBitmap(canvas, bmp, w.toFloat(), h.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
                } else {
                    canvas.drawColor(Color.BLACK)
                }
            }
            "blur" -> {
                val mainPath = activeMain?.let { resolveMediaPath(projectPath, it.optString("path"), allowProxy) }.orEmpty()
                val srcAt = if (activeMain != null) mapClipSourceUs(activeMain, atUs) else 0L
                val raw = if (mainPath.isNotEmpty()) MediaAnalyzer.decodeSourceBitmap(mainPath, srcAt, 160, false) else null
                if (raw != null) {
                    val amount = (bgSpec?.optDouble("blur", 50.0) ?: 50.0).toFloat()
                    val tinyW = (24 - (amount / 100f * 16f)).roundToInt().coerceIn(4, 32)
                    val tinyH = (tinyW * h / w.coerceAtLeast(1)).coerceIn(4, 64)
                    val tiny = Bitmap.createScaledBitmap(raw, tinyW, tinyH, true)
                    drawCoverBitmap(canvas, tiny, w.toFloat(), h.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
                    tiny.recycle()
                } else {
                    canvas.drawColor(Color.BLACK)
                }
            }
            else -> canvas.drawColor(Color.BLACK)
        }
    }

    private fun drawCoverBitmap(canvas: Canvas, bmp: Bitmap, w: Float, h: Float, paint: Paint) {
        val scale = max(w / bmp.width.coerceAtLeast(1), h / bmp.height.coerceAtLeast(1))
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = (w - dw) / 2f
        val dy = (h - dh) / 2f
        canvas.drawBitmap(bmp, null, RectF(dx, dy, dx + dw, dy + dh), paint)
    }

    private fun renderVisualClipToFrame(
        clip: JSONObject,
        projectPath: String,
        atUs: Long,
        frameW: Int,
        frameH: Int,
        isScrub: Boolean,
        isPlaying: Boolean,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
        isMainClip: Boolean,
        overridePkgId: String?,
        bodyKind: String = "",
        allowProxy: Boolean = true,
    ): Bitmap? {
        val tNorm = normalizedClipTime(clip, atUs)
        val durSec = clip.optLong("durationUs", 1L).coerceAtLeast(1L) / 1e6
        val localSec = tNorm * durSec
        val isCharacter = clip.optString("kind") == "character"

        val raw = if (isCharacter) {
            CharacterRig.renderClipBitmap(clip, frameW, frameH, localSec)
        } else {
            val path = resolveMediaPath(projectPath, clip.optString("path"), allowProxy)
            val srcUs = mapClipSourceUs(clip, atUs)
            MediaAnalyzer.decodeSourceBitmap(
                path,
                srcUs,
                targetMaxSide = if (isScrub) max(frameW, frameH) / 2 else max(frameW, frameH),
                exactSync = !isScrub,
                sequentialPlay = isPlaying,
            ) ?: return null
        }

        val cropped = if (isCharacter) raw else applyCropIfNeeded(raw, clip.optJSONObject("crop"))

        var fxBmp = cropped
        val chain = clip.optJSONArray("videoEffects")
        val combinedChain = JSONArray()
        if (chain != null) {
            for (i in 0 until chain.length()) combinedChain.put(chain.getJSONObject(i))
        }
        // Apply non-allVideos global layers to main clip, or picker override
        if (isMainClip) {
            for ((row, lClip) in globalEffects) {
                if (!row.optBoolean("allVideos", false)) {
                    lClip.optJSONArray("videoEffects")?.let { lc ->
                        for (i in 0 until lc.length()) combinedChain.put(lc.getJSONObject(i))
                    }
                }
            }
        }
        if (!overridePkgId.isNullOrEmpty() && isMainClip) {
            combinedChain.put(JSONObject().put("id", overridePkgId).put("params", JSONObject()))
        }
        fxBmp = VisualEffects.applyChain(fxBmp, combinedChain, localSec, durSec, isScrub)
        if (bodyKind.isNotEmpty()) {
            val bodyBmp = VisualEffects.applyBodyEffect(fxBmp, bodyKind, localSec, isScrub)
            if (bodyBmp !== fxBmp) {
                if (fxBmp !== cropped && fxBmp !== raw) fxBmp.recycle()
                fxBmp = bodyBmp
            }
        }
        fxBmp = applyCutoutMaskIfPresent(fxBmp, clip)

        // Compose onto frame-sized transparent bitmap with transform, animation, opacity, blend
        val out = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val (cx, cy, drawnW, drawnH, rot, opacity) = evaluateClipGeometry(
            clip,
            fxBmp.width.toDouble(),
            fxBmp.height.toDouble(),
            frameW.toDouble(),
            frameH.toDouble(),
            tNorm,
            isText = isCharacter,
        )

        val flipH = clip.optBoolean("flipH", false)
        val flipV = clip.optBoolean("flipV", false)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (opacity * 255.0).roundToInt().coerceIn(0, 255)
        }

        canvas.save()
        canvas.translate(cx.toFloat(), cy.toFloat())
        canvas.rotate(rot.toFloat())
        canvas.scale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
        val dst = RectF((-drawnW / 2.0).toFloat(), (-drawnH / 2.0).toFloat(), (drawnW / 2.0).toFloat(), (drawnH / 2.0).toFloat())
        canvas.drawBitmap(fxBmp, null, dst, paint)
        canvas.restore()

        if (fxBmp !== cropped && fxBmp !== raw) fxBmp.recycle()
        if (cropped !== raw) cropped.recycle()
        if (isCharacter && raw !== fxBmp) raw.recycle()
        return out
    }

    private fun drawNonMainClip(
        canvas: Canvas,
        clip: JSONObject,
        projectPath: String,
        atUs: Long,
        frameW: Int,
        frameH: Int,
        isScrub: Boolean,
        isPlaying: Boolean,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
        overridePkgId: String?,
        bodyKind: String = "",
        allowProxy: Boolean = true,
    ) {
        val kind = clip.optString("kind")
        val tNorm = normalizedClipTime(clip, atUs)
        when (kind) {
            "video", "image" -> {
                val path = resolveMediaPath(projectPath, clip.optString("path"), allowProxy)
                val srcUs = mapClipSourceUs(clip, atUs)
                val raw = MediaAnalyzer.decodeSourceBitmap(
                    path,
                    srcUs,
                    max(frameW, frameH),
                    exactSync = !isScrub,
                    sequentialPlay = isPlaying,
                ) ?: return
                val cropped = applyCropIfNeeded(raw, clip.optJSONObject("crop"))
                val durSec = clip.optLong("durationUs", 1L).coerceAtLeast(1L) / 1e6
                var fxBmp = VisualEffects.applyChain(cropped, clip.optJSONArray("videoEffects"), tNorm * durSec, durSec, isScrub)
                if (bodyKind.isNotEmpty()) {
                    val bodyBmp = VisualEffects.applyBodyEffect(fxBmp, bodyKind, tNorm * durSec, isScrub)
                    if (bodyBmp !== fxBmp) {
                        if (fxBmp !== cropped && fxBmp !== raw) fxBmp.recycle()
                        fxBmp = bodyBmp
                    }
                }
                fxBmp = applyCutoutMaskIfPresent(fxBmp, clip)

                val (cx, cy, drawnW, drawnH, rot, opacity) = evaluateClipGeometry(clip, fxBmp.width.toDouble(), fxBmp.height.toDouble(), frameW.toDouble(), frameH.toDouble(), tNorm)
                val flipH = clip.optBoolean("flipH", false)
                val flipV = clip.optBoolean("flipV", false)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (opacity * 255.0).roundToInt().coerceIn(0, 255)
                    applyBlendMode(this, clip.optString("blend"))
                }
                canvas.save()
                canvas.translate(cx.toFloat(), cy.toFloat())
                canvas.rotate(rot.toFloat())
                canvas.scale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
                canvas.drawBitmap(fxBmp, null, RectF((-drawnW / 2.0).toFloat(), (-drawnH / 2.0).toFloat(), (drawnW / 2.0).toFloat(), (drawnH / 2.0).toFloat()), paint)
                canvas.restore()
                if (fxBmp !== cropped && fxBmp !== raw) fxBmp.recycle()
                if (cropped !== raw) cropped.recycle()
            }
            "shape" -> {
                val bmp = renderShapeBitmap(clip, frameW, frameH)
                val (cx, cy, drawnW, drawnH, rot, opacity) = evaluateClipGeometry(clip, bmp.width.toDouble(), bmp.height.toDouble(), frameW.toDouble(), frameH.toDouble(), tNorm, isText = true)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (opacity * 255.0).roundToInt().coerceIn(0, 255)
                    applyBlendMode(this, clip.optString("blend"))
                }
                canvas.save()
                canvas.translate(cx.toFloat(), cy.toFloat())
                canvas.rotate(rot.toFloat())
                canvas.drawBitmap(bmp, null, RectF((-drawnW / 2.0).toFloat(), (-drawnH / 2.0).toFloat(), (drawnW / 2.0).toFloat(), (drawnH / 2.0).toFloat()), paint)
                canvas.restore()
                bmp.recycle()
            }
            "character" -> {
                val durSec = clip.optLong("durationUs", 1L).coerceAtLeast(1L) / 1e6
                val localSec = tNorm * durSec
                val bmp = CharacterRig.renderClipBitmap(clip, frameW, frameH, localSec)
                val (cx, cy, drawnW, drawnH, rot, opacity) = evaluateClipGeometry(clip, bmp.width.toDouble(), bmp.height.toDouble(), frameW.toDouble(), frameH.toDouble(), tNorm, isText = true)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (opacity * 255.0).roundToInt().coerceIn(0, 255)
                    applyBlendMode(this, clip.optString("blend"))
                }
                canvas.save()
                canvas.translate(cx.toFloat(), cy.toFloat())
                canvas.rotate(rot.toFloat())
                canvas.drawBitmap(bmp, null, RectF((-drawnW / 2.0).toFloat(), (-drawnH / 2.0).toFloat(), (drawnW / 2.0).toFloat(), (drawnH / 2.0).toFloat()), paint)
                canvas.restore()
                bmp.recycle()
            }
            "text" -> {
                val layout = measureTextLayout(clip, frameW, frameH)
                val bmp = renderTextBitmapWithLayout(clip, layout, tNorm)
                val textOpacity = (clip.optJSONObject("text")?.optDouble("opacity", 1.0) ?: 1.0).coerceIn(0.0, 1.0)
                val (cx, cy, drawnW, drawnH, rot, opacity) = evaluateClipGeometry(
                    clip,
                    bmp.width.toDouble(),
                    bmp.height.toDouble(),
                    frameW.toDouble(),
                    frameH.toDouble(),
                    tNorm,
                    isText = true,
                    pivotRelX = layout.tipRelFromCenterX,
                    pivotRelY = layout.tipRelFromCenterY,
                )
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (opacity * textOpacity * 255.0).roundToInt().coerceIn(0, 255)
                }
                canvas.save()
                canvas.translate(cx.toFloat(), cy.toFloat())
                canvas.rotate(rot.toFloat())
                canvas.drawBitmap(bmp, null, RectF((-drawnW / 2.0).toFloat(), (-drawnH / 2.0).toFloat(), (drawnW / 2.0).toFloat(), (drawnH / 2.0).toFloat()), paint)
                canvas.restore()
                bmp.recycle()
            }
        }
    }

    internal fun renderShapeBitmap(clip: JSONObject, frameW: Int, frameH: Int): Bitmap {
        val style = clip.optJSONObject("shape") ?: clip.optJSONObject("style") ?: JSONObject()
        val shapeName = style.optString("kind").ifEmpty { clip.optString("shape", style.optString("shape", "square")) }.lowercase()
        val fillStr = style.optString("fill", clip.optString("fill", "#ffffff"))
        val fillColor = if (fillStr.isEmpty()) Color.TRANSPARENT else parseHexColor(fillStr, Color.WHITE)
        val strokeColor = parseHexColor(style.optString("stroke", clip.optString("stroke", "")), Color.TRANSPARENT)
        val strokeFrac = style.optDouble("strokeWidth", clip.optDouble("strokeWidth", 0.0)).toFloat()
        val sizeFrac = style.optDouble("size", 0.25).toFloat().coerceIn(0.05f, 1.0f)

        val size = (min(frameW, frameH) * sizeFrac).roundToInt().coerceIn(48, 720)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val strokePx = if (strokeFrac > 0f && strokeFrac < 0.5f) strokeFrac * frameH else strokeFrac * (size / 200f)
        val pad = size * 0.08f + strokePx * 0.5f
        val l = pad; val t = pad; val r = size - pad; val b = size - pad
        val cx = size / 2f; val cy = size / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL; color = fillColor }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = if (strokeColor == Color.TRANSPARENT && (shapeName == "line" || shapeName == "arrow")) Color.WHITE else strokeColor
            strokeWidth = max(2f, strokePx)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        val path = Path()
        when (shapeName) {
            "circle" -> path.addOval(RectF(l, t, r, b), Path.Direction.CW)
            "triangle" -> {
                path.moveTo(cx, t); path.lineTo(r, b); path.lineTo(l, b); path.close()
            }
            "diamond" -> {
                path.moveTo(cx, t); path.lineTo(r, cy); path.lineTo(cx, b); path.lineTo(l, cy); path.close()
            }
            "hexagon" -> {
                val rad = (r - l) / 2f
                for (i in 0 until 6) {
                    val a = i * PI / 3.0
                    val x = cx + (rad * cos(a)).toFloat()
                    val y = cy + (rad * sin(a)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
            }
            "star" -> {
                val outer = (r - l) / 2f
                val inner = outer * 0.42f
                for (i in 0 until 10) {
                    val rad = if (i % 2 == 0) outer else inner
                    val a = -PI / 2.0 + i * PI / 5.0
                    val x = cx + (rad * cos(a)).toFloat()
                    val y = cy + (rad * sin(a)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
            }
            "heart" -> {
                path.moveTo(cx, b)
                path.cubicTo(l - size * 0.04f, cy + (b - t) * 0.25f, l, t, cx, t + (b - t) * 0.28f)
                path.cubicTo(r, t, r + size * 0.04f, cy + (b - t) * 0.25f, cx, b)
                path.close()
            }
            "line" -> {
                val p = Paint(strokePaint).apply {
                    if (strokeWidth < 2f) strokeWidth = size * 0.08f
                }
                c.drawLine(l, cy, r, cy, p)
                return bmp
            }
            "arrow" -> {
                val p = Paint(strokePaint).apply {
                    if (strokeWidth < 2f) strokeWidth = size * 0.08f
                }
                c.drawLine(l, cy, r, cy, p)
                c.drawLine(r - size * 0.22f, cy - size * 0.22f, r, cy, p)
                c.drawLine(r - size * 0.22f, cy + size * 0.22f, r, cy, p)
                return bmp
            }
            else -> path.addRect(l, t, r, b, Path.Direction.CW)
        }
        if (Color.alpha(fillColor) > 0) c.drawPath(path, fillPaint)
        if (strokePx > 0f && Color.alpha(strokeColor) > 0) c.drawPath(path, strokePaint)
        return bmp
    }

    internal class TextLayoutMetrics(
        val rawText: String,
        val lines: List<String>,
        val alignStr: String,
        val textPx: Float,
        val textColor: Int,
        val gradientColor: Int?,
        val strokeColor: Int,
        val strokePx: Float,
        val bgColor: Int,
        val bgRadius: Float,
        val bgPadX: Float,
        val bgPadY: Float,
        val bubble: String,
        val bgOutlineColor: Int?,
        val bubbleStrokePx: Float,
        val tailLength: Float,
        val tailAngleDeg: Float,
        val paint: Paint,
        val fm: Paint.FontMetrics,
        val lineH: Float,
        val widths: List<Float>,
        val maxTextW: Float,
        val textBlockH: Float,
        val extraPad: Float,
        val padL: Float,
        val padT: Float,
        val bmpW: Int,
        val bmpH: Int,
        val coreW: Float,
        val coreH: Float,
        val coreRect: RectF,
        val tailSupported: Boolean,
        val coreCenterDxRel: Double,
        val coreCenterDyRel: Double,
        val tipRelFromCenterX: Double,
        val tipRelFromCenterY: Double,
    )

    internal fun measureTextLayout(clip: JSONObject, frameW: Int, frameH: Int): TextLayoutMetrics {
        val style = clip.optJSONObject("text") ?: clip.optJSONObject("style") ?: JSONObject()
        val rawText = style.optString("content").ifEmpty { style.optString("text", "Text") }.ifEmpty { "Text" }
        val lines = rawText.split('\n')

        val fontFamily = style.optString("fontFamily").ifEmpty { style.optString("font", "Inter") }.trim('"')
        val fontSizeVal = style.optDouble("fontSize", style.optDouble("size", 0.06))
        val textPx = (if (fontSizeVal < 1.0) frameH * fontSizeVal else frameW * (fontSizeVal / 720.0)).toFloat().coerceIn(14f, frameW * 0.45f)
        val bold = style.optInt("fontWeight", 400) >= 600 || style.optBoolean("bold", false)
        val italic = style.optBoolean("italic", false)
        val underline = style.optBoolean("underline", false)
        val alignStr = style.optString("align", "center")
        val tracking = style.optDouble("tracking", style.optDouble("spacing", 0.0) / 100.0).toFloat()
        val lineSpacing = style.optDouble("lineHeight", style.optDouble("lineSpacing", 1.2)).toFloat().coerceIn(0.6f, 3.0f)
        val textColor = parseHexColor(style.optString("color", "#ffffff"), Color.WHITE)
        val gradientHex = style.optString("gradient", "")
        val gradientColor = if (gradientHex.isNotEmpty()) parseHexColor(gradientHex, textColor) else null
        val strokeColor = parseHexColor(style.optString("strokeColor", style.optString("outlineColor", "#000000")), Color.BLACK)
        val strokeWidthVal = style.optDouble("strokeWidth", style.optDouble("outlineWidth", 0.0)).toFloat()
        val strokePx = if (strokeWidthVal > 0f) (if (strokeWidthVal < 0.5f) strokeWidthVal * frameH else strokeWidthVal * textPx * 0.08f) else 0f
        val bgStr = style.optString("background").ifEmpty { style.optString("backgroundColor", "") }
        val bgColor = parseHexColor(bgStr, Color.TRANSPARENT)
        val bgRadius = style.optDouble("backgroundRadius", 0.0135).toFloat() * frameH
        val bgPadX = style.optDouble("backgroundPaddingX", 0.0).toFloat().let { if (it > 0f) it * frameH else textPx * (if (Color.alpha(bgColor) > 0) 0.45f else 0.25f) }
        val bgPadY = style.optDouble("backgroundPaddingY", 0.0).toFloat().let { if (it > 0f) it * frameH else textPx * 0.3f }
        val bubble = style.optString("backgroundShape", style.optString("bubble", ""))
        val bgOutlineHex = style.optString("backgroundOutline", "")
        val bgOutlineColor = if (bgOutlineHex.isNotEmpty()) parseHexColor(bgOutlineHex, Color.BLACK) else null
        val tailLength = style.optDouble("bubbleTailLength", 1.0).toFloat().coerceIn(0f, 2.2f)
        val tailAngleDeg = style.optDouble("bubbleTailAngle", 125.0).toFloat()

        val tf = loadTypeface(fontFamily, bold, italic)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = textPx
            color = textColor
            letterSpacing = tracking * 4f
            isUnderlineText = underline
        }
        val fm = paint.fontMetrics
        val lineH = (fm.descent - fm.ascent) * lineSpacing
        val widths = lines.map { paint.measureText(it) }
        val maxTextW = (widths.maxOrNull() ?: textPx).coerceAtLeast(textPx * 0.5f)
        val textBlockH = lines.size * lineH
        val extraPad = textPx * 0.25f + strokePx
        val coreW = maxTextW + bgPadX * 2f
        val coreH = textBlockH + bgPadY * 2f
        val bubbleStrokePx = max(2f, textPx * 0.055f)
        val tailPad = if (bubble.isNotEmpty()) {
            TextBubbles.extraTailPadding(bubble, coreW, coreH, tailLength, tailAngleDeg, bubbleStrokePx)
        } else {
            TextBubbles.TailPad(0f, 0f, 0f, 0f)
        }
        val padL = bgPadX + extraPad + tailPad.left
        val padT = bgPadY + extraPad + tailPad.top
        val padR = bgPadX + extraPad + tailPad.right
        val padB = bgPadY + extraPad + tailPad.bottom
        val bmpW = (maxTextW + padL + padR).roundToInt().coerceAtLeast(32)
        val bmpH = (textBlockH + padT + padB).roundToInt().coerceAtLeast(32)
        val coreRect = RectF(
            padL - bgPadX,
            padT - bgPadY,
            padL + maxTextW + bgPadX,
            padT + textBlockH + bgPadY,
        )
        val tailSupported = bubble.isNotEmpty() && TextBubbles.tailSupportsShape(bubble)
        val coreCenterDxPx = coreRect.centerX() - bmpW / 2f
        val coreCenterDyPx = coreRect.centerY() - bmpH / 2f
        val (tipDxRel, tipDyRel) = if (tailSupported) {
            val (tx, ty) = TextBubbles.tailTipOffset(bubble, coreW, coreH, tailLength, tailAngleDeg)
            ((coreCenterDxPx + tx) / bmpW.toDouble()) to ((coreCenterDyPx + ty) / bmpH.toDouble())
        } else {
            0.0 to 0.35
        }
        return TextLayoutMetrics(
            rawText = rawText,
            lines = lines,
            alignStr = alignStr,
            textPx = textPx,
            textColor = textColor,
            gradientColor = gradientColor,
            strokeColor = strokeColor,
            strokePx = strokePx,
            bgColor = bgColor,
            bgRadius = bgRadius,
            bgPadX = bgPadX,
            bgPadY = bgPadY,
            bubble = bubble,
            bgOutlineColor = bgOutlineColor,
            bubbleStrokePx = bubbleStrokePx,
            tailLength = tailLength,
            tailAngleDeg = tailAngleDeg,
            paint = paint,
            fm = fm,
            lineH = lineH,
            widths = widths,
            maxTextW = maxTextW,
            textBlockH = textBlockH,
            extraPad = extraPad,
            padL = padL,
            padT = padT,
            bmpW = bmpW,
            bmpH = bmpH,
            coreW = coreW,
            coreH = coreH,
            coreRect = coreRect,
            tailSupported = tailSupported,
            coreCenterDxRel = coreCenterDxPx / bmpW.toDouble(),
            coreCenterDyRel = coreCenterDyPx / bmpH.toDouble(),
            tipRelFromCenterX = tipDxRel,
            tipRelFromCenterY = tipDyRel,
        )
    }

    internal fun textTailPivotRel(clip: JSONObject, frameW: Int, frameH: Int): Pair<Double, Double> {
        if (clip.optString("kind") != "text") return 0.0 to 0.35
        val layout = measureTextLayout(clip, frameW, frameH)
        return layout.tipRelFromCenterX to layout.tipRelFromCenterY
    }

    internal fun renderTextBitmap(clip: JSONObject, tNorm: Double, frameW: Int, frameH: Int): Bitmap {
        val layout = measureTextLayout(clip, frameW, frameH)
        return renderTextBitmapWithLayout(clip, layout, tNorm)
    }

    private fun renderTextBitmapWithLayout(clip: JSONObject, layout: TextLayoutMetrics, tNorm: Double): Bitmap {
        val style = clip.optJSONObject("text") ?: clip.optJSONObject("style") ?: JSONObject()
        val rawText = layout.rawText
        val lines = layout.lines
        val textPx = layout.textPx
        val alignStr = layout.alignStr
        val textColor = layout.textColor
        val gradientColor = layout.gradientColor
        val strokeColor = layout.strokeColor
        val strokePx = layout.strokePx
        val bgColor = layout.bgColor
        val bgRadius = layout.bgRadius
        val bubble = layout.bubble
        val bgOutlineColor = layout.bgOutlineColor
        val bubbleStrokePx = layout.bubbleStrokePx
        val tailLength = layout.tailLength
        val tailAngleDeg = layout.tailAngleDeg
        val plainShadow = style.optBoolean("shadow", false) || style.optDouble("shadow", 0.0) > 0.0

        val chain = clip.optJSONArray("videoEffects")
        var wordRevealColor: Int? = null
        var wordRevealSpanSec: Double? = null
        var wordRevealKaraoke = true
        var glowParams: JSONObject? = null
        var shadowParams: JSONObject? = null
        var outlineParams: JSONObject? = null
        if (chain != null) {
            for (i in 0 until chain.length()) {
                val link = chain.optJSONObject(i) ?: continue
                when (link.optString("id")) {
                    "capcraft.word-reveal" -> {
                        val wp = link.optJSONObject("params")
                        val colVal = wp?.optLong("color", 0xFF00CAE0L) ?: 0xFF00CAE0L
                        wordRevealColor = colVal.toInt()
                        wordRevealSpanSec = wp?.optDouble("span", 0.0)?.takeIf { it > 0.0 }
                        wordRevealKaraoke = (wp?.optInt("karaoke", 1) ?: 1) != 0
                    }
                    "capcraft.text-glow" -> glowParams = link.optJSONObject("params")
                    "capcraft.text-shadow" -> shadowParams = link.optJSONObject("params")
                    "capcraft.text-outline" -> outlineParams = link.optJSONObject("params")
                }
            }
        }

        val paint = layout.paint
        if (shadowParams != null) {
            val sc = packedToArgb(shadowParams.optDouble("color", 255.0), shadowParams.optDouble("opacity", 80.0) / 100.0)
            val blur = (shadowParams.optDouble("blur", 20.0) / 100.0 * textPx * 0.5).toFloat().coerceAtLeast(1f)
            val dist = (shadowParams.optDouble("distance", 20.0) / 100.0 * textPx * 0.45).toFloat()
            val rad = Math.toRadians(shadowParams.optDouble("angle", 45.0))
            paint.setShadowLayer(blur, (dist * cos(rad)).toFloat(), (dist * sin(rad)).toFloat(), sc)
        } else if (glowParams != null) {
            val gc = packedToArgb(glowParams.optDouble("color", 0xFFFFFFFF.toDouble()), glowParams.optDouble("strength", 75.0) / 100.0)
            val rad = (glowParams.optDouble("range", 50.0) / 100.0 * textPx * 0.7).toFloat().coerceAtLeast(2f)
            paint.setShadowLayer(rad, 0f, 0f, gc)
        } else if (plainShadow) {
            paint.setShadowLayer(textPx * 0.14f, textPx * 0.05f, textPx * 0.07f, Color.argb(190, 0, 0, 0))
        }

        val fm = layout.fm
        val lineH = layout.lineH
        val widths = layout.widths
        val maxTextW = layout.maxTextW
        val textBlockH = layout.textBlockH
        val extraPad = layout.extraPad
        val padL = layout.padL
        val padT = layout.padT
        val bmpW = layout.bmpW
        val bmpH = layout.bmpH

        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        if (Color.alpha(bgColor) > 0 || bubble.isNotEmpty()) {
            val plateColor = if (Color.alpha(bgColor) > 0) bgColor else Color.argb(220, 24, 24, 24)
            val coreRect = layout.coreRect
            if (bubble.isNotEmpty()) {
                TextBubbles.draw(
                    canvas = canvas,
                    box = coreRect,
                    shape = bubble,
                    plateColor = plateColor,
                    outlineColor = bgOutlineColor,
                    strokePx = bubbleStrokePx,
                    cornerRadius = bgRadius.coerceAtLeast(textPx * 0.18f),
                    tailLength = tailLength,
                    tailAngleDeg = tailAngleDeg,
                )
            } else {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = plateColor }
                val radius = bgRadius.coerceAtLeast(textPx * 0.18f)
                val rect = RectF(extraPad * 0.4f, extraPad * 0.4f, bmpW - extraPad * 0.4f, bmpH - extraPad * 0.4f)
                if (bgOutlineColor != null) {
                    val outPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.style = Paint.Style.STROKE
                        color = bgOutlineColor
                        strokeWidth = bubbleStrokePx
                    }
                    canvas.drawRoundRect(rect, radius, radius, bgPaint)
                    canvas.drawRoundRect(rect, radius, radius, outPaint)
                } else {
                    canvas.drawRoundRect(rect, radius, radius, bgPaint)
                }
            }
        }

        val durSec = clip.optLong("durationUs", 1L).coerceAtLeast(1L) / 1e6
        val localSec = tNorm * durSec
        val spanSec = (wordRevealSpanSec ?: durSec).coerceAtLeast(0.1)
        val revealProgress = (localSec / spanSec).coerceIn(0.0, 1.0)
        val allWords = rawText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val revealedCount = if (wordRevealColor != null && wordRevealKaraoke && allWords.isNotEmpty()) {
            (revealProgress * (allWords.size + 0.5)).toInt().coerceIn(0, allWords.size)
        } else Int.MAX_VALUE
        val totalChars = lines.sumOf { it.length }.coerceAtLeast(1)
        val revealedChars = if (wordRevealColor != null && !wordRevealKaraoke) {
            (revealProgress * totalChars + 0.35).roundToInt().coerceIn(0, totalChars)
        } else Int.MAX_VALUE

        if (gradientColor != null && wordRevealColor == null) {
            paint.shader = android.graphics.LinearGradient(
                0f, padT, 0f, padT + textBlockH, textColor, gradientColor, android.graphics.Shader.TileMode.CLAMP,
            )
        }

        var wordCursor = 0
        var charCursor = 0
        lines.forEachIndexed { idx, line ->
            val lineW = widths[idx]
            val startX = when (alignStr) {
                "left" -> padL
                "right" -> padL + maxTextW - lineW
                else -> padL + (maxTextW - lineW) / 2f
            }
            val baselineY = padT - fm.ascent + idx * lineH
            val drawLine = if (wordRevealColor != null && !wordRevealKaraoke) {
                val rem = (revealedChars - charCursor).coerceIn(0, line.length)
                charCursor += line.length
                line.substring(0, rem)
            } else {
                line
            }
            if (drawLine.isEmpty()) return@forEachIndexed
            if (outlineParams != null) {
                val oc = packedToArgb(outlineParams.optDouble("color", 255.0), 1.0)
                val ow = (outlineParams.optDouble("width", 35.0) / 100.0 * textPx * 0.35).toFloat().coerceAtLeast(2f)
                val op = Paint(paint).apply {
                    shader = null
                    this.style = Paint.Style.STROKE
                    color = oc
                    strokeWidth = ow + strokePx * 2f
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawText(drawLine, startX, baselineY, op)
            }
            if (strokePx > 0f) {
                val sp = Paint(paint).apply {
                    shader = null
                    clearShadowLayer()
                    this.style = Paint.Style.STROKE
                    color = strokeColor
                    this.strokeWidth = max(2f, strokePx * 2f)
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawText(drawLine, startX, baselineY, sp)
            }
            if (wordRevealColor != null && wordRevealKaraoke) {
                val lineWords = line.split(' ')
                var curX = startX
                for (wIdx in lineWords.indices) {
                    val tok = if (wIdx < lineWords.lastIndex) lineWords[wIdx] + " " else lineWords[wIdx]
                    if (lineWords[wIdx].isNotEmpty()) {
                        paint.color = if (wordCursor < revealedCount) wordRevealColor else textColor
                        wordCursor++
                    }
                    canvas.drawText(tok, curX, baselineY, paint)
                    curX += paint.measureText(tok)
                }
                paint.color = textColor
            } else {
                canvas.drawText(drawLine, startX, baselineY, paint)
            }
        }
        return bmp
    }

    private fun packedToArgb(packed: Double, alphaScale: Double): Int {
        val v = packed.toLong()
        val r = ((v shr 24) and 0xFF).toInt()
        val g = ((v shr 16) and 0xFF).toInt()
        val b = ((v shr 8) and 0xFF).toInt()
        val a = (((v and 0xFF) / 255.0) * alphaScale * 255.0).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun loadTypeface(family: String, bold: Boolean, italic: Boolean): Typeface {
        val styleInt = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val key = "$family|$styleInt"
        typefaceCache[key]?.let { return it }
        val faceInfo = fontFaces().firstOrNull { it.family.equals(family, ignoreCase = true) }
        val base = if (faceInfo != null && faceInfo.path.isNotEmpty() && File(faceInfo.path).isFile) {
            runCatching { Typeface.createFromFile(faceInfo.path) }.getOrDefault(Typeface.SANS_SERIF)
        } else {
            Typeface.SANS_SERIF
        }
        return Typeface.create(base, styleInt).also { typefaceCache[key] = it }
    }

    private fun applyCropIfNeeded(bmp: Bitmap, crop: JSONObject?): Bitmap {
        crop ?: return bmp
        val l = crop.optDouble("left", 0.0).coerceIn(0.0, 0.9)
        val r = crop.optDouble("right", 0.0).coerceIn(0.0, 0.9)
        val t = crop.optDouble("top", 0.0).coerceIn(0.0, 0.9)
        val b = crop.optDouble("bottom", 0.0).coerceIn(0.0, 0.9)
        if (l + r < 0.002 && t + b < 0.002) return bmp
        val x = (l * bmp.width).roundToInt().coerceIn(0, bmp.width - 2)
        val y = (t * bmp.height).roundToInt().coerceIn(0, bmp.height - 2)
        val cw = ((1.0 - l - r) * bmp.width).roundToInt().coerceIn(2, bmp.width - x)
        val ch = ((1.0 - t - b) * bmp.height).roundToInt().coerceIn(2, bmp.height - y)
        return Bitmap.createBitmap(bmp, x, y, cw, ch)
    }

    private fun applyCutoutMaskIfPresent(src: Bitmap, clip: JSONObject): Bitmap {
        val cutout = clip.optJSONObject("cutout") ?: return src
        val mode = cutout.optString("mode")
        if (mode == "removeBg") {
            // Soft radial vignette-foreground isolation around center subject
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawBitmap(src, 0f, 0f, null)
            val mask = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val mc = Canvas(mask)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            mc.drawOval(RectF(src.width * 0.14f, src.height * 0.08f, src.width * 0.86f, src.height * 0.94f), p)
            val dstIn = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
            c.drawBitmap(mask, 0f, 0f, dstIn)
            mask.recycle()
            return out
        }
        val strokes = cutout.optJSONArray("strokes") ?: return src
        if (strokes.length() == 0) return src
        val mask = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val mc = Canvas(mask)
        for (i in 0 until strokes.length()) {
            val s = strokes.optJSONObject(i) ?: continue
            val tool = s.optString("tool", "brush")
            val pts = s.optJSONArray("points") ?: continue
            if (pts.length() == 0) continue
            val sizeFrac = s.optDouble("size", 0.06).toFloat()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = (sizeFrac * min(src.width, src.height)).coerceAtLeast(8f)
                if (tool.contains("eraser", ignoreCase = true)) {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                } else {
                    color = Color.WHITE
                }
            }
            val path = Path()
            for (k in 0 until pts.length()) {
                val pt = pts.optJSONArray(k) ?: continue
                val px = pt.optDouble(0).toFloat() * src.width
                val py = pt.optDouble(1).toFloat() * src.height
                if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            if (pts.length() == 1) {
                val pt = pts.optJSONArray(0)!!
                path.lineTo(pt.optDouble(0).toFloat() * src.width + 0.5f, pt.optDouble(1).toFloat() * src.height)
            }
            mc.drawPath(path, paint)
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        oc.drawBitmap(src, 0f, 0f, null)
        oc.drawBitmap(mask, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        mask.recycle()
        return out
    }

    private fun drawTransition(
        canvas: Canvas,
        from: Bitmap,
        to: Bitmap,
        id: String,
        t: Float,
        w: Float,
        h: Float,
    ) {
        val smooth = t * t * (3f - 2f * t)
        when {
            "fade-black" in id -> {
                if (t < 0.5f) {
                    canvas.drawBitmap(from, 0f, 0f, null)
                    canvas.drawColor(Color.argb(((t * 2f) * 255f).roundToInt(), 0, 0, 0))
                } else {
                    canvas.drawBitmap(to, 0f, 0f, null)
                    canvas.drawColor(Color.argb(((1f - (t - 0.5f) * 2f) * 255f).roundToInt(), 0, 0, 0))
                }
            }
            "dip-teal" in id || "dip-pink" in id -> {
                val dipColor = if ("dip-teal" in id) Color.rgb(0, 202, 224) else Color.rgb(255, 47, 185)
                val alpha = ((1f - abs(t - 0.5f) * 2f) * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(if (t < 0.5f) from else to, 0f, 0f, null)
                canvas.drawColor(Color.argb(alpha, Color.red(dipColor), Color.green(dipColor), Color.blue(dipColor)))
            }
            "fade-white" in id || "light-leak-flash" in id || "flash-bang" in id || "prism-flash" in id -> {
                if (t < 0.5f) canvas.drawBitmap(from, 0f, 0f, null) else canvas.drawBitmap(to, 0f, 0f, null)
                val alpha = ((1f - abs(t - 0.5f) * 2f) * 245f).roundToInt().coerceIn(0, 255)
                val tint = when {
                    "prism" in id -> Color.argb(alpha, 120, 230, 255)
                    "light-leak" in id -> Color.argb(alpha, 255, 224, 165)
                    else -> Color.argb(alpha, 255, 255, 255)
                }
                canvas.drawColor(tint)
            }
            "push-up" in id -> {
                canvas.drawBitmap(from, 0f, -h * smooth, null)
                canvas.drawBitmap(to, 0f, h * (1f - smooth), null)
            }
            "push-down" in id -> {
                canvas.drawBitmap(from, 0f, h * smooth, null)
                canvas.drawBitmap(to, 0f, -h * (1f - smooth), null)
            }
            "push" in id || "whip-pan" in id -> {
                canvas.drawBitmap(from, -w * smooth, 0f, null)
                canvas.drawBitmap(to, w * (1f - smooth), 0f, null)
                if ("whip" in id) {
                    val alpha = ((1f - abs(t - 0.5f) * 2f) * 110f).roundToInt().coerceIn(0, 120)
                    canvas.drawColor(Color.argb(alpha, 255, 255, 255))
                }
            }
            "slide-right" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.drawBitmap(to, -w * (1f - smooth), 0f, null)
            }
            "slide-up" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.drawBitmap(to, 0f, h * (1f - smooth), null)
            }
            "slide-down" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.drawBitmap(to, 0f, -h * (1f - smooth), null)
            }
            "slide" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.drawBitmap(to, w * (1f - smooth), 0f, null)
            }
            "wipe-right" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                canvas.clipRect(w * (1f - t), 0f, w, h)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "wipe-up" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                canvas.clipRect(0f, h * (1f - t), w, h)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "wipe-down" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                canvas.clipRect(0f, 0f, w, h * t)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "split-curtain" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                canvas.clipRect(w * 0.5f * (1f - t), 0f, w * 0.5f * (1f + t), h)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "split-cinema" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                canvas.clipRect(0f, h * 0.5f * (1f - t), w, h * 0.5f * (1f + t))
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "diagonal-wipe" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                val reach = (w + h) * t
                val path = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(reach, 0f)
                    lineTo(0f, reach)
                    close()
                }
                canvas.clipPath(path)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "diamond-wipe" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                val rw = w * 1.15f * t
                val rh = h * 1.15f * t
                val path = Path().apply {
                    moveTo(w / 2f, h / 2f - rh)
                    lineTo(w / 2f + rw, h / 2f)
                    lineTo(w / 2f, h / 2f + rh)
                    lineTo(w / 2f - rw, h / 2f)
                    close()
                }
                canvas.clipPath(path)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "blinds" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                val slats = 6
                val slatH = h / slats
                for (i in 0 until slats) {
                    canvas.save()
                    canvas.clipRect(0f, i * slatH, w, i * slatH + slatH * t)
                    canvas.drawBitmap(to, 0f, 0f, null)
                    canvas.restore()
                }
            }
            "wipe" in id || "linear-wipe" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                canvas.clipRect(0f, 0f, w * t, h)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "iris" in id || "shape-wipe" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                val path = Path().apply { addCircle(w / 2f, h / 2f, max(w, h) * 0.75f * t, Path.Direction.CW) }
                canvas.clipPath(path)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "clock" in id -> {
                canvas.drawBitmap(from, 0f, 0f, null)
                canvas.save()
                val pie = Path().apply {
                    moveTo(w / 2f, h / 2f)
                    arcTo(RectF(-w * 0.35f, -h * 0.35f, w * 1.35f, h * 1.35f), -90f, 360f * t, false)
                    close()
                }
                canvas.clipPath(pie)
                canvas.drawBitmap(to, 0f, 0f, null)
                canvas.restore()
            }
            "zoom-out-cut" in id -> {
                val pF = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = ((1f - t) * 255f).roundToInt().coerceIn(0, 255) }
                val pT = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (t * 255f).roundToInt().coerceIn(0, 255) }
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                canvas.scale(1f - 0.5f * t, 1f - 0.5f * t)
                canvas.translate(-w / 2f, -h / 2f)
                canvas.drawBitmap(from, 0f, 0f, pF)
                canvas.restore()
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                canvas.scale(1.65f - 0.65f * t, 1.65f - 0.65f * t)
                canvas.translate(-w / 2f, -h / 2f)
                canvas.drawBitmap(to, 0f, 0f, pT)
                canvas.restore()
            }
            "zoom-in-cut" in id || "zoom-flash" in id -> {
                val pF = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = ((1f - t) * 255f).roundToInt().coerceIn(0, 255) }
                val pT = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (t * 255f).roundToInt().coerceIn(0, 255) }
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                canvas.scale(1f + 0.85f * t, 1f + 0.85f * t)
                canvas.translate(-w / 2f, -h / 2f)
                canvas.drawBitmap(from, 0f, 0f, pF)
                canvas.restore()
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                canvas.scale(0.45f + 0.55f * t, 0.45f + 0.55f * t)
                canvas.translate(-w / 2f, -h / 2f)
                canvas.drawBitmap(to, 0f, 0f, pT)
                canvas.restore()
                if ("flash" in id) {
                    val fa = ((1f - abs(t - 0.5f) * 2f) * 200f).roundToInt().coerceIn(0, 220)
                    canvas.drawColor(Color.argb(fa, 255, 255, 255))
                }
            }
            "card-flip" in id -> {
                val sx = abs(cos(t * PI)).toFloat().coerceAtLeast(0.02f)
                val active = if (t < 0.5f) from else to
                canvas.drawColor(Color.BLACK)
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                canvas.scale(sx, 1f)
                canvas.translate(-w / 2f, -h / 2f)
                canvas.drawBitmap(active, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            }
            "spin-ccw" in id -> {
                val active = if (t < 0.5f) from else to
                val deg = if (t < 0.5f) -t * 360f else (1f - t) * 360f
                val sc = if (t < 0.5f) 1f - t * 0.6f else 0.4f + t * 0.6f
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                canvas.rotate(deg)
                canvas.scale(sc, sc)
                canvas.translate(-w / 2f, -h / 2f)
                canvas.drawBitmap(active, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            }
            "spin" in id || "swirl" in id -> {
                val active = if (t < 0.5f) from else to
                val deg = if (t < 0.5f) t * 360f else (t - 1f) * 360f
                val sc = if (t < 0.5f) 1f - t * 0.6f else 0.4f + t * 0.6f
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                canvas.rotate(deg)
                canvas.scale(sc, sc)
                canvas.translate(-w / 2f, -h / 2f)
                canvas.drawBitmap(active, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            }
            "pixel-cut" in id -> {
                val base = if (t < 0.5f) from else to
                val pix = (1f - abs(t - 0.5f) * 2f).coerceIn(0f, 1f)
                if (pix > 0.15f) {
                    val block = (1f + pix * 22f).roundToInt().coerceAtLeast(2)
                    val sw = (base.width / block).coerceAtLeast(4)
                    val sh = (base.height / block).coerceAtLeast(4)
                    val small = Bitmap.createScaledBitmap(base, sw, sh, false)
                    canvas.drawBitmap(small, null, RectF(0f, 0f, w, h), Paint())
                    small.recycle()
                } else {
                    canvas.drawBitmap(base, 0f, 0f, null)
                }
            }
            "glitch" in id || "rgb" in id -> {
                val base = if (t < 0.5f) from else to
                canvas.drawBitmap(base, 0f, 0f, null)
                val shift = sin(t * PI * 8).toFloat() * w * 0.06f
                val p = Paint().apply { alpha = 160 }
                for (band in 0 until 4) {
                    val y0 = h * band / 4f
                    canvas.save()
                    canvas.clipRect(0f, y0, w, y0 + h / 8f)
                    canvas.drawBitmap(if (t < 0.5f) to else from, if (band % 2 == 0) shift else -shift, 0f, p)
                    canvas.restore()
                }
            }
            else -> {
                val a = if ("mix-soft" in id) smooth else t
                canvas.drawBitmap(from, 0f, 0f, null)
                val p = Paint().apply { alpha = (a * 255f).roundToInt().coerceIn(0, 255) }
                canvas.drawBitmap(to, 0f, 0f, p)
            }
        }
    }

    internal data class EvaluatedGeometry(
        val cx: Double,
        val cy: Double,
        val drawnW: Double,
        val drawnH: Double,
        val rotation: Double,
        val opacity: Double,
        val scale: Double,
        val offsetX: Double,
        val offsetY: Double,
    )

    internal fun evaluateClipGeometry(
        clip: JSONObject,
        mediaW: Double,
        mediaH: Double,
        frameW: Double,
        frameH: Double,
        tNorm: Double,
        isText: Boolean = false,
        pivotRelX: Double = 0.0,
        pivotRelY: Double = 0.35,
    ): EvaluatedGeometry {
        val mw = mediaW.coerceAtLeast(2.0)
        val mh = mediaH.coerceAtLeast(2.0)
        val scale = sampleKeyed(clip, "scale", tNorm, clip.optDouble("scale", 1.0)).coerceIn(0.05, 8.0)
        val offsetX = sampleKeyed(clip, "offsetX", tNorm, clip.optDouble("offsetX", 0.0))
        val offsetY = sampleKeyed(clip, "offsetY", tNorm, clip.optDouble("offsetY", 0.0))
        val rot = sampleKeyed(clip, "rotation", tNorm, clip.optDouble("rotation", 0.0))
        var opacity = sampleKeyed(clip, "opacity", tNorm, clip.optDouble("opacity", 1.0)).coerceIn(0.0, 1.0)

        // Clip-level fade in/out
        val durSec = clip.optLong("durationUs", 1L).coerceAtLeast(1L) / 1e6
        val localSec = tNorm * durSec
        val fadeIn = clip.optDouble("fadeIn", 0.0)
        val fadeOut = clip.optDouble("fadeOut", 0.0)
        if (fadeIn > 0.01 && localSec < fadeIn) {
            opacity *= (localSec / fadeIn).coerceIn(0.0, 1.0)
        }
        if (fadeOut > 0.01 && durSec - localSec < fadeOut) {
            opacity *= ((durSec - localSec) / fadeOut).coerceIn(0.0, 1.0)
        }

        // Fit inside frame (for text, keep its rendered pixel size proportional to frame)
        val fit = if (isText) 1.0 else min(frameW / mw, frameH / mh)
        var drawnW = mw * fit * scale
        var drawnH = mh * fit * scale
        var cx = (0.5 + offsetX) * frameW
        var cy = (0.5 + offsetY) * frameH

        fun applyPivotScale(k: Double) {
            val rad = Math.toRadians(rot)
            val cosR = cos(rad)
            val sinR = sin(rad)
            val pxLocal = pivotRelX * drawnW
            val pyLocal = pivotRelY * drawnH
            val vx = pxLocal * cosR - pyLocal * sinR
            val vy = pxLocal * sinR + pyLocal * cosR
            cx += (1.0 - k) * vx
            cy += (1.0 - k) * vy
            drawnW *= k
            drawnH *= k
        }

        // Animations (in / out / combo / loop)
        val anim = clip.optJSONObject("animation")
        if (anim != null) {
            anim.optJSONObject("in")?.let { a ->
                val d = a.optDouble("duration", 0.5).coerceAtLeast(0.05)
                if (localSec < d) {
                    val p = (localSec / d).coerceIn(0.0, 1.0)
                    when (a.optString("id")) {
                        "fadeIn" -> opacity *= p
                        "zoomIn" -> { drawnW *= 0.5 + 0.5 * p; drawnH *= 0.5 + 0.5 * p; opacity *= p }
                        "tailPop" -> {
                            val k = when {
                                p < 0.55 -> {
                                    val inv = 1.0 - (p / 0.55)
                                    0.04 + 1.12 * (1.0 - inv * inv * inv)
                                }
                                p < 0.80 -> {
                                    val u = (p - 0.55) / 0.25
                                    1.16 - 0.21 * (u * u * (3.0 - 2.0 * u))
                                }
                                else -> {
                                    val u = (p - 0.80) / 0.20
                                    0.95 + 0.05 * (u * u * (3.0 - 2.0 * u))
                                }
                            }
                            opacity *= (p / 0.20).coerceIn(0.0, 1.0)
                            applyPivotScale(k)
                        }
                        "slideLeft" -> cx += (1.0 - p) * frameW * 0.45
                        "slideRight" -> cx -= (1.0 - p) * frameW * 0.45
                        "slideUp" -> cy += (1.0 - p) * frameH * 0.35
                        "slideDown" -> cy -= (1.0 - p) * frameH * 0.35
                    }
                }
            }
            anim.optJSONObject("out")?.let { a ->
                val d = a.optDouble("duration", 0.5).coerceAtLeast(0.05)
                val rem = durSec - localSec
                if (rem < d) {
                    val p = (rem / d).coerceIn(0.0, 1.0)
                    when (a.optString("id")) {
                        "fadeOut" -> opacity *= p
                        "zoomOut" -> { drawnW *= 0.5 + 0.5 * p; drawnH *= 0.5 + 0.5 * p; opacity *= p }
                        "tailPop" -> {
                            val k = if (p > 0.78) {
                                val u = (1.0 - p) / 0.22
                                1.0 + 0.08 * sin(u * PI * 0.5)
                            } else {
                                val u = p / 0.78
                                1.08 * u * u
                            }
                            opacity *= (p / 0.25).coerceIn(0.0, 1.0)
                            applyPivotScale(k)
                        }
                        "slideLeft" -> cx -= (1.0 - p) * frameW * 0.45
                        "slideRight" -> cx += (1.0 - p) * frameW * 0.45
                    }
                }
            }
        }

        return EvaluatedGeometry(cx, cy, drawnW, drawnH, rot, opacity, scale, offsetX, offsetY)
    }

    fun computeClipBoxes(doc: JSONObject, atUs: Long): List<ClipBox> {
        val frameW = doc.optInt("width", 1080).coerceAtLeast(2).toDouble()
        val frameH = doc.optInt("height", 1920).coerceAtLeast(2).toDouble()
        val tracks = doc.optJSONArray("tracks") ?: return emptyList()
        val boxes = ArrayList<ClipBox>()
        // Return top-most clickable layers first or match visual stacking order (front-most last, so UI iterates or picks)
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            val kind = row.optString("kind")
            if (kind != "main" && kind != "overlay" && kind != "text") continue
            if (!row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val clip = clips.optJSONObject(ci) ?: continue
                val s = clip.optLong("startUs", 0L)
                val d = clip.optLong("durationUs", 0L)
                if (atUs < s || atUs >= s + d) continue
                val tNorm = normalizedClipTime(clip, atUs)
                val clipKind = clip.optString("kind")
                var textLayout: TextLayoutMetrics? = null
                val (mw, mh) = when (clipKind) {
                    "text" -> {
                        val l = measureTextLayout(clip, frameW.toInt(), frameH.toInt())
                        textLayout = l
                        l.bmpW.toDouble() to l.bmpH.toDouble()
                    }
                    "shape" -> {
                        val sObj = clip.optJSONObject("shape") ?: clip.optJSONObject("style")
                        val szFrac = (sObj?.optDouble("size", 0.25) ?: 0.25).coerceIn(0.05, 1.0)
                        val side = min(frameW, frameH) * szFrac
                        side to side
                    }
                    "character" -> {
                        val side = (min(frameW, frameH) * 0.58)
                        side to side
                    }
                    else -> {
                        val rawW = clip.optInt("mediaWidth", frameW.toInt()).coerceAtLeast(2).toDouble()
                        val rawH = clip.optInt("mediaHeight", frameH.toInt()).coerceAtLeast(2).toDouble()
                        val crop = clip.optJSONObject("crop")
                        val cw = rawW * (1.0 - (crop?.optDouble("left", 0.0) ?: 0.0) - (crop?.optDouble("right", 0.0) ?: 0.0)).coerceIn(0.05, 1.0)
                        val ch = rawH * (1.0 - (crop?.optDouble("top", 0.0) ?: 0.0) - (crop?.optDouble("bottom", 0.0) ?: 0.0)).coerceIn(0.05, 1.0)
                        cw to ch
                    }
                }
                val g = evaluateClipGeometry(
                    clip,
                    mw,
                    mh,
                    frameW,
                    frameH,
                    tNorm,
                    isText = (clipKind == "text" || clipKind == "shape" || clipKind == "character"),
                    pivotRelX = textLayout?.tipRelFromCenterX ?: 0.0,
                    pivotRelY = textLayout?.tipRelFromCenterY ?: 0.35,
                )
                val boxW = g.drawnW / frameW
                val boxH = g.drawnH / frameH
                boxes.add(
                    ClipBox(
                        clipId = clip.getString("id"),
                        cx = g.cx / frameW,
                        cy = g.cy / frameH,
                        width = boxW,
                        height = boxH,
                        rotation = g.rotation,
                        scale = g.scale,
                        offsetX = g.offsetX,
                        offsetY = g.offsetY,
                        tailSupported = textLayout?.tailSupported == true,
                        tailShape = textLayout?.bubble.orEmpty(),
                        tailLength = textLayout?.tailLength?.toDouble() ?: 1.0,
                        tailAngleDeg = textLayout?.tailAngleDeg?.toDouble() ?: 125.0,
                        coreCenterDx = (textLayout?.coreCenterDxRel ?: 0.0) * boxW,
                        coreCenterDy = (textLayout?.coreCenterDyRel ?: 0.0) * boxH,
                        coreW = if (textLayout != null) (textLayout.coreW / textLayout.bmpW.toDouble()) * boxW else boxW,
                        coreH = if (textLayout != null) (textLayout.coreH / textLayout.bmpH.toDouble()) * boxH else boxH,
                        tailTipDx = (textLayout?.tipRelFromCenterX ?: 0.0) * boxW,
                        tailTipDy = (textLayout?.tipRelFromCenterY ?: 0.0) * boxH,
                    ),
                )
            }
        }
        return boxes
    }

    internal fun normalizedClipTime(clip: JSONObject, atUs: Long): Double {
        val s = clip.optLong("startUs", 0L)
        val d = clip.optLong("durationUs", 1L).coerceAtLeast(1L)
        return ((atUs - s).toDouble() / d.toDouble()).coerceIn(0.0, 1.0)
    }

    internal fun mapClipSourceUs(clip: JSONObject, atUs: Long): Long {
        if (clip.optString("kind") == "image") return 0L
        val s = clip.optLong("startUs", 0L)
        val d = clip.optLong("durationUs", 1L).coerceAtLeast(1L)
        val srcStart = clip.optLong("sourceStartUs", 0L)
        val mediaDur = clip.optLong("mediaDurationUs", d).coerceAtLeast(1L)
        val local = (atUs - s).coerceIn(0L, d)
        val curve = clip.optJSONArray("speedCurve")
        val srcOffset = if (curve != null && curve.length() >= 2) {
            integrateSpeedCurve(curve, local.toDouble() / d.toDouble(), d)
        } else {
            val speed = clip.optDouble("speed", 1.0).coerceIn(0.05, 32.0)
            (local * speed).roundToInt().toLong()
        }
        return (srcStart + srcOffset).coerceIn(0L, max(0L, mediaDur - 10_000L))
    }

    private fun integrateSpeedCurve(curve: JSONArray, tEnd: Double, durUs: Long): Long {
        val pts = (0 until curve.length()).map { i ->
            val o = curve.getJSONObject(i)
            o.optDouble("at", 0.0) to o.optDouble("speed", 1.0)
        }.sortedBy { it.first }
        if (pts.isEmpty()) return (durUs * tEnd).toLong()
        val steps = 24
        var sum = 0.0
        for (i in 0 until steps) {
            val t = (i + 0.5) / steps * tEnd
            val spd = samplePiecewise(pts, t)
            sum += spd * (tEnd / steps)
        }
        return (sum * durUs).roundToInt().toLong()
    }

    private fun samplePiecewise(pts: List<Pair<Double, Double>>, t: Double): Double {
        if (t <= pts.first().first) return pts.first().second
        if (t >= pts.last().first) return pts.last().second
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]; val b = pts[i + 1]
            if (t in a.first..b.first) {
                val span = (b.first - a.first).coerceAtLeast(1e-6)
                val f = (t - a.first) / span
                return a.second + (b.second - a.second) * f
            }
        }
        return pts.last().second
    }

    internal fun sampleKeyed(clip: JSONObject, property: String, atNorm: Double, fallback: Double): Double {
        val keys = clip.optJSONArray("keys") ?: return fallback
        val matching = ArrayList<JSONObject>()
        for (i in 0 until keys.length()) {
            val k = keys.optJSONObject(i) ?: continue
            if (k.optString("property") == property) matching.add(k)
        }
        if (matching.isEmpty()) return fallback
        matching.sortBy { it.optDouble("at", 0.0) }
        if (atNorm <= matching.first().optDouble("at", 0.0)) return matching.first().optDouble("value", fallback)
        if (atNorm >= matching.last().optDouble("at", 1.0)) return matching.last().optDouble("value", fallback)
        for (i in 0 until matching.lastIndex) {
            val a = matching[i]
            val b = matching[i + 1]
            val t0 = a.optDouble("at", 0.0)
            val t1 = b.optDouble("at", 1.0)
            if (atNorm in t0..t1) {
                val span = (t1 - t0).coerceAtLeast(1e-6)
                val rawT = ((atNorm - t0) / span).coerceIn(0.0, 1.0)
                val eased = evalEase(b, rawT)
                val v0 = a.optDouble("value", fallback)
                val v1 = b.optDouble("value", fallback)
                return v0 + (v1 - v0) * eased
            }
        }
        return fallback
    }

    private fun evalEase(keyObj: JSONObject, x: Double): Double {
        val arr = keyObj.optJSONArray("ease") ?: return x
        if (arr.length() != 4) return x
        val x1 = arr.optDouble(0, 0.0); val y1 = arr.optDouble(1, 0.0)
        val x2 = arr.optDouble(2, 1.0); val y2 = arr.optDouble(3, 1.0)
        // Approximate cubic-bezier parameter t for x via Newton/bisection
        var lo = 0.0; var hi = 1.0; var t = x
        repeat(10) {
            t = 0.5 * (lo + hi)
            val mt = 1.0 - t
            val cx = 3 * mt * mt * t * x1 + 3 * mt * t * t * x2 + t * t * t
            if (cx < x) lo = t else hi = t
        }
        val mt = 1.0 - t
        return 3 * mt * mt * t * y1 + 3 * mt * t * t * y2 + t * t * t
    }

    private fun applyBlendMode(paint: Paint, blend: String) {
        if (Build.VERSION.SDK_INT >= 29) {
            paint.blendMode = when (blend) {
                "screen" -> BlendMode.SCREEN
                "darken" -> BlendMode.DARKEN
                "overlay" -> BlendMode.OVERLAY
                "multiply", "linearBurn" -> BlendMode.MULTIPLY
                "lighten" -> BlendMode.LIGHTEN
                "hardLight" -> BlendMode.HARD_LIGHT
                "softLight" -> BlendMode.SOFT_LIGHT
                "colorBurn" -> BlendMode.COLOR_BURN
                "colorDodge" -> BlendMode.COLOR_DODGE
                "add" -> BlendMode.PLUS
                "difference" -> BlendMode.DIFFERENCE
                "exclusion" -> BlendMode.EXCLUSION
                else -> BlendMode.SRC_OVER
            }
        }
    }

    private fun parseHexColor(hex: String, default: Int): Int {
        if (hex.isBlank()) return default
        return runCatching { Color.parseColor(hex) }.getOrDefault(default)
    }

    internal fun resolveMediaPath(projectPath: String, raw: String, allowProxy: Boolean = false): String {
        if (raw.isBlank()) return ""
        val f = File(raw)
        val abs = if (f.isAbsolute) f.absolutePath else File(projectPath, raw).absolutePath
        return if (allowProxy) VideoProxyManager.resolveForPreview(projectPath, abs) else abs
    }
}
