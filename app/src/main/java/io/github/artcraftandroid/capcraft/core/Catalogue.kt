package io.github.artcraftandroid.capcraft.core

import java.io.File
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** Loaded 3D LUT parsed from a `.cube` file. */
internal data class CubeLut(
    val id: String,
    val title: String,
    val size: Int,
    val table: FloatArray, // size^3 * 3 RGB floats in 0..1
)

private fun param(
    key: String,
    label: String,
    min: Double,
    max: Double,
    default: Double,
    step: Double = 1.0,
    unit: String = "",
) = ParamInfo(key, label, min, max, default, step, unit)

private fun pkg(
    id: String,
    name: String,
    kind: String,
    category: String,
    shelves: List<String> = emptyList(),
    intensity: String = "",
    params: List<ParamInfo> = emptyList(),
) = PackageInfo(id, name, kind, category, shelves, intensity, params)

private val BUILTIN_PACKAGES: List<PackageInfo> = listOf(
    // ── Effects ──
    pkg("capcraft.shake", "Camera Shake", "effect", "Motion", listOf("Featured"), "amount", listOf(param("amount", "Intensity", 0.0, 100.0, 50.0, 1.0, "%"), param("speed", "Speed", 1.0, 10.0, 5.0, 0.5))),
    pkg("capcraft.zoom-in", "Zoom In", "effect", "Motion", listOf("Featured"), "rate", listOf(param("rate", "Speed", 1.0, 30.0, 6.0, 1.0, "%/s"))),
    pkg("capcraft.zoom-out", "Zoom Out", "effect", "Intro & Outro", emptyList(), "span", listOf(param("span", "Duration", 0.2, 3.0, 0.8, 0.1, "s"))),
    pkg("capcraft.zoom-away", "Zoom Away", "effect", "Intro & Outro", emptyList(), "span", listOf(param("span", "Duration", 0.2, 3.0, 0.8, 0.1, "s"))),
    pkg("capcraft.vhs", "VHS", "effect", "Retro", listOf("Retro & Film"), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("capcraft.wave", "Wave", "effect", "Distort", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 60.0, 16.0, 1.0, "px"), param("speed", "Speed", 0.0, 5.0, 1.5, 0.1))),
    pkg("capcraft.edge-glow", "Edge Glow", "effect", "Stylize", listOf("Night & Neon"), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 55.0, 1.0, "%"))),
    pkg("capcraft.strobe", "Strobe", "effect", "Light", listOf("Party & Club"), "rate", listOf(param("rate", "Speed", 1.0, 15.0, 6.0, 0.5))),
    pkg("capcraft.soft-focus", "Soft Focus", "effect", "Blur", listOf("Portrait"), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 50.0, 1.0, "%"))),
    pkg("capcraft.word-reveal", "Word by Word", "effect", "Text", emptyList(), "span", listOf(param("color", "Colour", 0.0, 4294967295.0, 4291559679.0), param("span", "Duration", 0.1, 30.0, 2.0, 0.1, "s"))),
    pkg("capcraft.straighten", "Straighten", "effect", "Crop", emptyList(), "angle", listOf(param("angle", "Angle", -45.0, 45.0, 0.0, 0.5, "°"))),
    pkg("capcraft.relight", "Relight", "effect", "Light", emptyList(), "strength", listOf(param("strength", "Strength", 0.0, 100.0, 55.0, 1.0, "%"), param("softness", "Softness", 0.0, 100.0, 50.0, 1.0, "%"), param("spot", "Spot", 0.0, 100.0, 30.0, 1.0, "%"))),
    pkg("capcraft.retouch", "Retouch", "effect", "Portrait", emptyList(), "soften", listOf(param("soften", "Smooth", 0.0, 100.0, 0.0, 1.0, "%"), param("brighten", "Brighten", 0.0, 100.0, 0.0, 1.0, "%"))),
    pkg("capcraft.clean-picture", "Clean Picture", "effect", "Basic", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 30.0, 1.0, "%"))),
    pkg("capcraft.feather-edge", "Feather Edge", "effect", "Cutout", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 25.0, 1.0, "%"))),
    pkg("concat.bloom-pulse", "Bloom Pulse", "effect", "Light", listOf("Featured"), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 50.0, 1.0, "%"), param("speed", "Speed", 0.5, 5.0, 1.5, 0.25))),
    pkg("concat.chroma-key", "Chroma Key", "effect", "Cutout", emptyList(), "similarity", listOf(param("color", "Key colour", 0.0, 4294967295.0, 11616511.0), param("similarity", "Similarity", 1.0, 60.0, 30.0, 1.0, "%"), param("softness", "Shadow", 0.0, 50.0, 10.0, 1.0, "%"), param("spill", "Spill", 0.0, 100.0, 50.0, 1.0, "%"))),
    pkg("concat.luma-key", "Luma Key", "effect", "Cutout", emptyList(), "threshold", listOf(param("threshold", "Threshold", 0.0, 100.0, 10.0, 1.0, "%"), param("softness", "Softness", 0.0, 50.0, 10.0, 1.0, "%"))),
    pkg("concat.mask", "Mask", "effect", "Cutout", emptyList(), "feather", listOf(param("shape", "Shape", 0.0, 5.0, 2.0), param("x", "Across", 0.0, 100.0, 50.0, 1.0, "%"), param("y", "Down", 0.0, 100.0, 50.0, 1.0, "%"), param("width", "Width", 1.0, 200.0, 60.0, 1.0, "%"), param("height", "Height", 1.0, 200.0, 60.0, 1.0, "%"), param("rotation", "Rotation", -180.0, 180.0, 0.0), param("feather", "Feather", 0.0, 100.0, 0.0, 1.0, "%"), param("round", "Round corners", 0.0, 100.0, 0.0, 1.0, "%"), param("invert", "Invert", 0.0, 1.0, 0.0))),
    pkg("concat.chromatic-aberration", "Chromatic Aberration", "effect", "Distort", listOf("Distortion & Glitch"), "shift", listOf(param("shift", "Shift", 1.0, 24.0, 4.0, 1.0, "px"))),
    pkg("concat.contrast", "Contrast", "effect", "Color", emptyList(), "amount", listOf(param("amount", "Contrast", -100.0, 100.0, 0.0, 1.0, "%"))),
    pkg("concat.exposure", "Exposure", "effect", "Color", emptyList(), "stops", listOf(param("stops", "Exposure", -4.0, 4.0, 0.0, 0.05, "EV"))),
    pkg("concat.saturation", "Saturation", "effect", "Color", emptyList(), "amount", listOf(param("amount", "Saturation", -100.0, 100.0, 0.0, 1.0, "%"))),
    pkg("concat.color-wheels", "Color Wheels", "effect", "Color", emptyList(), "", listOf(param("lift", "Lift", -1.0, 1.0, 0.0, 0.01), param("gamma", "Gamma", -1.0, 1.0, 0.0, 0.01))),
    pkg("concat.curves", "Curves", "effect", "Color"),
    pkg("concat.corona", "Corona", "effect", "Film", listOf("Light & Shadow"), "threshold", listOf(param("threshold", "Threshold", 20.0, 95.0, 60.0, 1.0, "%"), param("radius", "Radius", 4.0, 60.0, 18.0, 1.0))),
    pkg("concat.film-grain", "Film Grain", "effect", "Stylize", listOf("Retro & Film"), "amount", listOf(param("amount", "Amount", 2.0, 40.0, 12.0, 1.0))),
    pkg("concat.fisheye", "Fisheye", "effect", "Distort", listOf("Optical & Lens"), "strength", listOf(param("strength", "Strength", 5.0, 100.0, 50.0, 1.0, "%"))),
    pkg("concat.gaussian-blur", "Gaussian Blur", "effect", "Blur", listOf("Blur & Focus"), "radius", listOf(param("radius", "Radius", 1.0, 50.0, 10.0, 1.0, "px"))),
    pkg("concat.box-blur", "Box Blur", "effect", "Blur", emptyList(), "radius", listOf(param("radius", "Radius", 1.0, 40.0, 6.0, 1.0, "px"))),
    pkg("concat.glow", "Glow", "effect", "Stylize", listOf("Featured", "Light & Shadow"), "amount", listOf(param("amount", "Amount", 10.0, 100.0, 45.0, 1.0, "%"))),
    pkg("concat.halation", "Halation", "effect", "Film", listOf("Retro & Film"), "threshold", listOf(param("threshold", "Threshold", 20.0, 95.0, 55.0, 1.0, "%"), param("radius", "Radius", 4.0, 60.0, 22.0, 1.0))),
    pkg("concat.halftone", "Halftone", "effect", "Retro", emptyList(), "size", listOf(param("size", "Dot size", 4.0, 40.0, 6.0, 1.0, "px"))),
    pkg("concat.motion-blur", "Motion Blur", "effect", "Blur", emptyList(), "length", listOf(param("length", "Length", 2.0, 60.0, 18.0, 1.0, "px"), param("angle", "Angle", -90.0, 90.0, 0.0, 1.0, "°"))),
    pkg("concat.pixelate", "Pixelate", "effect", "Distort", emptyList(), "size", listOf(param("size", "Size", 2.0, 64.0, 16.0, 1.0, "px"))),
    pkg("concat.posterize", "Posterize", "effect", "Stylize", emptyList(), "levels", listOf(param("levels", "Levels", 2.0, 8.0, 4.0, 1.0))),
    pkg("concat.sharpen", "Sharpen", "effect", "Basic", emptyList(), "amount", listOf(param("amount", "Amount", 0.2, 3.0, 1.0, 0.05))),
    pkg("concat.vignette", "Vignette", "effect", "Stylize", listOf("Light & Shadow"), "strength", listOf(param("strength", "Strength", 10.0, 100.0, 50.0, 1.0, "%"))),
    pkg("capcraft.rgb-glitch", "RGB Glitch", "effect", "Distort", listOf("Distortion & Glitch"), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 65.0, 1.0, "%"))),
    pkg("capcraft.scanlines", "CRT Scanlines", "effect", "Retro", listOf("Retro & Film"), "amount", listOf(param("amount", "Strength", 0.0, 100.0, 65.0, 1.0, "%"))),
    pkg("capcraft.tv-static", "TV Static", "effect", "Retro", listOf("Retro & Film"), "amount", listOf(param("amount", "Noise", 0.0, 100.0, 55.0, 1.0, "%"))),
    pkg("capcraft.thermal", "Thermal Vision", "effect", "Stylize", listOf("Night & Neon"), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 85.0, 1.0, "%"))),
    pkg("capcraft.negative", "Negative", "effect", "Stylize", emptyList(), "amount", listOf(param("amount", "Mix", 0.0, 100.0, 100.0, 1.0, "%"))),
    pkg("capcraft.duotone-cyber", "Duotone Neon", "effect", "Stylize", listOf("Night & Neon"), "amount", listOf(param("amount", "Strength", 0.0, 100.0, 80.0, 1.0, "%"))),
    pkg("capcraft.duotone-gold", "Duotone Gold", "effect", "Stylize", emptyList(), "amount", listOf(param("amount", "Strength", 0.0, 100.0, 80.0, 1.0, "%"))),
    pkg("capcraft.solarize", "Solarize", "effect", "Stylize", emptyList(), "amount", listOf(param("amount", "Level", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("capcraft.light-leak-warm", "Warm Light Leak", "effect", "Light", listOf("Light & Shadow"), "amount", listOf(param("amount", "Intensity", 0.0, 100.0, 65.0, 1.0, "%"))),
    pkg("capcraft.prism-flare", "Prism Leak", "effect", "Light", listOf("Night & Neon"), "amount", listOf(param("amount", "Intensity", 0.0, 100.0, 65.0, 1.0, "%"))),
    pkg("capcraft.angel-glow", "Angel Glow", "effect", "Light", listOf("Portrait"), "amount", listOf(param("amount", "Bloom", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("capcraft.neon-aura", "Neon Aura", "effect", "Stylize", listOf("Night & Neon"), "amount", listOf(param("amount", "Glow", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("capcraft.flash-pulse", "Camera Flash", "effect", "Light", listOf("Party & Club"), "rate", listOf(param("rate", "Speed", 1.0, 12.0, 4.0, 0.5))),
    pkg("capcraft.spot-dark", "Spotlight", "effect", "Light", listOf("Light & Shadow"), "amount", listOf(param("amount", "Strength", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("capcraft.mirror-h", "Mirror Horizontal", "effect", "Distort", emptyList()),
    pkg("capcraft.mirror-v", "Mirror Vertical", "effect", "Distort", emptyList()),
    pkg("capcraft.quad-split", "4-Screen Split", "effect", "Distort", listOf("Distortion & Glitch")),
    pkg("capcraft.triple-split", "3-Screen Split", "effect", "Distort", emptyList()),
    pkg("capcraft.tilt-shift", "Miniaturize Blur", "effect", "Blur", listOf("Blur & Focus"), "amount", listOf(param("amount", "Blur", 0.0, 100.0, 65.0, 1.0, "%"))),
    pkg("capcraft.radial-zoom-blur", "Radial Zoom", "effect", "Blur", listOf("Featured"), "amount", listOf(param("amount", "Strength", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("capcraft.rgb-zoom", "Chromatic Zoom", "effect", "Distort", listOf("Party & Club"), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 65.0, 1.0, "%"))),
    pkg("capcraft.pendulum", "Pendulum", "effect", "Motion", emptyList(), "amount", listOf(param("amount", "Swing", 0.0, 100.0, 50.0, 1.0, "%"), param("speed", "Speed", 0.5, 5.0, 1.5, 0.25))),
    pkg("capcraft.heartbeat-zoom", "Heartbeat", "effect", "Motion", listOf("Featured"), "amount", listOf(param("amount", "Pulse", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("capcraft.fade-in-cut", "Black Fade In", "effect", "Intro & Outro", emptyList(), "span", listOf(param("span", "Duration", 0.2, 3.0, 0.8, 0.1, "s"))),
    pkg("capcraft.sketch-ink", "Pencil Sketch", "effect", "Stylize", emptyList(), "amount", listOf(param("amount", "Ink", 0.0, 100.0, 75.0, 1.0, "%"))),
    pkg("capcraft.sepia-cinema", "Old Movie", "effect", "Retro", listOf("Retro & Film"), "amount", listOf(param("amount", "Age", 0.0, 100.0, 70.0, 1.0, "%"))),

    // ── Filters ──
    pkg("concat.adjust", "Adjust", "filter", "Adjust", emptyList(), "", listOf(
        param("temperature", "Temperature", 2000.0, 11000.0, 6500.0, 50.0, "K"),
        param("tint", "Tint", -100.0, 100.0, 0.0),
        param("brightness", "Brightness", -100.0, 100.0, 0.0),
        param("contrast", "Contrast", -100.0, 100.0, 0.0),
        param("saturation", "Saturation", -100.0, 100.0, 0.0),
        param("exposure", "Exposure", -100.0, 100.0, 0.0),
        param("highlights", "Highlights", -100.0, 100.0, 0.0),
        param("shadows", "Shadows", -100.0, 100.0, 0.0),
        param("sharpen", "Sharpen", 0.0, 100.0, 0.0),
        param("vignette", "Vignette", 0.0, 100.0, 0.0),
        param("fade", "Fade", 0.0, 100.0, 0.0),
        param("grain", "Grain", 0.0, 100.0, 0.0),
    )),
    pkg("concat.clean", "Clean", "filter", "Everyday", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 50.0, 1.0, "%"))),
    pkg("concat.fresh", "Fresh", "filter", "Everyday", emptyList(), "pop", listOf(param("pop", "Pop", 0.0, 100.0, 50.0, 1.0, "%"), param("brightness", "Brightness", 0.0, 100.0, 40.0))),
    pkg("concat.golden-hour", "Golden Hour", "filter", "Everyday", emptyList(), "glow", listOf(param("glow", "Glow", 0.0, 100.0, 50.0, 1.0, "%"), param("warmth", "Warmth", 3500.0, 6500.0, 4600.0, 50.0))),
    pkg("concat.ivory", "Ivory", "filter", "Everyday", emptyList(), "matte", listOf(param("matte", "Matte", 0.0, 100.0, 60.0, 1.0, "%"), param("warmth", "Warmth", 0.0, 100.0, 50.0))),
    pkg("concat.lagoon", "Lagoon", "filter", "Everyday", emptyList(), "water", listOf(param("water", "Water", 0.0, 100.0, 60.0, 1.0, "%"), param("brightness", "Brightness", 0.0, 100.0, 40.0))),
    pkg("concat.milk", "Milk", "filter", "Everyday", emptyList(), "matte", listOf(param("matte", "Matte", 0.0, 100.0, 60.0, 1.0, "%"), param("cool", "Cool", 0.0, 100.0, 40.0, 1.0, "%"))),
    pkg("concat.soft-light", "Soft Light", "filter", "Everyday", emptyList(), "lift", listOf(param("lift", "Lift", 0.0, 100.0, 50.0, 1.0, "%"), param("warmth", "Warmth", 0.0, 100.0, 40.0))),
    pkg("concat.umber", "Umber", "filter", "Everyday", emptyList(), "warmth", listOf(param("warmth", "Warmth", 0.0, 100.0, 60.0, 1.0, "%"), param("soften", "Soften", 0.0, 100.0, 40.0))),
    pkg("concat.vivid", "Vivid", "filter", "Everyday", emptyList(), "colour", listOf(param("colour", "Colour", 0.0, 100.0, 60.0, 1.0, "%"), param("punch", "Punch", 0.0, 100.0, 50.0))),
    pkg("concat.cloudless-sky", "Cloudless Sky", "filter", "Everyday", emptyList(), "sky", listOf(param("sky", "Sky", 0.0, 100.0, 60.0, 1.0, "%"), param("greens", "Greens", 0.0, 100.0, 40.0))),
    pkg("capcraft.latte", "Warm Latte", "filter", "Everyday"),
    pkg("capcraft.morning", "Crisp Morning", "filter", "Everyday"),
    pkg("capcraft.sunkissed", "Sun-Kissed", "filter", "Everyday"),
    pkg("capcraft.pastel-sky", "Pastel Sky", "filter", "Everyday"),
    pkg("capcraft.mint-breeze", "Mint Breeze", "filter", "Everyday"),
    pkg("concat.natural", "Natural", "filter", "Portrait"),
    pkg("concat.peach", "Peach", "filter", "Portrait", emptyList(), "glow", listOf(param("glow", "Glow", 0.0, 100.0, 50.0, 1.0, "%"), param("softness", "Softness", 0.0, 100.0, 40.0, 1.0, "%"))),
    pkg("concat.fair", "Fair", "filter", "Portrait", emptyList(), "brighten", listOf(param("brighten", "Brighten", 0.0, 100.0, 50.0, 1.0, "%"), param("even", "Even", 0.0, 100.0, 50.0))),
    pkg("concat.rosy", "Rosy", "filter", "Portrait"),
    pkg("capcraft.porcelain", "Porcelain", "filter", "Portrait"),
    pkg("capcraft.honey", "Honey Skin", "filter", "Portrait"),
    pkg("capcraft.velvet-rose", "Velvet Rose", "filter", "Portrait"),
    pkg("capcraft.studio-clean", "Studio Clean", "filter", "Portrait"),
    pkg("concat.moody", "Moody", "filter", "Cinematic", emptyList(), "depth", listOf(param("depth", "Depth", 0.0, 100.0, 60.0, 1.0, "%"), param("warmth", "Warmth", 0.0, 100.0, 50.0))),
    pkg("concat.teal-orange", "Teal & Orange", "filter", "Cinematic", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 70.0, 1.0, "%"), param("contrast", "Contrast", 0.0, 100.0, 25.0))),
    pkg("concat.noir", "Noir", "filter", "Cinematic"),
    pkg("concat.bleach-bypass", "Bleach Bypass", "filter", "Cinematic"),
    pkg("concat.cool-blue", "Cool Blue", "filter", "Cinematic", emptyList(), "chill", listOf(param("chill", "Chill", 0.0, 100.0, 60.0, 1.0, "%"), param("contrast", "Contrast", 0.0, 100.0, 30.0))),
    pkg("concat.cyberpunk", "Cyberpunk", "filter", "Cinematic"),
    pkg("concat.daydream", "Daydream", "filter", "Cinematic", emptyList(), "haze", listOf(param("haze", "Haze", 0.0, 100.0, 50.0, 1.0, "%"), param("warmth", "Warmth", 0.0, 100.0, 50.0))),
    pkg("concat.film", "Film", "filter", "Cinematic", emptyList(), "grain", listOf(param("grain", "Grain", 0.0, 100.0, 40.0, 1.0, "%"), param("warmth", "Warmth", 0.0, 100.0, 50.0))),
    pkg("concat.midnight", "Midnight", "filter", "Cinematic", emptyList(), "depth", listOf(param("depth", "Depth", 0.0, 100.0, 60.0, 1.0, "%"), param("grain", "Grain", 0.0, 100.0, 25.0, 1.0, "%"))),
    pkg("concat.night", "Night", "filter", "Cinematic", emptyList(), "lift", listOf(param("lift", "Lift", 0.0, 100.0, 60.0, 1.0, "%"), param("clarity", "Clarity", 0.0, 100.0, 40.0, 1.0, "%"))),
    pkg("concat.rain", "Rain", "filter", "Cinematic", emptyList(), "haze", listOf(param("haze", "Haze", 0.0, 100.0, 60.0, 1.0, "%"), param("chill", "Chill", 0.0, 100.0, 50.0))),
    pkg("concat.sage", "Sage", "filter", "Cinematic", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("concat.sci-fi", "Sci-Fi", "filter", "Cinematic"),
    pkg("capcraft.blockbuster", "Blockbuster", "filter", "Cinematic"),
    pkg("capcraft.emerald-noir", "Emerald Noir", "filter", "Cinematic"),
    pkg("capcraft.dune", "Dune Gold", "filter", "Cinematic"),
    pkg("capcraft.moonlight", "Moonlight", "filter", "Cinematic"),
    pkg("capcraft.tokyo-neon", "Tokyo Neon", "filter", "Cinematic"),
    pkg("capcraft.blade-cyan", "Blade Cyan", "filter", "Cinematic"),
    pkg("capcraft.amber-dusk", "Amber Dusk", "filter", "Cinematic"),
    pkg("capcraft.western", "Western", "filter", "Movies", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("concat.classic-chrome", "Classic Chrome", "filter", "Film"),
    pkg("concat.retro-70s", "Retro 70s", "filter", "Film"),
    pkg("concat.super-8", "Super 8", "filter", "Film"),
    pkg("capcraft.kodak-gold", "Kodak Gold", "filter", "Film"),
    pkg("capcraft.fuji-pro", "Fuji Pro", "filter", "Film"),
    pkg("capcraft.cinestill", "CineStill 800", "filter", "Film"),
    pkg("capcraft.70mm", "70mm Warm", "filter", "Film"),
    pkg("capcraft.faded-memories", "Faded Memories", "filter", "Film"),
    pkg("capcraft.disposable", "Disposable Cam", "filter", "Film"),
    pkg("concat.vintage", "Vintage", "filter", "Retro", emptyList(), "age", listOf(param("age", "Age", 0.0, 100.0, 60.0, 1.0, "%"), param("tint", "Tint", 0.0, 100.0, 50.0))),
    pkg("concat.bronze", "Bronze", "filter", "Retro", emptyList(), "tone", listOf(param("tone", "Tone", 0.0, 100.0, 80.0, 1.0, "%"), param("contrast", "Contrast", 0.0, 100.0, 30.0))),
    pkg("concat.polaroid", "Polaroid", "filter", "Retro", emptyList(), "fade", listOf(param("fade", "Fade", 0.0, 100.0, 60.0, 1.0, "%"), param("warmth", "Warmth", 0.0, 100.0, 50.0))),
    pkg("concat.digicam", "Digicam", "filter", "Retro", emptyList(), "flash", listOf(param("flash", "Flash", 0.0, 100.0, 60.0, 1.0, "%"), param("noise", "Noise", 0.0, 100.0, 40.0))),
    pkg("concat.falling-dust", "Falling Dust", "filter", "Retro", emptyList(), "dust", listOf(param("dust", "Dust", 0.0, 100.0, 60.0, 1.0, "%"), param("leak", "Light leak", 0.0, 100.0, 50.0))),
    pkg("concat.mono", "Mono", "filter", "Retro", emptyList(), "contrast", listOf(param("colour", "Colour filter", -100.0, 100.0, 40.0, 1.0, "%"), param("contrast", "Contrast", 0.0, 100.0, 40.0, 1.0, "%"), param("grain", "Grain", 0.0, 100.0, 0.0, 1.0, "%"))),
    pkg("concat.vhs", "VHS", "filter", "Retro", emptyList(), "bleed", listOf(param("bleed", "Bleed", 0.0, 100.0, 60.0, 1.0, "%"), param("lines", "Lines", 0.0, 100.0, 50.0))),
    pkg("concat.silver", "Silver", "filter", "Black & White"),
    pkg("concat.high-contrast-mono", "High-Contrast Mono", "filter", "Black & White"),
    pkg("capcraft.bw-dramatic", "B&W Dramatic", "filter", "Black & White"),
    pkg("capcraft.leica-mono", "Leica Mono", "filter", "Black & White"),
    pkg("capcraft.sepia-mist", "Sepia Mist", "filter", "Black & White"),
    pkg("concat.autumn", "Autumn", "filter", "Scenery"),
    pkg("concat.tropical", "Tropical", "filter", "Scenery"),
    pkg("concat.landscape-pop", "Vivid Landscape", "filter", "Scenery"),
    pkg("capcraft.sunset-pop", "Vibrant Sunset", "filter", "Scenery"),
    pkg("concat.delicious", "Delicious", "filter", "Food"),
    pkg("capcraft.brunch", "Warm Brunch", "filter", "Food"),
    pkg("concat.dreamy", "Dreamy", "filter", "Vibe"),
    pkg("concat.vaporwave", "Vaporwave", "filter", "Vibe"),
    pkg("concat.matcha", "Matcha", "filter", "Stylised", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("concat.marquee", "Marquee", "filter", "Stylised", emptyList(), "lights", listOf(param("lights", "Lights", 0.0, 100.0, 60.0, 1.0, "%"), param("depth", "Depth", 0.0, 100.0, 40.0))),
    pkg("concat.neon", "Neon", "filter", "Stylised", listOf("Party & Club"), "glow", listOf(param("glow", "Glow", 0.0, 100.0, 60.0, 1.0, "%"), param("punch", "Punch", 0.0, 100.0, 50.0))),
    pkg("concat.pink-fuzz", "Pink Fuzz", "filter", "Stylised", emptyList(), "haze", listOf(param("haze", "Haze", 0.0, 100.0, 60.0, 1.0, "%"), param("blush", "Blush", 0.0, 100.0, 50.0))),
    pkg("concat.retro-cartoon", "Retro Cartoon", "filter", "Stylised", emptyList(), "levels", listOf(param("levels", "Levels", 2.0, 8.0, 5.0, 1.0), param("ink", "Ink", 0.0, 100.0, 60.0, 1.0))),
    pkg("concat.spooky", "Spooky", "filter", "Stylised", emptyList(), "dread", listOf(param("dread", "Dread", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("concat.cool", "Cool", "filter", "Color", emptyList(), "temperature", listOf(param("temperature", "Temperature", 7000.0, 11000.0, 8500.0, 50.0, "K"))),
    pkg("concat.contrast-pop", "Contrast Pop", "filter", "Color", emptyList(), "contrast", listOf(param("contrast", "Contrast", 1.0, 2.0, 1.25, 0.05))),
    pkg("concat.vibrance", "Vibrance", "filter", "Color", emptyList(), "amount", listOf(param("amount", "Amount", 0.1, 2.0, 0.7, 0.05))),

    // ── Transitions ──
    pkg("concat.dissolve", "Dissolve", "transition", "Basic"),
    pkg("capcraft.mix-soft", "Soft Mix", "transition", "Basic"),
    pkg("concat.fade-black", "Fade to Black", "transition", "Basic"),
    pkg("concat.fade-white", "Fade to White", "transition", "Basic"),
    pkg("capcraft.dip-teal", "Dip to Neon", "transition", "Basic"),
    pkg("capcraft.dip-pink", "Dip to Rose", "transition", "Basic"),
    pkg("concat.blur-dissolve", "Blur Dissolve", "transition", "Dissolve", emptyList(), "strength", listOf(param("strength", "Strength", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("concat.film-burn", "Film Burn", "transition", "Dissolve", emptyList(), "heat", listOf(param("heat", "Heat", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("concat.slide", "Slide", "transition", "Slide", emptyList(), "", listOf(param("direction", "Direction", 0.0, 3.0, 0.0))),
    pkg("capcraft.slide-right", "Slide Right", "transition", "Slide"),
    pkg("capcraft.slide-up", "Slide Up", "transition", "Slide"),
    pkg("capcraft.slide-down", "Slide Down", "transition", "Slide"),
    pkg("concat.push", "Push", "transition", "Slide", emptyList(), "", listOf(param("direction", "Direction", 0.0, 3.0, 0.0))),
    pkg("capcraft.push-up", "Push Up", "transition", "Slide"),
    pkg("capcraft.push-down", "Push Down", "transition", "Slide"),
    pkg("capcraft.whip-pan", "Whip Pan", "transition", "Slide"),
    pkg("concat.linear-wipe", "Linear Wipe", "transition", "Wipe", emptyList(), "softness", listOf(param("direction", "Direction", 0.0, 3.0, 0.0), param("softness", "Softness", 0.0, 100.0, 20.0, 1.0, "%"))),
    pkg("capcraft.wipe-right", "Wipe Right", "transition", "Wipe"),
    pkg("capcraft.wipe-up", "Wipe Up", "transition", "Wipe"),
    pkg("capcraft.wipe-down", "Wipe Down", "transition", "Wipe"),
    pkg("capcraft.split-curtain", "Curtain Split", "transition", "Wipe"),
    pkg("capcraft.split-cinema", "Cinema Reveal", "transition", "Wipe"),
    pkg("capcraft.diagonal-wipe", "Diagonal Wipe", "transition", "Wipe"),
    pkg("capcraft.diamond-wipe", "Diamond Iris", "transition", "Wipe"),
    pkg("capcraft.blinds", "Venetian Blinds", "transition", "Wipe"),
    pkg("concat.iris", "Iris", "transition", "Wipe", emptyList(), "softness", listOf(param("softness", "Softness", 0.0, 100.0, 15.0, 1.0, "%"))),
    pkg("concat.shape-wipe", "Shape Wipe", "transition", "Wipe", emptyList(), "softness", listOf(param("shape", "Shape", 0.0, 2.0, 0.0), param("softness", "Softness", 0.0, 100.0, 15.0, 1.0, "%"))),
    pkg("concat.clock-wipe", "Clock Wipe", "transition", "Wipe"),
    pkg("capcraft.zoom-in-cut", "Zoom In", "transition", "Zoom"),
    pkg("capcraft.zoom-out-cut", "Zoom Out", "transition", "Zoom"),
    pkg("capcraft.zoom-flash", "Zoom Flash", "transition", "Zoom"),
    pkg("concat.spin", "Spin", "transition", "Spin", emptyList(), "turns", listOf(param("turns", "Turns", 0.5, 2.0, 1.0, 0.25))),
    pkg("capcraft.spin-ccw", "Spin Reverse", "transition", "Spin"),
    pkg("capcraft.card-flip", "Card Flip", "transition", "Spin"),
    pkg("concat.swirl", "Swirl", "transition", "Spin", listOf("Distortion & Glitch"), "twist", listOf(param("twist", "Twist", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("concat.cube", "Cube", "transition", "Light"),
    pkg("concat.light-leak-flash", "Light Leak Flash", "transition", "Light", emptyList(), "strength", listOf(param("strength", "Strength", 0.0, 100.0, 80.0, 1.0, "%"))),
    pkg("concat.light-leak-transition", "Light Leak", "transition", "Light", emptyList(), "warmth", listOf(param("warmth", "Warmth", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("capcraft.flash-bang", "White Flash", "transition", "Light"),
    pkg("capcraft.prism-flash", "Prism Cut", "transition", "Light"),
    pkg("concat.glitch-transition", "Glitch", "transition", "Glitch", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 70.0, 1.0, "%"))),
    pkg("concat.glitch-warp", "Glitch Warp", "transition", "Glitch", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 75.0, 1.0, "%"))),
    pkg("concat.rgb-split-wipe", "RGB Split", "transition", "Glitch", emptyList(), "spread", listOf(param("spread", "Spread", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("capcraft.pixel-cut", "Pixel Dissolve", "transition", "Glitch"),
    pkg("capcraft.wave-cut", "Wave", "transition", "Distort", emptyList(), "strength", listOf(param("strength", "Strength", 0.0, 100.0, 50.0, 1.0, "%"))),

    // ── Audio ──
    pkg("concat.denoise", "Noise Reduction", "audio", "Clean", emptyList(), "strength", listOf(param("strength", "Strength", 0.0, 100.0, 50.0, 1.0, "%"))),
    pkg("concat.enhance-voice", "Enhance Voice", "audio", "Clean", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 60.0, 1.0, "%"))),
    pkg("concat.loudness", "Normalize Loudness", "audio", "Clean", emptyList(), "target", listOf(param("target", "Target", -30.0, -12.0, -23.0, 1.0, "dB"))),
    pkg("concat.bass", "Bass", "audio", "Tone", emptyList(), "gain", listOf(param("gain", "Gain", 0.0, 12.0, 5.0, 0.5, "dB"))),
    pkg("concat.treble", "Treble", "audio", "Tone", emptyList(), "gain", listOf(param("gain", "Gain", 0.0, 12.0, 4.0, 0.5, "dB"))),
    pkg("concat.bright", "Bright", "audio", "Tone", emptyList(), "gain", listOf(param("gain", "Gain", 0.0, 12.0, 5.0, 0.5, "dB"))),
    pkg("capcraft.warm", "Warm", "audio", "Tone", emptyList(), "warmth", listOf(param("warmth", "Warmth", 0.0, 10.0, 5.0, 0.5))),
    pkg("concat.vinyl", "Vinyl", "audio", "Tone", emptyList(), "warmth", listOf(param("warmth", "Warmth", 0.0, 10.0, 5.0, 0.5))),
    pkg("concat.radio", "Radio", "audio", "Tone", emptyList(), "noise", listOf(param("noise", "Noise", 0.0, 100.0, 30.0, 1.0, "%"))),
    pkg("concat.telephone", "Telephone", "audio", "Tone", emptyList(), "drive", listOf(param("drive", "Drive", 0.0, 10.0, 3.0, 0.5))),
    pkg("concat.distorted", "Distorted", "audio", "Tone", emptyList(), "drive", listOf(param("drive", "Drive", 0.0, 100.0, 50.0, 1.0, "%"))),
    pkg("concat.lofi", "Lo-fi", "audio", "Tone", emptyList(), "bits", listOf(param("bits", "Bits", 4.0, 12.0, 8.0, 1.0))),
    pkg("concat.echo", "Echo", "audio", "Space", emptyList(), "delay", listOf(param("delay", "Delay", 0.05, 1.0, 0.25, 0.05, "s"), param("decay", "Decay", 0.1, 0.9, 0.4, 0.05))),
    pkg("concat.room", "Room", "audio", "Space", emptyList(), "size", listOf(param("size", "Size", 0.0, 100.0, 40.0, 1.0, "%"))),
    pkg("concat.hall", "Hall", "audio", "Space", emptyList(), "size", listOf(param("size", "Size", 0.0, 100.0, 50.0, 1.0, "%"))),
    pkg("concat.plate", "Plate", "audio", "Space", emptyList(), "size", listOf(param("size", "Size", 0.0, 100.0, 40.0, 1.0, "%"))),
    pkg("concat.cathedral", "Cathedral", "audio", "Space", emptyList(), "size", listOf(param("size", "Size", 0.0, 100.0, 55.0, 1.0, "%"))),
    pkg("concat.stadium", "Stadium", "audio", "Space", emptyList(), "size", listOf(param("size", "Size", 1.0, 10.0, 6.0, 0.5))),
    pkg("concat.underwater", "Underwater", "audio", "Space", emptyList(), "depth", listOf(param("depth", "Depth", 1.0, 10.0, 5.0, 0.5))),
    pkg("concat.pitch", "Pitch", "audio", "Voice", emptyList(), "semitones", listOf(param("semitones", "Semitones", -12.0, 12.0, 0.0, 0.5, "st"))),
    pkg("concat.deep", "Deep", "audio", "Voice", emptyList(), "pitch", listOf(param("pitch", "Pitch", -8.0, -1.0, -3.0, 0.5, "st"), param("body", "Body", 0.0, 8.0, 3.0, 0.5))),
    pkg("concat.chipmunk", "Chipmunk", "audio", "Voice", emptyList(), "pitch", listOf(param("pitch", "Pitch", 3.0, 12.0, 7.0, 0.5, "st"))),
    pkg("concat.megaphone", "Megaphone", "audio", "Voice", emptyList(), "drive", listOf(param("drive", "Drive", 1.0, 10.0, 5.0, 0.5))),
    pkg("concat.robot", "Robot", "audio", "Voice", emptyList(), "depth", listOf(param("depth", "Depth", 1.0, 10.0, 5.0, 0.5))),
    pkg("concat.sweet", "Sweet", "audio", "Voice", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 65.0, 1.0, "%"), param("pitch", "Pitch", 0.0, 8.0, 0.0, 0.5))),
    pkg("capcraft.vibrato", "Vibrato", "audio", "Voice", emptyList(), "rate", listOf(param("rate", "Rate", 0.0, 10.0, 4.0, 0.5))),
    pkg("capcraft.walkie-talkie", "Walkie-Talkie", "audio", "Voice", emptyList(), "crush", listOf(param("crush", "Crush", 0.0, 10.0, 5.0, 0.5))),
    pkg("capcraft.podcast", "Podcast", "audio", "Tone"),
    pkg("capcraft.studio", "Studio", "audio", "Tone"),
    pkg("capcraft.vintage-mic", "Vintage Mic", "audio", "Tone"),
    pkg("capcraft.old-tv", "Old TV", "audio", "Tone"),
    pkg("capcraft.muffled", "Muffled", "audio", "Tone"),
    pkg("capcraft.boombox", "Boombox", "audio", "Tone"),
    pkg("capcraft.bathroom", "Bathroom", "audio", "Space"),
    pkg("capcraft.subway", "Subway", "audio", "Space"),
    pkg("capcraft.cave", "Cave", "audio", "Space"),
    pkg("capcraft.dream-reverb", "Dreamy", "audio", "Space"),
    pkg("capcraft.tremolo", "Tremolo", "audio", "Space"),
    pkg("capcraft.slapback", "Slapback", "audio", "Space"),
    pkg("capcraft.helium", "Helium", "audio", "Voice"),
    pkg("capcraft.giant", "Giant", "audio", "Voice"),
    pkg("capcraft.monster", "Monster", "audio", "Voice"),
    pkg("capcraft.demon", "Demon", "audio", "Voice"),
    pkg("capcraft.alien", "Alien", "audio", "Voice"),
    pkg("capcraft.fairy", "Fairy", "audio", "Voice"),
    pkg("capcraft.cyber-voice", "Cyberpunk", "audio", "Voice"),
    pkg("capcraft.synth-voice", "Synth", "audio", "Voice"),
    pkg("capcraft.kid", "Kid", "audio", "Voice"),
    pkg("capcraft.whisper-fx", "Whisper", "audio", "Voice"),
    pkg("capcraft.chorus-voice", "Choir", "audio", "Voice"),
    pkg("capcraft.intercom", "Intercom", "audio", "Voice"),
)

private val FONT_FAMILIES = listOf(
    "Inter", "Montserrat", "Hanken Grotesk", "Space Grotesk", "Anton", "Bebas Neue", "Archivo Black",
    "Abril Fatface", "DM Serif Display", "Lobster", "Pacifico", "Permanent Marker", "Caveat Brush",
    "Bangers", "Staatliches", "Secular One", "Hammersmith One", "Londrina Solid", "Black Ops One",
    "Pixelify Sans", "Rubik Scribble", "Shadows Into Light Two", "Emilys Candy", "Frijole", "Mystery Quest",
    "Atomic Age", "Germania One", "Bungee Hairline", "Zen Tokyo Zoo", "Kosugi Maru",
)

internal object LookStore {
    private val cache = HashMap<String, CubeLut>()

    private fun looksDir(): File = File(EngineState.filesDir(), "looks").apply { mkdirs() }

    @Synchronized
    fun listPackages(): List<PackageInfo> {
        val dir = looksDir()
        val imported = dir.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }.mapNotNull { file ->
            runCatching {
                val j = JSONObject(file.readText())
                val id = j.getString("id")
                val name = j.getString("name")
                pkg(id, name, "filter", "Imported", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 100.0, 1.0, "%")))
            }.getOrNull()
        }
        return imported
    }

    @Synchronized
    fun getLut(id: String): CubeLut? {
        cache[id]?.let { return it }
        if (!id.startsWith("user.")) return null
        val slug = id.removePrefix("user.")
        val file = File(looksDir(), "$slug.json")
        if (!file.isFile) return null
        return runCatching {
            val j = JSONObject(file.readText())
            val size = j.getInt("size")
            val arr = j.getJSONArray("table")
            val floats = FloatArray(arr.length()) { arr.getDouble(it).toFloat() }
            CubeLut(id, j.getString("name"), size, floats).also { cache[id] = it }
        }.getOrNull()
    }

    @Synchronized
    fun importCube(path: String): PackageInfo {
        val src = File(path)
        if (!src.isFile) throw MobileException("That look file could not be opened.")
        val lines = src.readLines()
        var title = src.nameWithoutExtension.replace('_', ' ').replace('-', ' ').ifBlank { "Custom Look" }
        var size = 0
        val floats = ArrayList<Float>()
        for (raw in lines) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("TITLE") -> {
                    val t = line.removePrefix("TITLE").trim().trim('"')
                    if (t.isNotEmpty()) title = t
                }
                line.startsWith("LUT_3D_SIZE") -> {
                    size = line.removePrefix("LUT_3D_SIZE").trim().toIntOrNull() ?: 0
                }
                line.startsWith("DOMAIN_") || line.startsWith("LUT_1D_") -> {}
                else -> {
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size >= 3) {
                        val r = parts[0].toFloatOrNull()
                        val g = parts[1].toFloatOrNull()
                        val b = parts[2].toFloatOrNull()
                        if (r != null && g != null && b != null) {
                            floats.add(r.coerceIn(0f, 1f))
                            floats.add(g.coerceIn(0f, 1f))
                            floats.add(b.coerceIn(0f, 1f))
                        }
                    }
                }
            }
        }
        if (size < 2 || floats.size != size * size * size * 3) {
            throw MobileException("That .cube file is not a valid 3D LUT.")
        }
        val baseSlug = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "look" }
        val dir = looksDir()
        var slug = baseSlug
        var n = 2
        while (File(dir, "$slug.json").exists()) {
            slug = "$baseSlug-$n"
            n++
        }
        val id = "user.$slug"
        val json = JSONObject()
            .put("id", id)
            .put("name", title)
            .put("size", size)
            .put("table", JSONArray(floats.map { (it * 10000f).roundToInt() / 10000.0 }))
        File(dir, "$slug.json").writeText(json.toString())
        cache[id] = CubeLut(id, title, size, floats.toFloatArray())
        return pkg(id, title, "filter", "Imported", emptyList(), "amount", listOf(param("amount", "Amount", 0.0, 100.0, 100.0, 1.0, "%")))
    }

    @Synchronized
    fun removeCube(id: String) {
        if (!id.startsWith("user.")) return
        val slug = id.removePrefix("user.")
        cache.remove(id)
        File(looksDir(), "$slug.json").delete()
    }
}

fun packages(kind: String): List<PackageInfo> {
    val builtin = if (kind.isBlank()) BUILTIN_PACKAGES else BUILTIN_PACKAGES.filter { it.kind == kind }
    return if (kind == "filter" || kind.isBlank()) LookStore.listPackages() + builtin else builtin
}

fun importLook(path: String): String = LookStore.importCube(path).id

fun removeLook(id: String) = LookStore.removeCube(id)

fun fontFaces(): List<FontFace> {
    val sysDir = File("/system/fonts")
    val roboto = listOf("Roboto-Regular.ttf", "Roboto-Bold.ttf", "NotoSans-Regular.ttf", "DroidSans.ttf")
        .map { File(sysDir, it) }.firstOrNull { it.isFile }?.absolutePath ?: ""
    val serif = listOf("NotoSerif-Regular.ttf", "DroidSerif-Regular.ttf")
        .map { File(sysDir, it) }.firstOrNull { it.isFile }?.absolutePath ?: roboto
    val mono = listOf("DroidSansMono.ttf", "RobotoMono-Regular.ttf", "CutiveMono.ttf")
        .map { File(sysDir, it) }.firstOrNull { it.isFile }?.absolutePath ?: roboto
    val bold = listOf("Roboto-Bold.ttf", "Roboto-Black.ttf", "NotoSans-Bold.ttf")
        .map { File(sysDir, it) }.firstOrNull { it.isFile }?.absolutePath ?: roboto
    return FONT_FAMILIES.map { name ->
        val p = when (name) {
            "Abril Fatface", "DM Serif Display", "Atomic Age" -> serif
            "Pixelify Sans", "Bungee Hairline" -> mono
            "Anton", "Bebas Neue", "Archivo Black", "Black Ops One", "Staatliches", "Secular One", "Hammersmith One", "Londrina Solid", "Germania One" -> bold
            else -> roboto
        }
        FontFace(name, p)
    }
}
