package io.github.artcraftandroid.capcraft.ui.character

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.BonePartId
import io.github.artcraftandroid.capcraft.core.CHARACTER_ARCHETYPES
import io.github.artcraftandroid.capcraft.core.CHARACTER_EXPRESSIONS
import io.github.artcraftandroid.capcraft.core.CHARACTER_HAIR_STYLES
import io.github.artcraftandroid.capcraft.core.CHARACTER_HAIR_SWATCHES
import io.github.artcraftandroid.capcraft.core.CHARACTER_OUTFIT_SWATCHES
import io.github.artcraftandroid.capcraft.core.CHARACTER_SKIN_SWATCHES
import io.github.artcraftandroid.capcraft.core.CharacterRig
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.core.KEYFRAME_EASINGS
import io.github.artcraftandroid.capcraft.core.MOTION_PRESETS
import io.github.artcraftandroid.capcraft.core.POSE_PRESETS
import io.github.artcraftandroid.capcraft.core.PROP_ATTACH_POINTS
import io.github.artcraftandroid.capcraft.core.PartArtSpec
import io.github.artcraftandroid.capcraft.core.RigPose
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import kotlin.math.roundToInt

internal enum class PuppetControlMode(val label: String) {
    IK("IK"),
    FK("FK"),
    PIVOT("Pivot Bebas"),
}

@Composable
internal fun StudioSectionLabel(text: String) {
    Text(
        text,
        style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp),
    )
}

@Composable
internal fun StudioPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Palette.Accent else Palette.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            style = Type.Small.copy(
                color = if (selected) Palette.OnAccent else Palette.Text,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                fontSize = 12.sp,
            ),
            maxLines = 1,
        )
    }
}

@Composable
internal fun StudioActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    accent: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> Palette.Card.copy(alpha = 0.5f)
        accent -> Palette.Accent
        danger -> Color(0xFF3E1F24)
        else -> Palette.CardPressed
    }
    val fg = when {
        !enabled -> Palette.Disabled
        accent -> Palette.OnAccent
        danger -> Color(0xFFFF7A88)
        else -> Palette.Text
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Glyph(icon, fg, size = 14.dp, description = label)
        Text(label, style = Type.Small.copy(color = fg, fontWeight = FontWeight.SemiBold, fontSize = 11.sp), maxLines = 1)
    }
}

@Composable
internal fun StudioCompactSlider(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(56.dp), maxLines = 1)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f).height(28.dp),
            colors = SliderDefaults.colors(
                thumbColor = Palette.Accent,
                activeTrackColor = Palette.Accent,
                inactiveTrackColor = Palette.CardPressed,
            ),
        )
        Text(valueText, style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.Medium), modifier = Modifier.width(42.dp), maxLines = 1)
    }
}

@Composable
internal fun PartsTab(
    spec: CharacterSpec,
    selectedPart: BonePartId,
    removeSolidBgOnImport: Boolean,
    onSelectPart: (BonePartId) -> Unit,
    onToggleRemoveBg: () -> Unit,
    onDrawPart: (BonePartId) -> Unit,
    onImportPng: (BonePartId) -> Unit,
    onImportFromAsset: (BonePartId) -> Unit = {},
    onClearPart: (BonePartId) -> Unit,
    onUpdatePart: (BonePartId, PartArtSpec) -> Unit,
    onShiftLayer: (BonePartId, Int) -> Unit,
) {
    val ps = spec.partSpec(selectedPart)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StudioSectionLabel("Select Rig Part to Design")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BonePartId.entries.forEach { part ->
                val on = part == selectedPart
                val hasArt = spec.partSpec(part).hasImage
                val hidden = !spec.partSpec(part).visible
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (on) Palette.Accent else Palette.Card)
                        .border(
                            1.dp,
                            when {
                                on -> Palette.Accent
                                hasArt -> Color(0x6600CAE0)
                                else -> Color.Transparent
                            },
                            RoundedCornerShape(10.dp),
                        )
                        .clickable { onSelectPart(part) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (hasArt) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (on) Palette.OnAccent else Palette.Accent))
                    }
                    Text(
                        part.label,
                        style = Type.Small.copy(
                            color = if (on) Palette.OnAccent else if (hidden) Palette.TextSecondary else Palette.Text,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 11.sp,
                        ),
                    )
                }
            }
        }

        // Primary Design Actions: Draw / Import PNG / Remove BG toggle / Clear
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioActionChip("Draw Part", LucideIcons.Paintbrush, accent = true) { onDrawPart(selectedPart) }
            StudioActionChip("Import PNG", LucideIcons.ImagePlus) { onImportPng(selectedPart) }
            StudioActionChip("Dari Asset", LucideIcons.Shapes) { onImportFromAsset(selectedPart) }
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (removeSolidBgOnImport) Color(0xFF1A3C44) else Palette.Card)
                    .border(1.dp, if (removeSolidBgOnImport) Palette.Accent else Color.Transparent, RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleRemoveBg)
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Glyph(LucideIcons.Sparkles, if (removeSolidBgOnImport) Palette.Accent else Palette.TextSecondary, size = 13.dp)
                Text(
                    if (removeSolidBgOnImport) "Auto Cutout: On" else "Auto Cutout: Off",
                    style = Type.Tiny.copy(color = if (removeSolidBgOnImport) Palette.Accent else Palette.TextSecondary),
                )
            }
            if (ps.hasImage) {
                StudioActionChip("Clear Art", LucideIcons.Trash2, danger = true) { onClearPart(selectedPart) }
            }
        }

        // Prop Attachment Row (when Prop selected)
        if (selectedPart == BonePartId.PROP) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Attach:", style = Type.Tiny.copy(color = Palette.TextSecondary))
                PROP_ATTACH_POINTS.forEach { (id, label) ->
                    StudioPill(label, selected = ps.attach == id) {
                        onUpdatePart(selectedPart, ps.copy(attach = id))
                    }
                }
            }
        }

        // Layer Z-order + Visibility + Fit Sliders
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioActionChip("Back", LucideIcons.SendToBack) { onShiftLayer(selectedPart, -12) }
            StudioActionChip("Front", LucideIcons.BringToFront) { onShiftLayer(selectedPart, +12) }
            StudioActionChip(
                if (ps.visible) "Visible" else "Hidden",
                if (ps.visible) LucideIcons.Eye else LucideIcons.EyeOff,
            ) { onUpdatePart(selectedPart, ps.copy(visible = !ps.visible)) }
            StudioActionChip("Reset Fit & Pivot", LucideIcons.RotateCcw) {
                onUpdatePart(selectedPart, ps.copy(scale = 1f, offsetX = 0f, offsetY = 0f, rotationDeg = 0f, pivotX = 0f, pivotY = 0f))
            }
        }

        if (ps.hasImage) {
            StudioCompactSlider("Size", "${(ps.scale * 100).roundToInt()}%", ps.scale, 0.35f..2.5f) {
                onUpdatePart(selectedPart, ps.copy(scale = it))
            }
            StudioCompactSlider("Angle", "${ps.rotationDeg.roundToInt()}°", ps.rotationDeg, -180f..180f) {
                onUpdatePart(selectedPart, ps.copy(rotationDeg = it))
            }
            StudioCompactSlider("Move X", "${(ps.offsetX * 100).roundToInt()}", ps.offsetX, -1.0f..1.0f) {
                onUpdatePart(selectedPart, ps.copy(offsetX = it))
            }
            StudioCompactSlider("Move Y", "${(ps.offsetY * 100).roundToInt()}", ps.offsetY, -1.0f..1.0f) {
                onUpdatePart(selectedPart, ps.copy(offsetY = it))
            }
            StudioCompactSlider("Pivot X", "${(ps.pivotX * 100).roundToInt()}", ps.pivotX, -0.5f..0.5f) {
                onUpdatePart(selectedPart, ps.copy(pivotX = it))
            }
            StudioCompactSlider("Pivot Y", "${(ps.pivotY * 100).roundToInt()}", ps.pivotY, -0.5f..0.5f) {
                onUpdatePart(selectedPart, ps.copy(pivotY = it))
            }
        }
    }
}

@Composable
internal fun StyleTab(
    spec: CharacterSpec,
    colorPart: Int,
    onColorPartChange: (Int) -> Unit,
    onChange: (CharacterSpec) -> Unit,
    onPickAudio: () -> Unit = {},
    onRemoveAudio: () -> Unit = {},
) {
    val app = spec.appearance
    val isCustom = app.archetype == "custom"
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StudioSectionLabel("Rig Body Base")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CHARACTER_ARCHETYPES.forEach { (id, label) ->
                StudioPill(label, selected = app.archetype == id) {
                    val faceMode = if (id == "custom" && spec.partSpec(BonePartId.HEAD).hasImage) "none"
                    else if (id != "custom") "auto" else app.faceOverlayMode
                    onChange(spec.copy(appearance = app.copy(archetype = id, faceOverlayMode = faceMode)))
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            StudioSectionLabel("Face Overlay")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioPill("Off (My Art)", selected = app.faceOverlayMode == "none") {
                    onChange(spec.copy(appearance = app.copy(faceOverlayMode = "none")))
                }
                StudioPill("Auto Face", selected = app.faceOverlayMode == "auto") {
                    onChange(spec.copy(appearance = app.copy(faceOverlayMode = "auto")))
                }
            }
        }

        if (app.faceOverlayMode == "auto") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CHARACTER_EXPRESSIONS.forEach { (id, label) ->
                    StudioPill(label, selected = app.expression == id) {
                        onChange(spec.copy(appearance = app.copy(expression = id)))
                    }
                }
            }
        }

        // Auto Lip-Sync from Audio Suara
        StudioSectionLabel("Auto Lip-Sync (Audio Suara)")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioActionChip(
                label = if (spec.hasRigAudio) spec.rigAudioTitle.take(14) else "Pilih Audio",
                icon = LucideIcons.AudioWaveform,
                accent = !spec.hasRigAudio,
                onClick = onPickAudio,
            )
            if (spec.hasRigAudio) {
                StudioPill(
                    label = if (spec.lipSyncEnabled) "Lip-Sync: ON" else "Lip-Sync: OFF",
                    selected = spec.lipSyncEnabled,
                    modifier = Modifier.testTag("rig_lipsync_toggle"),
                ) {
                    val nextEnabled = !spec.lipSyncEnabled
                    val nextApp = if (nextEnabled && app.faceOverlayMode == "none") app.copy(faceOverlayMode = "auto") else app
                    onChange(spec.copy(appearance = nextApp, lipSyncEnabled = nextEnabled))
                }
                StudioActionChip("Hapus", LucideIcons.Trash2, danger = true, onClick = onRemoveAudio)
            }
        }
        if (spec.hasRigAudio && spec.lipSyncPeaks.isNotEmpty()) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF141822))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                val n = spec.lipSyncPeaks.size
                val barW = (size.width / n.toFloat()).coerceAtLeast(2f)
                spec.lipSyncPeaks.forEachIndexed { i, v ->
                    val bh = (v * size.height).coerceAtLeast(2f)
                    val x = i * barW
                    drawLine(
                        color = if (spec.lipSyncEnabled) Palette.Accent else Palette.TextSecondary,
                        start = Offset(x, size.height - bh),
                        end = Offset(x, size.height),
                        strokeWidth = (barW * 0.65f).coerceAtLeast(1.5f),
                    )
                }
            }
        }

        if (!isCustom) {
            if (app.archetype != "stickman") {
                StudioSectionLabel("Hair")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CHARACTER_HAIR_STYLES.forEach { (id, label) ->
                        StudioPill(label, selected = app.hairStyle == id) {
                            onChange(spec.copy(appearance = app.copy(hairStyle = id)))
                        }
                    }
                }
            }
            StudioSectionLabel("Colors")
            val partLabels = listOf("Skin", "Hair", "Shirt", "Pants", "Shoes")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                partLabels.forEachIndexed { idx, label ->
                    StudioPill(label, selected = colorPart == idx) { onColorPartChange(idx) }
                }
            }
            val (swatches, activeHex) = when (colorPart) {
                0 -> CHARACTER_SKIN_SWATCHES to app.skinColor
                1 -> CHARACTER_HAIR_SWATCHES to app.hairColor
                2 -> CHARACTER_OUTFIT_SWATCHES to app.shirtColor
                3 -> CHARACTER_OUTFIT_SWATCHES to app.pantsColor
                else -> CHARACTER_OUTFIT_SWATCHES to app.shoeColor
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                swatches.forEach { hex ->
                    val parsed = Color(android.graphics.Color.parseColor(hex))
                    val selected = activeHex.equals(hex, ignoreCase = true)
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(parsed)
                            .border(if (selected) 2.5.dp else 1.dp, if (selected) Palette.Accent else Color(0x55FFFFFF), CircleShape)
                            .clickable {
                                val nextApp = when (colorPart) {
                                    0 -> app.copy(skinColor = hex)
                                    1 -> app.copy(hairColor = hex)
                                    2 -> app.copy(shirtColor = hex)
                                    3 -> app.copy(pantsColor = hex)
                                    else -> app.copy(shoeColor = hex)
                                }
                                onChange(spec.copy(appearance = nextApp))
                            },
                    )
                }
            }
        }
    }
}

@Composable
internal fun RigTab(
    controlMode: PuppetControlMode,
    selectedPart: BonePartId,
    copiedPose: RigPose?,
    onSelectControlMode: (PuppetControlMode) -> Unit,
    onSelectPart: (BonePartId) -> Unit,
    onMirrorPose: () -> Unit,
    onCopyPose: () -> Unit,
    onPastePose: () -> Unit,
    onResetPose: () -> Unit,
    onResetSelectedPivot: () -> Unit,
    onApplyPosePreset: (RigPose) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StudioSectionLabel("Mode Bone & Pivot Bebas")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioActionChip("IK (Auto Bend)", LucideIcons.Spline, accent = controlMode == PuppetControlMode.IK) {
                onSelectControlMode(PuppetControlMode.IK)
            }
            StudioActionChip("FK (Rotasi)", LucideIcons.RotateCw, accent = controlMode == PuppetControlMode.FK) {
                onSelectControlMode(PuppetControlMode.FK)
            }
            StudioActionChip("Pivot Bebas", LucideIcons.Crosshair, accent = controlMode == PuppetControlMode.PIVOT) {
                onSelectControlMode(PuppetControlMode.PIVOT)
            }
            if (controlMode == PuppetControlMode.PIVOT) {
                StudioActionChip("Reset Pivot", LucideIcons.RotateCcw) { onResetSelectedPivot() }
            }
        }

        if (controlMode == PuppetControlMode.PIVOT) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BonePartId.entries.forEach { part ->
                    StudioPill(part.label, selected = part == selectedPart) {
                        onSelectPart(part)
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioActionChip("Mirror L↔R", LucideIcons.FlipHorizontal2) { onMirrorPose() }
            StudioActionChip("Copy Pose", LucideIcons.Copy) { onCopyPose() }
            StudioActionChip("Paste", LucideIcons.Check, enabled = copiedPose != null) { onPastePose() }
            StudioActionChip("Reset Pose", LucideIcons.RotateCcw) { onResetPose() }
        }

        StudioSectionLabel("Quick Pose Presets")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            POSE_PRESETS.forEach { (label, pose) ->
                StudioPill(label, selected = false, modifier = Modifier.testTag("pose_$label")) {
                    onApplyPosePreset(pose)
                }
            }
        }

        Text(
            when (controlMode) {
                PuppetControlMode.IK -> "IK Mode: geser tangan/kaki, siku & lutut menekuk otomatis."
                PuppetControlMode.FK -> "FK Mode: putar satu tulang langsung tanpa mengubah tulang induk."
                PuppetControlMode.PIVOT -> "Pivot Bebas (${selectedPart.label}): geser langsung di kanvas untuk memindah posisi gambar relatif ke titik putar kuning (◎)."
            },
            style = Type.Tiny.copy(color = Palette.TextSecondary),
        )
    }
}

@Composable
internal fun AnimateTab(
    spec: CharacterSpec,
    selectedKfIdx: Int,
    isRecording: Boolean,
    recordingSec: Float,
    copiedPose: RigPose?,
    onSelectMotion: (String) -> Unit,
    onToggleRecord: () -> Unit,
    onSelectKf: (Int) -> Unit,
    onAddKf: () -> Unit,
    onDuplicateKf: () -> Unit,
    onMirrorKf: () -> Unit,
    onCopyKfPose: () -> Unit,
    onPasteKfPose: () -> Unit,
    onDeleteKf: () -> Unit,
    onUpdateKfTime: (Float) -> Unit,
    onUpdateKfEasing: (String) -> Unit,
    onUpdateKfExpression: (String?) -> Unit,
    onUpdateLoopDuration: (Float) -> Unit,
    onUpdateSpeed: (Float) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            StudioSectionLabel("Animation Mode")
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isRecording) Color(0xFFE53935) else Color(0xFF3A1D22))
                    .border(1.dp, Color(0xFFFF4D5E), RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleRecord)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("character_record_motion"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (isRecording) Color.White else Color(0xFFFF4D5E)))
                Text(
                    if (isRecording) "Stop REC ${String.format(java.util.Locale.US, "%.1fs", recordingSec)}" else "REC Motion",
                    style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp),
                )
            }
        }

        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MOTION_PRESETS.forEach { (id, label) ->
                StudioPill(label, selected = spec.motionPreset == id, modifier = Modifier.testTag("motion_$id")) {
                    onSelectMotion(id)
                }
            }
        }

        if (spec.motionPreset == "custom") {
            val kfs = spec.keyframes.sortedBy { it.t }
            val safeIdx = selectedKfIdx.coerceIn(0, (kfs.size - 1).coerceAtLeast(0))
            val curKf = kfs.getOrNull(safeIdx)

            // Interactive Keyframe Diamond Track
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1A1D26))
                    .border(1.dp, Color(0xFF2E3342), RoundedCornerShape(8.dp)),
            ) {
                Canvas(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    val cy = size.height * 0.5f
                    drawLine(Color(0xFF3D4457), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 3f)
                    kfs.forEachIndexed { idx, kf ->
                        val x = kf.t.coerceIn(0f, 1f) * size.width
                        val active = idx == safeIdx
                        val r = if (active) 9.dp.toPx() else 6.5.dp.toPx()
                        val dPath = Path().apply {
                            moveTo(x, cy - r)
                            lineTo(x + r, cy)
                            lineTo(x, cy + r)
                            lineTo(x - r, cy)
                            close()
                        }
                        drawPath(dPath, if (active) Palette.Accent else Color(0xFFFFD60A))
                        if (active) drawPath(dPath, Color.White, style = Stroke(width = 2f))
                    }
                }
                Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("0%", style = Type.Tiny.copy(color = Color(0x66FFFFFF), fontSize = 9.sp))
                    Text("100%", style = Type.Tiny.copy(color = Color(0x66FFFFFF), fontSize = 9.sp))
                }
            }

            // Keyframe Selector Chips
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                kfs.forEachIndexed { idx, kf ->
                    StudioPill(
                        "KF ${idx + 1} (${(kf.t * 100).roundToInt()}%)",
                        selected = idx == safeIdx,
                    ) { onSelectKf(idx) }
                }
            }

            // Keyframe Actions
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioActionChip("+ Keyframe", LucideIcons.DiamondPlus, accent = true, onClick = onAddKf)
                StudioActionChip("Dup", LucideIcons.Copy, onClick = onDuplicateKf)
                StudioActionChip("Mirror", LucideIcons.FlipHorizontal2, onClick = onMirrorKf)
                StudioActionChip("Copy", LucideIcons.Layers, onClick = onCopyKfPose)
                StudioActionChip("Paste", LucideIcons.Check, enabled = copiedPose != null, onClick = onPasteKfPose)
                StudioActionChip("Del", LucideIcons.DiamondMinus, enabled = kfs.size > 2, danger = true, onClick = onDeleteKf)
            }

            if (curKf != null) {
                StudioCompactSlider("Time", "${(curKf.t * 100).roundToInt()}%", curKf.t, 0f..1f, onUpdateKfTime)
                StudioCompactSlider("Loop", "${String.format(java.util.Locale.US, "%.1fs", spec.loopDurationSec)}", spec.loopDurationSec, 0.8f..10.0f, onUpdateLoopDuration)

                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Curve:", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    KEYFRAME_EASINGS.forEach { (id, label) ->
                        StudioPill(label, selected = curKf.easing == id) { onUpdateKfEasing(id) }
                    }
                }

                if (spec.appearance.faceOverlayMode == "auto") {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Face:", style = Type.Tiny.copy(color = Palette.TextSecondary))
                        StudioPill("Keep", selected = curKf.expression == null) { onUpdateKfExpression(null) }
                        CHARACTER_EXPRESSIONS.forEach { (id, label) ->
                            StudioPill(label, selected = curKf.expression == id) { onUpdateKfExpression(id) }
                        }
                    }
                }
            }
        } else {
            StudioCompactSlider("Speed", "${String.format(java.util.Locale.US, "%.1fx", spec.speed)}", spec.speed, 0.4f..2.5f, onUpdateSpeed)
            Text(
                "Tip: Select Keyframes or hit REC Motion to design your own custom frame-by-frame rig animation.",
                style = Type.Tiny.copy(color = Palette.TextSecondary),
            )
        }
    }
}
