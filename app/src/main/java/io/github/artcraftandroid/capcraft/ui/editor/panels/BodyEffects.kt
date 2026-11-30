package io.github.artcraftandroid.capcraft.ui.editor.panels

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.capcraft.core.SpeechListener
import io.github.artcraftandroid.capcraft.core.TimelineView
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Where the timeline keeps each clip's body effect (the bridge's `BODY`). */
private const val BODY = "capcraftBody"

/** A body effect: the bridge's name for it, and ours. */
private class BodyLook(val kind: String, val label: String)

private val LOOKS = listOf(
    BodyLook("", "None"),
    BodyLook("blur", "Blur background"),
    BodyLook("pop", "Colour pop"),
    BodyLook("spot", "Spotlight"),
    BodyLook("neon", "Neon outline"),
    BodyLook("aura", "Aura"),
    BodyLook("lines", "Glow lines"),
    BodyLook("dream", "Dream"),
    BodyLook("trippy", "Trippy"),
    BodyLook("glitch", "Glitch"),
    BodyLook("comic", "Comic"),
    BodyLook("cyber-outline", "Cyber edge"),
    BodyLook("angel-wings", "Angel halo"),
    BodyLook("fire-aura", "Fire aura"),
    BodyLook("ice-aura", "Frost aura"),
    BodyLook("laser-scan", "Laser scan"),
    BodyLook("thermal-body", "Thermal body"),
    BodyLook("xray-body", "X-Ray"),
    BodyLook("shadow-clone", "Shadow clone"),
    BodyLook("rgb-clone", "RGB clone"),
    BodyLook("pixel-bg", "Pixel bg"),
    BodyLook("gold-rim", "Gold rim"),
    BodyLook("purple-haze", "Purple haze"),
    BodyLook("sparkle-body", "Sparkle aura"),
    BodyLook("retro-cutout", "Paper cutout"),
)

/**
 * Body effects: looks that treat the person in the clip apart from what is behind them.
 */
@Composable
fun BodyEffectsPanel(vm: EditorViewModel) {
    val clip = vm.selectedClip?.takeIf { it.kind == "video" || it.kind == "image" } ?: vm.mainClipAtPlayhead()
    if (clip == null) {
        vm.message = "Add a video first"
        vm.panel = null
        return
    }
    val scope = rememberCoroutineScope()
    val current = remember(vm.timeline?.revision, clip.id) {
        runCatching { vm.session?.extra(BODY)?.takeIf { it.isNotBlank() }?.let(::JSONObject)?.optJSONObject(clip.id)?.optString("kind") }
            .getOrNull().orEmpty()
    }
    var progress by remember { mutableStateOf<Pair<String, Float>?>(null) }
    val listener = remember {
        object : SpeechListener {
            override fun onProgress(fraction: Float, stage: String) {
                scope.launch(Dispatchers.Main) {
                    progress = (if (stage == "download") "Downloading the model" else "Finding the person") to fraction
                }
            }

            override fun onDone(result: TimelineView?) {
                scope.launch(Dispatchers.Main) {
                    progress = null
                    result?.let { vm.applyView(it) }
                }
            }

            override fun onFailed(message: String) {
                scope.launch(Dispatchers.Main) {
                    progress = null
                    vm.message = message
                }
            }
        }
    }
    fun choose(kind: String) {
        val s = vm.session ?: return
        if (kind == current) return
        if (kind.isNotEmpty()) progress = "Finding the person" to 0f
        scope.launch(Threads.commands) {
            runCatching { s.bodyEffect(clip.id, kind, listener); s.view() }
                .onSuccess { view -> launch(Dispatchers.Main) { vm.applyView(view) } }
                .onFailure { e -> launch(Dispatchers.Main) { progress = null; vm.message = e.userMessage } }
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val frame = remember { SamplePreviews.sceneABitmap(context) }
    val phase = rememberInfiniteTransition(label = "bodyfx").animateFloat(
        0f,
        (2.0 * PI).toFloat(),
        infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "bodyPhase",
    )
    PanelFrame("Body effects", vm, tall = true, titleOnTop = true) {
        val p = progress
        if (p != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${p.first}… ${(p.second * 100).roundToInt()}%", style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f))
                Text(
                    "Stop",
                    style = Type.Small.copy(color = Palette.Text),
                    modifier = Modifier.clickable { vm.session?.cancelBackground(); progress = null }.padding(4.dp),
                )
            }
        }
        ChoiceGrid(LOOKS.size, Modifier.weight(1f)) { i ->
            val look = LOOKS[i]
            GridTile(look.label, look.kind == current, onClick = { choose(look.kind) }) {
                if (look.kind.isEmpty()) {
                    Glyph(LucideIcons.Ban, Palette.TextSecondary, size = 26.dp)
                } else {
                    Image(
                        frame.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = tileShade(look.kind),
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val ph = phase.value + i * 0.55f
                            val s = 1f + 0.06f * sin(ph)
                            scaleX = s
                            scaleY = s
                            if (look.kind == "glitch" || look.kind == "rgb-clone" || look.kind == "shadow-clone") {
                                translationX = sin(ph * 2f) * 2.5f * density
                            } else {
                                translationY = sin(ph) * 1.5f * density
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(
                            LucideIcons.UserRound,
                            when (look.kind) {
                                "neon", "cyber-outline", "xray-body" -> Palette.Accent
                                "aura", "gold-rim" -> Color(0xFFFFC94D)
                                "lines", "purple-haze" -> Color(0xFFFF4DFF)
                                "fire-aura", "thermal-body" -> Color(0xFFFF5722)
                                "ice-aura" -> Color(0xFF80D8FF)
                                "laser-scan" -> Color(0xFF00E676)
                                "sparkle-body", "angel-wings" -> Color(0xFFFFF59D)
                                else -> Color.White
                            },
                            size = 28.dp,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** How a look's tile shades the sample background for quick visual scanning. */
private fun tileShade(kind: String): ColorFilter? = when (kind) {
    "pop" -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    "spot", "gold-rim" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.35f, 0f, 0f, 0f, 0f, 0f, 0.35f, 0f, 0f, 0f, 0f, 0f, 0.35f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "neon", "laser-scan", "cyber-outline" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.5f, 0f, 0f, 0f, 0f, 0f, 0.55f, 0f, 0f, 0f, 0f, 0f, 0.65f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "blur", "pixel-bg" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.8f, 0f, 0f, 0f, 30f, 0f, 0.8f, 0f, 0f, 30f, 0f, 0f, 0.8f, 0f, 30f, 0f, 0f, 0f, 1f, 0f)))
    "aura", "lines", "sparkle-body", "retro-cutout" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.55f, 0f, 0f, 0f, 0f, 0f, 0.55f, 0f, 0f, 0f, 0f, 0f, 0.55f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "dream", "angel-wings" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.75f, 0f, 0f, 0f, 60f, 0f, 0.75f, 0f, 0f, 55f, 0f, 0f, 0.75f, 0f, 70f, 0f, 0f, 0f, 1f, 0f)))
    "trippy", "purple-haze" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.4f, 0f, 0.9f, 0f, 0f, 0.7f, 0.2f, 0f, 0f, 0f, 0f, 0.8f, 0.6f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "glitch", "rgb-clone" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(1.2f, 0f, 0f, 0f, 0f, 0f, 0.7f, 0f, 0f, 0f, 0f, 0f, 1.3f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "comic" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(1.5f, 0f, 0f, 0f, -50f, 0f, 1.5f, 0f, 0f, -50f, 0f, 0f, 1.5f, 0f, -50f, 0f, 0f, 0f, 1f, 0f)))
    "fire-aura", "thermal-body" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(1.1f, 0f, 0f, 0f, 20f, 0f, 0.45f, 0f, 0f, 0f, 0f, 0f, 0.35f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    "ice-aura", "xray-body" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.35f, 0f, 0f, 0f, 0f, 0f, 0.75f, 0f, 0f, 10f, 0f, 0f, 1.15f, 0f, 24f, 0f, 0f, 0f, 1f, 0f)))
    "shadow-clone" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.45f, 0f, 0f, 0f, 0f, 0f, 0.45f, 0f, 0f, 0f, 0f, 0f, 0.45f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    else -> null
}
