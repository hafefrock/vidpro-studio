package io.github.artcraftandroid.capcraft.ui.character

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class FrameTool {
    BRUSH,
    ERASER,
    FILL,
    LASSO,
    MOVE,
    SHAPE,
    TEXT,
    PICKER,
}

enum class AnimSymmetryMode(val label: String, val shortLabel: String) {
    OFF("Off", "Off"),
    VERTICAL("Vertikal |", "|"),
    HORIZONTAL("Horisontal —", "—"),
    QUAD("4 Arah +", "+"),
}

enum class SnappedShapeKind(val label: String) {
    LINE("Garis"),
    CIRCLE("Lingkaran"),
    ELLIPSE("Elips"),
}

data class HoldSnapResult(
    val kind: SnappedShapeKind,
    val start: Offset,
    val end: Offset,
    val center: Offset,
    val rx: Float,
    val ry: Float,
)

enum class ShapeSubTool(val label: String) {
    LINE("Line"),
    CIRCLE("Circle"),
    RECT("Rect"),
}

enum class AnimBrushStyle(
    val label: String,
    val shortLabel: String,
) {
    INK("Ink Pen", "Ink"),
    PENCIL("Pencil", "Pencil"),
    MARKER("Marker", "Marker"),
    GLOW("Glow / Air", "Glow"),
}

/**
 * Pure-Kotlin 2D animation brush engine for Redmi A3 / Helio G36:
 * - Ink Pen: crisp solid round vector-like ink line
 * - Pencil: procedural graphite tooth via cached 64x64 grain BitmapShader
 * - Marker: translucent chisel-like layering stroke (alpha builds on overlap)
 * - Glow / Airbrush: dual-pass feathered radial glow + airbrush shading
 */
object FrameAnimBrushes {

    private val pencilGrainShader: BitmapShader by lazy {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        var seed = 0x51A7F3C9
        for (y in 0 until size) {
            for (x in 0 until size) {
                seed = seed * 1664525 + 1013904223
                val n1 = (seed ushr 24) and 0xFF
                seed = seed * 1664525 + 1013904223
                val n2 = (seed ushr 24) and 0xFF
                // Organic paper tooth: mostly solid core with textured micro-pits
                val tooth = ((n1 * 2 + n2) / 3)
                val alpha = when {
                    tooth < 42 -> 55
                    tooth < 95 -> 135
                    tooth < 165 -> 215
                    else -> 255
                }
                pixels[y * size + x] = AndroidColor.argb(alpha, 255, 255, 255)
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    fun createEraserPaint(brushSize: Float): AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
        strokeWidth = brushSize
        style = AndroidPaint.Style.STROKE
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        color = AndroidColor.TRANSPARENT
    }

    fun createShapePaint(brushColor: Color, brushSize: Float, brushAlpha: Float, filled: Boolean): AndroidPaint {
        val base = brushColor.toArgb()
        return AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            strokeWidth = brushSize
            style = if (filled) AndroidPaint.Style.FILL else AndroidPaint.Style.STROKE
            color = AndroidColor.argb(
                (255f * brushAlpha).roundToInt().coerceIn(10, 255),
                AndroidColor.red(base),
                AndroidColor.green(base),
                AndroidColor.blue(base),
            )
        }
    }

    fun drawDot(
        canvas: AndroidCanvas,
        cx: Float,
        cy: Float,
        brushStyle: AnimBrushStyle,
        brushColor: Color,
        brushSize: Float,
        brushAlpha: Float,
        isEraser: Boolean,
    ) {
        if (isEraser) {
            val p = createEraserPaint(brushSize).apply { style = AndroidPaint.Style.FILL }
            canvas.drawCircle(cx, cy, brushSize * 0.5f, p)
            return
        }
        val base = brushColor.toArgb()
        val r = AndroidColor.red(base)
        val g = AndroidColor.green(base)
        val b = AndroidColor.blue(base)
        when (brushStyle) {
            AnimBrushStyle.INK -> {
                val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.FILL
                    color = AndroidColor.argb((255f * brushAlpha).roundToInt().coerceIn(10, 255), r, g, b)
                }
                canvas.drawCircle(cx, cy, brushSize * 0.5f, p)
            }
            AnimBrushStyle.PENCIL -> {
                val p = pencilPaint(r, g, b, brushSize, brushAlpha).apply { style = AndroidPaint.Style.FILL }
                canvas.drawCircle(cx, cy, brushSize * 0.48f, p)
            }
            AnimBrushStyle.MARKER -> {
                val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.FILL
                    val a = (255f * brushAlpha * 0.55f).roundToInt().coerceIn(14, 210)
                    color = AndroidColor.argb(a, r, g, b)
                }
                val half = brushSize * 0.46f
                canvas.drawRoundRect(cx - half, cy - half, cx + half, cy + half, half * 0.35f, half * 0.35f, p)
            }
            AnimBrushStyle.GLOW -> {
                val outer = glowOuterPaint(r, g, b, brushSize, brushAlpha).apply { style = AndroidPaint.Style.FILL }
                val inner = glowInnerPaint(r, g, b, brushSize, brushAlpha).apply { style = AndroidPaint.Style.FILL }
                canvas.drawCircle(cx, cy, brushSize * 0.68f, outer)
                canvas.drawCircle(cx, cy, brushSize * 0.34f, inner)
            }
        }
    }

    fun drawStrokePath(
        canvas: AndroidCanvas,
        path: AndroidPath,
        brushStyle: AnimBrushStyle,
        brushColor: Color,
        brushSize: Float,
        brushAlpha: Float,
        isEraser: Boolean,
    ) {
        if (isEraser) {
            canvas.drawPath(path, createEraserPaint(brushSize))
            return
        }
        val base = brushColor.toArgb()
        val r = AndroidColor.red(base)
        val g = AndroidColor.green(base)
        val b = AndroidColor.blue(base)
        when (brushStyle) {
            AnimBrushStyle.INK -> {
                val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    strokeCap = AndroidPaint.Cap.ROUND
                    strokeJoin = AndroidPaint.Join.ROUND
                    strokeWidth = brushSize
                    style = AndroidPaint.Style.STROKE
                    color = AndroidColor.argb((255f * brushAlpha).roundToInt().coerceIn(10, 255), r, g, b)
                }
                canvas.drawPath(path, p)
            }
            AnimBrushStyle.PENCIL -> {
                canvas.drawPath(path, pencilPaint(r, g, b, brushSize, brushAlpha))
            }
            AnimBrushStyle.MARKER -> {
                val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    strokeCap = AndroidPaint.Cap.SQUARE
                    strokeJoin = AndroidPaint.Join.BEVEL
                    strokeWidth = brushSize * 1.08f
                    style = AndroidPaint.Style.STROKE
                    val a = (255f * brushAlpha * 0.55f).roundToInt().coerceIn(14, 210)
                    color = AndroidColor.argb(a, r, g, b)
                }
                canvas.drawPath(path, p)
            }
            AnimBrushStyle.GLOW -> {
                canvas.drawPath(path, glowOuterPaint(r, g, b, brushSize, brushAlpha))
                canvas.drawPath(path, glowInnerPaint(r, g, b, brushSize, brushAlpha))
            }
        }
    }

    private fun pencilPaint(r: Int, g: Int, b: Int, brushSize: Float, brushAlpha: Float): AndroidPaint {
        val alphaScale = (brushAlpha * 0.92f).coerceIn(0.08f, 1f)
        return AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            strokeWidth = max(1.5f, brushSize * 0.88f)
            style = AndroidPaint.Style.STROKE
            shader = pencilGrainShader
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        0f, 0f, 0f, 0f, r.toFloat(),
                        0f, 0f, 0f, 0f, g.toFloat(),
                        0f, 0f, 0f, 0f, b.toFloat(),
                        0f, 0f, 0f, alphaScale, 0f,
                    ),
                ),
            )
            maskFilter = BlurMaskFilter(0.75f, BlurMaskFilter.Blur.NORMAL)
        }
    }

    private fun glowOuterPaint(r: Int, g: Int, b: Int, brushSize: Float, brushAlpha: Float): AndroidPaint =
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            strokeWidth = brushSize * 1.45f
            style = AndroidPaint.Style.STROKE
            color = AndroidColor.argb((255f * brushAlpha * 0.44f).roundToInt().coerceIn(8, 220), r, g, b)
            maskFilter = BlurMaskFilter(max(2.5f, brushSize * 0.52f), BlurMaskFilter.Blur.NORMAL)
        }

    private fun glowInnerPaint(r: Int, g: Int, b: Int, brushSize: Float, brushAlpha: Float): AndroidPaint =
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            strokeWidth = max(1.5f, brushSize * 0.65f)
            style = AndroidPaint.Style.STROKE
            // Slightly brighter core for radiant FX / soft airbrush center
            val cr = (r + (255 - r) * 0.35f).roundToInt().coerceIn(0, 255)
            val cg = (g + (255 - g) * 0.35f).roundToInt().coerceIn(0, 255)
            val cb = (b + (255 - b) * 0.35f).roundToInt().coerceIn(0, 255)
            color = AndroidColor.argb((255f * brushAlpha * 0.85f).roundToInt().coerceIn(12, 245), cr, cg, cb)
            maskFilter = BlurMaskFilter(max(1.2f, brushSize * 0.18f), BlurMaskFilter.Blur.NORMAL)
        }

    /** EMA stroke stabilizer: 0f = raw instant input, 0.9f = heavy silky smoothing. */
    fun stabilizePoint(prevSmoothed: Offset, target: Offset, stabilizer: Float): Offset {
        if (stabilizer <= 0.02f) return target
        val follow = (1f - stabilizer * 0.86f).coerceIn(0.10f, 1f)
        return Offset(
            prevSmoothed.x + (target.x - prevSmoothed.x) * follow,
            prevSmoothed.y + (target.y - prevSmoothed.y) * follow,
        )
    }

    /** Returns mirrored counterpart artboard coordinates (excluding the original [pt]). */
    fun mirrorPoints(pt: Offset, artW: Float, artH: Float, mode: AnimSymmetryMode): List<Offset> = when (mode) {
        AnimSymmetryMode.OFF -> emptyList()
        AnimSymmetryMode.VERTICAL -> listOf(Offset(artW - pt.x, pt.y))
        AnimSymmetryMode.HORIZONTAL -> listOf(Offset(pt.x, artH - pt.y))
        AnimSymmetryMode.QUAD -> listOf(
            Offset(artW - pt.x, pt.y),
            Offset(pt.x, artH - pt.y),
            Offset(artW - pt.x, artH - pt.y),
        )
    }

    /**
     * Pure-Kotlin Hold-to-Snap geometry detector:
     * Recognizes straight lines and closed circular/elliptical loops from captured brush points.
     */
    fun detectHoldSnap(points: List<Offset>): HoldSnapResult? {
        if (points.size < 6) return null
        val start = points.first()
        val end = points.last()
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var pathLen = 0f
        for (i in points.indices) {
            val p = points[i]
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
            if (i > 0) {
                pathLen += hypot(p.x - points[i - 1].x, p.y - points[i - 1].y)
            }
        }
        if (pathLen < 24f) return null

        val endDist = hypot(end.x - start.x, end.y - start.y)
        val bw = (maxX - minX).coerceAtLeast(1f)
        val bh = (maxY - minY).coerceAtLeast(1f)
        val diag = hypot(bw, bh)

        // 1. Straight line check: endpoints sufficiently apart and low max perpendicular deviation
        if (endDist >= 24f && pathLen <= endDist * 1.28f) {
            val dx = end.x - start.x
            val dy = end.y - start.y
            val lenSq = dx * dx + dy * dy
            var maxPerp = 0f
            for (p in points) {
                val t = (((p.x - start.x) * dx + (p.y - start.y) * dy) / lenSq).coerceIn(0f, 1f)
                val projX = start.x + t * dx
                val projY = start.y + t * dy
                val d = hypot(p.x - projX, p.y - projY)
                if (d > maxPerp) maxPerp = d
            }
            if (maxPerp <= max(9f, endDist * 0.085f)) {
                return HoldSnapResult(
                    kind = SnappedShapeKind.LINE,
                    start = start,
                    end = end,
                    center = Offset((start.x + end.x) * 0.5f, (start.y + end.y) * 0.5f),
                    rx = endDist * 0.5f,
                    ry = 0f,
                )
            }
        }

        // 2. Closed circle / ellipse check
        if (bw >= 18f && bh >= 18f && endDist <= max(28f, diag * 0.36f)) {
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val rx = bw * 0.5f
            val ry = bh * 0.5f
            var errSum = 0f
            for (p in points) {
                val nx = (p.x - cx) / rx
                val ny = (p.y - cy) / ry
                val rad = hypot(nx, ny)
                errSum += abs(rad - 1f)
            }
            val meanErr = errSum / points.size
            if (meanErr <= 0.28f) {
                val aspectDiff = abs(rx - ry) / max(rx, ry)
                return if (aspectDiff <= 0.22f) {
                    val r = (rx + ry) * 0.5f
                    HoldSnapResult(SnappedShapeKind.CIRCLE, start, end, Offset(cx, cy), r, r)
                } else {
                    HoldSnapResult(SnappedShapeKind.ELLIPSE, start, end, Offset(cx, cy), rx, ry)
                }
            }
        }
        return null
    }

    fun buildHoldSnapPath(res: HoldSnapResult, flipX: Boolean = false, flipY: Boolean = false, artW: Float = 0f, artH: Float = 0f): AndroidPath {
        fun mapPt(p: Offset) = Offset(if (flipX) artW - p.x else p.x, if (flipY) artH - p.y else p.y)
        return AndroidPath().apply {
            when (res.kind) {
                SnappedShapeKind.LINE -> {
                    val a = mapPt(res.start)
                    val b = mapPt(res.end)
                    moveTo(a.x, a.y)
                    lineTo(b.x, b.y)
                }
                SnappedShapeKind.CIRCLE -> {
                    val c = mapPt(res.center)
                    addCircle(c.x, c.y, res.rx, AndroidPath.Direction.CW)
                }
                SnappedShapeKind.ELLIPSE -> {
                    val c = mapPt(res.center)
                    addOval(c.x - res.rx, c.y - res.ry, c.x + res.rx, c.y + res.ry, AndroidPath.Direction.CW)
                }
            }
        }
    }
}
