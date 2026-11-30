package io.github.artcraftandroid.capcraft.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.util.UUID
import kotlin.math.min
import kotlin.math.sin

enum class AnimStarterTemplate(
    val id: String,
    val title: String,
    val subtitle: String,
) {
    BLANK("blank", "Kanvas Kosong", "Mulai 1 frame bersih"),
    BOUNCING_BALL("bouncing_ball", "Bola Memantul", "8 frame • belajar squash & stretch"),
    BLINK_EXPRESSION("blink_face", "Ekspresi Kedip", "6 frame • karakter kedip manis"),
    WALK_CYCLE("walk_cycle", "Langkah Jalan", "8 frame • loop jalan stickman"),
}

/**
 * Generates crisp beginner-friendly multi-frame starter templates onto disk so new users
 * can press Play, inspect Onion Skin, or edit frames immediately.
 */
object FrameAnimTemplates {
    fun populateStarterTemplate(
        context: Context,
        spec: FrameAnimSpec,
        template: AnimStarterTemplate,
    ): FrameAnimSpec {
        if (template == AnimStarterTemplate.BLANK) {
            FrameAnimEngine.rebuildAllComposites(context, spec)
            return spec
        }
        val layerId = spec.layers.firstOrNull()?.id ?: "l1"
        val cw = spec.canvasW
        val ch = spec.canvasH
        val count = when (template) {
            AnimStarterTemplate.BOUNCING_BALL -> 8
            AnimStarterTemplate.BLINK_EXPRESSION -> 6
            AnimStarterTemplate.WALK_CYCLE -> 8
            AnimStarterTemplate.BLANK -> 1
        }
        val frames = List(count) { AnimFrameSpec(id = "f-${UUID.randomUUID().toString().take(6)}") }
        val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        frames.forEachIndexed { idx, frame ->
            canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
            when (template) {
                AnimStarterTemplate.BOUNCING_BALL -> drawBouncingBallFrame(canvas, cw.toFloat(), ch.toFloat(), idx, count, spec.paperColor)
                AnimStarterTemplate.BLINK_EXPRESSION -> drawBlinkFaceFrame(canvas, cw.toFloat(), ch.toFloat(), idx, count, spec.paperColor)
                AnimStarterTemplate.WALK_CYCLE -> drawWalkCycleFrame(canvas, cw.toFloat(), ch.toFloat(), idx, count, spec.paperColor)
                AnimStarterTemplate.BLANK -> Unit
            }
            val dest = FrameAnimEngine.layerFile(context, spec.animDirId, frame.id, layerId)
            FrameAnimEngine.saveBitmap(bmp, dest)
        }
        if (!bmp.isRecycled) bmp.recycle()

        val updated = spec.copy(frames = frames)
        FrameAnimEngine.rebuildAllComposites(context, updated)
        return updated
    }

    private fun inkColorForPaper(paperColor: String): Int =
        if (paperColor == "#141824") Color.WHITE else Color.rgb(24, 28, 38)

    private fun drawBouncingBallFrame(c: Canvas, w: Float, h: Float, idx: Int, count: Int, paperColor: String) {
        val ink = inkColorForPaper(paperColor)
        val unit = min(w, h)
        val r = unit * 0.12f
        val groundY = h * 0.80f
        val topY = h * 0.25f

        // Parabolic bounce curve: idx 4 touches ground with squash
        val norm = ((idx.toFloat() / count.toFloat()) * 2f) - 1f // -1..+1
        val heightFrac = 1f - norm * norm // 0 at ends (top), 1 at ground? Let's invert:
        val t = (idx.toFloat() / count.toFloat())
        val bounce = kotlin.math.abs(sin(t * Math.PI)).toFloat() // 0 at ends (ground), 1 at peak
        val cy = groundY - r - (groundY - r - topY) * bounce
        val nearGround = (1f - bounce)
        val sx = 1f + nearGround * 0.26f - bounce * 0.08f
        val sy = 1f - nearGround * 0.22f + bounce * 0.08f

        // Ground line
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            alpha = 110
            strokeWidth = maxOf(3f, unit * 0.01f)
            strokeCap = Paint.Cap.ROUND
        }
        c.drawLine(w * 0.16f, groundY, w * 0.84f, groundY, linePaint)

        // Contact shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((80 * (0.35f + 0.65f * nearGround)).toInt(), 0, 0, 0)
        }
        val shRx = r * (0.55f + 0.55f * nearGround)
        c.drawOval(RectF(w * 0.5f - shRx, groundY - unit * 0.014f, w * 0.5f + shRx, groundY + unit * 0.018f), shadowPaint)

        // Ball with squash & stretch
        c.save()
        c.translate(w * 0.5f, cy)
        c.scale(sx, sy)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 202, 224) }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = maxOf(4f, unit * 0.014f)
        }
        val hi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255) }
        c.drawCircle(0f, 0f, r, fill)
        c.drawCircle(-r * 0.30f, -r * 0.32f, r * 0.22f, hi)
        c.drawCircle(0f, 0f, r, stroke)
        c.restore()
    }

    private fun drawBlinkFaceFrame(c: Canvas, w: Float, h: Float, idx: Int, count: Int, paperColor: String) {
        val ink = inkColorForPaper(paperColor)
        val unit = min(w, h)
        val r = unit * 0.24f
        val cx = w * 0.5f
        val cy = h * 0.5f

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 219, 172) }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = maxOf(4f, unit * 0.014f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        // Subtle head bob during blink
        val eyeOpen = when (idx) {
            2 -> 0.35f
            3 -> 0.0f
            4 -> 0.45f
            else -> 1.0f
        }
        val bobY = if (idx == 3) unit * 0.018f else 0f
        c.save()
        c.translate(cx, cy + bobY)
        c.drawCircle(0f, 0f, r, fill)
        c.drawCircle(0f, 0f, r, stroke)

        // Rosy cheeks
        val cheek = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(95, 255, 92, 130) }
        c.drawOval(RectF(-r * 0.62f, r * 0.14f, -r * 0.32f, r * 0.32f), cheek)
        c.drawOval(RectF(r * 0.32f, r * 0.14f, r * 0.62f, r * 0.32f), cheek)

        // Eyes
        val ex = r * 0.34f
        val ey = -r * 0.06f
        val er = r * 0.11f
        val eyeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
        val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        listOf(-ex, ex).forEach { x ->
            if (eyeOpen <= 0.15f) {
                val p = Path().apply {
                    moveTo(x - er * 1.1f, ey)
                    quadTo(x, ey + er * 0.7f, x + er * 1.1f, ey)
                }
                c.drawPath(p, stroke)
            } else {
                val ry = er * 1.2f * eyeOpen
                c.drawOval(RectF(x - er * 0.9f, ey - ry, x + er * 0.9f, ey + ry), eyeFill)
                if (eyeOpen > 0.6f) {
                    c.drawCircle(x - er * 0.25f, ey - ry * 0.35f, er * 0.3f, shine)
                }
            }
        }

        // Smile
        val mouth = Path().apply {
            moveTo(-r * 0.22f, r * 0.28f)
            quadTo(0f, r * 0.50f, r * 0.22f, r * 0.28f)
        }
        c.drawPath(mouth, stroke)
        c.restore()
    }

    private fun drawWalkCycleFrame(c: Canvas, w: Float, h: Float, idx: Int, count: Int, paperColor: String) {
        val ink = inkColorForPaper(paperColor)
        val unit = min(w, h)
        val phase = (idx.toFloat() / count.toFloat()) * (Math.PI.toFloat() * 2f)
        val bob = kotlin.math.abs(sin(phase)) * unit * 0.03f
        val groundY = h * 0.80f

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            alpha = 110
            strokeWidth = maxOf(3f, unit * 0.01f)
            strokeCap = Paint.Cap.ROUND
        }
        c.drawLine(w * 0.16f, groundY, w * 0.84f, groundY, linePaint)

        val stick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = maxOf(5f, unit * 0.022f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 202, 224) }

        val cx = w * 0.5f
        val hipY = groundY - unit * 0.24f - bob
        val shoulderY = hipY - unit * 0.20f
        val headY = shoulderY - unit * 0.11f
        val headR = unit * 0.075f

        val stride = sin(phase) * unit * 0.11f
        val liftL = maxOf(0f, kotlin.math.cos(phase)) * unit * 0.04f
        val liftR = maxOf(0f, -kotlin.math.cos(phase)) * unit * 0.04f

        // Back leg + arm
        val kneeLX = cx - stride * 0.45f
        val kneeLY = (hipY + groundY) * 0.5f - liftL * 0.6f
        val footLX = cx - stride
        val footLY = groundY - liftL
        c.drawLine(cx, hipY, kneeLX, kneeLY, stick)
        c.drawLine(kneeLX, kneeLY, footLX, footLY, stick)

        val handLX = cx + stride * 0.85f
        val handLY = shoulderY + unit * 0.16f
        c.drawLine(cx, shoulderY, handLX, handLY, stick)

        // Torso & Head
        c.drawLine(cx, hipY, cx + unit * 0.015f, shoulderY, stick)
        c.drawCircle(cx + unit * 0.02f, headY, headR, fill)
        c.drawCircle(cx + unit * 0.02f, headY, headR, stick)

        // Front leg + arm
        val kneeRX = cx + stride * 0.45f
        val kneeRY = (hipY + groundY) * 0.5f - liftR * 0.6f
        val footRX = cx + stride
        val footRY = groundY - liftR
        c.drawLine(cx, hipY, kneeRX, kneeRY, stick)
        c.drawLine(kneeRX, kneeRY, footRX, footRY, stick)

        val handRX = cx - stride * 0.85f
        val handRY = shoulderY + unit * 0.16f
        c.drawLine(cx, shoulderY, handRX, handRY, stick)
    }
}
