package io.github.artcraftandroid.capcraft.ui.editor.panels

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val FROM = Color(0xFF2EC4D6)
private val TO = Color(0xFFE5487A)

private enum class Motion {
    Fade, FadeBlack, DipTeal, DipPink, Flash, PrismFlash,
    Wipe, WipeRight, WipeUp, WipeDown, SplitV, SplitH, Diagonal, Diamond, Blinds, Clock, Iris,
    Push, PushUp, PushDown, Slide, SlideRight, SlideUp, SlideDown, Whip,
    Zoom, ZoomOut, ZoomFlash, Spin, SpinCcw, Flip, Cube, Glitch, PixelCut,
}

private fun motionOf(id: String): Motion = when {
    "fade-black" in id -> Motion.FadeBlack
    "dip-teal" in id -> Motion.DipTeal
    "dip-pink" in id -> Motion.DipPink
    "prism" in id -> Motion.PrismFlash
    "light-leak" in id || "burn" in id || "flash-bang" in id || "fade-white" in id -> Motion.Flash
    "zoom-out" in id -> Motion.ZoomOut
    "zoom-flash" in id -> Motion.ZoomFlash
    "zoom" in id -> Motion.Zoom
    "clock" in id -> Motion.Clock
    "diamond" in id -> Motion.Diamond
    "diagonal" in id -> Motion.Diagonal
    "split-curtain" in id -> Motion.SplitV
    "split-cinema" in id -> Motion.SplitH
    "blinds" in id -> Motion.Blinds
    "iris" in id || "shape" in id -> Motion.Iris
    "wipe-right" in id -> Motion.WipeRight
    "wipe-up" in id -> Motion.WipeUp
    "wipe-down" in id -> Motion.WipeDown
    "wipe" in id -> Motion.Wipe
    "push-up" in id -> Motion.PushUp
    "push-down" in id -> Motion.PushDown
    "push" in id -> Motion.Push
    "whip" in id -> Motion.Whip
    "slide-right" in id -> Motion.SlideRight
    "slide-up" in id -> Motion.SlideUp
    "slide-down" in id -> Motion.SlideDown
    "slide" in id -> Motion.Slide
    "card-flip" in id -> Motion.Flip
    "spin-ccw" in id -> Motion.SpinCcw
    "spin" in id || "swirl" in id -> Motion.Spin
    "cube" in id -> Motion.Cube
    "pixel-cut" in id -> Motion.PixelCut
    "glitch" in id || "rgb" in id || "wave-cut" in id -> Motion.Glitch
    else -> Motion.Fade
}

private class Sides(val from: ImageBitmap?, val to: ImageBitmap?)

@Composable
fun TransitionGlyph(
    id: String,
    playing: Boolean,
    size: androidx.compose.ui.unit.Dp = 36.dp,
    from: ImageBitmap? = null,
    to: ImageBitmap? = null,
    progress: androidx.compose.runtime.State<Float>? = null,
    modifier: Modifier? = null,
) {
    val ownedT = if (progress == null && playing) {
        rememberInfiniteTransition(label = "transition")
            .animateFloat(
                0f,
                1f,
                infiniteRepeatable(
                    keyframes {
                        durationMillis = 1800
                        0f at 0
                        0f at 350
                        1f at 1450
                        1f at 1800
                    },
                    RepeatMode.Restart,
                ),
                label = "t",
            )
    } else null
    val motion = motionOf(id)
    val sides = Sides(from, to)
    Canvas(modifier ?: Modifier.size(size)) {
        val t = progress?.value ?: ownedT?.value ?: 0.4f
        clipRect { draw(motion, t, sides) }
    }
}

private fun DrawScope.side(picture: ImageBitmap?, color: Color, x: Float = 0f, y: Float = 0f, alpha: Float = 1f) {
    val w = size.width
    val h = size.height
    if (picture == null) {
        drawRect(color, topLeft = Offset(x, y), size = size, alpha = alpha)
        return
    }
    val k = maxOf(w / picture.width, h / picture.height)
    val sw = (w / k).roundToInt().coerceIn(1, picture.width)
    val sh = (h / k).roundToInt().coerceIn(1, picture.height)
    drawImage(
        picture,
        srcOffset = IntOffset((picture.width - sw) / 2, (picture.height - sh) / 2),
        srcSize = IntSize(sw, sh),
        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        alpha = alpha,
    )
}

private fun DrawScope.from(s: Sides, x: Float = 0f, y: Float = 0f, alpha: Float = 1f) = side(s.from, FROM, x, y, alpha)
private fun DrawScope.to(s: Sides, x: Float = 0f, y: Float = 0f, alpha: Float = 1f) = side(s.to, TO, x, y, alpha)

private fun DrawScope.mark(s: Sides, x: Float) {
    if (s.from != null || s.to != null) return
    drawCircle(Color.White.copy(alpha = 0.85f), radius = size.width * 0.12f, center = Offset(x + size.width / 2, size.height / 2))
}

private fun DrawScope.draw(motion: Motion, t: Float, s: Sides) {
    val w = size.width
    val h = size.height
    val smooth = t * t * (3f - 2f * t)
    when (motion) {
        Motion.Fade -> {
            from(s)
            to(s, alpha = smooth)
        }
        Motion.FadeBlack -> {
            if (t < 0.5f) {
                from(s)
                drawRect(Color.Black, alpha = t * 2f)
            } else {
                to(s)
                drawRect(Color.Black, alpha = (1f - t) * 2f)
            }
        }
        Motion.DipTeal, Motion.DipPink -> {
            val col = if (motion == Motion.DipTeal) Color(0xFF00CAE0) else Color(0xFFFF2FB9)
            if (t < 0.5f) from(s) else to(s)
            drawRect(col, alpha = 1f - abs(t - 0.5f) * 2f)
        }
        Motion.Flash, Motion.PrismFlash -> {
            if (t < 0.5f) from(s) else to(s)
            val col = if (motion == Motion.PrismFlash) Color(0xFF88EEFF) else Color(0xFFFFE9B0)
            drawRect(col, alpha = 1f - abs(t - 0.5f) * 2f)
        }
        Motion.Wipe -> {
            from(s)
            clipRect(right = w * t) { to(s) }
        }
        Motion.WipeRight -> {
            from(s)
            clipRect(left = w * (1f - t)) { to(s) }
        }
        Motion.WipeUp -> {
            from(s)
            clipRect(top = h * (1f - t)) { to(s) }
        }
        Motion.WipeDown -> {
            from(s)
            clipRect(bottom = h * t) { to(s) }
        }
        Motion.SplitV -> {
            from(s)
            clipRect(left = w * 0.5f * (1f - t), right = w * 0.5f * (1f + t)) { to(s) }
        }
        Motion.SplitH -> {
            from(s)
            clipRect(top = h * 0.5f * (1f - t), bottom = h * 0.5f * (1f + t)) { to(s) }
        }
        Motion.Diagonal -> {
            from(s)
            val reach = (w + h) * t
            val diag = Path().apply { moveTo(0f, 0f); lineTo(reach, 0f); lineTo(0f, reach); close() }
            clipPath(diag) { to(s) }
        }
        Motion.Diamond -> {
            from(s)
            val rw = w * 1.1f * t
            val rh = h * 1.1f * t
            val diamond = Path().apply {
                moveTo(w / 2f, h / 2f - rh)
                lineTo(w / 2f + rw, h / 2f)
                lineTo(w / 2f, h / 2f + rh)
                lineTo(w / 2f - rw, h / 2f)
                close()
            }
            clipPath(diamond) { to(s) }
        }
        Motion.Blinds -> {
            from(s)
            val slats = 5
            val slatH = h / slats
            for (i in 0 until slats) {
                clipRect(top = i * slatH, bottom = i * slatH + slatH * t) { to(s) }
            }
        }
        Motion.Clock -> {
            from(s)
            val pie = Path().apply {
                moveTo(w / 2, h / 2)
                arcTo(Rect(-w * 0.25f, -h * 0.25f, w * 1.25f, h * 1.25f), -90f, 360f * t, false)
                close()
            }
            clipPath(pie) { to(s) }
        }
        Motion.Iris -> {
            from(s)
            clipPath(Path().apply { addOval(Rect(Offset(w / 2, h / 2), w * 0.75f * t)) }) { to(s) }
        }
        Motion.Push -> {
            from(s, x = -w * smooth)
            mark(s, -w * smooth)
            to(s, x = w * (1f - smooth))
            mark(s, w * (1f - smooth))
        }
        Motion.PushUp -> {
            from(s, y = -h * smooth)
            to(s, y = h * (1f - smooth))
        }
        Motion.PushDown -> {
            from(s, y = h * smooth)
            to(s, y = -h * (1f - smooth))
        }
        Motion.Whip -> {
            from(s, x = -w * smooth)
            to(s, x = w * (1f - smooth))
            drawRect(Color.White, alpha = 0.45f * (1f - abs(t - 0.5f) * 2f))
        }
        Motion.Slide -> {
            from(s)
            mark(s, 0f)
            to(s, x = w * (1f - smooth))
            mark(s, w * (1f - smooth))
        }
        Motion.SlideRight -> {
            from(s)
            to(s, x = -w * (1f - smooth))
        }
        Motion.SlideUp -> {
            from(s)
            to(s, y = h * (1f - smooth))
        }
        Motion.SlideDown -> {
            from(s)
            to(s, y = -h * (1f - smooth))
        }
        Motion.Zoom -> {
            scale(1f + t) { from(s, alpha = 1f - t) }
            scale(0.4f + 0.6f * t) { to(s, alpha = t) }
        }
        Motion.ZoomOut -> {
            scale(1f - 0.5f * t) { from(s, alpha = 1f - t) }
            scale(1.65f - 0.65f * t) { to(s, alpha = t) }
        }
        Motion.ZoomFlash -> {
            scale(1f + t) { from(s, alpha = 1f - t) }
            scale(0.4f + 0.6f * t) { to(s, alpha = t) }
            drawRect(Color.White, alpha = 0.8f * (1f - abs(t - 0.5f) * 2f))
        }
        Motion.Spin -> {
            if (t < 0.5f) {
                rotate(t * 360f) { scale(1f - t) { from(s) } }
            } else {
                rotate((t - 1f) * 360f) { scale(t) { to(s) } }
            }
        }
        Motion.SpinCcw -> {
            if (t < 0.5f) {
                rotate(-t * 360f) { scale(1f - t) { from(s) } }
            } else {
                rotate((1f - t) * 360f) { scale(t) { to(s) } }
            }
        }
        Motion.Flip -> {
            val sx = abs(cos(t * PI)).toFloat().coerceAtLeast(0.04f)
            scale(scaleX = sx, scaleY = 1f) {
                if (t < 0.5f) from(s) else to(s)
            }
        }
        Motion.Cube -> {
            clipRect(right = w * (1f - t)) { from(s) }
            clipRect(left = w * (1f - t)) { to(s) }
            drawLine(Color(0x66000000), Offset(w * (1f - t), 0f), Offset(w * (1f - t), h), 1.dp.toPx())
        }
        Motion.PixelCut -> {
            val cells = 4
            val cw = w / cells
            val ch = h / cells
            from(s)
            for (r in 0 until cells) {
                for (c in 0 until cells) {
                    val threshold = ((r * 3 + c * 5) % (cells * cells)).toFloat() / (cells * cells)
                    if (t > threshold) {
                        clipRect(c * cw, r * ch, (c + 1) * cw, (r + 1) * ch) { to(s) }
                    }
                }
            }
        }
        Motion.Glitch -> {
            val jitter = sin(t * PI * 12).toFloat() * w * 0.08f
            val early = t < 0.5f
            if (early) from(s) else to(s)
            for (band in 0 until 4) {
                val y = h * band / 4f
                val shift = if (band % 2 == 0) jitter else -jitter
                clipPath(Path().apply { addRect(Rect(0f, y, w, y + h / 8f)) }) {
                    translate(left = shift) {
                        val a = 0.7f * (1f - abs(t - 0.5f) * 2f)
                        if (early) to(s, alpha = a) else from(s, alpha = a)
                    }
                }
            }
        }
    }
}
