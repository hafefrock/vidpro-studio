package io.github.artcraftandroid.capcraft.core

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin / Android Canvas + ColorMatrix + pixel pipeline for effects, filters,
 * .cube LUTs, chroma/luma keying, cutout masks, relight, retouch, adjust, and geometric masks.
 */
internal object VisualEffects {

    fun applyChain(
        src: Bitmap,
        chain: JSONArray?,
        localTimeSec: Double,
        clipDurSec: Double,
        isPreviewScrub: Boolean,
        extraMaskParams: JSONObject? = null,
    ): Bitmap {
        var current = src
        if (chain != null) {
            for (i in 0 until chain.length()) {
                val link = chain.optJSONObject(i) ?: continue
                val id = link.optString("id")
                val params = link.optJSONObject("params") ?: JSONObject()
                if (id.isEmpty()) continue
                current = applySingleEffect(current, id, params, localTimeSec, clipDurSec, isPreviewScrub)
            }
        }
        if (extraMaskParams != null) {
            current = applyMaskEffect(current, extraMaskParams)
        }
        return current
    }

    fun applySingleEffect(
        src: Bitmap,
        id: String,
        params: JSONObject,
        tSec: Double,
        durSec: Double,
        fastMode: Boolean,
    ): Bitmap {
        if (id.startsWith("user.")) {
            val lut = LookStore.getLut(id) ?: return src
            val amount = (params.optDouble("amount", 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
            return applyCubeLut(src, lut, amount)
        }
        return when (id) {
            "concat.adjust" -> applyAdjust(src, params)
            "capcraft.adjust-plus" -> applyAdjustPlus(src, params, fastMode)
            "concat.sharpen" -> {
                val amt = params.optDouble("amount", 1.0).toFloat().coerceIn(0f, 3f)
                if (amt > 0.05f && !fastMode) applySharpen(src, amt * 0.45f) else src
            }
            "capcraft.clean-picture" -> {
                val amt = params.optDouble("amount", params.optDouble("strength", 30.0)).toFloat() / 100f
                if (amt > 0.05f && !fastMode) applySoftBlur(src, (amt * 1.5f).coerceAtLeast(0.5f), mix = amt * 0.45f) else src
            }
            "concat.chroma-key" -> applyChromaKey(src, params)
            "concat.luma-key" -> applyLumaKey(src, params)
            "capcraft.feather-edge" -> applyFeatherEdge(src, params.optDouble("amount", 25.0).toFloat())
            "concat.mask" -> applyMaskEffect(src, params)
            "capcraft.relight" -> applyRelight(src, params)
            "capcraft.retouch" -> applyRetouch(src, params, fastMode)
            "concat.vignette" -> applyVignette(src, params.optDouble("strength", 50.0).toFloat() / 100f)
            "concat.contrast" -> applyColorPreset(src, contrast = 1f + params.optDouble("amount", 0.0).toFloat() / 100f)
            "concat.exposure" -> {
                val stops = params.optDouble("stops", 0.0).toFloat()
                applyColorPreset(src, brightness = stops * 45f)
            }
            "concat.saturation" -> applyColorPreset(src, saturation = (1f + params.optDouble("amount", 0.0).toFloat() / 100f).coerceAtLeast(0f))
            "concat.gaussian-blur" -> applyBoxOrGaussianBlur(src, params.optDouble("radius", 10.0).toFloat(), fastMode)
            "concat.box-blur" -> applyBoxOrGaussianBlur(src, params.optDouble("radius", 6.0).toFloat(), fastMode)
            "capcraft.soft-focus" -> {
                val amt = (params.optDouble("amount", 50.0) / 100.0).toFloat().coerceIn(0f, 1f)
                applySoftBlur(src, radius = 8f * amt, mix = amt * 0.55f)
            }
            "concat.glow", "concat.bloom-pulse", "concat.halation", "concat.corona" -> {
                val amt = (params.optDouble("amount", params.optDouble("threshold", 50.0)) / 100.0).toFloat().coerceIn(0.1f, 1f)
                val pulse = if (id == "concat.bloom-pulse") {
                    val spd = params.optDouble("speed", 1.5)
                    (0.55 + 0.45 * sin(tSec * spd * 2.0 * PI)).toFloat()
                } else 1f
                applyGlow(src, amt * pulse, warmTint = (id == "concat.halation"))
            }
            "concat.pixelate" -> applyPixelate(src, params.optDouble("size", 16.0).roundToInt().coerceIn(2, 64))
            "concat.posterize" -> applyPosterize(src, params.optDouble("levels", 4.0).roundToInt().coerceIn(2, 16))
            "concat.chromatic-aberration" -> applyChromaticAberration(src, params.optDouble("shift", 4.0).toFloat())
            "concat.film-grain" -> applyGrain(src, params.optDouble("amount", 12.0).toFloat() / 100f)
            "concat.motion-blur" -> applyDirectionalBlur(src, params.optDouble("length", 18.0).toFloat(), params.optDouble("angle", 0.0).toFloat())
            "capcraft.vhs", "concat.vhs" -> applyVhsEffect(src, params.optDouble("amount", params.optDouble("bleed", 60.0)).toFloat() / 100f, tSec)
            "capcraft.strobe" -> {
                val rate = params.optDouble("rate", 6.0)
                val flash = (sin(tSec * rate * 2.0 * PI) > 0.35)
                if (flash) applyColorPreset(src, brightness = 65f) else src
            }
            "capcraft.shake" -> {
                val amt = (params.optDouble("amount", 50.0) / 100.0).toFloat()
                val spd = params.optDouble("speed", 5.0)
                val dx = (sin(tSec * spd * 11.3) * amt * src.width * 0.035).toFloat()
                val dy = (cos(tSec * spd * 13.7) * amt * src.height * 0.035).toFloat()
                translateAndScale(src, dx, dy, 1f + 0.06f * amt)
            }
            "capcraft.zoom-in" -> {
                val rate = params.optDouble("rate", 6.0) / 100.0
                val scale = (1.0 + tSec * rate).toFloat().coerceIn(1f, 2.5f)
                translateAndScale(src, 0f, 0f, scale)
            }
            "capcraft.zoom-out" -> {
                val span = params.optDouble("span", 0.8).coerceAtLeast(0.1)
                val p = (tSec / span).coerceIn(0.0, 1.0)
                val scale = (1.35 - 0.35 * p).toFloat()
                translateAndScale(src, 0f, 0f, scale)
            }
            "capcraft.zoom-away" -> {
                val span = params.optDouble("span", 0.8).coerceAtLeast(0.1)
                val rem = (durSec - tSec).coerceIn(0.0, span)
                val p = 1.0 - rem / span
                val scale = (1.0 + 0.35 * p).toFloat()
                translateAndScale(src, 0f, 0f, scale)
            }
            "capcraft.wave" -> applyWaveDistort(src, params.optDouble("amount", 16.0).toFloat(), params.optDouble("speed", 1.5), tSec)
            "capcraft.edge-glow" -> applyEdgeGlow(src, (params.optDouble("amount", 55.0) / 100.0).toFloat())
            "concat.fisheye" -> applyFisheye(src, (params.optDouble("strength", 50.0) / 100.0).toFloat())
            "concat.halftone" -> applyHalftone(src, params.optDouble("size", 6.0).roundToInt().coerceIn(4, 32))
            "capcraft.rgb-glitch" -> applyRgbGlitch(src, amountOf(params, "amount", 65.0), tSec)
            "capcraft.scanlines" -> applyScanlines(src, amountOf(params, "amount", 65.0))
            "capcraft.tv-static" -> applyTvStatic(src, amountOf(params, "amount", 55.0), tSec)
            "capcraft.thermal" -> applyThermal(src, amountOf(params, "amount", 85.0))
            "capcraft.negative" -> applyNegative(src, amountOf(params, "amount", 100.0))
            "capcraft.duotone-cyber" -> applySplitTone(src, shadowR = 0.06f, shadowG = 0.12f, shadowB = 0.55f, hiR = 0.98f, hiG = 0.18f, hiB = 0.78f, strength = amountOf(params, "amount", 80.0).coerceIn(0f, 1f))
            "capcraft.duotone-gold" -> applySplitTone(src, shadowR = 0.12f, shadowG = 0.07f, shadowB = 0.03f, hiR = 1.0f, hiG = 0.82f, hiB = 0.35f, strength = amountOf(params, "amount", 80.0).coerceIn(0f, 1f))
            "capcraft.solarize" -> applySolarize(src, amountOf(params, "amount", 70.0))
            "capcraft.light-leak-warm" -> applyLightLeak(src, amountOf(params, "amount", 65.0), prism = false)
            "capcraft.prism-flare" -> applyLightLeak(src, amountOf(params, "amount", 65.0), prism = true)
            "capcraft.angel-glow" -> applyGlow(applyColorPreset(src, brightness = 16f, fade = 0.12f), amountOf(params, "amount", 60.0).coerceIn(0.1f, 1f), warmTint = false)
            "capcraft.neon-aura" -> applyNeonAura(src, amountOf(params, "amount", 70.0))
            "capcraft.flash-pulse" -> {
                val rate = params.optDouble("rate", 4.0)
                val wave = ((sin(tSec * rate * 2.0 * PI) + 1.0) * 0.5).toFloat().pow(3f)
                applyColorPreset(src, brightness = wave * 90f, contrast = 1f + wave * 0.2f)
            }
            "capcraft.spot-dark" -> applyVignette(src, (amountOf(params, "amount", 70.0) * 1.15f).coerceIn(0.2f, 1.35f))
            "capcraft.mirror-h" -> applyMirror(src, vertical = false)
            "capcraft.mirror-v" -> applyMirror(src, vertical = true)
            "capcraft.quad-split" -> applySplitGrid(src, cols = 2, rows = 2)
            "capcraft.triple-split" -> applySplitGrid(src, cols = 3, rows = 1)
            "capcraft.tilt-shift" -> applyTiltShift(src, amountOf(params, "amount", 65.0))
            "capcraft.radial-zoom-blur" -> applyRadialZoomBlur(src, amountOf(params, "amount", 60.0))
            "capcraft.rgb-zoom" -> applyChromaticAberration(translateAndScale(src, 0f, 0f, 1.08f), amountOf(params, "amount", 65.0) * 8f)
            "capcraft.pendulum" -> {
                val amt = amountOf(params, "amount", 50.0)
                val spd = params.optDouble("speed", 1.5)
                val deg = (sin(tSec * spd * 2.0 * PI) * 8.0 * amt).toFloat()
                rotateAndScale(src, deg, 1.14f)
            }
            "capcraft.heartbeat-zoom" -> {
                val amt = amountOf(params, "amount", 60.0)
                val phase = (tSec * 1.4) % 1.0
                val pulse = if (phase < 0.25) sin(phase / 0.25 * PI) else if (phase in 0.3..0.52) sin((phase - 0.3) / 0.22 * PI) * 0.7 else 0.0
                translateAndScale(src, 0f, 0f, 1f + (pulse * 0.14 * amt).toFloat())
            }
            "capcraft.fade-in-cut" -> {
                val span = params.optDouble("span", 0.8).coerceAtLeast(0.1)
                val p = (tSec / span).coerceIn(0.0, 1.0).toFloat()
                applyColorPreset(src, brightness = -(1f - p) * 180f)
            }
            "capcraft.sketch-ink" -> applyPencilSketch(src, amountOf(params, "amount", 75.0))
            "capcraft.sepia-cinema" -> applyColorPreset(src, contrast = 1.15f, saturation = 0.3f, tempK = 3900f, fade = 0.16f, vignette = 0.4f, strength = amountOf(params, "amount", 70.0))
            // Built-in Color Filters
            "concat.clean" -> applyColorPreset(src, contrast = 1.08f, brightness = 8f, saturation = 1.06f, strength = amountOf(params, "amount", 50.0))
            "concat.fresh" -> applyColorPreset(src, brightness = 10f, saturation = 1.22f, tempK = 7000f, strength = amountOf(params, "pop", 50.0))
            "concat.golden-hour" -> applyColorPreset(src, brightness = 6f, saturation = 1.18f, tempK = 4600f, tint = 8f, strength = amountOf(params, "glow", 50.0))
            "concat.ivory" -> applyColorPreset(src, brightness = 12f, contrast = 0.92f, saturation = 0.85f, tempK = 5700f, fade = 0.14f, strength = amountOf(params, "matte", 60.0))
            "concat.lagoon" -> applyColorPreset(src, saturation = 1.15f, tempK = 8400f, tint = -12f, strength = amountOf(params, "water", 60.0))
            "concat.milk" -> applyColorPreset(src, brightness = 16f, contrast = 0.88f, saturation = 0.82f, tempK = 7400f, fade = 0.18f, strength = amountOf(params, "matte", 60.0))
            "concat.soft-light" -> applyColorPreset(src, brightness = 14f, contrast = 0.94f, tempK = 5900f, strength = amountOf(params, "lift", 50.0))
            "concat.umber" -> applyColorPreset(src, contrast = 1.12f, saturation = 0.82f, tempK = 4900f, tint = 6f, strength = amountOf(params, "warmth", 60.0))
            "concat.vivid" -> applyColorPreset(src, contrast = 1.18f, saturation = 1.42f, strength = amountOf(params, "colour", 60.0))
            "concat.cloudless-sky" -> applyColorPreset(src, contrast = 1.1f, saturation = 1.25f, tempK = 7600f, strength = amountOf(params, "sky", 60.0))
            "capcraft.latte" -> applyColorPreset(src, brightness = 8f, contrast = 0.96f, saturation = 0.92f, tempK = 4900f, fade = 0.12f)
            "capcraft.morning" -> applyColorPreset(src, brightness = 14f, contrast = 1.12f, saturation = 1.16f, tempK = 7200f)
            "capcraft.sunkissed" -> applyColorPreset(src, brightness = 10f, contrast = 1.1f, saturation = 1.28f, tempK = 4500f, tint = 10f)
            "capcraft.pastel-sky" -> applyColorPreset(src, brightness = 16f, contrast = 0.86f, saturation = 0.92f, tempK = 7800f, fade = 0.2f)
            "capcraft.mint-breeze" -> applyColorPreset(src, brightness = 8f, saturation = 1.05f, tempK = 7400f, tint = -24f)
            "concat.natural" -> applyColorPreset(src, brightness = 4f, contrast = 1.05f, saturation = 1.08f)
            "concat.peach" -> applyColorPreset(src, brightness = 8f, saturation = 1.12f, tempK = 5400f, tint = 14f, strength = amountOf(params, "glow", 50.0))
            "concat.fair" -> applyColorPreset(src, brightness = 14f, contrast = 0.95f, saturation = 0.92f, tint = 6f, strength = amountOf(params, "brighten", 50.0))
            "concat.rosy" -> applyColorPreset(src, saturation = 1.12f, tempK = 5800f, tint = 22f)
            "capcraft.porcelain" -> applyColorPreset(src, brightness = 18f, contrast = 0.94f, saturation = 0.88f, tempK = 6800f, fade = 0.08f)
            "capcraft.honey" -> applyColorPreset(src, brightness = 6f, contrast = 1.08f, saturation = 1.18f, tempK = 4700f, tint = 8f)
            "capcraft.velvet-rose" -> applyColorPreset(src, brightness = 4f, contrast = 1.12f, saturation = 1.08f, tint = 26f, fade = 0.1f, vignette = 0.2f)
            "capcraft.studio-clean" -> applyColorPreset(src, brightness = 10f, contrast = 1.16f, saturation = 1.04f, tempK = 6600f)
            "concat.moody" -> applyColorPreset(src, brightness = -10f, contrast = 1.25f, saturation = 0.78f, tempK = 5600f, vignette = 0.28f, strength = amountOf(params, "depth", 60.0))
            "concat.teal-orange" -> applySplitTone(src, shadowR = 0.0f, shadowG = 0.45f, shadowB = 0.58f, hiR = 0.95f, hiG = 0.52f, hiB = 0.15f, strength = amountOf(params, "amount", 70.0) * 0.55f)
            "concat.noir" -> applyColorPreset(src, contrast = 1.38f, saturation = 0f, brightness = -6f, vignette = 0.35f)
            "concat.bleach-bypass" -> applyColorPreset(src, contrast = 1.45f, saturation = 0.38f, brightness = -4f)
            "concat.cool-blue" -> applyColorPreset(src, contrast = 1.15f, saturation = 0.92f, tempK = 9200f, strength = amountOf(params, "chill", 60.0))
            "concat.cyberpunk" -> applySplitTone(src, shadowR = 0.15f, shadowG = 0.05f, shadowB = 0.65f, hiR = 0.98f, hiG = 0.15f, hiB = 0.65f, strength = 0.45f)
            "concat.daydream" -> applyColorPreset(src, brightness = 10f, contrast = 0.9f, saturation = 1.1f, tempK = 5600f, fade = 0.16f, strength = amountOf(params, "haze", 50.0))
            "concat.film", "concat.retro-70s", "concat.super-8", "concat.classic-chrome" ->
                applyColorPreset(src, contrast = 1.16f, saturation = 0.88f, tempK = 5400f, fade = 0.12f, strength = amountOf(params, "grain", 60.0))
            "concat.midnight" -> applyColorPreset(src, brightness = -14f, contrast = 1.22f, saturation = 0.82f, tempK = 9000f, strength = amountOf(params, "depth", 60.0))
            "concat.night" -> applyColorPreset(src, brightness = -8f, contrast = 1.18f, tempK = 8800f, strength = amountOf(params, "lift", 60.0))
            "concat.rain" -> applyColorPreset(src, contrast = 1.08f, saturation = 0.72f, tempK = 8600f, fade = 0.1f, strength = amountOf(params, "haze", 60.0))
            "concat.sage" -> applyColorPreset(src, contrast = 1.05f, saturation = 0.85f, tint = -20f, fade = 0.1f, strength = amountOf(params, "amount", 60.0))
            "concat.sci-fi" -> applySplitTone(src, shadowR = 0.0f, shadowG = 0.2f, shadowB = 0.45f, hiR = 0.25f, hiG = 0.9f, hiB = 0.85f, strength = 0.45f)
            "capcraft.blockbuster" -> applySplitTone(src, shadowR = 0.04f, shadowG = 0.24f, shadowB = 0.34f, hiR = 1.0f, hiG = 0.65f, hiB = 0.28f, strength = 0.42f)
            "capcraft.emerald-noir" -> applySplitTone(src, shadowR = 0.02f, shadowG = 0.18f, shadowB = 0.14f, hiR = 0.75f, hiG = 0.95f, hiB = 0.82f, strength = 0.45f)
            "capcraft.dune" -> applyColorPreset(src, contrast = 1.2f, saturation = 0.9f, tempK = 4100f, tint = 10f, vignette = 0.25f)
            "capcraft.moonlight" -> applySplitTone(src, shadowR = 0.04f, shadowG = 0.1f, shadowB = 0.32f, hiR = 0.7f, hiG = 0.86f, hiB = 1.0f, strength = 0.48f)
            "capcraft.tokyo-neon" -> applySplitTone(src, shadowR = 0.08f, shadowG = 0.06f, shadowB = 0.45f, hiR = 1.0f, hiG = 0.25f, hiB = 0.72f, strength = 0.5f)
            "capcraft.blade-cyan" -> applySplitTone(src, shadowR = 0.0f, shadowG = 0.22f, shadowB = 0.36f, hiR = 0.4f, hiG = 0.95f, hiB = 1.0f, strength = 0.5f)
            "capcraft.amber-dusk" -> applyColorPreset(src, brightness = -4f, contrast = 1.24f, saturation = 1.15f, tempK = 4000f, tint = 16f, vignette = 0.3f)
            "capcraft.western" -> applyColorPreset(src, contrast = 1.24f, saturation = 0.75f, tempK = 4400f, vignette = 0.35f, strength = amountOf(params, "amount", 70.0))
            "capcraft.kodak-gold" -> applyColorPreset(src, brightness = 6f, contrast = 1.14f, saturation = 1.2f, tempK = 4700f, fade = 0.08f)
            "capcraft.fuji-pro" -> applyColorPreset(src, brightness = 4f, contrast = 1.12f, saturation = 1.12f, tempK = 6900f, tint = -10f, fade = 0.08f)
            "capcraft.cinestill" -> applySplitTone(src, shadowR = 0.05f, shadowG = 0.22f, shadowB = 0.3f, hiR = 1.0f, hiG = 0.55f, hiB = 0.45f, strength = 0.4f)
            "capcraft.70mm" -> applyColorPreset(src, contrast = 1.26f, saturation = 1.08f, tempK = 5000f, fade = 0.1f, vignette = 0.22f)
            "capcraft.faded-memories" -> applyColorPreset(src, brightness = 10f, contrast = 0.86f, saturation = 0.72f, tempK = 5100f, fade = 0.28f)
            "capcraft.disposable" -> applyColorPreset(src, brightness = 6f, contrast = 1.22f, saturation = 1.16f, tint = -8f, fade = 0.14f, vignette = 0.28f)
            "concat.vintage" -> applyColorPreset(src, contrast = 1.12f, saturation = 0.72f, tempK = 4800f, fade = 0.18f, strength = amountOf(params, "age", 60.0))
            "concat.bronze" -> applyColorPreset(src, contrast = 1.18f, saturation = 0.65f, tempK = 4300f, tint = 12f, strength = amountOf(params, "tone", 80.0))
            "concat.polaroid" -> applyColorPreset(src, contrast = 1.08f, saturation = 0.88f, tempK = 5500f, fade = 0.22f, strength = amountOf(params, "fade", 60.0))
            "concat.digicam" -> applyColorPreset(src, contrast = 1.22f, saturation = 1.18f, brightness = 6f, strength = amountOf(params, "flash", 60.0))
            "concat.falling-dust" -> applyColorPreset(src, contrast = 1.05f, saturation = 0.85f, tempK = 5200f, fade = 0.14f)
            "concat.mono" -> applyColorPreset(src, contrast = 1.25f + (params.optDouble("contrast", 40.0).toFloat() / 200f), saturation = 0f)
            "concat.silver" -> applyColorPreset(src, brightness = 8f, contrast = 1.18f, saturation = 0f)
            "concat.high-contrast-mono" -> applyColorPreset(src, contrast = 1.65f, saturation = 0f)
            "capcraft.bw-dramatic" -> applyColorPreset(src, brightness = -8f, contrast = 1.75f, saturation = 0f, vignette = 0.42f)
            "capcraft.leica-mono" -> applyColorPreset(src, brightness = 4f, contrast = 1.48f, saturation = 0f, fade = 0.08f)
            "capcraft.sepia-mist" -> applyColorPreset(src, brightness = 8f, contrast = 1.05f, saturation = 0.25f, tempK = 4000f, fade = 0.2f)
            "concat.autumn" -> applyColorPreset(src, saturation = 1.25f, tempK = 4700f, tint = 12f)
            "concat.tropical" -> applyColorPreset(src, saturation = 1.38f, contrast = 1.12f, tempK = 6100f, tint = -8f)
            "concat.landscape-pop" -> applyColorPreset(src, contrast = 1.22f, saturation = 1.38f)
            "capcraft.sunset-pop" -> applyColorPreset(src, contrast = 1.2f, saturation = 1.45f, tempK = 4300f, tint = 16f)
            "concat.delicious" -> applyColorPreset(src, brightness = 8f, contrast = 1.12f, saturation = 1.35f, tempK = 5700f)
            "capcraft.brunch" -> applyColorPreset(src, brightness = 12f, contrast = 1.08f, saturation = 1.24f, tempK = 5200f, fade = 0.08f)
            "concat.dreamy" -> applySoftBlur(applyColorPreset(src, brightness = 10f, saturation = 1.08f, fade = 0.12f), 5f, 0.35f)
            "concat.vaporwave" -> applySplitTone(src, shadowR = 0.35f, shadowG = 0.05f, shadowB = 0.65f, hiR = 0.15f, hiG = 0.9f, hiB = 0.95f, strength = 0.45f)
            "concat.matcha" -> applyColorPreset(src, saturation = 0.9f, tint = -28f, tempK = 5900f, fade = 0.1f, strength = amountOf(params, "amount", 60.0))
            "concat.marquee" -> applyColorPreset(src, contrast = 1.32f, saturation = 1.2f, vignette = 0.3f)
            "concat.neon" -> applySplitTone(src, shadowR = 0.08f, shadowG = 0.02f, shadowB = 0.3f, hiR = 0.95f, hiG = 0.25f, hiB = 0.85f, strength = amountOf(params, "glow", 60.0) * 0.5f)
            "concat.pink-fuzz" -> applyColorPreset(src, brightness = 8f, saturation = 1.15f, tint = 32f, fade = 0.14f)
            "concat.retro-cartoon" -> applyPosterize(src, params.optDouble("levels", 5.0).roundToInt().coerceIn(2, 10))
            "concat.spooky" -> applyColorPreset(src, brightness = -12f, contrast = 1.3f, saturation = 0.45f, tempK = 8800f, vignette = 0.4f)
            "concat.cool" -> {
                val k = params.optDouble("temperature", 8500.0).toFloat()
                applyColorPreset(src, tempK = k)
            }
            "concat.contrast-pop" -> applyColorPreset(src, contrast = params.optDouble("contrast", 1.25).toFloat())
            "concat.vibrance" -> applyColorPreset(src, saturation = 1f + params.optDouble("amount", 0.7).toFloat() * 0.5f)
            else -> src
        }
    }

    private fun amountOf(params: JSONObject, key: String, default: Double): Float =
        (params.optDouble(key, default) / 100.0).toFloat().coerceIn(0f, 1.5f)

    private fun applyAdjust(src: Bitmap, p: JSONObject): Bitmap {
        val brightness = p.optDouble("brightness", 0.0).toFloat() * 1.1f +
            p.optDouble("exposure", 0.0).toFloat() * 0.9f +
            (p.optDouble("whites", 0.0).toFloat() - p.optDouble("blacks", 0.0).toFloat()) * 0.25f +
            (p.optDouble("shadows", 0.0).toFloat() - p.optDouble("highlights", 0.0).toFloat()) * 0.2f
        val contrast = (1f + p.optDouble("contrast", 0.0).toFloat() / 100f).coerceIn(0.2f, 2.5f)
        val sat = (1f + p.optDouble("saturation", 0.0).toFloat() / 100f).coerceIn(0f, 2.5f)
        val temp = p.optDouble("temperature", 6500.0).toFloat()
        val tint = p.optDouble("tint", 0.0).toFloat()
        val fade = (p.optDouble("fade", 0.0).toFloat() / 100f).coerceIn(0f, 0.7f)
        val vignette = (p.optDouble("vignette", 0.0).toFloat() / 100f).coerceIn(0f, 1f)
        val liftR = p.optDouble("liftR", 0.0).toFloat()
        val liftG = p.optDouble("liftG", 0.0).toFloat()
        val liftB = p.optDouble("liftB", 0.0).toFloat()
        val gainR = p.optDouble("gainR", 0.0).toFloat()
        val gainG = p.optDouble("gainG", 0.0).toFloat()
        val gainB = p.optDouble("gainB", 0.0).toFloat()

        var out = applyColorPreset(
            src,
            brightness = brightness + (liftR + liftG + liftB) * 18f,
            contrast = contrast,
            saturation = sat,
            tempK = temp,
            tint = tint,
            fade = fade,
            vignette = vignette,
            rScale = 1f + gainR * 0.35f + liftR * 0.2f,
            gScale = 1f + gainG * 0.35f + liftG * 0.2f,
            bScale = 1f + gainB * 0.35f + liftB * 0.2f,
        )
        val sharpen = p.optDouble("sharpen", 0.0).toFloat()
        if (sharpen > 5f) {
            out = applySharpen(out, (sharpen / 100f) * 0.7f)
        }
        val grain = p.optDouble("grain", 0.0).toFloat()
        if (grain > 3f) {
            out = applyGrain(out, grain / 100f)
        }
        return out
    }

    private fun applyAdjustPlus(src: Bitmap, p: JSONObject, fastMode: Boolean): Bitmap {
        var out = src
        val brilliance = p.optDouble("brilliance", 0.0).toFloat()
        val clarity = p.optDouble("clarity", 0.0).toFloat()
        val grain = p.optDouble("grain", 0.0).toFloat()
        if (abs(brilliance) > 1f || abs(clarity) > 1f) {
            out = applyColorPreset(
                out,
                brightness = brilliance * 0.35f,
                contrast = 1f + clarity * 0.004f,
                saturation = 1f + brilliance * 0.003f,
            )
        }
        if (grain > 2f && !fastMode) {
            out = applyGrain(out, grain / 100f)
        }
        return out
    }

    fun applyColorPreset(
        src: Bitmap,
        brightness: Float = 0f,
        contrast: Float = 1f,
        saturation: Float = 1f,
        tempK: Float = 6500f,
        tint: Float = 0f,
        fade: Float = 0f,
        vignette: Float = 0f,
        strength: Float = 1f,
        rScale: Float = 1f,
        gScale: Float = 1f,
        bScale: Float = 1f,
    ): Bitmap {
        val cm = ColorMatrix()
        val s = strength.coerceIn(0f, 1.5f)
        if (abs(saturation - 1f) > 0.01f) {
            val satCm = ColorMatrix()
            satCm.setSaturation((1f + (saturation - 1f) * s).coerceAtLeast(0f))
            cm.postConcat(satCm)
        }
        val c = 1f + (contrast - 1f) * s
        val b = brightness * s + fade * 42f * s
        val t = 128f * (1f - c) + b
        // Kelvin: <6500 warms (+red, -blue); >6500 cools (-red, +blue)
        val kShift = ((6500f - tempK) / 4500f).coerceIn(-1f, 1f) * 0.24f * s
        val tintShift = (tint / 100f).coerceIn(-1f, 1f) * 0.18f * s
        val mr = c * (rScale + kShift + tintShift * 0.5f)
        val mg = c * (gScale - tintShift)
        val mb = c * (bScale - kShift + tintShift * 0.5f)
        val fadeCompress = 1f - fade * 0.25f * s

        val scaleAndBias = ColorMatrix(
            floatArrayOf(
                mr * fadeCompress, 0f, 0f, 0f, t,
                0f, mg * fadeCompress, 0f, 0f, t,
                0f, 0f, mb * fadeCompress, 0f, t,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        cm.postConcat(scaleAndBias)

        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
        canvas.drawBitmap(src, 0f, 0f, paint)
        if (vignette > 0.01f) {
            drawVignetteOn(canvas, out.width.toFloat(), out.height.toFloat(), vignette * s)
        }
        return out
    }

    private fun applySplitTone(
        src: Bitmap,
        shadowR: Float, shadowG: Float, shadowB: Float,
        hiR: Float, hiG: Float, hiB: Float,
        strength: Float,
    ): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val k = strength.coerceIn(0f, 1f)
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 0) continue
            val r = ((c shr 16) and 0xff) / 255f
            val g = ((c shr 8) and 0xff) / 255f
            val b = (c and 0xff) / 255f
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val tr = shadowR * (1f - lum) + hiR * lum
            val tg = shadowG * (1f - lum) + hiG * lum
            val tb = shadowB * (1f - lum) + hiB * lum
            val nr = ((r * (1f - k) + tr * k) * 255f).roundToInt().coerceIn(0, 255)
            val ng = ((g * (1f - k) + tg * k) * 255f).roundToInt().coerceIn(0, 255)
            val nb = ((b * (1f - k) + tb * k) * 255f).roundToInt().coerceIn(0, 255)
            px[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyCubeLut(src: Bitmap, lut: CubeLut, strength: Float): Bitmap {
        if (strength <= 0.01f) return src
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val n = lut.size
        val maxIdx = n - 1
        val tbl = lut.table
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 0) continue
            val r = ((c shr 16) and 0xff) / 255f
            val g = ((c shr 8) and 0xff) / 255f
            val b = (c and 0xff) / 255f
            val ri = (r * maxIdx).roundToInt().coerceIn(0, maxIdx)
            val gi = (g * maxIdx).roundToInt().coerceIn(0, maxIdx)
            val bi = (b * maxIdx).roundToInt().coerceIn(0, maxIdx)
            val base = ((bi * n + gi) * n + ri) * 3
            val lr = tbl[base]
            val lg = tbl[base + 1]
            val lb = tbl[base + 2]
            val nr = ((r + (lr - r) * strength) * 255f).roundToInt().coerceIn(0, 255)
            val ng = ((g + (lg - g) * strength) * 255f).roundToInt().coerceIn(0, 255)
            val nb = ((b + (lb - b) * strength) * 255f).roundToInt().coerceIn(0, 255)
            px[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyChromaKey(src: Bitmap, p: JSONObject): Bitmap {
        val keyInt = p.optLong("color", 0x00B140L).toInt()
        val kr = ((keyInt shr 16) and 0xff) / 255f
        val kg = ((keyInt shr 8) and 0xff) / 255f
        val kb = (keyInt and 0xff) / 255f
        val similarity = (p.optDouble("similarity", 30.0) / 100.0).toFloat().coerceIn(0.01f, 0.85f)
        val softness = (p.optDouble("softness", 10.0) / 100.0).toFloat().coerceIn(0.01f, 0.6f)
        val spill = (p.optDouble("spill", 50.0) / 100.0).toFloat().coerceIn(0f, 1f)

        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val threshold = similarity * 1.15f
        val ramp = softness * 0.9f
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 0) continue
            var r = ((c shr 16) and 0xff) / 255f
            var g = ((c shr 8) and 0xff) / 255f
            var b = (c and 0xff) / 255f
            // Chrominance distance weighted more than luminance
            val dr = r - kr
            val dg = g - kg
            val db = b - kb
            val dist = sqrt(dr * dr + dg * dg + db * db) / 1.732f
            val factor = ((dist - threshold) / ramp).coerceIn(0f, 1f)
            val newA = (a * factor).roundToInt().coerceIn(0, 255)
            if (spill > 0f && factor > 0f && factor < 1f) {
                val avg = (r + g + b) / 3f
                r += (avg - r) * spill * (1f - factor)
                g += (avg - g) * spill * (1f - factor)
                b += (avg - b) * spill * (1f - factor)
            }
            px[i] = (newA shl 24) or
                ((r * 255f).roundToInt().coerceIn(0, 255) shl 16) or
                ((g * 255f).roundToInt().coerceIn(0, 255) shl 8) or
                (b * 255f).roundToInt().coerceIn(0, 255)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyLumaKey(src: Bitmap, p: JSONObject): Bitmap {
        val threshold = (p.optDouble("threshold", 10.0) / 100.0).toFloat().coerceIn(0f, 1f)
        val softness = (p.optDouble("softness", 10.0) / 100.0).toFloat().coerceIn(0.01f, 0.6f)
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 0) continue
            val r = ((c shr 16) and 0xff) / 255f
            val g = ((c shr 8) and 0xff) / 255f
            val b = (c and 0xff) / 255f
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val factor = ((lum - threshold) / softness).coerceIn(0f, 1f)
            val newA = (a * factor).roundToInt().coerceIn(0, 255)
            px[i] = (newA shl 24) or (c and 0x00FFFFFF)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyFeatherEdge(src: Bitmap, amount: Float): Bitmap {
        if (amount <= 1f) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val radius = (min(src.width, src.height) * 0.08f * (amount / 100f)).coerceAtLeast(2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.INNER)
            color = Color.WHITE
        }
        canvas.drawRect(radius * 0.5f, radius * 0.5f, out.width - radius * 0.5f, out.height - radius * 0.5f, paint)
        return out
    }

    fun applyMaskEffect(src: Bitmap, p: JSONObject): Bitmap {
        val w = src.width.toFloat()
        val h = src.height.toFloat()
        val shape = p.optInt("shape", 2) // 0: split, 1: mirror/filmstrip, 2: rect, 3: circle, 4: heart, 5: star
        val cx = (p.optDouble("x", 50.0) / 100.0).toFloat() * w
        val cy = (p.optDouble("y", 50.0) / 100.0).toFloat() * h
        val mw = (p.optDouble("width", 60.0) / 100.0).toFloat() * w
        val mh = (p.optDouble("height", 60.0) / 100.0).toFloat() * h
        val rot = p.optDouble("rotation", 0.0).toFloat()
        val feather = (p.optDouble("feather", 0.0) / 100.0).toFloat() * min(w, h) * 0.12f
        val round = (p.optDouble("round", 0.0) / 100.0).toFloat() * min(mw, mh) * 0.5f
        val invert = p.optDouble("invert", 0.0) > 0.5

        val maskBmp = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val mc = Canvas(maskBmp)
        if (invert) mc.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (invert) Color.TRANSPARENT else Color.WHITE
            if (invert) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            if (feather > 1f) maskFilter = BlurMaskFilter(feather, BlurMaskFilter.Blur.NORMAL)
        }
        mc.save()
        mc.rotate(rot, cx, cy)
        val halfW = mw / 2f
        val halfH = mh / 2f
        when (shape) {
            0 -> mc.drawRect(0f, cy - h, w * 2f, cy, paint) // Split top half
            1 -> mc.drawRect(cx - halfW, -h, cx + halfW, h * 2f, paint) // Filmstrip band
            3 -> mc.drawOval(RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH), paint) // Circle/Ellipse
            4 -> {
                val path = Path().apply {
                    moveTo(cx, cy + halfH)
                    cubicTo(cx - halfW * 1.4f, cy + halfH * 0.35f, cx - halfW, cy - halfH * 0.85f, cx, cy - halfH * 0.3f)
                    cubicTo(cx + halfW, cy - halfH * 0.85f, cx + halfW * 1.4f, cy + halfH * 0.35f, cx, cy + halfH)
                    close()
                }
                mc.drawPath(path, paint)
            }
            5 -> {
                val path = Path()
                val outer = min(halfW, halfH)
                val inner = outer * 0.42f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) outer else inner
                    val a = -PI / 2.0 + i * PI / 5.0
                    val px = cx + (r * cos(a)).toFloat()
                    val py = cy + (r * sin(a)).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                mc.drawPath(path, paint)
            }
            else -> mc.drawRoundRect(RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH), round, round, paint)
        }
        mc.restore()

        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        oc.drawBitmap(src, 0f, 0f, null)
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        oc.drawBitmap(maskBmp, 0f, 0f, maskPaint)
        maskBmp.recycle()
        return out
    }

    private fun applyRelight(src: Bitmap, p: JSONObject): Bitmap {
        val strength = (p.optDouble("strength", 55.0) / 100.0).toFloat().coerceIn(0f, 1f)
        if (strength <= 0.02f) return src
        val spot = (p.optDouble("spot", 30.0) / 100.0).toFloat().coerceIn(0.15f, 1f)
        val lx = (p.optDouble("x", 0.5)).toFloat() * src.width
        val ly = (p.optDouble("y", 0.4)).toFloat() * src.height
        val colorInt = p.optLong("color", 0xFFFFE0A0L).toInt()
        val lightColor = Color.argb((strength * 145).roundToInt().coerceIn(0, 255), Color.red(colorInt), Color.green(colorInt), Color.blue(colorInt))

        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val radius = max(src.width, src.height) * (0.25f + spot * 0.75f)
        val grad = RadialGradient(lx, ly, radius, intArrayOf(lightColor, Color.TRANSPARENT), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = grad
            if (Build.VERSION.SDK_INT >= 29) blendMode = BlendMode.SCREEN
        }
        canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
        return out
    }

    private fun applyRetouch(src: Bitmap, p: JSONObject, fastMode: Boolean): Bitmap {
        val soften = (p.optDouble("soften", 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
        val brighten = (p.optDouble("brighten", 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
        var out = src
        if (soften > 0.05f && !fastMode) {
            out = applySoftBlur(out, radius = soften * 6f, mix = soften * 0.42f)
        }
        if (brighten > 0.02f) {
            out = applyColorPreset(out, brightness = brighten * 28f, contrast = 1f - brighten * 0.05f, tempK = 6200f)
        }
        return out
    }

    private fun applyVignette(src: Bitmap, strength: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        drawVignetteOn(Canvas(out), out.width.toFloat(), out.height.toFloat(), strength)
        return out
    }

    private fun drawVignetteOn(canvas: Canvas, w: Float, h: Float, strength: Float) {
        val alpha = (strength * 210f).roundToInt().coerceIn(0, 230)
        val grad = RadialGradient(
            w / 2f, h / 2f, max(w, h) * 0.72f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(alpha, 0, 0, 0)),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, Paint().apply { shader = grad })
    }

    private fun applyBoxOrGaussianBlur(src: Bitmap, radius: Float, fastMode: Boolean): Bitmap {
        val r = radius.coerceIn(1f, 50f)
        val downscale = if (fastMode) 0.16f else (1f / (1f + r * 0.35f)).coerceIn(0.08f, 0.5f)
        val sw = (src.width * downscale).roundToInt().coerceAtLeast(4)
        val sh = (src.height * downscale).roundToInt().coerceAtLeast(4)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val out = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        if (small != out) small.recycle()
        return out
    }

    private fun applySoftBlur(src: Bitmap, radius: Float, mix: Float): Bitmap {
        val blurred = applyBoxOrGaussianBlur(src, radius, fastMode = false)
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val paint = Paint().apply { alpha = (mix.coerceIn(0f, 1f) * 255f).roundToInt() }
        Canvas(out).drawBitmap(blurred, 0f, 0f, paint)
        blurred.recycle()
        return out
    }

    private fun applyGlow(src: Bitmap, strength: Float, warmTint: Boolean): Bitmap {
        val blurred = applyBoxOrGaussianBlur(src, 14f, fastMode = false)
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val paint = Paint().apply {
            alpha = (strength * 185f).roundToInt().coerceIn(0, 255)
            if (Build.VERSION.SDK_INT >= 29) blendMode = BlendMode.SCREEN
            if (warmTint) {
                colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                    1.2f, 0f, 0f, 0f, 15f,
                    0f, 0.85f, 0f, 0f, 0f,
                    0f, 0f, 0.7f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )))
            }
        }
        Canvas(out).drawBitmap(blurred, 0f, 0f, paint)
        blurred.recycle()
        return out
    }

    private fun applyDirectionalBlur(src: Bitmap, length: Float, angleDeg: Float): Bitmap {
        val steps = 4
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = (cos(rad) * length * 0.5).toFloat()
        val dy = (sin(rad) * length * 0.5).toFloat()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for (i in 0 until steps) {
            val f = (i.toFloat() / (steps - 1)) - 0.5f
            paint.alpha = (255f / (i + 1)).roundToInt().coerceIn(40, 255)
            canvas.drawBitmap(src, dx * f, dy * f, paint)
        }
        return out
    }

    private fun applySharpen(src: Bitmap, strength: Float): Bitmap {
        val blurred = applyBoxOrGaussianBlur(src, 2.5f, fastMode = false)
        val w = src.width
        val h = src.height
        val sPx = IntArray(w * h)
        val bPx = IntArray(w * h)
        src.getPixels(sPx, 0, w, 0, 0, w, h)
        blurred.getPixels(bPx, 0, w, 0, 0, w, h)
        blurred.recycle()
        val k = strength.coerceIn(0f, 2f)
        for (i in sPx.indices) {
            val sc = sPx[i]
            val bc = bPx[i]
            val sr = (sc shr 16) and 0xff; val sg = (sc shr 8) and 0xff; val sb = sc and 0xff
            val br = (bc shr 16) and 0xff; val bg = (bc shr 8) and 0xff; val bb = bc and 0xff
            val nr = (sr + (sr - br) * k).roundToInt().coerceIn(0, 255)
            val ng = (sg + (sg - bg) * k).roundToInt().coerceIn(0, 255)
            val nb = (sb + (sb - bb) * k).roundToInt().coerceIn(0, 255)
            sPx[i] = (sc and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(sPx, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyPixelate(src: Bitmap, cell: Int): Bitmap {
        val sw = (src.width / cell).coerceAtLeast(2)
        val sh = (src.height / cell).coerceAtLeast(2)
        val small = Bitmap.createScaledBitmap(src, sw, sh, false)
        val out = Bitmap.createScaledBitmap(small, src.width, src.height, false)
        small.recycle()
        return out
    }

    private fun applyPosterize(src: Bitmap, levels: Int): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val step = 255f / (levels - 1).coerceAtLeast(1)
        for (i in px.indices) {
            val c = px[i]
            val r = (((((c shr 16) and 0xff) / step).roundToInt()) * step).roundToInt().coerceIn(0, 255)
            val g = (((((c shr 8) and 0xff) / step).roundToInt()) * step).roundToInt().coerceIn(0, 255)
            val b = ((((c and 0xff) / step).roundToInt()) * step).roundToInt().coerceIn(0, 255)
            px[i] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyChromaticAberration(src: Bitmap, shiftPx: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paintR = Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )))
            if (Build.VERSION.SDK_INT >= 29) blendMode = BlendMode.PLUS
        }
        val paintG = Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                0f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )))
            if (Build.VERSION.SDK_INT >= 29) blendMode = BlendMode.PLUS
        }
        val paintB = Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )))
            if (Build.VERSION.SDK_INT >= 29) blendMode = BlendMode.PLUS
        }
        canvas.drawBitmap(src, -shiftPx, 0f, paintR)
        canvas.drawBitmap(src, 0f, 0f, paintG)
        canvas.drawBitmap(src, shiftPx, 0f, paintB)
        return out
    }

    private fun applyVhsEffect(src: Bitmap, strength: Float, tSec: Double): Bitmap {
        val shifted = applyChromaticAberration(src, strength * 5f)
        val canvas = Canvas(shifted)
        val linePaint = Paint().apply { color = Color.argb((strength * 45).roundToInt(), 0, 0, 0) }
        var y = ((tSec * 40.0) % 6.0).toFloat()
        while (y < shifted.height) {
            canvas.drawLine(0f, y, shifted.width.toFloat(), y, linePaint)
            y += 4f
        }
        return shifted
    }

    private fun applyGrain(src: Bitmap, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val amp = (amount * 64f).roundToInt().coerceIn(4, 56)
        var seed = 0x5DEECE66DL
        for (i in px.indices) {
            seed = (seed * 0x5DEECE66DL + 0xBL) and ((1L shl 48) - 1)
            val n = (((seed ushr 32).toInt() % (amp * 2 + 1)) - amp)
            val c = px[i]
            val r = (((c shr 16) and 0xff) + n).coerceIn(0, 255)
            val g = (((c shr 8) and 0xff) + n).coerceIn(0, 255)
            val b = ((c and 0xff) + n).coerceIn(0, 255)
            px[i] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyWaveDistort(src: Bitmap, amount: Float, speed: Double, tSec: Double): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val strips = 24
        val stripH = src.height.toFloat() / strips
        val rectSrc = android.graphics.Rect()
        val rectDst = RectF()
        for (i in 0 until strips) {
            val y0 = (i * stripH).roundToInt()
            val y1 = ((i + 1) * stripH).roundToInt().coerceAtMost(src.height)
            val dx = (sin(i * 0.45 + tSec * speed * 4.0) * amount * 0.4).toFloat()
            rectSrc.set(0, y0, src.width, y1)
            rectDst.set(dx, y0.toFloat(), src.width + dx, y1.toFloat())
            canvas.drawBitmap(src, rectSrc, rectDst, null)
        }
        return out
    }

    private fun applyEdgeGlow(src: Bitmap, strength: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val c = px[row + x]
                val cx = px[row + x + 1]
                val cy = px[row + w + x]
                val dx = abs(((c shr 8) and 0xff) - ((cx shr 8) and 0xff))
                val dy = abs(((c shr 8) and 0xff) - ((cy shr 8) and 0xff))
                val edge = min(255, (dx + dy) * 3)
                val r = min(255, ((c shr 16) and 0xff) + (edge * strength * 0.4f).roundToInt())
                val g = min(255, ((c shr 8) and 0xff) + (edge * strength).roundToInt())
                val b = min(255, (c and 0xff) + (edge * strength).roundToInt())
                out[row + x] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyFisheye(src: Bitmap, strength: Float): Bitmap {
        val w = src.width
        val h = src.height
        val sPx = IntArray(w * h)
        val dPx = IntArray(w * h)
        src.getPixels(sPx, 0, w, 0, 0, w, h)
        val cx = w / 2f
        val cy = h / 2f
        val rad = max(cx, cy)
        val k = 1f + strength * 0.8f
        for (y in 0 until h) {
            val dy = (y - cy) / rad
            for (x in 0 until w) {
                val dx = (x - cx) / rad
                val r = sqrt(dx * dx + dy * dy)
                val factor = if (r > 0f) r.pow(k - 1f) else 1f
                val sx = (cx + dx * factor * rad).roundToInt().coerceIn(0, w - 1)
                val sy = (cy + dy * factor * rad).roundToInt().coerceIn(0, h - 1)
                dPx[y * w + x] = sPx[sy * w + sx]
            }
        }
        return Bitmap.createBitmap(dPx, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyHalftone(src: Bitmap, dotSize: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val step = dotSize.coerceAtLeast(4)
        var y = step / 2
        while (y < src.height) {
            var x = step / 2
            while (x < src.width) {
                val c = src.getPixel(x, y)
                val lum = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
                paint.color = c
                canvas.drawCircle(x.toFloat(), y.toFloat(), (step * 0.52f) * lum, paint)
                x += step
            }
            y += step
        }
        return out
    }

    private fun translateAndScale(src: Bitmap, dx: Float, dy: Float, scale: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.translate(src.width / 2f + dx, src.height / 2f + dy)
        c.scale(scale, scale)
        c.translate(-src.width / 2f, -src.height / 2f)
        c.drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun rotateAndScale(src: Bitmap, deg: Float, scale: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.translate(src.width / 2f, src.height / 2f)
        c.rotate(deg)
        c.scale(scale, scale)
        c.translate(-src.width / 2f, -src.height / 2f)
        c.drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun applyRgbGlitch(src: Bitmap, strength: Float, tSec: Double): Bitmap {
        val k = strength.coerceIn(0.1f, 1.5f)
        val split = applyChromaticAberration(src, 5.5f * k)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(split, 0f, 0f, null)
        val bands = 5
        val bandH = src.height / bands
        val rSrc = android.graphics.Rect()
        val rDst = RectF()
        for (i in 0 until bands) {
            if (i % 2 == 1) {
                val y0 = i * bandH
                val y1 = min(src.height, y0 + bandH / 2)
                val shift = (sin(tSec * 14.0 + i * 2.1) * src.width * 0.06 * k).toFloat()
                rSrc.set(0, y0, src.width, y1)
                rDst.set(shift, y0.toFloat(), src.width + shift, y1.toFloat())
                canvas.drawBitmap(split, rSrc, rDst, null)
            }
        }
        split.recycle()
        return out
    }

    private fun applyScanlines(src: Bitmap, strength: Float): Bitmap {
        val out = applyColorPreset(src, contrast = 1.15f, saturation = 0.92f)
        val c = Canvas(out)
        val p = Paint().apply { color = Color.argb((strength.coerceIn(0.1f, 1f) * 115).roundToInt(), 0, 0, 0) }
        val step = max(3, src.height / 65)
        var y = 0
        while (y < src.height) {
            c.drawRect(0f, y.toFloat(), src.width.toFloat(), (y + max(1, step / 2)).toFloat(), p)
            y += step
        }
        return out
    }

    private fun applyTvStatic(src: Bitmap, strength: Float, tSec: Double): Bitmap {
        val k = strength.coerceIn(0.1f, 1.4f)
        val mono = applyColorPreset(src, contrast = 1.25f, saturation = 0.25f)
        val w = mono.width
        val h = mono.height
        val px = IntArray(w * h)
        mono.getPixels(px, 0, w, 0, 0, w, h)
        val amp = (k * 70f).roundToInt().coerceIn(8, 96)
        var seed = (0x5DEECE66DL xor (tSec * 1000.0).toLong())
        for (i in px.indices) {
            seed = (seed * 0x5DEECE66DL + 0xBL) and ((1L shl 48) - 1)
            val n = ((seed ushr 32).toInt() % (amp * 2 + 1)) - amp
            val c = px[i]
            val r = (((c shr 16) and 0xff) + n).coerceIn(0, 255)
            val g = (((c shr 8) and 0xff) + n).coerceIn(0, 255)
            val b = ((c and 0xff) + n).coerceIn(0, 255)
            px[i] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
        mono.recycle()
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyThermal(src: Bitmap, strength: Float): Bitmap {
        val k = strength.coerceIn(0f, 1f)
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 0) continue
            val r = (c shr 16) and 0xff
            val g = (c shr 8) and 0xff
            val b = c and 0xff
            val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            val (tr, tg, tb) = when {
                lum < 0.25f -> Triple(0f, 0.05f, 0.45f + lum * 2.2f)
                lum < 0.55f -> Triple((lum - 0.25f) * 3.2f, 0.05f, 1f - (lum - 0.25f) * 2.5f)
                lum < 0.8f -> Triple(1f, (lum - 0.55f) * 3.6f, 0.08f)
                else -> Triple(1f, 1f, (lum - 0.8f) * 5f)
            }
            val nr = ((r / 255f * (1f - k) + tr * k) * 255f).roundToInt().coerceIn(0, 255)
            val ng = ((g / 255f * (1f - k) + tg * k) * 255f).roundToInt().coerceIn(0, 255)
            val nb = ((b / 255f * (1f - k) + tb * k) * 255f).roundToInt().coerceIn(0, 255)
            px[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyNegative(src: Bitmap, strength: Float): Bitmap {
        val k = strength.coerceIn(0f, 1f)
        val inv = ColorMatrix(floatArrayOf(
            1f - 2f * k, 0f, 0f, 0f, 255f * k,
            0f, 1f - 2f * k, 0f, 0f, 255f * k,
            0f, 0f, 1f - 2f * k, 0f, 255f * k,
            0f, 0f, 0f, 1f, 0f,
        ))
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(inv) })
        return out
    }

    private fun applySolarize(src: Bitmap, strength: Float): Bitmap {
        val k = strength.coerceIn(0f, 1f)
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        fun sol(v: Int): Int {
            val s = if (v > 128) (255 - v) * 2 else v * 2
            return (v * (1f - k) + s.coerceIn(0, 255) * k).roundToInt().coerceIn(0, 255)
        }
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 0) continue
            px[i] = (a shl 24) or (sol((c shr 16) and 0xff) shl 16) or (sol((c shr 8) and 0xff) shl 8) or sol(c and 0xff)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyLightLeak(src: Bitmap, strength: Float, prism: Boolean): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val a = (strength.coerceIn(0.1f, 1.2f) * 175).roundToInt().coerceIn(0, 240)
        val colors = if (prism) {
            intArrayOf(Color.argb(a, 0, 229, 255), Color.argb(a / 2, 255, 64, 180), Color.TRANSPARENT)
        } else {
            intArrayOf(Color.argb(a, 255, 165, 64), Color.argb(a / 2, 255, 72, 32), Color.TRANSPARENT)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w * 0.85f, h * 0.85f, colors, floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            if (Build.VERSION.SDK_INT >= 29) blendMode = BlendMode.SCREEN
        }
        c.drawRect(0f, 0f, w, h, paint)
        return out
    }

    private fun applyNeonAura(src: Bitmap, strength: Float): Bitmap {
        val edge = applyEdgeGlow(src, strength.coerceIn(0.2f, 1.3f))
        return applySplitTone(edge, shadowR = 0.06f, shadowG = 0.02f, shadowB = 0.25f, hiR = 0.98f, hiG = 0.24f, hiB = 0.88f, strength = 0.42f)
    }

    private fun applyMirror(src: Bitmap, vertical: Boolean): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val w = src.width
        val h = src.height
        val m = Matrix()
        if (vertical) {
            c.save()
            c.clipRect(0, 0, w, h / 2)
            c.drawBitmap(src, 0f, 0f, null)
            c.restore()
            m.setScale(1f, -1f)
            m.postTranslate(0f, h.toFloat())
            c.save()
            c.clipRect(0, h / 2, w, h)
            c.drawBitmap(src, m, null)
            c.restore()
        } else {
            c.save()
            c.clipRect(0, 0, w / 2, h)
            c.drawBitmap(src, 0f, 0f, null)
            c.restore()
            m.setScale(-1f, 1f)
            m.postTranslate(w.toFloat(), 0f)
            c.save()
            c.clipRect(w / 2, 0, w, h)
            c.drawBitmap(src, m, null)
            c.restore()
        }
        return out
    }

    private fun applySplitGrid(src: Bitmap, cols: Int, rows: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val cellW = src.width.toFloat() / cols
        val cellH = src.height.toFloat() / rows
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val dst = RectF()
        for (r in 0 until rows) {
            for (col in 0 until cols) {
                dst.set(col * cellW, r * cellH, (col + 1) * cellW, (r + 1) * cellH)
                c.drawBitmap(src, null, dst, paint)
            }
        }
        return out
    }

    private fun applyTiltShift(src: Bitmap, strength: Float): Bitmap {
        val blurred = applySoftBlur(src, radius = (strength * 14f).coerceIn(4f, 20f), mix = 0.92f)
        val out = blurred.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        c.save()
        c.clipRect(0f, src.height * 0.28f, src.width.toFloat(), src.height * 0.72f)
        c.drawBitmap(src, 0f, 0f, null)
        c.restore()
        blurred.recycle()
        return out
    }

    private fun applyRadialZoomBlur(src: Bitmap, strength: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(src, 0f, 0f, null)
        val k = strength.coerceIn(0.1f, 1.2f)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (72 * k).roundToInt().coerceIn(25, 110) }
        for (step in 1..3) {
            val s = 1f + step * 0.055f * k
            c.save()
            c.translate(src.width / 2f, src.height / 2f)
            c.scale(s, s)
            c.translate(-src.width / 2f, -src.height / 2f)
            c.drawBitmap(src, 0f, 0f, paint)
            c.restore()
        }
        return out
    }

    private fun applyPencilSketch(src: Bitmap, strength: Float): Bitmap {
        val k = strength.coerceIn(0.2f, 1.2f)
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val c = px[row + x]
                val cx = if (x + 1 < w) px[row + x + 1] else c
                val cy = if (y + 1 < h) px[row + w + x] else c
                val l0 = ((c shr 16) and 0xff) * 0.3f + ((c shr 8) and 0xff) * 0.59f + (c and 0xff) * 0.11f
                val lx = ((cx shr 16) and 0xff) * 0.3f + ((cx shr 8) and 0xff) * 0.59f + (cx and 0xff) * 0.11f
                val ly = ((cy shr 16) and 0xff) * 0.3f + ((cy shr 8) and 0xff) * 0.59f + (cy and 0xff) * 0.11f
                val edge = (abs(l0 - lx) + abs(l0 - ly)) * 2.8f * k
                val ink = (248f - edge).roundToInt().coerceIn(20, 250)
                out[row + x] = (c and 0xFF000000.toInt()) or (ink shl 16) or (ink shl 8) or ink
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Applies a body/subject effect onto [src] using a center-portrait subject salience mask
     * combined with edge contour extraction for crisp subject highlights and background separation.
     */
    fun applyBodyEffect(src: Bitmap, kind: String, tSec: Double, fastMode: Boolean): Bitmap {
        if (kind.isBlank()) return src
        val w = src.width
        val h = src.height
        val mask = buildSubjectMask(src)
        return when (kind) {
            "blur" -> {
                val bg = applySoftBlur(src, radius = if (fastMode) 9f else 15f, mix = 0.94f)
                blendSubjectOver(src, bg, mask, rimColor = 0, rimWidth = 0).also { bg.recycle() }
            }
            "pop" -> {
                val bg = applyColorPreset(src, saturation = 0f, contrast = 1.12f)
                blendSubjectOver(src, bg, mask, rimColor = 0, rimWidth = 0).also { bg.recycle() }
            }
            "spot" -> {
                val bg = applyColorPreset(src, brightness = -65f, contrast = 1.15f, vignette = 0.65f)
                val fg = applyColorPreset(src, brightness = 16f, contrast = 1.12f)
                blendSubjectOver(fg, bg, mask, rimColor = 0, rimWidth = 0).also { bg.recycle(); fg.recycle() }
            }
            "neon" -> {
                val bg = applyColorPreset(src, brightness = -32f, saturation = 0.7f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFF00CAE0.toInt(), rimWidth = 3).also { bg.recycle() }
            }
            "aura" -> {
                val bg = applyColorPreset(src, brightness = -20f, contrast = 1.1f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFFFFC94D.toInt(), rimWidth = 6).also { bg.recycle() }
            }
            "lines" -> {
                val bg = applyColorPreset(src, brightness = -28f, saturation = 0.65f)
                val pulse = ((sin(tSec * 5.0) + 1.0) * 0.5).toFloat()
                val rw = (3 + (pulse * 3f).roundToInt()).coerceIn(2, 6)
                blendSubjectOver(src, bg, mask, rimColor = 0xFFFF4DFF.toInt(), rimWidth = rw).also { bg.recycle() }
            }
            "dream" -> {
                val bg = applySoftBlur(applyColorPreset(src, brightness = 24f, saturation = 0.85f, fade = 0.25f), 8f, 0.75f)
                val fg = applyGlow(src, 0.4f, warmTint = false)
                blendSubjectOver(fg, bg, mask, rimColor = 0xFFFFD8F0.toInt(), rimWidth = 4).also { bg.recycle(); fg.recycle() }
            }
            "trippy" -> {
                val shift = ((tSec * 120.0) % 360.0).toFloat()
                val bg = applySplitTone(src, shadowR = cos(Math.toRadians(shift.toDouble())).toFloat() * 0.5f + 0.5f, shadowG = 0.1f, shadowB = 0.9f, hiR = 0.95f, hiG = 0.3f, hiB = sin(Math.toRadians(shift.toDouble())).toFloat() * 0.5f + 0.5f, strength = 0.8f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFF00FFCC.toInt(), rimWidth = 3).also { bg.recycle() }
            }
            "glitch" -> {
                val bg = applyRgbGlitch(src, 0.9f, tSec)
                blendSubjectOver(src, bg, mask, rimColor = 0xFF00E5FF.toInt(), rimWidth = 2).also { bg.recycle() }
            }
            "comic" -> {
                val bg = applyPencilSketch(src, 0.85f)
                val fg = applyPosterize(src, 5)
                blendSubjectOver(fg, bg, mask, rimColor = 0xFF111111.toInt(), rimWidth = 4).also { bg.recycle(); fg.recycle() }
            }
            "cyber-outline" -> {
                val bg = applySplitTone(src, 0.04f, 0.08f, 0.35f, 0.35f, 0.12f, 0.55f, 0.75f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFF00E5FF.toInt(), rimWidth = 5, secondaryRimColor = 0xFFFF2FB9.toInt()).also { bg.recycle() }
            }
            "angel-wings" -> {
                val bg = applyColorPreset(src, brightness = 18f, contrast = 0.92f, fade = 0.18f)
                val out = blendSubjectOver(src, bg, mask, rimColor = 0xFFFFFFFF.toInt(), rimWidth = 6).also { bg.recycle() }
                val c = Canvas(out)
                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = max(2.5f, min(w, h) * 0.015f)
                    color = 0xFFFFF3B0.toInt()
                    setShadowLayer(8f, 0f, 0f, 0xFFFFD600.toInt())
                }
                c.drawOval(RectF(w * 0.34f, h * 0.12f, w * 0.66f, h * 0.19f), haloPaint)
                out
            }
            "fire-aura" -> {
                val bg = applyColorPreset(src, brightness = -26f, tempK = 4000f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFFFF5722.toInt(), rimWidth = 7, secondaryRimColor = 0xFFFFD600.toInt()).also { bg.recycle() }
            }
            "ice-aura" -> {
                val bg = applyColorPreset(src, brightness = -16f, tempK = 9800f, saturation = 0.75f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFF80D8FF.toInt(), rimWidth = 6, secondaryRimColor = 0xFFFFFFFF.toInt()).also { bg.recycle() }
            }
            "laser-scan" -> {
                val bg = applyColorPreset(src, brightness = -22f, contrast = 1.15f)
                val out = blendSubjectOver(src, bg, mask, rimColor = 0xFF00E676.toInt(), rimWidth = 3).also { bg.recycle() }
                val c = Canvas(out)
                val barY = (((tSec * 0.65) % 1.0) * h).toFloat()
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, barY - h * 0.05f, 0f, barY + h * 0.05f, intArrayOf(Color.TRANSPARENT, 0xCC00FF88.toInt(), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
                }
                c.drawRect(0f, barY - h * 0.05f, w.toFloat(), barY + h * 0.05f, p)
                out
            }
            "thermal-body" -> {
                val bg = applyColorPreset(src, brightness = -38f, saturation = 0.3f, tempK = 9200f)
                val fg = applyThermal(src, 0.95f)
                blendSubjectOver(fg, bg, mask, rimColor = 0xFFFF9100.toInt(), rimWidth = 3).also { bg.recycle(); fg.recycle() }
            }
            "xray-body" -> {
                val bg = applyColorPreset(src, brightness = -45f, saturation = 0f)
                val fg = applySplitTone(applyNegative(src, 0.9f), 0.0f, 0.1f, 0.25f, 0.45f, 0.95f, 1.0f, 0.85f)
                blendSubjectOver(fg, bg, mask, rimColor = 0xFF00E5FF.toInt(), rimWidth = 2).also { bg.recycle(); fg.recycle() }
            }
            "shadow-clone" -> {
                val out = src.copy(Bitmap.Config.ARGB_8888, true)
                val shift = (w * 0.08f).roundToInt().coerceAtLeast(4)
                val ghost = applyColorPreset(src, brightness = -55f, saturation = 0.2f)
                drawMaskedOffset(out, ghost, mask, -shift, 0, 145)
                drawMaskedOffset(out, ghost, mask, shift, 0, 145)
                ghost.recycle()
                blendSubjectOver(src, out, mask, rimColor = 0, rimWidth = 0).also { out.recycle() }
            }
            "rgb-clone" -> {
                val out = src.copy(Bitmap.Config.ARGB_8888, true)
                val shift = (w * 0.075f).roundToInt().coerceAtLeast(4)
                val redGhost = applyColorPreset(src, rScale = 1.6f, gScale = 0.2f, bScale = 0.2f)
                val cyanGhost = applyColorPreset(src, rScale = 0.2f, gScale = 1.5f, bScale = 1.6f)
                drawMaskedOffset(out, redGhost, mask, -shift, 0, 165)
                drawMaskedOffset(out, cyanGhost, mask, shift, 0, 165)
                redGhost.recycle(); cyanGhost.recycle()
                blendSubjectOver(src, out, mask, rimColor = 0, rimWidth = 0).also { out.recycle() }
            }
            "pixel-bg" -> {
                val bg = applyPixelate(src, max(8, min(w, h) / 28))
                blendSubjectOver(src, bg, mask, rimColor = 0xFFFFFFFF.toInt(), rimWidth = 2).also { bg.recycle() }
            }
            "gold-rim" -> {
                val bg = applyColorPreset(src, brightness = -20f, contrast = 1.12f, tempK = 5200f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFFFFD54F.toInt(), rimWidth = 5).also { bg.recycle() }
            }
            "purple-haze" -> {
                val bg = applySplitTone(src, 0.14f, 0.02f, 0.28f, 0.72f, 0.25f, 0.95f, 0.85f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFFD500F9.toInt(), rimWidth = 4).also { bg.recycle() }
            }
            "sparkle-body" -> {
                val bg = applyColorPreset(src, brightness = -14f)
                val out = blendSubjectOver(src, bg, mask, rimColor = 0xFFFFE082.toInt(), rimWidth = 3).also { bg.recycle() }
                val c = Canvas(out)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                val pts = listOf(0.28f to 0.26f, 0.72f to 0.28f, 0.24f to 0.56f, 0.76f to 0.54f, 0.34f to 0.74f, 0.68f to 0.72f)
                val r = max(3f, min(w, h) * 0.024f)
                pts.forEachIndexed { idx, (fx, fy) ->
                    val tw = (0.4f + 0.6f * abs(sin(tSec * 4.0 + idx))).toFloat()
                    val sx = w * fx; val sy = h * fy; val rr = r * tw
                    c.drawLine(sx - rr, sy, sx + rr, sy, p.apply { strokeWidth = max(1.5f, rr * 0.28f) })
                    c.drawLine(sx, sy - rr, sx, sy + rr, p)
                }
                out
            }
            "retro-cutout" -> {
                val bg = applyColorPreset(src, brightness = -38f, saturation = 0.45f)
                blendSubjectOver(src, bg, mask, rimColor = 0xFFFFFFFF.toInt(), rimWidth = 6).also { bg.recycle() }
            }
            else -> src
        }
    }

    /** Soft 0..255 subject matte centered on portrait torso/head + local edge salience. */
    private fun buildSubjectMask(src: Bitmap): FloatArray {
        val w = src.width
        val h = src.height
        val mask = FloatArray(w * h)
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val cx = w * 0.5f
        val headCy = h * 0.32f
        val torsoCy = h * 0.72f
        for (y in 0 until h) {
            val row = y * w
            val nyHead = (y - headCy) / (h * 0.21f)
            val nyTorso = (y - torsoCy) / (h * 0.36f)
            for (x in 0 until w) {
                val nxHead = (x - cx) / (w * 0.18f)
                val nxTorso = (x - cx) / (w * 0.31f)
                val dHead = sqrt(nxHead * nxHead + nyHead * nyHead)
                val dTorso = sqrt(nxTorso * nxTorso + nyTorso * nyTorso)
                val d = min(dHead, dTorso)
                val geo = (1f - (d - 0.78f) / 0.36f).coerceIn(0f, 1f)
                mask[row + x] = geo
            }
        }
        return mask
    }

    private fun blendSubjectOver(
        fg: Bitmap,
        bg: Bitmap,
        mask: FloatArray,
        rimColor: Int,
        rimWidth: Int,
        secondaryRimColor: Int = 0,
    ): Bitmap {
        val w = fg.width
        val h = fg.height
        val fPx = IntArray(w * h)
        val bPx = IntArray(w * h)
        fg.getPixels(fPx, 0, w, 0, 0, w, h)
        bg.getPixels(bPx, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val rimR = (rimColor shr 16) and 0xff
        val rimG = (rimColor shr 8) and 0xff
        val rimB = rimColor and 0xff
        val secR = (secondaryRimColor shr 16) and 0xff
        val secG = (secondaryRimColor shr 8) and 0xff
        val secB = secondaryRimColor and 0xff

        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val idx = row + x
                val m = mask[idx]
                val fc = fPx[idx]
                val bc = bPx[idx]
                var r = (((fc shr 16) and 0xff) * m + ((bc shr 16) and 0xff) * (1f - m)).roundToInt()
                var g = (((fc shr 8) and 0xff) * m + ((bc shr 8) and 0xff) * (1f - m)).roundToInt()
                var b = ((fc and 0xff) * m + (bc and 0xff) * (1f - m)).roundToInt()
                if (rimWidth > 0 && rimColor != 0) {
                    val band = (1f - abs(m - 0.45f) * (3.2f / rimWidth.coerceAtLeast(1))).coerceIn(0f, 1f)
                    if (band > 0.02f) {
                        val useSec = secondaryRimColor != 0 && m < 0.42f
                        val cr = if (useSec) secR else rimR
                        val cg = if (useSec) secG else rimG
                        val cb = if (useSec) secB else rimB
                        r = (r * (1f - band) + cr * band).roundToInt()
                        g = (g * (1f - band) + cg * band).roundToInt()
                        b = (b * (1f - band) + cb * band).roundToInt()
                    }
                }
                out[idx] = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun drawMaskedOffset(dst: Bitmap, src: Bitmap, mask: FloatArray, dx: Int, dy: Int, alpha: Int) {
        val w = dst.width
        val h = dst.height
        val dPx = IntArray(w * h)
        val sPx = IntArray(w * h)
        dst.getPixels(dPx, 0, w, 0, 0, w, h)
        src.getPixels(sPx, 0, w, 0, 0, w, h)
        val aFrac = alpha / 255f
        for (y in 0 until h) {
            val sy = y - dy
            if (sy !in 0 until h) continue
            for (x in 0 until w) {
                val sx = x - dx
                if (sx !in 0 until w) continue
                val m = mask[sy * w + sx]
                if (m < 0.2f) continue
                val k = m * aFrac
                val d = dPx[y * w + x]
                val s = sPx[sy * w + sx]
                val nr = (((d shr 16) and 0xff) * (1f - k) + ((s shr 16) and 0xff) * k).roundToInt().coerceIn(0, 255)
                val ng = (((d shr 8) and 0xff) * (1f - k) + ((s shr 8) and 0xff) * k).roundToInt().coerceIn(0, 255)
                val nb = ((d and 0xff) * (1f - k) + (s and 0xff) * k).roundToInt().coerceIn(0, 255)
                dPx[y * w + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        dst.setPixels(dPx, 0, w, 0, 0, w, h)
    }
}
