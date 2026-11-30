package io.github.artcraftandroid.capcraft.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.github.artcraftandroid.capcraft.core.CHARACTER_EXPRESSIONS
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.core.MOTION_PRESETS
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import org.json.JSONObject

/** Compact in-editor control sheet for tuning either a Frame Animation (FPS, Flip, Speed) or a Bone Rig character. */
@Composable
fun CharacterMotionPanel(vm: EditorViewModel) {
    val clip = vm.selectedClip?.takeIf { it.kind == "character" } ?: run { vm.panel = null; return }
    val spec = remember(clip.json) { CharacterSpec.fromJson(vm.clipJson(clip.id)?.optJSONObject("character")) }
    var speedDraft by remember(clip.id) { mutableStateOf<Float?>(null) }

    fun updateSpec(gesture: String? = null, transform: (CharacterSpec) -> CharacterSpec) {
        val next = transform(spec)
        vm.patch(clip.id, JSONObject().put("character", next.toJson()), gesture)
    }

    val fa = spec.frameAnim
    PanelFrame(if (fa != null) "Animation" else "Character", vm, height = if (fa != null) 210.dp else 250.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            if (fa != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "${fa.frames.size} frames • ${fa.fps} FPS",
                        style = Type.Small.copy(color = Palette.TextSecondary, fontWeight = FontWeight.Medium),
                    )
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (spec.appearance.flipX) Palette.Accent.copy(alpha = 0.22f) else Palette.Card)
                            .border(1.dp, if (spec.appearance.flipX) Palette.Accent else Color.Transparent, RoundedCornerShape(8.dp))
                            .clickable {
                                updateSpec { it.copy(appearance = it.appearance.copy(flipX = !it.appearance.flipX)) }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("character_panel_flip"),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Glyph(LucideIcons.FlipHorizontal2, if (spec.appearance.flipX) Palette.Accent else Palette.Text, size = 14.dp)
                            Text(
                                if (spec.appearance.flipX) "Flipped" else "Flip",
                                style = Type.Small.copy(color = if (spec.appearance.flipX) Palette.Accent else Palette.Text, fontSize = 11.sp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(6, 8, 12, 16, 24).forEach { fpsOpt ->
                        val selected = fa.fps == fpsOpt
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Palette.Accent else Palette.Card)
                                .clickable {
                                    updateSpec { it.copy(frameAnim = fa.copy(fps = fpsOpt)) }
                                }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Text(
                                "$fpsOpt FPS",
                                style = Type.Small.copy(
                                    color = if (selected) Color.Black else Palette.Text,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                            )
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Motion", style = Type.Small.copy(color = Palette.TextSecondary, fontWeight = FontWeight.Medium))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val autoFaceOn = spec.appearance.faceOverlayMode == "auto"
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (autoFaceOn) Palette.Accent.copy(alpha = 0.22f) else Palette.Card)
                                .border(1.dp, if (autoFaceOn) Palette.Accent else Color.Transparent, RoundedCornerShape(8.dp))
                                .clickable {
                                    val nextMode = if (autoFaceOn) "none" else "auto"
                                    updateSpec { it.copy(appearance = it.appearance.copy(faceOverlayMode = nextMode)) }
                                }
                                .padding(horizontal = 9.dp, vertical = 6.dp),
                        ) {
                            Text(
                                if (autoFaceOn) "Face: Auto" else "Face: Art",
                                style = Type.Small.copy(color = if (autoFaceOn) Palette.Accent else Palette.TextSecondary, fontSize = 11.sp),
                            )
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (spec.appearance.flipX) Palette.Accent.copy(alpha = 0.22f) else Palette.Card)
                                .border(1.dp, if (spec.appearance.flipX) Palette.Accent else Color.Transparent, RoundedCornerShape(8.dp))
                                .clickable {
                                    updateSpec { it.copy(appearance = it.appearance.copy(flipX = !it.appearance.flipX)) }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("character_panel_flip"),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Glyph(LucideIcons.FlipHorizontal2, if (spec.appearance.flipX) Palette.Accent else Palette.Text, size = 14.dp)
                                Text(
                                    if (spec.appearance.flipX) "Flipped" else "Flip",
                                    style = Type.Small.copy(color = if (spec.appearance.flipX) Palette.Accent else Palette.Text, fontSize = 11.sp),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MOTION_PRESETS.forEach { (id, label) ->
                        val enabled = id != "custom" || spec.keyframes.size >= 2
                        if (!enabled) return@forEach
                        val selected = spec.motionPreset == id
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Palette.Accent else Palette.Card)
                                .clickable { updateSpec { it.copy(motionPreset = id) } }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                .testTag("char_motion_$id"),
                        ) {
                            Text(
                                label,
                                style = Type.Small.copy(
                                    color = if (selected) Color.Black else Palette.Text,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                            )
                        }
                    }
                }
                if (spec.appearance.faceOverlayMode == "auto") {
                    Spacer(Modifier.height(10.dp))
                    Text("Expression", style = Type.Small.copy(color = Palette.TextSecondary, fontWeight = FontWeight.Medium))
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CHARACTER_EXPRESSIONS.forEach { (id, label) ->
                            val selected = spec.appearance.expression == id
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color.White else Palette.Card)
                                    .clickable {
                                        updateSpec { it.copy(appearance = it.appearance.copy(expression = id)) }
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp)
                                    .testTag("char_expr_$id"),
                            ) {
                                Text(
                                    label,
                                    style = Type.Small.copy(
                                        color = if (selected) Color.Black else Palette.Text,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            ValueSlider(
                value = speedDraft ?: spec.speed,
                range = 0.4f..2.5f,
                label = { String.format(java.util.Locale.US, "%.1fx", it) },
                onChange = { v ->
                    speedDraft = v
                    updateSpec("char-speed") { it.copy(speed = v) }
                },
                onDone = {
                    speedDraft = null
                    vm.endGesture()
                },
                title = "Speed",
            )
        }
    }
}
