package io.github.artcraftandroid.capcraft.ui.character

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import kotlin.math.roundToInt

enum class StagePopover {
    NONE,
    TOOL,
    COLOR,
    STAGE,
    CAMERA,
    FX,
}

enum class StageGridMode(val label: String) {
    OFF("Off"),
    THIRDS("Thirds"),
    GRID("Grid"),
}

val ANIM_SWATCHES_PRESETS = listOf(
    0xFF14161D, 0xFFFFFFFF, 0xFF8C92A4, 0xFFFFDBAC, 0xFFE0AC69, 0xFF8D5524,
    0xFFFF3B5C, 0xFFFF7A2F, 0xFFFFD60A, 0xFF26C485, 0xFF00CAE0, 0xFF5E60CE,
).map { Color(it) }

@Composable
fun StageToolPopover(
    activeTool: FrameTool,
    brushStyle: AnimBrushStyle,
    onSelectBrushStyle: (AnimBrushStyle) -> Unit,
    shapeSubTool: ShapeSubTool,
    onSelectShapeSubTool: (ShapeSubTool) -> Unit,
    filledShape: Boolean,
    onToggleFilledShape: () -> Unit,
    brushSize: Float,
    onBrushSizeChange: (Float) -> Unit,
    brushAlpha: Float,
    onBrushAlphaChange: (Float) -> Unit,
    stabilizer: Float,
    onStabilizerChange: (Float) -> Unit,
    holdToSnap: Boolean,
    onToggleHoldToSnap: () -> Unit,
    onImportImage: () -> Unit,
    onClearLayer: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .width(232.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xEE141822))
            .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (activeTool) {
                    FrameTool.BRUSH -> "Brush • ${brushStyle.label}"
                    FrameTool.ERASER -> "Eraser"
                    FrameTool.FILL -> "Flood Fill"
                    FrameTool.LASSO -> "Lasso Select"
                    FrameTool.MOVE -> "Move Layer"
                    FrameTool.SHAPE -> "Shapes"
                    FrameTool.TEXT -> "Teks & Balon"
                    FrameTool.PICKER -> "Picker"
                },
                style = Type.Small.copy(fontWeight = FontWeight.Bold, color = Color.White),
            )
            Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Glyph(LucideIcons.X, Palette.TextSecondary, size = 14.dp, description = "Close")
            }
        }

        if (activeTool == FrameTool.BRUSH) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                AnimBrushStyle.entries.forEach { st ->
                    val on = brushStyle == st
                    val icon = when (st) {
                        AnimBrushStyle.INK -> LucideIcons.Paintbrush
                        AnimBrushStyle.PENCIL -> LucideIcons.Pencil
                        AnimBrushStyle.MARKER -> LucideIcons.Blend
                        AnimBrushStyle.GLOW -> LucideIcons.Sparkles
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) Color(0xFF18363E) else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Color(0xFF2B3142), RoundedCornerShape(8.dp))
                            .clickable { onSelectBrushStyle(st) }
                            .testTag("anim_brush_style_${st.name.lowercase()}")
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Glyph(icon, if (on) Palette.Accent else Palette.TextSecondary, size = 14.dp, description = st.label)
                        Text(
                            st.shortLabel,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.Accent else Palette.Text,
                                fontSize = 9.5.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            ),
                        )
                    }
                }
            }
        }

        if (activeTool == FrameTool.SHAPE) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                ShapeSubTool.entries.forEach { st ->
                    val on = shapeSubTool == st
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { onSelectShapeSubTool(st) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(st.label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (filledShape) Color(0xFF18363E) else Palette.Card)
                    .clickable(onClick = onToggleFilledShape)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Style", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Text(if (filledShape) "Filled" else "Outline", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
            }
        }

        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Size", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Text("${brushSize.roundToInt()} px", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
            }
            Slider(
                value = brushSize,
                onValueChange = onBrushSizeChange,
                valueRange = 2f..54f,
                modifier = Modifier.height(24.dp),
                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
            )
        }

        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Opacity", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Text("${(brushAlpha * 100).roundToInt()}%", style = Type.Tiny.copy(color = Color.White, fontWeight = FontWeight.Bold))
            }
            Slider(
                value = brushAlpha,
                onValueChange = onBrushAlphaChange,
                valueRange = 0.15f..1f,
                modifier = Modifier.height(24.dp),
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Palette.CardPressed),
            )
        }

        if (activeTool == FrameTool.BRUSH || activeTool == FrameTool.ERASER) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Stabilizer", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Text(
                        if (stabilizer <= 0.02f) "Off" else "${(stabilizer * 100).roundToInt()}%",
                        style = Type.Tiny.copy(color = if (stabilizer > 0.02f) Palette.Accent else Palette.TextSecondary, fontWeight = FontWeight.Bold),
                    )
                }
                Slider(
                    value = stabilizer,
                    onValueChange = onStabilizerChange,
                    valueRange = 0f..0.9f,
                    modifier = Modifier.height(24.dp).testTag("anim_stabilizer_slider"),
                    colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                )
            }
            if (activeTool == FrameTool.BRUSH) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (holdToSnap) Color(0xFF18363E) else Palette.Card)
                        .border(1.dp, if (holdToSnap) Palette.Accent else Color(0xFF2B3142), RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleHoldToSnap)
                        .testTag("anim_hold_snap_toggle")
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Glyph(LucideIcons.Magnet, if (holdToSnap) Palette.Accent else Palette.TextSecondary, size = 12.dp)
                        Text("Hold-to-Snap", style = Type.Tiny.copy(color = Color.White, fontWeight = FontWeight.SemiBold))
                    }
                    Text(
                        if (holdToSnap) "ON" else "OFF",
                        style = Type.Tiny.copy(color = if (holdToSnap) Palette.Accent else Palette.TextSecondary, fontWeight = FontWeight.Bold),
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.Card)
                    .clickable(onClick = onImportImage)
                    .padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.ImagePlus, Palette.Text, size = 13.dp)
                Spacer(Modifier.width(4.dp))
                Text("Import", style = Type.Tiny.copy(color = Palette.Text))
            }
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.Card)
                    .clickable(onClick = onClearLayer)
                    .padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Trash2, Color(0xFFFF6B7A), size = 13.dp)
                Spacer(Modifier.width(4.dp))
                Text("Clear", style = Type.Tiny.copy(color = Color(0xFFFF6B7A)))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StageColorPopover(
    currentColor: Color,
    recentColors: List<Color>,
    savedColors: List<Color> = emptyList(),
    onColorChange: (Color) -> Unit,
    onSaveColor: (Color) -> Unit = {},
    onRemoveSavedColor: (Color) -> Unit = {},
    onPickEyedropper: () -> Unit,
    onClose: () -> Unit,
) {
    val initHsv = remember(currentColor) {
        val arr = FloatArray(3)
        AndroidColor.colorToHSV(currentColor.toArgb(), arr)
        arr
    }
    var hue by remember { mutableFloatStateOf(initHsv[0]) }
    var sat by remember { mutableFloatStateOf(initHsv[1]) }
    var bri by remember { mutableFloatStateOf(initHsv[2]) }

    LaunchedEffect(currentColor) {
        val curFromHsb = Color(AndroidColor.HSVToColor(floatArrayOf(hue, sat, bri)))
        if (curFromHsb.toArgb() != currentColor.toArgb()) {
            val arr = FloatArray(3)
            AndroidColor.colorToHSV(currentColor.toArgb(), arr)
            if (arr[1] > 0.01f) hue = arr[0]
            sat = arr[1]
            bri = arr[2]
        }
    }

    fun emitHsb(h: Float = hue, s: Float = sat, b: Float = bri) {
        onColorChange(Color(AndroidColor.HSVToColor(floatArrayOf(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), b.coerceIn(0f, 1f)))))
    }

    val hexString = remember(currentColor) {
        String.format("#%06X", 0xFFFFFF and currentColor.toArgb())
    }

    Column(
        Modifier
            .width(236.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xEE141822))
            .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(currentColor)
                        .border(1.5.dp, Color.White, CircleShape),
                )
                Text(hexString, style = Type.Small.copy(fontWeight = FontWeight.Bold, color = Color.White, fontSize = 12.sp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Palette.Card)
                        .clickable(onClick = onPickEyedropper),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.Pipette, Palette.Accent, size = 13.dp, description = "Eyedropper")
                }
                Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 14.dp, description = "Close")
                }
            }
        }

        // 2D Saturation / Brightness Panel
        val pureHueColor = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
        Box(
            Modifier
                .fillMaxWidth()
                .height(116.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(10.dp))
                .testTag("anim_hsb_panel")
                .pointerInput(hue) {
                    detectTapGestures { offset ->
                        val s = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val b = (1f - offset.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        sat = s
                        bri = b
                        emitHsb(hue, s, b)
                    }
                }
                .pointerInput(hue) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val s = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val b = (1f - change.position.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        sat = s
                        bri = b
                        emitHsb(hue, s, b)
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.horizontalGradient(listOf(Color.White, pureHueColor)))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val cx = sat * size.width
                val cy = (1f - bri) * size.height
                drawCircle(Color.Black, radius = 7.dp.toPx(), center = Offset(cx, cy), style = Stroke(2.5.dp.toPx()))
                drawCircle(Color.White, radius = 6.dp.toPx(), center = Offset(cx, cy), style = Stroke(1.8.dp.toPx()))
            }
        }

        // Hue Rainbow Slider
        val hueSpectrum = remember {
            listOf(
                Color(0xFFFF0000),
                Color(0xFFFFFF00),
                Color(0xFF00FF00),
                Color(0xFF00FFFF),
                Color(0xFF0000FF),
                Color(0xFFFF00FF),
                Color(0xFFFF0000),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(10.dp))
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val h = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) * 360f
                        hue = h
                        emitHsb(h, sat, bri)
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val h = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) * 360f
                        hue = h
                        emitHsb(h, sat, bri)
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.horizontalGradient(hueSpectrum))
                val hx = (hue / 360f).coerceIn(0f, 1f) * size.width
                drawCircle(Color.Black, radius = 7.dp.toPx(), center = Offset(hx, size.height * 0.5f), style = Stroke(2.5.dp.toPx()))
                drawCircle(Color.White, radius = 6.dp.toPx(), center = Offset(hx, size.height * 0.5f), style = Stroke(1.8.dp.toPx()))
            }
        }

        if (recentColors.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Recent", style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 9.5.sp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    recentColors.take(6).forEach { col ->
                        val on = col.toArgb() == currentColor.toArgb()
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(col)
                                .border(if (on) 2.2.dp else 1.dp, if (on) Palette.Accent else Color(0x55FFFFFF), CircleShape)
                                .clickable {
                                    onColorChange(col)
                                    onClose()
                                },
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            ANIM_SWATCHES_PRESETS.chunked(6).forEach { rowColors ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    rowColors.forEach { col ->
                        val on = col.toArgb() == currentColor.toArgb()
                        Box(
                            Modifier
                                .size(25.dp)
                                .clip(CircleShape)
                                .background(col)
                                .border(if (on) 2.5.dp else 1.dp, if (on) Palette.Accent else Color(0x55FFFFFF), CircleShape)
                                .clickable {
                                    onColorChange(col)
                                    onClose()
                                },
                        )
                    }
                }
            }
        }

        // Persistent Character Swatch Palette
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Palet Tersimpan", style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 9.5.sp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF18363E))
                        .border(1.dp, Palette.Accent.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                        .clickable { onSaveColor(currentColor) }
                        .testTag("anim_save_swatch_btn")
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Glyph(LucideIcons.Plus, Palette.Accent, size = 10.dp)
                    Text("Simpan", style = Type.Tiny.copy(color = Palette.Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold))
                }
            }
            if (savedColors.isEmpty()) {
                Text("Tap + Simpan untuk menyimpan warna karakter", style = Type.Tiny.copy(color = Color(0x77FFFFFF), fontSize = 9.sp))
            } else {
                savedColors.chunked(6).forEach { rowSaved ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        rowSaved.forEach { col ->
                            val on = col.toArgb() == currentColor.toArgb()
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(col)
                                    .border(if (on) 2.2.dp else 1.dp, if (on) Palette.Accent else Color(0x66FFFFFF), CircleShape)
                                    .combinedClickable(
                                        onClick = {
                                            onColorChange(col)
                                            onClose()
                                        },
                                        onLongClick = { onRemoveSavedColor(col) },
                                    ),
                            )
                        }
                    }
                }
                Text("Tahan warna tersimpan untuk hapus", style = Type.Tiny.copy(color = Color(0x66FFFFFF), fontSize = 8.5.sp))
            }
        }
    }
}

@Composable
fun StageSettingsPopover(
    onionSkin: Boolean,
    onToggleOnionSkin: () -> Unit,
    onionPrevCount: Int,
    onSelectOnionPrevCount: (Int) -> Unit,
    onionNextCount: Int,
    onSelectOnionNextCount: (Int) -> Unit,
    onionOpacity: Float,
    onOnionOpacityChange: (Float) -> Unit,
    gridMode: StageGridMode,
    onSelectGridMode: (StageGridMode) -> Unit,
    symmetryMode: AnimSymmetryMode,
    onSelectSymmetryMode: (AnimSymmetryMode) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .width(236.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xEE141822))
            .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Stage & Onion Skin", style = Type.Small.copy(fontWeight = FontWeight.Bold, color = Color.White))
            Box(Modifier.size(24.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Glyph(LucideIcons.X, Palette.TextSecondary, size = 14.dp, description = "Close")
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(if (onionSkin) Color(0xFF18363E) else Palette.Card)
                .border(1.dp, if (onionSkin) Palette.Accent else Color(0xFF2B3142), RoundedCornerShape(9.dp))
                .clickable(onClick = onToggleOnionSkin)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Onion Skin", style = Type.Tiny.copy(color = Color.White, fontWeight = FontWeight.SemiBold))
            Text(
                if (onionSkin) "ON" else "OFF",
                style = Type.Tiny.copy(color = if (onionSkin) Palette.Accent else Palette.TextSecondary, fontWeight = FontWeight.Bold),
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Prev Frames", style = Type.Tiny.copy(color = Color(0xFFFF7A9E)))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0..3).forEach { count ->
                    val on = onionPrevCount == count
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { onSelectOnionPrevCount(count) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$count", style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Next Frames", style = Type.Tiny.copy(color = Color(0xFF56D8EB)))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0..2).forEach { count ->
                    val on = onionNextCount == count
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { onSelectOnionNextCount(count) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$count", style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Onion Opacity", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Text("${(onionOpacity * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
            }
            Slider(
                value = onionOpacity,
                onValueChange = onOnionOpacityChange,
                valueRange = 0.10f..0.75f,
                modifier = Modifier.height(24.dp),
                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Canvas Guide", style = Type.Tiny.copy(color = Palette.TextSecondary))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                StageGridMode.entries.forEach { gm ->
                    val on = gridMode == gm
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { onSelectGridMode(gm) }
                            .testTag("anim_grid_${gm.name.lowercase()}")
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(gm.label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Symmetry Brush", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Text(symmetryMode.label, style = Type.Tiny.copy(color = if (symmetryMode != AnimSymmetryMode.OFF) Palette.Accent else Palette.TextSecondary, fontWeight = FontWeight.Bold))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                AnimSymmetryMode.entries.forEach { sm ->
                    val on = symmetryMode == sm
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { onSelectSymmetryMode(sm) }
                            .testTag("anim_sym_${sm.name.lowercase()}")
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(sm.shortLabel, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
    }
}
