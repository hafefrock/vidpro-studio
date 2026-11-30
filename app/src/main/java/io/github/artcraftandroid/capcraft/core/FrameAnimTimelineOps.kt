package io.github.artcraftandroid.capcraft.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import java.util.UUID
import kotlin.math.cos

enum class AnimTweenEasing(val id: String, val label: String) {
    LINEAR("linear", "Linear"),
    EASE_IN_OUT("ease_in_out", "Halus"),
    EASE_OUT("ease_out", "Melambat");

    fun apply(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return when (this) {
            LINEAR -> c
            EASE_IN_OUT -> (0.5 - 0.5 * cos(c * Math.PI)).toFloat()
            EASE_OUT -> 1f - (1f - c) * (1f - c)
        }
    }
}

data class AnimTweenKeyframe(
    val centerX: Float,
    val centerY: Float,
    val scale: Float,
    val rotationDeg: Float,
    val flipX: Boolean,
    val flipY: Boolean,
)

/** Pure math & timeline helpers for Auto-Tweening, Reverse, and Boomerang frame operations. */
object FrameAnimTimelineOps {
    fun bezierPoint(p0: Float, ctrl: Float, p1: Float, t: Float): Float {
        val inv = 1f - t
        return inv * inv * p0 + 2f * inv * t * ctrl + t * t * p1
    }

    fun interpolate(
        start: AnimTweenKeyframe,
        end: AnimTweenKeyframe,
        rawT: Float,
        easing: AnimTweenEasing,
        controlPoint: Pair<Float, Float>? = null,
    ): AnimTweenKeyframe {
        val t = easing.apply(rawT)
        val cx = if (controlPoint != null) {
            bezierPoint(start.centerX, controlPoint.first, end.centerX, t)
        } else {
            start.centerX + (end.centerX - start.centerX) * t
        }
        val cy = if (controlPoint != null) {
            bezierPoint(start.centerY, controlPoint.second, end.centerY, t)
        } else {
            start.centerY + (end.centerY - start.centerY) * t
        }
        val sc = start.scale + (end.scale - start.scale) * t
        // Shortest angular interpolation across -180..180 wraparound
        val dRot = (((end.rotationDeg - start.rotationDeg) + 540f) % 360f + 360f) % 360f - 180f
        val rot = start.rotationDeg + dRot * t
        return AnimTweenKeyframe(
            centerX = cx,
            centerY = cy,
            scale = sc.coerceIn(0.15f, 5f),
            rotationDeg = rot,
            flipX = if (t < 0.5f) start.flipX else end.flipX,
            flipY = if (t < 0.5f) start.flipY else end.flipY,
        )
    }

    fun reverseFrames(frames: List<AnimFrameSpec>): List<AnimFrameSpec> = frames.reversed()

    /**
     * Generates ping-pong Boomerang return frames (`[0, 1, 2, 3] -> [0, 1, 2, 3, 2', 1']`)
     * by safely duplicating the middle frames onto disk with fresh frame IDs.
     */
    fun applyBoomerang(context: Context, spec: FrameAnimSpec): List<AnimFrameSpec> {
        val src = spec.frames
        if (src.size < 2) return src
        val mirrorTargets = if (src.size >= 3) {
            src.subList(1, src.size - 1).reversed()
        } else {
            listOf(src.first())
        }
        val out = src.toMutableList()
        mirrorTargets.forEach { orig ->
            val copyFrame = AnimFrameSpec(
                id = "f-${UUID.randomUUID().toString().take(6)}",
                holdFrames = orig.holdFrames,
            )
            FrameAnimEngine.duplicateFrameFiles(context, spec, orig.id, copyFrame.id)
            out.add(copyFrame)
        }
        return out
    }

    /**
     * Generates [midSteps] intermediate frames + 1 end frame after [insertAfterIndex],
     * stamping [floatingBmp] at interpolated transforms onto [activeLayerId] while keeping other layers intact.
     */
    fun generateTweenFrames(
        context: Context,
        spec: FrameAnimSpec,
        baseWorkBmp: Bitmap,
        baseFrame: AnimFrameSpec,
        activeLayerId: String,
        floatingBmp: Bitmap,
        start: AnimTweenKeyframe,
        end: AnimTweenKeyframe,
        midSteps: Int,
        easing: AnimTweenEasing,
        insertAfterIndex: Int,
        controlPoint: Pair<Float, Float>? = null,
    ): List<AnimFrameSpec> {
        val cw = spec.canvasW
        val ch = spec.canvasH
        val bw = floatingBmp.width.toFloat().coerceAtLeast(1f)
        val bh = floatingBmp.height.toFloat().coerceAtLeast(1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        fun stampOntoLayer(targetBmp: Bitmap, kf: AnimTweenKeyframe) {
            val c = Canvas(targetBmp)
            val m = Matrix().apply {
                postTranslate(-bw * 0.5f, -bh * 0.5f)
                postScale(if (kf.flipX) -kf.scale else kf.scale, if (kf.flipY) -kf.scale else kf.scale)
                postRotate(kf.rotationDeg)
                postTranslate(kf.centerX, kf.centerY)
            }
            c.drawBitmap(floatingBmp, m, paint)
        }

        // Clean background plate (baseWorkBmp already had selection cut out)
        val cleanBg = baseWorkBmp.copy(Bitmap.Config.ARGB_8888, false)

        // 1. Stamp start key onto current baseWorkBmp and flush baseFrame
        stampOntoLayer(baseWorkBmp, start)
        val startDest = FrameAnimEngine.layerFile(context, spec.animDirId, baseFrame.id, activeLayerId)
        FrameAnimEngine.saveBitmap(baseWorkBmp, startDest)
        FrameAnimEngine.rebuildComposite(context, spec, baseFrame.id)

        // 2. Generate intermediate + end frames
        val totalNew = midSteps.coerceIn(1, 10) + 1 // midSteps + end keyframe
        val created = ArrayList<AnimFrameSpec>(totalNew)
        val scratch = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val scratchCanvas = Canvas(scratch)

        for (step in 1..totalNew) {
            val t = step.toFloat() / totalNew.toFloat()
            val kf = if (step == totalNew) end else interpolate(start, end, t, easing, controlPoint)
            val newFrame = AnimFrameSpec(id = "f-${UUID.randomUUID().toString().take(6)}", holdFrames = 1)
            // Copy all non-active layers from baseFrame so backgrounds/props stay intact
            spec.layers.forEach { layer ->
                if (layer.id != activeLayerId) {
                    val srcLf = FrameAnimEngine.layerFile(context, spec.animDirId, baseFrame.id, layer.id)
                    if (srcLf.exists()) {
                        val dstLf = FrameAnimEngine.layerFile(context, spec.animDirId, newFrame.id, layer.id)
                        runCatching { srcLf.copyTo(dstLf, overwrite = true) }
                        FrameAnimEngine.invalidate(dstLf.absolutePath)
                    }
                }
            }
            scratchCanvas.drawColor(0, PorterDuff.Mode.CLEAR)
            scratchCanvas.drawBitmap(cleanBg, 0f, 0f, null)
            stampOntoLayer(scratch, kf)
            val dstActive = FrameAnimEngine.layerFile(context, spec.animDirId, newFrame.id, activeLayerId)
            FrameAnimEngine.saveBitmap(scratch, dstActive)
            FrameAnimEngine.rebuildComposite(context, spec, newFrame.id)
            created.add(newFrame)
        }

        if (!scratch.isRecycled) scratch.recycle()
        if (!cleanBg.isRecycled) cleanBg.recycle()

        val resultFrames = spec.frames.toMutableList()
        val insertPos = (insertAfterIndex + 1).coerceIn(0, resultFrames.size)
        resultFrames.addAll(insertPos, created)
        return resultFrames
    }
}
