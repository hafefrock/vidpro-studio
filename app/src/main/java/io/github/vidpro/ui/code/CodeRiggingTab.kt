package io.github.vidpro.ui.code

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vidpro.core.CodeAutoRigger
import io.github.vidpro.core.RigPresetId
import io.github.vidpro.core.RigSettings
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette
import io.github.vidpro.ui.Type
import java.util.Locale
import kotlin.math.roundToInt

/**
 * **Rigging** workspace tab for Code Studio: auto-detects & separates limbs locally (Three.js / SVG)
 * or via Gemini AI, and provides live presets (Walk, Wave, Walk+Wave, Idle) plus per-joint angle controls.
 */
@Composable
fun CodeRiggingTab(
    rig: RigSettings,
    aiBusy: Boolean,
    onRigChange: (next: RigSettings, needsReload: Boolean) -> Unit,
    onRunLocalAutoRig: () -> Unit,
    onRunAiAutoRig: () -> Unit,
) {
    var showJointSliders by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Detection Status + Detected Parts
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.Card)
                .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Palette.DockSelected),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.UserRound, Palette.Accent, size = 16.dp)
                    }
                    val modeText = when (rig.detectedMode) {
                        "threejs" -> "Karakter 3D Three.js terdeteksi"
                        "svg_dom" -> "Karakter SVG / HTML terdeteksi"
                        else -> "Auto-Rigging Karakter"
                    }
                    Text(modeText, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                }
                Switch(
                    checked = rig.enabled,
                    onCheckedChange = { on ->
                        onRigChange(rig.copy(enabled = on), true)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Palette.OnAccent,
                        checkedTrackColor = Palette.Accent,
                    ),
                )
            }

            if (rig.detectedParts.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rig.detectedParts.forEach { part ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(Color(0xFF17363F))
                                .border(1.dp, Palette.Accent.copy(alpha = 0.4f), RoundedCornerShape(7.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(part, style = Type.Tiny.copy(color = Palette.Accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold))
                        }
                    }
                }
            } else {
                Text(
                    "Deteksi sendi secara lokal untuk Three.js/SVG, atau pisahkan struktur HTML kustom memakai AI.",
                    style = Type.Tiny.copy(color = Palette.TextSecondary),
                )
            }

            // Two Auto-Rig Buttons (Option 1: Local Instant, Option 2: AI Structural Split)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Accent)
                        .clickable(enabled = !aiBusy, onClick = onRunLocalAutoRig)
                        .padding(horizontal = 10.dp)
                        .testTag("rig_local_btn"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Split, Palette.OnAccent, size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Auto-Rig Lokal", style = Type.Tiny.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold, fontSize = 11.sp))
                }

                Row(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF231D3B))
                        .border(1.dp, Color(0xFF7C5CFF).copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        .clickable(enabled = !aiBusy, onClick = onRunAiAutoRig)
                        .padding(horizontal = 10.dp)
                        .testTag("rig_ai_btn"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (aiBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFFC4B5FD),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Memproses...", style = Type.Tiny.copy(color = Color(0xFFC4B5FD), fontWeight = FontWeight.SemiBold))
                    } else {
                        Glyph(LucideIcons.WandSparkles, Color(0xFFC4B5FD), size = 15.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Pisah pakai AI", style = Type.Tiny.copy(color = Color(0xFFC4B5FD), fontWeight = FontWeight.Bold, fontSize = 11.sp))
                    }
                }
            }
        }

        // Motion Presets (CapCut-style icon pills)
        Text("Preset Gerakan", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RigPresetId.entries.forEach { preset ->
                val selected = rig.preset == preset.id
                val presetIcon = when (preset) {
                    RigPresetId.NONE -> LucideIcons.Circle
                    RigPresetId.IDLE -> LucideIcons.Activity
                    RigPresetId.WALK -> LucideIcons.ArrowLeftRight
                    RigPresetId.WAVE -> LucideIcons.Wind
                    RigPresetId.WALK_WAVE -> LucideIcons.Sparkles
                }
                Row(
                    Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Palette.Accent else Palette.Card)
                        .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                        .clickable {
                            val needReload = !rig.enabled
                            onRigChange(rig.copy(enabled = true, preset = preset.id), needReload)
                        }
                        .padding(horizontal = 12.dp)
                        .testTag("rig_preset_${preset.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Glyph(presetIcon, if (selected) Palette.OnAccent else Palette.Accent, size = 14.dp)
                    Text(
                        preset.label,
                        style = Type.Tiny.copy(
                            color = if (selected) Palette.OnAccent else Palette.Text,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 11.sp,
                        ),
                    )
                }
            }
        }

        // Walk forward toggle
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Card)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Jalan Melintasi Layar", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                Text("Aktifkan agar karakter bergeser maju saat berjalan", style = Type.Tiny.copy(color = Palette.TextSecondary))
            }
            Switch(
                checked = rig.walkForward,
                onCheckedChange = { onRigChange(rig.copy(enabled = true, walkForward = it), !rig.enabled) },
                colors = SwitchDefaults.colors(checkedThumbColor = Palette.OnAccent, checkedTrackColor = Palette.Accent),
            )
        }

        // Speed / Stride / Wave sliders
        RigSliderRow(
            label = "Kecepatan (${String.format(Locale.US, "%.1fx", rig.speed)})",
            value = rig.speed,
            range = 0.3f..2.5f,
            onValueChange = { onRigChange(rig.copy(enabled = true, speed = (it * 10f).roundToInt() / 10f), !rig.enabled) },
        )
        RigSliderRow(
            label = "Ayun Kaki (${rig.strideDeg.toInt()}°)",
            value = rig.strideDeg,
            range = 5f..50f,
            onValueChange = { onRigChange(rig.copy(enabled = true, strideDeg = it.roundToInt().toFloat()), !rig.enabled) },
        )
        RigSliderRow(
            label = "Lambai (${rig.waveDeg.toInt()}°)",
            value = rig.waveDeg,
            range = 5f..45f,
            onValueChange = { onRigChange(rig.copy(enabled = true, waveDeg = it.roundToInt().toFloat()), !rig.enabled) },
        )

        // Manual Per-Joint Sliders Toggle + Controls
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Card)
                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                .clickable { showJointSliders = !showJointSliders }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Glyph(LucideIcons.SlidersHorizontal, Palette.Accent, size = 15.dp)
                Text("Atur Sudut Sendi Manual", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rig.manualPoseDeg.values.any { kotlin.math.abs(it) > 0.5f }) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF17363F))
                            .clickable {
                                onRigChange(rig.copy(manualPoseDeg = emptyMap()), false)
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text("Reset", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold, fontSize = 10.sp))
                    }
                }
                Glyph(
                    if (showJointSliders) LucideIcons.ChevronUp else LucideIcons.ChevronDown,
                    Palette.TextSecondary,
                    size = 16.dp,
                )
            }
        }

        if (showJointSliders) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF121620))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CodeAutoRigger.JOINT_CONTROLS.forEach { joint ->
                    val currentDeg = rig.manualPoseDeg[joint.key] ?: 0f
                    RigSliderRow(
                        label = "${joint.label} (${currentDeg.toInt()}°)",
                        value = currentDeg,
                        range = -90f..90f,
                        onValueChange = { degVal ->
                            val nextPose = rig.manualPoseDeg.toMutableMap().apply {
                                val snapped = degVal.roundToInt().toFloat()
                                if (kotlin.math.abs(snapped) < 1f) remove(joint.key) else put(joint.key, snapped)
                            }
                            onRigChange(rig.copy(enabled = true, manualPoseDeg = nextPose), !rig.enabled)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RigSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 11.sp),
            modifier = Modifier.width(116.dp),
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f).height(28.dp),
            colors = SliderDefaults.colors(
                thumbColor = Palette.Accent,
                activeTrackColor = Palette.Accent,
                inactiveTrackColor = Palette.CardPressed,
            ),
        )
    }
}
