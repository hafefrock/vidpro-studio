package io.github.artcraftandroid.capcraft.ui.editor.panels

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

internal enum class FrameKind {
    Polaroid,
    FilmStrip,
    CinemaBars,
    NeonCyan,
    NeonPink,
    RecCamcorder,
    VintageGold,
    ComicPanel,
    GlitchBorder,
    MinimalWhite,
    RoundedDark,
    HeartFrame,
    Newspaper,
    ArcadePixel,
    VlogGlass,
    RainbowPop,
    ScrapbookTape,
    SketchInk,
    FocusTarget,
    SplitDuo,
    FestiveGold,
    GrungeInk,
    PastelMint,
    CyberHud,
}

internal fun drawFrameOverlay(kind: FrameKind, width: Int, height: Int): Bitmap {
    val w = width.coerceAtLeast(64)
    val h = height.coerceAtLeast(64)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val wf = w.toFloat()
    val hf = h.toFloat()
    val m = min(wf, hf)

    fun fill(col: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = col
    }

    fun stroke(col: Int, widthPx: Float, cap: Paint.Cap = Paint.Cap.SQUARE) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = widthPx
        strokeCap = cap
        strokeJoin = Paint.Join.ROUND
        color = col
    }

    val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        style = Paint.Style.FILL
    }

    fun drawOuterMat(left: Float, top: Float, right: Float, bottom: Float, radius: Float, matColor: Int) {
        c.drawRect(0f, 0f, wf, hf, fill(matColor))
        if (radius > 0f) {
            c.drawRoundRect(RectF(left, top, right, bottom), radius, radius, clearPaint)
        } else {
            c.drawRect(left, top, right, bottom, clearPaint)
        }
    }

    fun drawCornerBrackets(pad: Float, arm: Float, p: Paint) {
        c.drawLine(pad, pad, pad + arm, pad, p)
        c.drawLine(pad, pad, pad, pad + arm, p)

        c.drawLine(wf - pad - arm, pad, wf - pad, pad, p)
        c.drawLine(wf - pad, pad, wf - pad, pad + arm, p)

        c.drawLine(pad, hf - pad, pad + arm, hf - pad, p)
        c.drawLine(pad, hf - pad - arm, pad, hf - pad, p)

        c.drawLine(wf - pad - arm, hf - pad, wf - pad, hf - pad, p)
        c.drawLine(wf - pad, hf - pad - arm, wf - pad, hf - pad, p)
    }

    fun drawHeart(cx: Float, cy: Float, r: Float, p: Paint) {
        val hp = Path().apply {
            moveTo(cx, cy + r)
            cubicTo(cx - r * 1.55f, cy + r * 0.25f, cx - r, cy - r * 1.05f, cx, cy - r * 0.35f)
            cubicTo(cx + r, cy - r * 1.05f, cx + r * 1.55f, cy + r * 0.25f, cx, cy + r)
            close()
        }
        c.drawPath(hp, p)
    }

    fun drawSparkle(cx: Float, cy: Float, r: Float, p: Paint) {
        val sp = Path().apply {
            for (i in 0 until 8) {
                val rad = if (i % 2 == 0) r else r * 0.28f
                val a = -PI / 2 + i * PI / 4
                val x = (cx + rad * cos(a)).toFloat()
                val y = (cy + rad * sin(a)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        c.drawPath(sp, p)
    }

    when (kind) {
        FrameKind.Polaroid -> {
            val side = m * 0.068f
            val top = m * 0.068f
            val bottom = hf * 0.165f.coerceAtLeast(side * 1.8f)
            drawOuterMat(side, top, wf - side, hf - bottom, m * 0.01f, 0xFFF8F6F1.toInt())
            c.drawRect(side, top, wf - side, hf - bottom, stroke(0x28000000, m * 0.008f))
            c.drawRect(m * 0.006f, m * 0.006f, wf - m * 0.006f, hf - m * 0.006f, stroke(0x22000000, m * 0.012f))
        }

        FrameKind.FilmStrip -> {
            val rail = wf * 0.095f
            c.drawRect(0f, 0f, rail, hf, fill(0xFF0E0E10.toInt()))
            c.drawRect(wf - rail, 0f, wf, hf, fill(0xFF0E0E10.toInt()))
            val topBottom = hf * 0.025f
            c.drawRect(0f, 0f, wf, topBottom, fill(0xFF0E0E10.toInt()))
            c.drawRect(0f, hf - topBottom, wf, hf, fill(0xFF0E0E10.toInt()))
            val holeW = rail * 0.48f
            val holeH = holeW * 1.25f
            val step = holeH * 1.9f
            var y = step * 0.45f
            while (y + holeH < hf) {
                c.drawRoundRect(
                    RectF((rail - holeW) / 2f, y, (rail + holeW) / 2f, y + holeH),
                    holeW * 0.22f,
                    holeW * 0.22f,
                    clearPaint,
                )
                c.drawRoundRect(
                    RectF(wf - rail + (rail - holeW) / 2f, y, wf - rail + (rail + holeW) / 2f, y + holeH),
                    holeW * 0.22f,
                    holeW * 0.22f,
                    clearPaint,
                )
                y += step
            }
            c.drawRect(rail, topBottom, wf - rail, hf - topBottom, stroke(0x55FFFFFF, m * 0.005f))
        }

        FrameKind.CinemaBars -> {
            val barH = hf * 0.125f
            c.drawRect(0f, 0f, wf, barH, fill(Color.BLACK))
            c.drawRect(0f, hf - barH, wf, hf, fill(Color.BLACK))
            val line = stroke(0x66FFFFFF, m * 0.004f)
            c.drawLine(0f, barH, wf, barH, line)
            c.drawLine(0f, hf - barH, wf, hf - barH, line)
        }

        FrameKind.NeonCyan -> {
            val pad = m * 0.045f
            val rad = m * 0.04f
            val rect = RectF(pad, pad, wf - pad, hf - pad)
            c.drawRoundRect(rect, rad, rad, stroke(0x3300E5FF, m * 0.042f, Paint.Cap.ROUND))
            c.drawRoundRect(rect, rad, rad, stroke(0x7700E5FF, m * 0.022f, Paint.Cap.ROUND))
            c.drawRoundRect(rect, rad, rad, stroke(0xFFE0FFFF.toInt(), m * 0.009f, Paint.Cap.ROUND))
        }

        FrameKind.NeonPink -> {
            val pad = m * 0.048f
            val rad = m * 0.035f
            val rect = RectF(pad, pad, wf - pad, hf - pad)
            c.drawRoundRect(rect, rad, rad, stroke(0x33FF2FB9, m * 0.044f, Paint.Cap.ROUND))
            c.drawRoundRect(rect, rad, rad, stroke(0x88FF2FB9.toInt(), m * 0.022f, Paint.Cap.ROUND))
            c.drawRoundRect(rect, rad, rad, stroke(0xFFFFD6F4.toInt(), m * 0.009f, Paint.Cap.ROUND))
            val bracket = stroke(0xFF00E5FF.toInt(), m * 0.012f, Paint.Cap.ROUND)
            drawCornerBrackets(m * 0.024f, m * 0.10f, bracket)
        }

        FrameKind.RecCamcorder -> {
            val pad = m * 0.06f
            drawCornerBrackets(pad, m * 0.11f, stroke(0xEEFFFFFF.toInt(), m * 0.011f, Paint.Cap.ROUND))
            val recPad = pad + m * 0.035f
            c.drawCircle(recPad + m * 0.022f, recPad + m * 0.022f, m * 0.022f, fill(0xFFFF2B3D.toInt()))
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.MONOSPACE.let { Typeface.create(it, Typeface.BOLD) }
                textSize = m * 0.046f
                setShadowLayer(4f, 0f, 2f, 0xBB000000.toInt())
            }
            c.drawText("REC", recPad + m * 0.06f, recPad + m * 0.038f, tp)
            // Battery outline top right
            val bw = m * 0.085f
            val bh = m * 0.042f
            val bx = wf - recPad - bw
            val by = recPad
            c.drawRoundRect(RectF(bx, by, bx + bw, by + bh), m * 0.008f, m * 0.008f, stroke(Color.WHITE, m * 0.007f))
            c.drawRect(bx + bw, by + bh * 0.25f, bx + bw + m * 0.012f, by + bh * 0.75f, fill(Color.WHITE))
            c.drawRect(bx + m * 0.012f, by + m * 0.011f, bx + bw * 0.78f, by + bh - m * 0.011f, fill(0xFF34C759.toInt()))
            tp.textSize = m * 0.034f
            c.drawText("HD 60FPS", recPad, hf - recPad, tp)
            c.drawText("00:00:08:12", wf - recPad - tp.measureText("00:00:08:12"), hf - recPad, tp)
        }

        FrameKind.VintageGold -> {
            val outer = m * 0.04f
            val inner = m * 0.072f
            val gold = 0xFFD4AF37.toInt()
            val goldLight = 0xFFFFE699.toInt()
            c.drawRect(outer, outer, wf - outer, hf - outer, stroke(0x66000000, m * 0.026f))
            c.drawRect(outer, outer, wf - outer, hf - outer, stroke(gold, m * 0.016f))
            c.drawRect(inner, inner, wf - inner, hf - inner, stroke(goldLight, m * 0.007f))
            val diamond = fill(goldLight)
            val corners = listOf(outer to outer, (wf - outer) to outer, outer to (hf - outer), (wf - outer) to (hf - outer))
            val r = m * 0.024f
            for ((cx, cy) in corners) {
                val dp = Path().apply {
                    moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close()
                }
                c.drawPath(dp, diamond)
            }
        }

        FrameKind.ComicPanel -> {
            val mat = m * 0.042f
            drawOuterMat(mat, mat, wf - mat, hf - mat, 0f, Color.WHITE)
            c.drawRect(mat, mat, wf - mat, hf - mat, stroke(0xFF111111.toInt(), m * 0.022f))
            val accent = stroke(0xFF111111.toInt(), m * 0.009f, Paint.Cap.ROUND)
            val len = m * 0.055f
            c.drawLine(mat * 0.35f, mat + len, mat * 0.85f, mat + len * 0.35f, accent)
            c.drawLine(wf - mat * 0.35f, hf - mat - len, wf - mat * 0.85f, hf - mat - len * 0.35f, accent)
        }

        FrameKind.GlitchBorder -> {
            val pad = m * 0.048f
            val off = m * 0.015f
            c.drawRect(pad - off, pad - off * 0.4f, wf - pad - off, hf - pad - off * 0.4f, stroke(0xCC00F0FF.toInt(), m * 0.013f))
            c.drawRect(pad + off, pad + off * 0.4f, wf - pad + off, hf - pad + off * 0.4f, stroke(0xCCFF0055.toInt(), m * 0.013f))
            c.drawRect(pad, pad, wf - pad, hf - pad, stroke(0xEEFFFFFF.toInt(), m * 0.008f))
            c.drawRect(pad * 0.4f, hf * 0.24f, pad * 2.1f, hf * 0.255f, fill(0xCC00F0FF.toInt()))
            c.drawRect(wf - pad * 2.1f, hf * 0.72f, wf - pad * 0.4f, hf * 0.735f, fill(0xCCFF0055.toInt()))
        }

        FrameKind.MinimalWhite -> {
            val pad = m * 0.058f
            drawOuterMat(pad, pad, wf - pad, hf - pad, 0f, 0xFFFAFAFA.toInt())
            c.drawRect(pad, pad, wf - pad, hf - pad, stroke(0x44000000, m * 0.005f))
        }

        FrameKind.RoundedDark -> {
            val pad = m * 0.042f
            drawOuterMat(pad, pad, wf - pad, hf - pad, m * 0.085f, 0xFF0A0A0C.toInt())
            c.drawRoundRect(RectF(pad, pad, wf - pad, hf - pad), m * 0.085f, m * 0.085f, stroke(0x33FFFFFF, m * 0.006f))
        }

        FrameKind.HeartFrame -> {
            val pad = m * 0.058f
            drawOuterMat(pad, pad, wf - pad, hf - pad, m * 0.06f, 0xFFFFD1DF.toInt())
            c.drawRoundRect(RectF(pad, pad, wf - pad, hf - pad), m * 0.06f, m * 0.06f, stroke(0xFFFF4081.toInt(), m * 0.014f))
            val hp = fill(0xFFFF1744.toInt())
            val hr = m * 0.036f
            drawHeart(pad * 0.9f, pad * 0.9f, hr, hp)
            drawHeart(wf - pad * 0.9f, pad * 0.9f, hr, hp)
            drawHeart(pad * 0.9f, hf - pad * 0.9f, hr, hp)
            drawHeart(wf - pad * 0.9f, hf - pad * 0.9f, hr, hp)
        }

        FrameKind.Newspaper -> {
            val topH = hf * 0.135f
            val botH = hf * 0.07f
            val side = wf * 0.035f
            drawOuterMat(side, topH, wf - side, hf - botH, 0f, 0xFFF3ECD8.toInt())
            val ink = 0xFF1E1B18.toInt()
            c.drawRect(side, topH, wf - side, hf - botH, stroke(ink, m * 0.008f))
            c.drawLine(side, topH * 0.86f, wf - side, topH * 0.86f, stroke(ink, m * 0.006f))
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = (topH * 0.42f).coerceAtMost(wf * 0.085f)
            }
            c.drawText("BREAKING NEWS", wf / 2f, topH * 0.56f, tp)
            val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
                textSize = (botH * 0.42f).coerceAtMost(wf * 0.042f)
            }
            c.drawText("SPECIAL EDITION  •  VOL. 24", wf / 2f, hf - botH * 0.34f, sub)
        }

        FrameKind.ArcadePixel -> {
            val pad = m * 0.045f
            val blk = m * 0.032f
            c.drawRect(pad, pad, wf - pad, hf - pad, stroke(0xFF00FF66.toInt(), m * 0.014f))
            c.drawRect(pad * 1.45f, pad * 1.45f, wf - pad * 1.45f, hf - pad * 1.45f, stroke(0xFFFFD60A.toInt(), m * 0.006f))
            val bPaint = fill(0xFF00FF66.toInt())
            c.drawRect(pad - blk * 0.5f, pad - blk * 0.5f, pad + blk * 0.8f, pad + blk * 0.8f, bPaint)
            c.drawRect(wf - pad - blk * 0.8f, pad - blk * 0.5f, wf - pad + blk * 0.5f, pad + blk * 0.8f, bPaint)
            c.drawRect(pad - blk * 0.5f, hf - pad - blk * 0.8f, pad + blk * 0.8f, hf - pad + blk * 0.5f, bPaint)
            c.drawRect(wf - pad - blk * 0.8f, hf - pad - blk * 0.8f, wf - pad + blk * 0.5f, hf - pad + blk * 0.5f, bPaint)
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFD60A.toInt()
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = m * 0.045f
            }
            c.drawText("1UP  SCORE 9999", pad + blk * 1.1f, pad + blk * 1.4f, tp)
        }

        FrameKind.VlogGlass -> {
            val pad = m * 0.05f
            val rad = m * 0.055f
            drawOuterMat(pad, pad, wf - pad, hf - pad, rad, 0x42FFFFFF)
            c.drawRoundRect(RectF(pad, pad, wf - pad, hf - pad), rad, rad, stroke(0xCCFFFFFF.toInt(), m * 0.008f, Paint.Cap.ROUND))
            val pillW = m * 0.24f
            val pillH = m * 0.068f
            val px = (wf - pillW) / 2f
            val py = hf - pad - pillH * 0.5f
            c.drawRoundRect(RectF(px, py, px + pillW, py + pillH), pillH / 2f, pillH / 2f, fill(0xCC111111.toInt()))
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = pillH * 0.52f
            }
            val fm = tp.fontMetrics
            c.drawText("DAILY VLOG", wf / 2f, py + pillH / 2f - (fm.ascent + fm.descent) / 2f, tp)
        }

        FrameKind.RainbowPop -> {
            val pad = m * 0.045f
            val rad = m * 0.05f
            val grad = StrokePaintRainbow(wf / 2f, hf / 2f, m * 0.036f)
            c.drawRoundRect(RectF(pad, pad, wf - pad, hf - pad), rad, rad, grad)
            c.drawRoundRect(RectF(pad + m * 0.018f, pad + m * 0.018f, wf - pad - m * 0.018f, hf - pad - m * 0.018f), rad * 0.8f, rad * 0.8f, stroke(Color.WHITE, m * 0.006f))
        }

        FrameKind.ScrapbookTape -> {
            val pad = m * 0.055f
            drawOuterMat(pad, pad, wf - pad, hf - pad, 0f, 0xFFE6D5B8.toInt())
            c.drawRect(pad, pad, wf - pad, hf - pad, stroke(0x664E342E, m * 0.006f))
            val tapePaint = fill(0xCCFFF3C4.toInt())
            val tapeEdge = stroke(0x448D6E63, m * 0.004f)
            val tw = m * 0.24f
            val th = m * 0.068f
            c.save()
            c.translate(pad * 1.4f, pad * 1.2f)
            c.rotate(-35f)
            c.drawRect(-tw / 2f, -th / 2f, tw / 2f, th / 2f, tapePaint)
            c.drawRect(-tw / 2f, -th / 2f, tw / 2f, th / 2f, tapeEdge)
            c.restore()

            c.save()
            c.translate(wf - pad * 1.4f, hf - pad * 1.2f)
            c.rotate(-35f)
            c.drawRect(-tw / 2f, -th / 2f, tw / 2f, th / 2f, tapePaint)
            c.drawRect(-tw / 2f, -th / 2f, tw / 2f, th / 2f, tapeEdge)
            c.restore()
        }

        FrameKind.SketchInk -> {
            val pad1 = m * 0.045f
            val pad2 = m * 0.058f
            c.drawRect(pad1, pad1, wf - pad1, hf - pad1, stroke(0xEE1A1A1A.toInt(), m * 0.011f, Paint.Cap.ROUND))
            c.save()
            c.rotate(0.7f, wf / 2f, hf / 2f)
            c.drawRect(pad2, pad2, wf - pad2, hf - pad2, stroke(0xBB1A1A1A.toInt(), m * 0.006f, Paint.Cap.ROUND))
            c.restore()
            drawCornerBrackets(m * 0.028f, m * 0.07f, stroke(0xFFFFD60A.toInt(), m * 0.012f, Paint.Cap.ROUND))
        }

        FrameKind.FocusTarget -> {
            val pad = m * 0.065f
            drawCornerBrackets(pad, m * 0.13f, stroke(0xEEFFFFFF.toInt(), m * 0.01f, Paint.Cap.ROUND))
            val cx = wf / 2f
            val cy = hf / 2f
            val cross = stroke(0xAAFFFFFF.toInt(), m * 0.006f, Paint.Cap.ROUND)
            val gap = m * 0.045f
            c.drawLine(cx - gap, cy, cx - gap * 0.35f, cy, cross)
            c.drawLine(cx + gap * 0.35f, cy, cx + gap, cy, cross)
            c.drawLine(cx, cy - gap, cx, cy - gap * 0.35f, cross)
            c.drawLine(cx, cy + gap * 0.35f, cx, cy + gap, cross)
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xEEFFFFFF.toInt()
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = m * 0.036f
                setShadowLayer(4f, 0f, 1f, 0xAA000000.toInt())
            }
            c.drawText("AF-C  [+]", pad + m * 0.02f, pad + m * 0.055f, tp)
            c.drawText("1/125  f/1.8  ISO 200", pad + m * 0.02f, hf - pad - m * 0.025f, tp)
        }

        FrameKind.SplitDuo -> {
            val mat = m * 0.045f
            drawOuterMat(mat, mat, wf - mat, hf - mat, 0f, 0xFF15171C.toInt())
            c.drawRect(mat, mat, wf - mat, hf - mat, stroke(0xFFFFC107.toInt(), m * 0.01f))
            val bar = fill(0xFFFFC107.toInt())
            c.drawRect(0f, hf * 0.494f, mat, hf * 0.506f, bar)
            c.drawRect(wf - mat, hf * 0.494f, wf, hf * 0.506f, bar)
            c.drawRect(wf * 0.494f, 0f, wf * 0.506f, mat, bar)
            c.drawRect(wf * 0.494f, hf - mat, wf * 0.506f, hf, bar)
        }

        FrameKind.FestiveGold -> {
            val pad = m * 0.052f
            c.drawRect(pad, pad, wf - pad, hf - pad, stroke(0xFFFFD54F.toInt(), m * 0.014f, Paint.Cap.ROUND))
            val rng = Random(42)
            val spark = fill(0xFFFFE082.toInt())
            val spark2 = fill(0xFFFF80AB.toInt())
            repeat(28) { idx ->
                val edge = idx % 4
                val sx: Float
                val sy: Float
                when (edge) {
                    0 -> { sx = rng.nextFloat() * wf; sy = pad * (0.35f + rng.nextFloat() * 0.9f) }
                    1 -> { sx = rng.nextFloat() * wf; sy = hf - pad * (0.35f + rng.nextFloat() * 0.9f) }
                    2 -> { sx = pad * (0.35f + rng.nextFloat() * 0.9f); sy = rng.nextFloat() * hf }
                    else -> { sx = wf - pad * (0.35f + rng.nextFloat() * 0.9f); sy = rng.nextFloat() * hf }
                }
                val r = m * (0.018f + rng.nextFloat() * 0.022f)
                if (idx % 3 == 0) drawSparkle(sx, sy, r, spark) else c.drawCircle(sx, sy, r * 0.5f, if (idx % 2 == 0) spark else spark2)
            }
        }

        FrameKind.GrungeInk -> {
            val rng = Random(91)
            val ink = fill(0xFF0D0D0F.toInt())
            c.drawRect(0f, 0f, wf, hf, ink)
            val inner = Path()
            val pad = m * 0.068f
            val jitter = m * 0.028f
            val steps = 36
            for (i in 0..steps) {
                val x = pad + (wf - 2 * pad) * i / steps
                val y = pad + (rng.nextFloat() - 0.5f) * jitter
                if (i == 0) inner.moveTo(x, y) else inner.lineTo(x, y)
            }
            for (i in 1..steps) {
                val x = wf - pad + (rng.nextFloat() - 0.5f) * jitter
                val y = pad + (hf - 2 * pad) * i / steps
                inner.lineTo(x, y)
            }
            for (i in 1..steps) {
                val x = wf - pad - (wf - 2 * pad) * i / steps
                val y = hf - pad + (rng.nextFloat() - 0.5f) * jitter
                inner.lineTo(x, y)
            }
            for (i in 1 until steps) {
                val x = pad + (rng.nextFloat() - 0.5f) * jitter
                val y = hf - pad - (hf - 2 * pad) * i / steps
                inner.lineTo(x, y)
            }
            inner.close()
            c.drawPath(inner, clearPaint)
        }

        FrameKind.PastelMint -> {
            val pad = m * 0.052f
            val rad = m * 0.07f
            drawOuterMat(pad, pad, wf - pad, hf - pad, rad, 0xFFA8E6CF.toInt())
            c.drawRoundRect(RectF(pad, pad, wf - pad, hf - pad), rad, rad, stroke(0xFFFFD3B6.toInt(), m * 0.015f, Paint.Cap.ROUND))
            val sp = fill(Color.WHITE)
            drawSparkle(pad * 0.9f, pad * 0.9f, m * 0.032f, sp)
            drawSparkle(wf - pad * 0.9f, hf - pad * 0.9f, m * 0.032f, sp)
        }

        FrameKind.CyberHud -> {
            val pad = m * 0.048f
            val cut = m * 0.09f
            val hud = Path().apply {
                moveTo(pad + cut, pad); lineTo(wf - pad - cut, pad); lineTo(wf - pad, pad + cut)
                lineTo(wf - pad, hf - pad - cut); lineTo(wf - pad - cut, hf - pad); lineTo(pad + cut, hf - pad)
                lineTo(pad, hf - pad - cut); lineTo(pad, pad + cut); close()
            }
            c.drawPath(hud, stroke(0x5500E5FF, m * 0.025f))
            c.drawPath(hud, stroke(0xFF00E5FF.toInt(), m * 0.008f))
            val amber = fill(0xFFFFAB00.toInt())
            c.drawRect(pad, hf * 0.35f, pad + m * 0.018f, hf * 0.65f, amber)
            c.drawRect(wf - pad - m * 0.018f, hf * 0.35f, wf - pad, hf * 0.65f, amber)
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF00E5FF.toInt()
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = m * 0.032f
            }
            c.drawText("SYS // ONLINE", wf / 2f, pad + m * 0.045f, tp)
        }
    }
    return bmp
}

private fun StrokePaintRainbow(cx: Float, cy: Float, widthPx: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = widthPx
    strokeJoin = Paint.Join.ROUND
    shader = SweepGradient(
        cx,
        cy,
        intArrayOf(
            0xFFFF1744.toInt(),
            0xFFFF9100.toInt(),
            0xFFFFEA00.toInt(),
            0xFF00E676.toInt(),
            0xFF00E5FF.toInt(),
            0xFFD500F9.toInt(),
            0xFFFF1744.toInt(),
        ),
        null,
    )
}
