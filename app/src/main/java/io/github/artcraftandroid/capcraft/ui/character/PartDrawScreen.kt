package io.github.artcraftandroid.capcraft.ui.character

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.BonePartId
import io.github.artcraftandroid.capcraft.core.CharacterArtCache
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.io.File
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class DrawTool(val label: String) {
    BRUSH("Brush"),
    ERASER("Eraser"),
    FILL("Fill"),
    LINE("Line"),
    CIRCLE("Circle"),
    RECT("Rect"),
    PICKER("Pick"),
}

private val DRAW_SWATCHES = listOf(
    0xFF14161D, 0xFFFFFFFF, 0xFF8C92A4, 0xFFFFDBAC, 0xFFE0AC69, 0xFF8D5524,
    0xFFFF3B5C, 0xFFFF7A2F, 0xFFFFD60A, 0xFF26C485, 0xFF00CAE0, 0xFF3A86FF,
    0xFF5E60CE, 0xFF9B5DE5, 0xFFFF70A6, 0xFF4A2C18, 0xFF28324A, 0xFF1B4332,
).map { Color(it) }

private const val ART_SIZE = CharacterArtCache.PART_CANVAS_PX // 512

/**
 * Full-screen Pro 2D Part Painter for drawing custom heads, torsos, limbs, and props directly onto the rig.
 * Displays joint & bone guides so drawn segments connect seamlessly across animated joints.
 */
@Composable
fun PartDrawScreen(
    part: BonePartId,
    existingPath: String,
    destFile: File,
    onCancel: () -> Unit,
    onSaved: (File) -> Unit,
) {
    BackHandler { onCancel() }

    val workBmp = remember(part.id, existingPath) {
        val bmp = Bitmap.createBitmap(ART_SIZE, ART_SIZE, Bitmap.Config.ARGB_8888)
        val existing = CharacterArtCache.getBitmap(existingPath)
        if (existing != null) {
            AndroidCanvas(bmp).drawBitmap(
                existing,
                null,
                RectF(0f, 0f, ART_SIZE.toFloat(), ART_SIZE.toFloat()),
                AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG),
            )
        }
        bmp
    }
    DisposableEffect(workBmp) {
        onDispose { if (!workBmp.isRecycled) workBmp.recycle() }
    }

    val undoStack = remember { mutableStateListOf<Bitmap>() }
    val redoStack = remember { mutableStateListOf<Bitmap>() }
    var canvasRev by remember { mutableIntStateOf(0) }

    var activeTool by remember { mutableStateOf(DrawTool.BRUSH) }
    var brushColor by remember { mutableStateOf(Color(0xFF00CAE0)) }
    var brushSize by remember { mutableFloatStateOf(18f) }
    var brushAlpha by remember { mutableFloatStateOf(1f) }
    var mirrorX by remember { mutableStateOf(part == BonePartId.HEAD || part == BonePartId.TORSO) }
    var showGuide by remember { mutableStateOf(true) }
    var filledShape by remember { mutableStateOf(true) }

    // Live shape preview endpoints (in 0..ART_SIZE coords)
    var shapeStart by remember { mutableStateOf<Offset?>(null) }
    var shapeEnd by remember { mutableStateOf<Offset?>(null) }

    fun pushUndoSnapshot() {
        val snap = workBmp.copy(Bitmap.Config.ARGB_8888, false)
        undoStack.add(snap)
        if (undoStack.size > 16) {
            val oldest = undoStack.removeAt(0)
            if (!oldest.isRecycled) oldest.recycle()
        }
        redoStack.forEach { if (!it.isRecycled) it.recycle() }
        redoStack.clear()
    }

    fun restoreBitmap(src: Bitmap) {
        val c = AndroidCanvas(workBmp)
        c.drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.drawBitmap(src, 0f, 0f, null)
        canvasRev++
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(workBmp.copy(Bitmap.Config.ARGB_8888, false))
        val prev = undoStack.removeAt(undoStack.lastIndex)
        restoreBitmap(prev)
        if (!prev.isRecycled) prev.recycle()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(workBmp.copy(Bitmap.Config.ARGB_8888, false))
        val next = redoStack.removeAt(redoStack.lastIndex)
        restoreBitmap(next)
        if (!next.isRecycled) next.recycle()
    }

    fun clearCanvas() {
        pushUndoSnapshot()
        AndroidCanvas(workBmp).drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvasRev++
    }

    fun activePaint(isEraser: Boolean): AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
        strokeWidth = brushSize
        if (isEraser) {
            style = AndroidPaint.Style.STROKE
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            color = AndroidColor.TRANSPARENT
        } else {
            style = AndroidPaint.Style.STROKE
            val base = brushColor.toArgb()
            color = AndroidColor.argb(
                (255f * brushAlpha).roundToInt().coerceIn(10, 255),
                AndroidColor.red(base),
                AndroidColor.green(base),
                AndroidColor.blue(base),
            )
        }
    }

    fun floodFillAt(px: Int, py: Int, targetArgb: Int) {
        val x0 = px.coerceIn(0, ART_SIZE - 1)
        val y0 = py.coerceIn(0, ART_SIZE - 1)
        val pixels = IntArray(ART_SIZE * ART_SIZE)
        workBmp.getPixels(pixels, 0, ART_SIZE, 0, 0, ART_SIZE, ART_SIZE)
        val seed = pixels[y0 * ART_SIZE + x0]
        val fillCol = AndroidColor.argb(
            (255f * brushAlpha).roundToInt().coerceIn(10, 255),
            AndroidColor.red(targetArgb),
            AndroidColor.green(targetArgb),
            AndroidColor.blue(targetArgb),
        )
        if (seed == fillCol) return

        val seedA = AndroidColor.alpha(seed)
        val seedR = AndroidColor.red(seed)
        val seedG = AndroidColor.green(seed)
        val seedB = AndroidColor.blue(seed)
        val tol = 32

        fun matches(c: Int): Boolean {
            if (seedA < 16) return AndroidColor.alpha(c) < 28
            return abs(AndroidColor.alpha(c) - seedA) <= tol &&
                abs(AndroidColor.red(c) - seedR) <= tol &&
                abs(AndroidColor.green(c) - seedG) <= tol &&
                abs(AndroidColor.blue(c) - seedB) <= tol
        }

        val visited = BooleanArray(ART_SIZE * ART_SIZE)
        val queue = ArrayDeque<Int>(ART_SIZE * 2)
        val startIdx = y0 * ART_SIZE + x0
        visited[startIdx] = true
        queue.add(startIdx)
        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            pixels[idx] = fillCol
            val x = idx % ART_SIZE
            val y = idx / ART_SIZE
            if (x > 0 && !visited[idx - 1] && matches(pixels[idx - 1])) { visited[idx - 1] = true; queue.add(idx - 1) }
            if (x < ART_SIZE - 1 && !visited[idx + 1] && matches(pixels[idx + 1])) { visited[idx + 1] = true; queue.add(idx + 1) }
            if (y > 0 && !visited[idx - ART_SIZE] && matches(pixels[idx - ART_SIZE])) { visited[idx - ART_SIZE] = true; queue.add(idx - ART_SIZE) }
            if (y < ART_SIZE - 1 && !visited[idx + ART_SIZE] && matches(pixels[idx + ART_SIZE])) { visited[idx + ART_SIZE] = true; queue.add(idx + ART_SIZE) }
        }
        workBmp.setPixels(pixels, 0, ART_SIZE, 0, 0, ART_SIZE, ART_SIZE)
        canvasRev++
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Black)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header Bar
        Row(
            Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(LucideIcons.X, Palette.Text, size = 22.dp, description = "Cancel")
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text("Draw: ${part.label}", style = Type.Title.copy(fontSize = 15.sp), maxLines = 1)
                Text(
                    when (part) {
                        BonePartId.HEAD -> "Align chin near cyan neck dot"
                        BonePartId.TORSO -> "Align hip near cyan dot, shoulders at amber"
                        BonePartId.PROP -> "Center grip on cyan dot"
                        else -> "Align top joint on cyan dot, end on amber"
                    },
                    style = Type.Tiny.copy(color = Palette.TextSecondary),
                    maxLines = 1,
                )
            }
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(enabled = undoStack.isNotEmpty(), onClick = ::undo),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(LucideIcons.Undo2, if (undoStack.isNotEmpty()) Palette.Text else Palette.Disabled, size = 19.dp, description = "Undo")
            }
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(enabled = redoStack.isNotEmpty(), onClick = ::redo),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(LucideIcons.Redo2, if (redoStack.isNotEmpty()) Palette.Text else Palette.Disabled, size = 19.dp, description = "Redo")
            }
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClick = ::clearCanvas),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(LucideIcons.Trash2, Palette.TextSecondary, size = 18.dp, description = "Clear")
            }
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.Accent)
                    .clickable {
                        CharacterArtCache.saveBitmap(workBmp, destFile)
                        onSaved(destFile)
                    }
                    .testTag("part_draw_save_btn")
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Glyph(LucideIcons.Check, Palette.OnAccent, size = 15.dp, description = "Done")
                    Text("Done", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                }
            }
        }

        // Square Artboard Canvas
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            val sideDp = min(maxWidth.value, maxHeight.value).dp
            Box(
                Modifier
                    .size(sideDp)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.5.dp, Color(0xFF343846), RoundedCornerShape(14.dp)),
            ) {
                val imgBmp = remember(canvasRev, workBmp) { workBmp.asImageBitmap() }
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(activeTool, brushColor, brushSize, brushAlpha, mirrorX, filledShape) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                fun toArt(p: Offset) = Offset(
                                    (p.x / w * ART_SIZE).coerceIn(0f, ART_SIZE.toFloat()),
                                    (p.y / h * ART_SIZE).coerceIn(0f, ART_SIZE.toFloat()),
                                )
                                val startArt = toArt(down.position)
                                down.consume()

                                if (activeTool == DrawTool.PICKER) {
                                    val px = startArt.x.roundToInt().coerceIn(0, ART_SIZE - 1)
                                    val py = startArt.y.roundToInt().coerceIn(0, ART_SIZE - 1)
                                    val col = workBmp.getPixel(px, py)
                                    if (AndroidColor.alpha(col) > 10) {
                                        brushColor = Color(col)
                                        activeTool = DrawTool.BRUSH
                                    }
                                    return@awaitEachGesture
                                }

                                if (activeTool == DrawTool.FILL) {
                                    pushUndoSnapshot()
                                    floodFillAt(startArt.x.roundToInt(), startArt.y.roundToInt(), brushColor.toArgb())
                                    if (mirrorX) {
                                        floodFillAt(ART_SIZE - 1 - startArt.x.roundToInt(), startArt.y.roundToInt(), brushColor.toArgb())
                                    }
                                    return@awaitEachGesture
                                }

                                pushUndoSnapshot()
                                val c = AndroidCanvas(workBmp)

                                if (activeTool == DrawTool.BRUSH || activeTool == DrawTool.ERASER) {
                                    val paint = activePaint(activeTool == DrawTool.ERASER)
                                    val dotPaint = AndroidPaint(paint).apply { style = AndroidPaint.Style.FILL }
                                    val path = AndroidPath().apply { moveTo(startArt.x, startArt.y) }
                                    val mirrorPath = AndroidPath().apply { moveTo(ART_SIZE - startArt.x, startArt.y) }
                                    var prev = startArt
                                    c.drawCircle(startArt.x, startArt.y, brushSize * 0.5f, dotPaint)
                                    if (mirrorX) c.drawCircle(ART_SIZE - startArt.x, startArt.y, brushSize * 0.5f, dotPaint)
                                    canvasRev++

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        val pt = toArt(ch.position)
                                        val mid = Offset((prev.x + pt.x) * 0.5f, (prev.y + pt.y) * 0.5f)
                                        path.quadTo(prev.x, prev.y, mid.x, mid.y)
                                        c.drawPath(path, paint)
                                        if (mirrorX) {
                                            mirrorPath.quadTo(ART_SIZE - prev.x, prev.y, ART_SIZE - mid.x, mid.y)
                                            c.drawPath(mirrorPath, paint)
                                        }
                                        prev = pt
                                        canvasRev++
                                        ch.consume()
                                    }
                                    path.lineTo(prev.x, prev.y)
                                    c.drawPath(path, paint)
                                    if (mirrorX) {
                                        mirrorPath.lineTo(ART_SIZE - prev.x, prev.y)
                                        c.drawPath(mirrorPath, paint)
                                    }
                                    canvasRev++
                                } else {
                                    // Line / Circle / Rect with live preview
                                    shapeStart = startArt
                                    shapeEnd = startArt
                                    var endArt = startArt
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        endArt = toArt(ch.position)
                                        shapeEnd = endArt
                                        ch.consume()
                                    }
                                    shapeStart = null
                                    shapeEnd = null
                                    val paint = activePaint(false).apply {
                                        style = if (filledShape && activeTool != DrawTool.LINE) AndroidPaint.Style.FILL else AndroidPaint.Style.STROKE
                                    }
                                    fun commitShape(a: Offset, b: Offset) {
                                        when (activeTool) {
                                            DrawTool.LINE -> c.drawLine(a.x, a.y, b.x, b.y, paint)
                                            DrawTool.CIRCLE -> {
                                                val r = hypot(b.x - a.x, b.y - a.y)
                                                c.drawCircle(a.x, a.y, r, paint)
                                            }
                                            DrawTool.RECT -> {
                                                val rect = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
                                                c.drawRoundRect(rect, 18f, 18f, paint)
                                            }
                                            else -> {}
                                        }
                                    }
                                    commitShape(startArt, endArt)
                                    if (mirrorX) {
                                        commitShape(Offset(ART_SIZE - startArt.x, startArt.y), Offset(ART_SIZE - endArt.x, endArt.y))
                                    }
                                    canvasRev++
                                }
                            }
                        },
                ) {
                    // Checkerboard transparent backdrop
                    val cells = 16
                    val cellW = size.width / cells
                    val cA = Color(0xFF1F232C)
                    val cB = Color(0xFF282D38)
                    for (r in 0 until cells) {
                        for (col in 0 until cells) {
                            drawRect(
                                if ((r + col) % 2 == 0) cA else cB,
                                topLeft = Offset(col * cellW, r * cellW),
                                size = Size(cellW + 1f, cellW + 1f),
                            )
                        }
                    }

                    // Symmetry axis when Mirror X is enabled
                    if (mirrorX) {
                        drawLine(
                            Color(0x5500CAE0),
                            Offset(size.width * 0.5f, 0f),
                            Offset(size.width * 0.5f, size.height),
                            strokeWidth = 2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                        )
                    }

                    // Draw working bitmap
                    drawImage(
                        image = imgBmp,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(ART_SIZE, ART_SIZE),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    )

                    // Live preview for Line / Circle / Rect
                    val sa = shapeStart
                    val sb = shapeEnd
                    if (sa != null && sb != null) {
                        val sx = size.width / ART_SIZE
                        val a = Offset(sa.x * sx, sa.y * sx)
                        val b = Offset(sb.x * sx, sb.y * sx)
                        val previewColor = brushColor.copy(alpha = brushAlpha)
                        val strokeStyle = Stroke(width = brushSize * sx)
                        fun drawPreview(p1: Offset, p2: Offset) {
                            when (activeTool) {
                                DrawTool.LINE -> drawLine(previewColor, p1, p2, strokeWidth = brushSize * sx)
                                DrawTool.CIRCLE -> {
                                    val r = hypot(p2.x - p1.x, p2.y - p1.y)
                                    if (filledShape) drawCircle(previewColor, r, p1) else drawCircle(previewColor, r, p1, style = strokeStyle)
                                }
                                DrawTool.RECT -> {
                                    val tl = Offset(min(p1.x, p2.x), min(p1.y, p2.y))
                                    val sz = Size(abs(p2.x - p1.x), abs(p2.y - p1.y))
                                    if (filledShape) drawRect(previewColor, tl, sz) else drawRect(previewColor, tl, sz, style = strokeStyle)
                                }
                                else -> {}
                            }
                        }
                        drawPreview(a, b)
                        if (mirrorX) {
                            drawPreview(Offset(size.width - a.x, a.y), Offset(size.width - b.x, b.y))
                        }
                    }

                    // Bone & Joint Reference Guide Overlay (non-destructive)
                    if (showGuide) {
                        val s = size.width / ART_SIZE
                        val guideColor = Color(0x66FFFFFF)
                        when (part) {
                            BonePartId.HEAD -> {
                                // Head outline circle at (256, 256) r=154, neck pivot at (256, 410)
                                drawCircle(guideColor, radius = 154f * s, center = Offset(256f * s, 256f * s), style = Stroke(2.5f))
                                drawCircle(Color(0xFF00CAE0), radius = 8f, center = Offset(256f * s, 410f * s))
                            }
                            BonePartId.TORSO -> {
                                // Shoulder (256, 110) -> Hip pivot (256, 420)
                                drawLine(guideColor, Offset(256f * s, 110f * s), Offset(256f * s, 420f * s), 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
                                drawCircle(Color(0xFFFFD60A), radius = 7f, center = Offset(256f * s, 110f * s))
                                drawCircle(Color(0xFF00CAE0), radius = 8f, center = Offset(256f * s, 420f * s))
                            }
                            BonePartId.PROP -> {
                                drawCircle(Color(0xFF00CAE0), radius = 8f, center = Offset(256f * s, 256f * s))
                                drawCircle(guideColor, radius = 150f * s, center = Offset(256f * s, 256f * s), style = Stroke(2f))
                            }
                            else -> {
                                // Limb bone: top pivot (256, 110) -> child joint (256, 410)
                                drawLine(guideColor, Offset(256f * s, 110f * s), Offset(256f * s, 410f * s), 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
                                drawCircle(Color(0xFF00CAE0), radius = 8f, center = Offset(256f * s, 110f * s))
                                drawCircle(Color(0xFFFFD60A), radius = 7f, center = Offset(256f * s, 410f * s))
                            }
                        }
                    }
                }
            }
        }

        // Bottom Painter Controls
        Column(
            Modifier
                .fillMaxWidth()
                .background(Palette.Panel)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Tool Row + Mirror/Guide toggles
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DrawTool.entries.forEach { t ->
                    val on = activeTool == t
                    val icon = when (t) {
                        DrawTool.BRUSH -> LucideIcons.Paintbrush
                        DrawTool.ERASER -> LucideIcons.Eraser
                        DrawTool.FILL -> LucideIcons.PaintBucket
                        DrawTool.LINE -> LucideIcons.Minus
                        DrawTool.CIRCLE -> LucideIcons.Circle
                        DrawTool.RECT -> LucideIcons.Square
                        DrawTool.PICKER -> LucideIcons.Pipette
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { activeTool = t }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Glyph(icon, if (on) Palette.OnAccent else Palette.Text, size = 15.dp)
                        Text(t.label, style = Type.Small.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, fontSize = 11.sp))
                    }
                }

                Box(Modifier.width(1.dp).height(24.dp).background(Palette.Divider))

                DrawToggleChip("Mirror", LucideIcons.FlipHorizontal2, mirrorX) { mirrorX = !mirrorX }
                DrawToggleChip("Guide", LucideIcons.Crosshair, showGuide) { showGuide = !showGuide }
                if (activeTool == DrawTool.CIRCLE || activeTool == DrawTool.RECT) {
                    DrawToggleChip(if (filledShape) "Filled" else "Outline", LucideIcons.Shapes, filledShape) { filledShape = !filledShape }
                }
            }

            // Color Palette Strip
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DRAW_SWATCHES.forEach { col ->
                    val on = brushColor == col && activeTool != DrawTool.ERASER
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(col)
                            .border(if (on) 2.5.dp else 1.dp, if (on) Palette.Accent else Color(0x55FFFFFF), CircleShape)
                            .clickable {
                                brushColor = col
                                if (activeTool == DrawTool.ERASER || activeTool == DrawTool.PICKER) {
                                    activeTool = DrawTool.BRUSH
                                }
                            },
                    )
                }
            }

            // Brush Size & Opacity Row
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Size ${brushSize.roundToInt()}", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(52.dp))
                Slider(
                    value = brushSize,
                    onValueChange = { brushSize = it },
                    valueRange = 4f..58f,
                    modifier = Modifier.weight(1f).height(28.dp),
                    colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                )
                Text("${(brushAlpha * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(36.dp))
                Slider(
                    value = brushAlpha,
                    onValueChange = { brushAlpha = it },
                    valueRange = 0.2f..1f,
                    modifier = Modifier.weight(0.7f).height(28.dp),
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Palette.CardPressed),
                )
            }
        }
    }
}

@Composable
private fun DrawToggleChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Color(0xFF1A3C44) else Palette.Card)
            .border(1.dp, if (active) Palette.Accent else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Glyph(icon, if (active) Palette.Accent else Palette.TextSecondary, size = 14.dp)
        Text(label, style = Type.Small.copy(color = if (active) Palette.Accent else Palette.TextSecondary, fontSize = 11.sp))
    }
}
