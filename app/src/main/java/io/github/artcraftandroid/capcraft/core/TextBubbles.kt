package io.github.artcraftandroid.capcraft.core

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared vector renderer for CapCraft text bubbles (used both in the video compositor/exporter and
 * in the Bubbles picker preview tiles so what the user picks matches the video 1:1).
 */
internal object TextBubbles {

    data class TailPad(val left: Float, val top: Float, val right: Float, val bottom: Float)

    fun tailSupportsShape(shape: String): Boolean = when (shape) {
        "speech", "oval", "thought", "cloud", "burst", "banner", "tag",
        "chat", "curved", "scream", "whisper", "note", "neon", "pixel" -> true
        else -> false
    }

    /** Extra pixels needed beyond the core bubble box so an extended rotated tail never clips. */
    fun extraTailPadding(
        shape: String,
        coreW: Float,
        coreH: Float,
        tailLength: Float,
        tailAngleDeg: Float,
        strokeW: Float,
    ): TailPad {
        val len = tailLength.coerceIn(0f, 2.2f)
        val (a, bb) = roundAxes(coreW.coerceAtLeast(8f), coreH.coerceAtLeast(8f))
        val hw = coreW / 2f
        val hh = coreH / 2f
        val unit = min(coreW, coreH).coerceAtLeast(12f)
        val (overX, overY) = when (shape) {
            "oval", "thought" -> (a - hw) to (bb - hh)
            "cloud" -> (a - hw + unit * 0.28f) to (bb - hh + unit * 0.28f)
            "burst", "scream" -> (a * 1.36f - hw) to (bb * 1.36f - hh)
            "banner" -> (coreH * 0.42f) to 0f
            "tag" -> (coreH * 0.44f) to 0f
            else -> 0f to 0f
        }
        val reach = if (tailSupportsShape(shape) && len > 0.01f) {
            unit * 0.90f * len + strokeW * 1.6f
        } else {
            strokeW * 1.6f
        }
        val rad = Math.toRadians(tailAngleDeg.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val baseX = max(0f, overX) + strokeW * 1.8f
        val baseY = max(0f, overY) + strokeW * 1.8f
        val l = baseX + max(0f, -dx) * reach
        val t = baseY + max(0f, -dy) * reach
        val r = baseX + max(0f, dx) * reach
        val b = baseY + max(0f, dy) * reach
        return TailPad(l, t, r, b)
    }

    /**
     * Exact tail tip offset relative to the center of a [coreW] x [coreH] bubble box.
     * Matches [draw] 1:1 so canvas handles and tail-pop animations align on the tip.
     */
    fun tailTipOffset(
        shape: String,
        coreW: Float,
        coreH: Float,
        tailLength: Float,
        tailAngleDeg: Float,
    ): Pair<Float, Float> {
        val w = coreW.coerceAtLeast(8f)
        val h = coreH.coerceAtLeast(8f)
        val len = tailLength.coerceIn(0f, 2.2f)
        val rad = Math.toRadians(tailAngleDeg.toDouble())
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val (a, bb) = roundAxes(w, h)
        val unit = min(w, h)
        val tailReach = unit * 0.85f * len

        fun rectEdge(hw: Float, hh: Float): Pair<Float, Float> {
            val sx = if (abs(dirX) > 1e-4f) hw / abs(dirX) else Float.MAX_VALUE
            val sy = if (abs(dirY) > 1e-4f) hh / abs(dirY) else Float.MAX_VALUE
            val s = min(sx, sy)
            return (dirX * s) to (dirY * s)
        }

        val (ex, ey) = when (shape) {
            "oval", "thought", "cloud" -> (a * dirX) to (bb * dirY)
            "burst" -> (a * 0.95f * dirX) to (bb * 0.95f * dirY)
            "scream" -> (a * 0.9f * dirX) to (bb * 0.9f * dirY)
            else -> rectEdge(w / 2f, h / 2f)
        }
        if (len <= 0.02f || !tailSupportsShape(shape)) return ex to ey
        return when (shape) {
            "thought" -> {
                val dotR1 = min(a, bb) * (0.17f + 0.03f * min(len, 1.5f))
                val dotR2 = dotR1 * 0.62f
                val dist1 = dotR1 * 1.4f + tailReach * 0.25f
                val dist2 = dist1 + dotR1 * 1.25f + tailReach * 0.35f
                val dist3 = dist2 + dotR2 * 1.3f + tailReach * 0.28f
                val d = if (len > 0.85f) dist3 else dist2
                (ex + dirX * d) to (ey + dirY * d)
            }
            "cloud" -> {
                val perim = (PI * (3 * (a + bb) - sqrt(((3 * a + bb) * (a + 3 * bb)).toDouble()))).toFloat()
                val count = (perim / max(min(a, bb) * 0.95f, 4f)).roundToInt().coerceIn(8, 26)
                val bump = perim / count * 0.62f
                val d = bump * 1.35f + tailReach * 0.72f
                (ex + dirX * d) to (ey + dirY * d)
            }
            else -> (ex + dirX * tailReach) to (ey + dirY * tailReach)
        }
    }

    /**
     * Inverse of [tailTipOffset]: computes (tailLength, tailAngleDeg) from a dragged offset
     * relative to the bubble core center.
     */
    fun tailLengthForPoint(
        shape: String,
        coreW: Float,
        coreH: Float,
        dxFromCore: Float,
        dyFromCore: Float,
    ): Pair<Float, Float> {
        val w = coreW.coerceAtLeast(8f)
        val h = coreH.coerceAtLeast(8f)
        val rawDeg = Math.toDegrees(atan2(dyFromCore.toDouble(), dxFromCore.toDouble())).toFloat()
        val angleDeg = ((rawDeg % 360f) + 360f) % 360f
        val rad = Math.toRadians(angleDeg.toDouble())
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val (a, bb) = roundAxes(w, h)

        val (ex, ey) = when (shape) {
            "oval", "thought", "cloud" -> (a * dirX) to (bb * dirY)
            "burst" -> (a * 0.95f * dirX) to (bb * 0.95f * dirY)
            "scream" -> (a * 0.9f * dirX) to (bb * 0.9f * dirY)
            else -> {
                val sx = if (abs(dirX) > 1e-4f) (w / 2f) / abs(dirX) else Float.MAX_VALUE
                val sy = if (abs(dirY) > 1e-4f) (h / 2f) / abs(dirY) else Float.MAX_VALUE
                val s = min(sx, sy)
                (dirX * s) to (dirY * s)
            }
        }
        val edgeDist = hypot(ex, ey)
        val dist = hypot(dxFromCore, dyFromCore)
        val rawExtra = dist - edgeDist
        val unit = min(w, h).coerceAtLeast(12f)
        val denom = (unit * 0.85f).coerceAtLeast(1f)
        val len = when (shape) {
            "cloud" -> {
                val perim = (PI * (3 * (a + bb) - sqrt(((3 * a + bb) * (a + 3 * bb)).toDouble()))).toFloat()
                val count = (perim / max(min(a, bb) * 0.95f, 4f)).roundToInt().coerceIn(8, 26)
                val bump = perim / count * 0.62f
                if (rawExtra <= bump * 0.45f) 0f else ((rawExtra - bump * 1.15f) / (denom * 0.72f)).coerceIn(0.05f, 2.2f)
            }
            "thought" -> {
                val dotR1 = min(a, bb) * 0.19f
                val baseGap = dotR1 * 2.5f
                if (rawExtra <= dotR1 * 0.6f) 0f else ((rawExtra - baseGap * 0.65f) / (denom * 0.82f)).coerceIn(0.05f, 2.2f)
            }
            else -> {
                if (rawExtra <= 2f) 0f else (rawExtra / denom).coerceIn(0.05f, 2.2f)
            }
        }
        return len to angleDeg
    }

    /** Draws the complete bubble body + rotated/scaled tail around [box]. */
    fun draw(
        canvas: Canvas,
        box: RectF,
        shape: String,
        plateColor: Int,
        outlineColor: Int?,
        strokePx: Float,
        cornerRadius: Float,
        tailLength: Float = 1f,
        tailAngleDeg: Float = 125f,
    ) {
        val w = box.width().coerceAtLeast(8f)
        val h = box.height().coerceAtLeast(8f)
        val cx = box.centerX()
        val cy = box.centerY()
        val len = tailLength.coerceIn(0f, 2.2f)
        val rad = Math.toRadians(tailAngleDeg.toDouble())
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val perpX = -dirY
        val perpY = dirX

        val (a, bb) = roundAxes(w, h)
        val unit = min(w, h)
        val tailReach = unit * 0.85f * len
        val baseHalf = (unit * 0.22f).coerceIn(4f, min(w, h) * 0.36f)

        fun perimeterPoint(angleRad: Double, rx: Float, ry: Float): Pair<Float, Float> {
            val ux = cos(angleRad).toFloat()
            val uy = sin(angleRad).toFloat()
            return (cx + rx * ux) to (cy + ry * uy)
        }

        fun rectEdgePoint(halfW: Float, halfH: Float, dx: Float, dy: Float): Pair<Float, Float> {
            val sx = if (abs(dx) > 1e-4f) halfW / abs(dx) else Float.MAX_VALUE
            val sy = if (abs(dy) > 1e-4f) halfH / abs(dy) else Float.MAX_VALUE
            val s = min(sx, sy)
            return (cx + dx * s) to (cy + dy * s)
        }

        fun polygon(vararg pts: Pair<Float, Float>): Path = Path().apply {
            pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
            close()
        }

        fun roundRectPath(rect: RectF, r: Float) = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
        fun ovalPath(rx: Float, ry: Float) = Path().apply { addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW) }

        fun pointedTail(rx: Float, ry: Float, isRect: Boolean, curved: Boolean = false): Path {
            val (edgeX, edgeY) = if (isRect) rectEdgePoint(rx, ry, dirX, dirY) else perimeterPoint(rad, rx, ry)
            val anchorX = cx + (edgeX - cx) * 0.72f
            val anchorY = cy + (edgeY - cy) * 0.72f
            val tipX = edgeX + dirX * tailReach
            val tipY = edgeY + dirY * tailReach
            return if (!curved) {
                polygon(
                    (anchorX + perpX * baseHalf) to (anchorY + perpY * baseHalf),
                    (anchorX - perpX * baseHalf) to (anchorY - perpY * baseHalf),
                    tipX to tipY,
                )
            } else {
                val bend = tailReach * 0.38f
                val ctrlX = (anchorX + tipX) * 0.5f + perpX * bend
                val ctrlY = (anchorY + tipY) * 0.5f + perpY * bend
                Path().apply {
                    moveTo(anchorX + perpX * baseHalf * 0.9f, anchorY + perpY * baseHalf * 0.9f)
                    quadTo(ctrlX + perpX * baseHalf * 0.35f, ctrlY + perpY * baseHalf * 0.35f, tipX, tipY)
                    quadTo(ctrlX - perpX * baseHalf * 0.25f, ctrlY - perpY * baseHalf * 0.25f, anchorX - perpX * baseHalf * 0.9f, anchorY - perpY * baseHalf * 0.9f)
                    close()
                }
            }
        }

        val paths = ArrayList<Path>()
        var dashed = false
        var neonGlow = false
        var noteFold: Path? = null

        when (shape) {
            "speech" -> {
                val r = min(cornerRadius.coerceAtLeast(unit * 0.22f), min(w, h) * 0.45f)
                paths.add(roundRectPath(box, r))
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true))
            }
            "oval" -> {
                paths.add(ovalPath(a, bb))
                if (len > 0.02f) paths.add(pointedTail(a, bb, isRect = false))
            }
            "chat" -> {
                val r = min(h * 0.42f, w * 0.28f).coerceAtLeast(cornerRadius)
                paths.add(roundRectPath(box, r))
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true, curved = true))
            }
            "curved" -> {
                val r = min(h * 0.46f, w * 0.3f).coerceAtLeast(cornerRadius)
                paths.add(roundRectPath(box, r))
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true, curved = true))
            }
            "thought" -> {
                paths.add(ovalPath(a, bb))
                if (len > 0.02f) {
                    val (ex, ey) = perimeterPoint(rad, a, bb)
                    val dotR1 = min(a, bb) * (0.17f + 0.03f * min(len, 1.5f))
                    val dotR2 = dotR1 * 0.62f
                    val dotR3 = dotR1 * 0.38f
                    val dist1 = dotR1 * 1.4f + tailReach * 0.25f
                    val dist2 = dist1 + dotR1 * 1.25f + tailReach * 0.35f
                    paths.add(Path().apply { addCircle(ex + dirX * dist1, ey + dirY * dist1, dotR1, Path.Direction.CW) })
                    paths.add(Path().apply { addCircle(ex + dirX * dist2, ey + dirY * dist2, dotR2, Path.Direction.CW) })
                    if (len > 0.85f) {
                        val dist3 = dist2 + dotR2 * 1.3f + tailReach * 0.28f
                        paths.add(Path().apply { addCircle(ex + dirX * dist3, ey + dirY * dist3, dotR3, Path.Direction.CW) })
                    }
                }
            }
            "cloud" -> {
                val perim = (PI * (3 * (a + bb) - sqrt(((3 * a + bb) * (a + 3 * bb)).toDouble()))).toFloat()
                val count = (perim / max(min(a, bb) * 0.95f, 4f)).roundToInt().coerceIn(8, 26)
                val bump = perim / count * 0.62f
                paths.add(ovalPath(a, bb))
                for (i in 0 until count) {
                    val ang = i.toDouble() / count * 2.0 * PI
                    val px = (cx + a * cos(ang)).toFloat()
                    val py = (cy + bb * sin(ang)).toFloat()
                    paths.add(Path().apply { addCircle(px, py, bump, Path.Direction.CW) })
                }
                if (len > 0.02f) {
                    val (ex, ey) = perimeterPoint(rad, a, bb)
                    val r1 = bump * 0.72f
                    val r2 = bump * 0.45f
                    paths.add(Path().apply { addCircle(ex + dirX * (bump + tailReach * 0.32f), ey + dirY * (bump + tailReach * 0.32f), r1, Path.Direction.CW) })
                    paths.add(Path().apply { addCircle(ex + dirX * (bump * 1.35f + tailReach * 0.72f), ey + dirY * (bump * 1.35f + tailReach * 0.72f), r2, Path.Direction.CW) })
                }
            }
            "burst" -> {
                val spikes = 16
                val pts = (0 until spikes * 2).map { i ->
                    val ang = i.toDouble() / (spikes * 2) * 2.0 * PI
                    val (sx, sy) = if (i % 2 == 0) 1.24f to 1.30f else 1.01f to 1.01f
                    (cx + a * sx * cos(ang).toFloat()) to (cy + bb * sy * sin(ang).toFloat())
                }
                paths.add(polygon(*pts.toTypedArray()))
                if (len > 0.02f) paths.add(pointedTail(a * 0.95f, bb * 0.95f, isRect = false))
            }
            "scream" -> {
                val spikes = 22
                val pts = (0 until spikes * 2).map { i ->
                    val ang = i.toDouble() / (spikes * 2) * 2.0 * PI
                    val jitter = if (i % 2 == 0) 1.26f + 0.09f * sin(i * 1.7f) else 0.96f
                    (cx + a * jitter * cos(ang).toFloat()) to (cy + bb * jitter * sin(ang).toFloat())
                }
                paths.add(polygon(*pts.toTypedArray()))
                if (len > 0.02f) paths.add(pointedTail(a * 0.9f, bb * 0.9f, isRect = false))
            }
            "whisper" -> {
                dashed = true
                val r = min(cornerRadius.coerceAtLeast(unit * 0.26f), min(w, h) * 0.45f)
                paths.add(roundRectPath(box, r))
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true))
            }
            "banner" -> {
                val end = h * 0.34f
                val notch = h * 0.22f
                paths.add(
                    polygon(
                        (box.left - end) to box.top,
                        (box.right + end) to box.top,
                        (box.right + end - notch) to cy,
                        (box.right + end) to box.bottom,
                        (box.left - end) to box.bottom,
                        (box.left - end + notch) to cy,
                    ),
                )
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true))
            }
            "tag" -> {
                val tip = h * 0.38f
                val poly = polygon(
                    (box.left - tip) to cy,
                    box.left to box.top,
                    box.right to box.top,
                    box.right to box.bottom,
                    box.left to box.bottom,
                )
                paths.add(poly)
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true))
            }
            "note" -> {
                val fold = min(w, h) * 0.26f
                paths.add(
                    polygon(
                        box.left to box.top,
                        box.right to box.top,
                        box.right to (box.bottom - fold),
                        (box.right - fold) to box.bottom,
                        box.left to box.bottom,
                    ),
                )
                noteFold = polygon(
                    (box.right - fold) to (box.bottom - fold),
                    box.right to (box.bottom - fold),
                    (box.right - fold) to box.bottom,
                )
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true))
            }
            "neon" -> {
                neonGlow = true
                val r = min(cornerRadius.coerceAtLeast(unit * 0.24f), min(w, h) * 0.45f)
                paths.add(roundRectPath(box, r))
                if (len > 0.02f) paths.add(pointedTail(w / 2f, h / 2f, isRect = true))
            }
            "pixel" -> {
                val step = max(3f, (unit * 0.11f).roundToInt().toFloat())
                paths.add(
                    polygon(
                        (box.left + step) to box.top,
                        (box.right - step) to box.top,
                        (box.right - step) to (box.top + step),
                        box.right to (box.top + step),
                        box.right to (box.bottom - step),
                        (box.right - step) to (box.bottom - step),
                        (box.right - step) to box.bottom,
                        (box.left + step) to box.bottom,
                        (box.left + step) to (box.bottom - step),
                        box.left to (box.bottom - step),
                        box.left to (box.top + step),
                        (box.left + step) to (box.top + step),
                    ),
                )
                if (len > 0.02f) {
                    val (ex, ey) = rectEdgePoint(w / 2f, h / 2f, dirX, dirY)
                    val m1x = ex + dirX * tailReach * 0.42f
                    val m1y = ey + dirY * tailReach * 0.42f
                    val tipX = ex + dirX * tailReach
                    val tipY = ey + dirY * tailReach
                    val b1 = RectF(cx + (ex - cx) * 0.65f - step, cy + (ey - cy) * 0.65f - step, cx + (ex - cx) * 0.65f + step, cy + (ey - cy) * 0.65f + step)
                    val b2 = RectF(m1x - step * 0.72f, m1y - step * 0.72f, m1x + step * 0.72f, m1y + step * 0.72f)
                    val b3 = RectF(tipX - step * 0.46f, tipY - step * 0.46f, tipX + step * 0.46f, tipY + step * 0.46f)
                    paths.add(Path().apply { addRect(b1, Path.Direction.CW) })
                    paths.add(Path().apply { addRect(b2, Path.Direction.CW) })
                    paths.add(Path().apply { addRect(b3, Path.Direction.CW) })
                }
            }
            else -> {
                paths.add(roundRectPath(box, cornerRadius))
            }
        }

        val effectiveStroke = max(2f, strokePx)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = plateColor
        }

        if (neonGlow && outlineColor != null) {
            val haloColor = Color.argb(95, Color.red(outlineColor), Color.green(outlineColor), Color.blue(outlineColor))
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = effectiveStroke * 3.4f
                strokeJoin = Paint.Join.ROUND
                color = haloColor
            }
            paths.forEach { canvas.drawPath(it, haloPaint) }
        }

        if (outlineColor != null) {
            val outPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = outlineColor
                strokeWidth = effectiveStroke * 2f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                if (dashed) {
                    pathEffect = DashPathEffect(floatArrayOf(effectiveStroke * 2.8f, effectiveStroke * 2.0f), 0f)
                }
            }
            paths.forEach { canvas.drawPath(it, outPaint) }
        }

        if (Color.alpha(plateColor) > 0) {
            paths.forEach { canvas.drawPath(it, fillPaint) }
        }

        // Extra crisp edge accent for dashed/neon without losing tail union
        if ((dashed || neonGlow) && outlineColor != null) {
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = outlineColor
                strokeWidth = effectiveStroke * 0.9f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                if (dashed) pathEffect = DashPathEffect(floatArrayOf(effectiveStroke * 2.8f, effectiveStroke * 2.0f), 0f)
            }
            paths.firstOrNull()?.let { canvas.drawPath(it, rim) }
        }

        noteFold?.let { foldPath ->
            val foldColor = Color.argb(
                235,
                (Color.red(plateColor) * 0.78f).roundToInt(),
                (Color.green(plateColor) * 0.78f).roundToInt(),
                (Color.blue(plateColor) * 0.78f).roundToInt(),
            )
            canvas.drawPath(foldPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = foldColor })
            outlineColor?.let { oc ->
                canvas.drawPath(
                    foldPath,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        color = oc
                        strokeWidth = effectiveStroke * 0.8f
                        strokeJoin = Paint.Join.ROUND
                    },
                )
            }
        }
    }

    /** Exact rounded oval semi-axes matching a [w] x [h] box (from engine's roundAxes). */
    fun roundAxes(w: Float, h: Float): Pair<Float, Float> {
        val hw = w / 2f
        val hh = h / 2f
        var low = 0f
        var high = max(hw, hh).coerceAtLeast(1f)
        repeat(24) {
            val mid = (low + high) / 2f
            val rx = hw / (hw + mid)
            val ry = hh / (hh + mid)
            if (rx * rx + ry * ry > 1f) low = mid else high = mid
        }
        return (hw + high) to (hh + high)
    }
}
