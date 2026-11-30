package io.github.artcraftandroid.capcraft.ui.character

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.AnimCameraPreset
import io.github.artcraftandroid.capcraft.core.AnimFxPreset
import io.github.artcraftandroid.capcraft.core.AnimTweenEasing
import io.github.artcraftandroid.capcraft.core.AnimTweenKeyframe
import io.github.artcraftandroid.capcraft.core.FrameAnimTimelineOps
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Floating Camera Motion Preset + Intensity popover anchored top-right of the animation stage. */
@Composable
fun StageCameraPopover(
    cameraPreset: AnimCameraPreset,
    cameraIntensity: Float,
    onSelectPreset: (AnimCameraPreset) -> Unit,
    onIntensityChange: (Float) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .width(244.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xEE141822))
            .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Glyph(LucideIcons.Camera, Palette.Accent, size = 14.dp, description = "Kamera")
                Text("Gerak Kamera", style = Type.Small.copy(fontWeight = FontWeight.Bold, color = Color.White))
            }
            Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Glyph(LucideIcons.X, Palette.TextSecondary, size = 14.dp, description = "Close")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            AnimCameraPreset.entries.chunked(3).forEach { rowPresets ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    rowPresets.forEach { preset ->
                        val on = cameraPreset == preset
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (on) Palette.Accent else Palette.Card)
                                .border(1.dp, if (on) Palette.Accent else Color(0xFF2B3142), RoundedCornerShape(8.dp))
                                .clickable { onSelectPreset(preset) }
                                .testTag("anim_cam_${preset.id}")
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                preset.shortLabel,
                                style = Type.Tiny.copy(
                                    color = if (on) Palette.OnAccent else Palette.Text,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 10.sp,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                    repeat(3 - rowPresets.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (cameraPreset != AnimCameraPreset.NONE) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Kekuatan Efek", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Text("${(cameraIntensity * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                }
                Slider(
                    value = cameraIntensity,
                    onValueChange = onIntensityChange,
                    valueRange = 0.15f..1.0f,
                    modifier = Modifier.height(24.dp).testTag("anim_cam_intensity"),
                    colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                )
            }
        } else {
            Text(
                "Pilih preset untuk menambah efek Zoom, Pan, atau Shake otomatis saat Play & Ekspor.",
                style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp),
            )
        }
    }
}

/** Floating Procedural FX Overlay Popover (Speedlines, Rain, Snow, Sparkle). */
@Composable
fun StageFxPopover(
    fxPreset: AnimFxPreset,
    fxIntensity: Float,
    onSelectPreset: (AnimFxPreset) -> Unit,
    onIntensityChange: (Float) -> Unit,
    onIntensityChangeFinished: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .width(244.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xEE141822))
            .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Glyph(LucideIcons.Sparkles, Palette.Accent, size = 14.dp, description = "Efek FX")
                Text("Efek Partikel & FX", style = Type.Small.copy(fontWeight = FontWeight.Bold, color = Color.White))
            }
            Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Glyph(LucideIcons.X, Palette.TextSecondary, size = 14.dp, description = "Close")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            AnimFxPreset.entries.chunked(3).forEach { rowPresets ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    rowPresets.forEach { preset ->
                        val on = fxPreset == preset
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (on) Palette.Accent else Palette.Card)
                                .border(1.dp, if (on) Palette.Accent else Color(0xFF2B3142), RoundedCornerShape(8.dp))
                                .clickable { onSelectPreset(preset) }
                                .testTag("anim_fx_${preset.id}")
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                preset.shortLabel,
                                style = Type.Tiny.copy(
                                    color = if (on) Palette.OnAccent else Palette.Text,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 10.sp,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                    repeat(3 - rowPresets.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (fxPreset != AnimFxPreset.NONE) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Kerapatan Efek", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Text("${(fxIntensity * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                }
                Slider(
                    value = fxIntensity,
                    onValueChange = onIntensityChange,
                    onValueChangeFinished = onIntensityChangeFinished,
                    valueRange = 0.15f..1.0f,
                    modifier = Modifier.height(24.dp).testTag("anim_fx_intensity"),
                    colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                )
            }
        } else {
            Text(
                "Tambahkan Speedlines Anime, Hujan, Salju, atau Kilau ke semua frame & hasil ekspor.",
                style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp),
            )
        }
    }
}

/** Auto-Tween configuration modal with interactive Quadratic Bezier Curved Motion Path. */
@Composable
fun FrameAnimTweenSheet(
    artW: Int,
    artH: Int,
    startKey: AnimTweenKeyframe,
    endKey: AnimTweenKeyframe,
    onConfirm: (midSteps: Int, easing: AnimTweenEasing, controlPoint: Pair<Float, Float>?) -> Unit,
    onResetStartKey: () -> Unit,
    onDismiss: () -> Unit,
) {
    var midSteps by remember { mutableIntStateOf(4) }
    var easing by remember { mutableStateOf(AnimTweenEasing.EASE_IN_OUT) }
    val midX = (startKey.centerX + endKey.centerX) * 0.5f
    val midY = (startKey.centerY + endKey.centerY) * 0.5f
    var ctrlX by remember { mutableStateOf(midX) }
    var ctrlY by remember { mutableStateOf(midY) }
    var curvedActive by remember { mutableStateOf(false) }

    fun setArcPreset(arcFrac: Float) {
        if (arcFrac == 0f) {
            curvedActive = false
            ctrlX = midX
            ctrlY = midY
        } else {
            val dx = endKey.centerX - startKey.centerX
            val dy = endKey.centerY - startKey.centerY
            val dist = hypot(dx, dy).coerceAtLeast(artW * 0.25f)
            // Perpendicular / upward natural arc
            val nx = -dy / hypot(dx, dy).coerceAtLeast(1f)
            val ny = dx / hypot(dx, dy).coerceAtLeast(1f)
            val lift = dist * arcFrac
            ctrlX = (midX + nx * lift).coerceIn(0f, artW.toFloat())
            ctrlY = (midY + (if (kotlin.math.abs(dy) < kotlin.math.abs(dx)) -kotlin.math.abs(lift) else ny * lift)).coerceIn(0f, artH.toFloat())
            curvedActive = true
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Glyph(LucideIcons.WandSparkles, Palette.Accent, size = 18.dp)
                    Text("Auto-Tween & Kurva Gerak", style = Type.Title.copy(fontSize = 16.sp))
                }
                Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp)
                }
            }

            // Interactive Curved Motion Path Pad (Drag amber dot to bend jump/arc trajectory)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF141822))
                    .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                    .pointerInput(artW, artH) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val nx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) * artW.toFloat()
                            val ny = (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f) * artH.toFloat()
                            ctrlX = nx
                            ctrlY = ny
                            curvedActive = true
                        }
                    }
                    .pointerInput(artW, artH) {
                        detectTapGestures { pos ->
                            val nx = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) * artW.toFloat()
                            val ny = (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f) * artH.toFloat()
                            ctrlX = nx
                            ctrlY = ny
                            curvedActive = true
                        }
                    }
                    .testTag("anim_tween_path_pad"),
            ) {
                Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                    val sx = size.width / artW.toFloat().coerceAtLeast(1f)
                    val sy = size.height / artH.toFloat().coerceAtLeast(1f)
                    val p0 = Offset(startKey.centerX * sx, startKey.centerY * sy)
                    val p1 = Offset(endKey.centerX * sx, endKey.centerY * sy)
                    val cPt = Offset(ctrlX * sx, ctrlY * sy)

                    val curvePath = Path().apply {
                        moveTo(p0.x, p0.y)
                        if (curvedActive) {
                            quadraticTo(cPt.x, cPt.y, p1.x, p1.y)
                        } else {
                            lineTo(p1.x, p1.y)
                        }
                    }
                    drawPath(
                        curvePath,
                        Color(0x9900CAE0),
                        style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))),
                    )
                    if (curvedActive) {
                        drawLine(Color(0x44FFD60A), p0, cPt, strokeWidth = 1.dp.toPx())
                        drawLine(Color(0x44FFD60A), cPt, p1, strokeWidth = 1.dp.toPx())
                    }

                    val total = midSteps + 1
                    val ctrlArg = if (curvedActive) ctrlX to ctrlY else null
                    for (step in 1 until total) {
                        val kf = FrameAnimTimelineOps.interpolate(startKey, endKey, step.toFloat() / total.toFloat(), easing, ctrlArg)
                        drawCircle(Color(0xFFFFD60A), radius = 3.5.dp.toPx(), center = Offset(kf.centerX * sx, kf.centerY * sy))
                    }
                    // Start & End markers
                    drawCircle(Palette.Accent, radius = 6.dp.toPx(), center = p0)
                    drawCircle(Color(0xFF2EE6A8), radius = 6.dp.toPx(), center = p1)
                    // Draggable control node
                    drawCircle(Color(0xFFFFD60A), radius = 8.dp.toPx(), center = cPt, style = Stroke(2.dp.toPx()))
                    drawCircle(Color(0x55FFD60A), radius = 8.dp.toPx(), center = cPt)
                }
                Text(
                    if (curvedActive) "Lintasan Melengkung (geser titik kuning)" else "Geser area ini untuk melengkungkan gerak",
                    style = Type.Tiny.copy(color = Color(0x99FFFFFF), fontSize = 9.sp),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                )
            }

            // Quick Motion Path Curve Presets
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Lurus" to 0f, "Lengkung +" to 0.55f, "Lengkung -" to -0.55f).forEach { (label, frac) ->
                    val on = (frac == 0f && !curvedActive) || (frac != 0f && curvedActive)
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Palette.Card)
                            .border(1.dp, if (on && frac == 0f) Palette.Accent else Palette.Divider, RoundedCornerShape(7.dp))
                            .clickable { setArcPreset(frac) }
                            .testTag("anim_tween_arc_${if (frac == 0f) "straight" else if (frac > 0f) "up" else "down"}")
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 10.sp))
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val dx = (endKey.centerX - startKey.centerX).roundToInt()
                val dy = (endKey.centerY - startKey.centerY).roundToInt()
                Text(
                    "Geser (${if (dx >= 0) "+$dx" else "$dx"}, ${if (dy >= 0) "+$dy" else "$dy"}) • Skala ${(endKey.scale * 100).roundToInt()}%",
                    style = Type.Tiny.copy(color = Palette.TextSecondary),
                )
                Text(
                    "Reset Awal",
                    style = Type.Tiny.copy(color = Color(0xFFFF7A88), fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.clickable(onClick = onResetStartKey),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Jumlah Frame Antara", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2, 3, 4, 6, 8).forEach { count ->
                        val on = midSteps == count
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (on) Palette.Accent else Palette.Card)
                                .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                                .clickable { midSteps = count }
                                .testTag("anim_tween_steps_$count")
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+$count", style = Type.Small.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Kecepatan / Easing", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnimTweenEasing.entries.forEach { mode ->
                        val on = easing == mode
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (on) Color(0xFF18363E) else Palette.Card)
                                .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                                .clickable { easing = mode }
                                .testTag("anim_tween_ease_${mode.id}")
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(mode.label, style = Type.Small.copy(color = if (on) Palette.Accent else Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp))
                        }
                    }
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.Accent)
                    .clickable {
                        onConfirm(midSteps, easing, if (curvedActive) ctrlX to ctrlY else null)
                    }
                    .testTag("anim_tween_confirm_btn"),
                contentAlignment = Alignment.Center,
            ) {
                Text("Buat ${midSteps + 1} Frame Otomatis", style = Type.Body.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
            }
        }
    }
}

/** Bottom Sheet for Timeline batch frame operations: Duplicate, Reverse Order, Boomerang Loop, Delete. */
@Composable
fun FrameTimelineActionsSheet(
    frameCount: Int,
    currentIndex: Int,
    onDuplicate: () -> Unit,
    onReverseAll: () -> Unit,
    onBoomerangAll: () -> Unit,
    onDeleteCurrent: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Alat Timeline ($frameCount Frame)", style = Type.Title.copy(fontSize = 15.sp))
                Box(Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 17.dp)
                }
            }

            TimelineMenuRow(
                icon = LucideIcons.Copy,
                title = "Duplikat Frame ${currentIndex + 1}",
                subtitle = "Sisipkan salinan frame aktif tepat sesudahnya",
                tag = "anim_tl_dup",
                onClick = onDuplicate,
            )
            TimelineMenuRow(
                icon = LucideIcons.RotateCcw,
                title = "Balik Urutan Frame (Reverse)",
                subtitle = if (frameCount >= 2) "Putar animasi mundur dari akhir ke awal" else "Butuh minimal 2 frame",
                enabled = frameCount >= 2,
                tag = "anim_tl_reverse",
                onClick = onReverseAll,
            )
            TimelineMenuRow(
                icon = LucideIcons.Sparkles,
                title = "Buat Loop Bumerang (Bolak-Balik)",
                subtitle = if (frameCount >= 2) "Duplikasi frame pantulan agar gerak mulus maju-mundur" else "Butuh minimal 2 frame",
                enabled = frameCount >= 2,
                tag = "anim_tl_boomerang",
                onClick = onBoomerangAll,
            )
            TimelineMenuRow(
                icon = LucideIcons.Trash2,
                title = if (frameCount > 1) "Hapus Frame ${currentIndex + 1}" else "Bersihkan Frame 1",
                subtitle = if (frameCount > 1) "Hapus frame ini dari timeline" else "Kosongkan isi layer aktif",
                danger = true,
                tag = "anim_tl_delete",
                onClick = onDeleteCurrent,
            )
        }
    }
}

@Composable
private fun TimelineMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    danger: Boolean = false,
    tag: String,
    onClick: () -> Unit,
) {
    val fg = when {
        !enabled -> Palette.Disabled
        danger -> Color(0xFFFF6B7A)
        else -> Palette.Text
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Glyph(icon, if (enabled && !danger) Palette.Accent else fg, size = 18.dp, description = title)
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Small.copy(color = fg, fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp))
        }
    }
}
