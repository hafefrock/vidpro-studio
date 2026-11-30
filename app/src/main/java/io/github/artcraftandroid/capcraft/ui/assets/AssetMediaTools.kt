package io.github.artcraftandroid.capcraft.ui.assets

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.artcraftandroid.capcraft.core.BgRemovalMode
import io.github.artcraftandroid.capcraft.core.CropRatioOption
import io.github.artcraftandroid.capcraft.core.UserAssetItem
import io.github.artcraftandroid.capcraft.core.UserAssetStore
import io.github.artcraftandroid.capcraft.engine.Media
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lightweight audio preview helper backed by [MediaPlayer] for Asset Vault items.
 */
class AssetAudioPreviewController {
    private var player: MediaPlayer? = null
    var playingAssetId by mutableStateOf<String?>(null)
        private set

    fun togglePlay(item: UserAssetItem, onError: (String) -> Unit = {}) {
        if (playingAssetId == item.id) {
            stop()
            return
        }
        stop()
        val f = File(item.filePath)
        if (!f.isFile) {
            onError("File audio tidak ditemukan.")
            return
        }
        val mp = MediaPlayer()
        runCatching {
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ ->
                stop()
                true
            }
            mp.prepare()
            mp.start()
            player = mp
            playingAssetId = item.id
        }.onFailure {
            runCatching { mp.release() }
            onError("Audio tidak dapat diputar.")
        }
    }

    fun stop() {
        playingAssetId = null
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        player = null
    }
}

private data class QuickDrawPath(
    val points: List<Offset>,
    val color: Color,
    val widthNorm: Float,
)

@Composable
fun QuickDrawStickerDialog(
    folders: List<String>,
    defaultFolder: String,
    onDismiss: () -> Unit,
    onSaved: (UserAssetItem) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strokes = remember { mutableStateListOf<QuickDrawPath>() }
    var livePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var brushColor by remember { mutableStateOf(Color(0xFF00CAE0)) }
    var brushWidthNorm by remember { mutableFloatStateOf(0.022f) }
    var title by remember { mutableStateOf("Stiker Kustom") }
    var folder by remember { mutableStateOf(defaultFolder.ifBlank { UserAssetStore.DEFAULT_FOLDER }) }
    var saving by remember { mutableStateOf(false) }

    val swatches = remember {
        listOf(
            Color(0xFF00CAE0),
            Color(0xFFFFFFFF),
            Color(0xFF141824),
            Color(0xFFFF3B5C),
            Color(0xFFFFD60A),
            Color(0xFF00E676),
            Color(0xFF9E6BFF),
            Color(0xFFFF6D00),
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel)
                .navigationBarsPadding()
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(LucideIcons.Paintbrush, Palette.Accent, size = 18.dp)
                    Text("Gambar Stiker Baru (PNG)", style = Type.Title.copy(fontSize = 16.sp))
                }
                Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }

            // Title + Folder compact row
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (title.isEmpty()) Text("Nama stiker...", style = Type.Small.copy(color = Palette.TextSecondary))
                    BasicTextField(
                        value = title,
                        onValueChange = { title = it.take(36) },
                        singleLine = true,
                        textStyle = Type.Small.copy(color = Palette.Text),
                        cursorBrush = SolidColor(Palette.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    folders.take(4).forEach { f ->
                        val active = f == folder
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) Palette.Accent else Palette.Card)
                                .clickable { folder = f }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                        ) {
                            Text(
                                f,
                                style = Type.Tiny.copy(
                                    color = if (active) Palette.OnAccent else Palette.TextSecondary,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                ),
                            )
                        }
                    }
                }
            }

            // Drawing Canvas with Transparency Checkerboard
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .aspectRatio(1f, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(10.dp)),
                ) {
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(brushColor, brushWidthNorm) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val pts = mutableListOf(Offset((down.position.x / w).coerceIn(0f, 1f), (down.position.y / h).coerceIn(0f, 1f)))
                                    livePoints = pts.toList()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull() ?: break
                                        if (!ch.pressed) break
                                        val p = Offset((ch.position.x / w).coerceIn(0f, 1f), (ch.position.y / h).coerceIn(0f, 1f))
                                        pts.add(p)
                                        livePoints = pts.toList()
                                        ch.consume()
                                    }
                                    if (pts.isNotEmpty()) {
                                        strokes.add(QuickDrawPath(pts.toList(), brushColor, brushWidthNorm))
                                    }
                                    livePoints = emptyList()
                                }
                            },
                    ) {
                        // Transparency checkerboard
                        val cell = 16.dp.toPx()
                        val cols = (size.width / cell).toInt() + 1
                        val rows = (size.height / cell).toInt() + 1
                        for (r in 0 until rows) {
                            for (c in 0 until cols) {
                                val light = (r + c) % 2 == 0
                                drawRect(
                                    color = if (light) Color(0xFF232734) else Color(0xFF1A1E29),
                                    topLeft = Offset(c * cell, r * cell),
                                    size = Size(cell, cell),
                                )
                            }
                        }

                        fun drawStroke(pts: List<Offset>, col: Color, widthN: Float) {
                            if (pts.isEmpty()) return
                            val strokePx = (widthN * size.width).coerceAtLeast(3f)
                            if (pts.size == 1) {
                                drawCircle(col, strokePx * 0.5f, Offset(pts[0].x * size.width, pts[0].y * size.height))
                                return
                            }
                            val p = Path().apply {
                                moveTo(pts[0].x * size.width, pts[0].y * size.height)
                                for (i in 1 until pts.size) {
                                    lineTo(pts[i].x * size.width, pts[i].y * size.height)
                                }
                            }
                            drawPath(
                                path = p,
                                color = col,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }

                        strokes.forEach { s -> drawStroke(s.points, s.color, s.widthNorm) }
                        if (livePoints.isNotEmpty()) {
                            drawStroke(livePoints, brushColor, brushWidthNorm)
                        }
                    }
                }
            }

            // Color swatches & brush tools
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    swatches.forEach { c ->
                        val active = c == brushColor
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(if (active) 2.5.dp else 1.dp, if (active) Palette.Accent else Palette.Divider, CircleShape)
                                .clickable { brushColor = c },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.Card)
                            .clickable(enabled = strokes.isNotEmpty()) {
                                if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.Undo2, if (strokes.isNotEmpty()) Palette.Text else Palette.Disabled, size = 16.dp)
                    }
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.Card)
                            .clickable(enabled = strokes.isNotEmpty()) { strokes.clear() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.Trash2, if (strokes.isNotEmpty()) Color(0xFFFF7A88) else Palette.Disabled, size = 16.dp)
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Tebal", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(42.dp))
                Slider(
                    value = brushWidthNorm,
                    onValueChange = { brushWidthNorm = it },
                    valueRange = 0.008f..0.06f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                )
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (strokes.isNotEmpty() && !saving) Palette.Accent else Palette.Card)
                    .clickable(enabled = strokes.isNotEmpty() && !saving) {
                        saving = true
                        scope.launch {
                            val item = withContext(Threads.commands) {
                                val dim = 768
                                val bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
                                val c = AndroidCanvas(bmp)
                                val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                    style = AndroidPaint.Style.STROKE
                                    strokeCap = AndroidPaint.Cap.ROUND
                                    strokeJoin = AndroidPaint.Join.ROUND
                                }
                                strokes.forEach { st ->
                                    p.color = st.color.toArgb()
                                    p.strokeWidth = (st.widthNorm * dim).coerceAtLeast(4f)
                                    if (st.points.size == 1) {
                                        p.style = AndroidPaint.Style.FILL
                                        c.drawCircle(st.points[0].x * dim, st.points[0].y * dim, p.strokeWidth * 0.5f, p)
                                        p.style = AndroidPaint.Style.STROKE
                                    } else if (st.points.size > 1) {
                                        val path = AndroidPath()
                                        path.moveTo(st.points[0].x * dim, st.points[0].y * dim)
                                        for (i in 1 until st.points.size) {
                                            path.lineTo(st.points[i].x * dim, st.points[i].y * dim)
                                        }
                                        c.drawPath(path, p)
                                    }
                                }
                                val saved = UserAssetStore.saveBitmapAsset(
                                    context = context,
                                    bitmap = bmp,
                                    title = title.ifBlank { "Stiker Kustom" },
                                    folder = folder,
                                    sourceLabel = "Gambar Kustom",
                                )
                                if (!bmp.isRecycled) bmp.recycle()
                                saved
                            }
                            saving = false
                            onSaved(item)
                        }
                    }
                    .testTag("quick_draw_save_btn"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (saving) {
                    CircularProgressIndicator(color = Palette.OnAccent, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Glyph(LucideIcons.Check, if (strokes.isNotEmpty()) Palette.OnAccent else Palette.Disabled, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Simpan ke Asset",
                        style = Type.Small.copy(
                            color = if (strokes.isNotEmpty()) Palette.OnAccent else Palette.Disabled,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
fun ImageImportStudioDialog(
    uri: Uri,
    folders: List<String>,
    defaultFolder: String,
    onDismiss: () -> Unit,
    onImported: (UserAssetItem) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(Media.displayName(context.contentResolver, uri).substringBeforeLast('.').ifBlank { "Stiker" }.take(36)) }
    var folder by remember { mutableStateOf(defaultFolder.ifBlank { UserAssetStore.DEFAULT_FOLDER }) }
    var bgMode by remember { mutableStateOf(BgRemovalMode.NONE) }
    var cropRatio by remember { mutableStateOf(CropRatioOption.ORIGINAL) }
    var tolerance by remember { mutableIntStateOf(42) }
    var saving by remember { mutableStateOf(false) }

    var basePreview by remember { mutableStateOf<Bitmap?>(null) }
    var processedPreview by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(uri) {
        basePreview = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val bytes = stream.readBytes()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val maxS = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (maxS / sample > 480) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                }
            }.getOrNull()
        }
    }

    LaunchedEffect(basePreview, bgMode, cropRatio, tolerance) {
        val src = basePreview ?: return@LaunchedEffect
        processedPreview = withContext(Dispatchers.Default) {
            UserAssetStore.applySimpleBgRemovalAndCrop(src, bgMode, cropRatio, tolerance)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(LucideIcons.Sparkles, Palette.Accent, size = 18.dp)
                    Text("Tambah Gambar & Auto-Crop", style = Type.Title.copy(fontSize = 16.sp))
                }
                Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }

            // Checkerboard preview box
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val cell = 14.dp.toPx()
                    val cols = (size.width / cell).toInt() + 1
                    val rows = (size.height / cell).toInt() + 1
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            drawRect(
                                color = if ((r + c) % 2 == 0) Color(0xFF262B38) else Color(0xFF1B1F2A),
                                topLeft = Offset(c * cell, r * cell),
                                size = Size(cell, cell),
                            )
                        }
                    }
                }
                val bmp = processedPreview ?: basePreview
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                    )
                } else {
                    CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(28.dp))
                }
            }

            // Name & folder
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Card)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (title.isEmpty()) Text("Nama aset gambar...", style = Type.Small.copy(color = Palette.TextSecondary))
                BasicTextField(
                    value = title,
                    onValueChange = { title = it.take(40) },
                    singleLine = true,
                    textStyle = Type.Small.copy(color = Palette.Text),
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text("Hapus Latar Sederhana", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BgRemovalMode.entries.forEach { m ->
                    val active = m == bgMode
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) Palette.Accent else Palette.Card)
                            .clickable { bgMode = m }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text(m.label, style = Type.Tiny.copy(color = if (active) Palette.OnAccent else Palette.Text, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal))
                    }
                }
            }

            if (bgMode != BgRemovalMode.NONE) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Toleransi", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(64.dp))
                    Slider(
                        value = tolerance.toFloat(),
                        onValueChange = { tolerance = it.roundToInt() },
                        valueRange = 12f..100f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                    )
                    Text("$tolerance", style = Type.Tiny.copy(color = Palette.Text), modifier = Modifier.width(28.dp))
                }
            }

            Text("Potong Rasio (Auto-Crop)", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CropRatioOption.entries.forEach { r ->
                    val active = r == cropRatio
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) Palette.Accent else Palette.Card)
                            .clickable { cropRatio = r }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Glyph(LucideIcons.Crop, if (active) Palette.OnAccent else Palette.TextSecondary, size = 12.dp)
                        Text(r.label, style = Type.Tiny.copy(color = if (active) Palette.OnAccent else Palette.Text, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal))
                    }
                }
            }

            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                folders.forEach { f ->
                    val active = f == folder
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) Color(0xFF1F3842) else Palette.Card)
                            .border(1.dp, if (active) Palette.Accent else Color.Transparent, RoundedCornerShape(8.dp))
                            .clickable { folder = f }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                    ) {
                        Text(f, style = Type.Tiny.copy(color = if (active) Palette.Accent else Palette.TextSecondary))
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (!saving) Palette.Accent else Palette.Card)
                    .clickable(enabled = !saving) {
                        saving = true
                        scope.launch {
                            runCatching {
                                withContext(Threads.commands) {
                                    UserAssetStore.importImageFromUri(
                                        context = context,
                                        uri = uri,
                                        title = title,
                                        folder = folder,
                                        bgMode = bgMode,
                                        cropRatio = cropRatio,
                                        tolerance = tolerance,
                                    )
                                }
                            }.onSuccess { item ->
                                saving = false
                                onImported(item)
                            }.onFailure { err ->
                                saving = false
                                onError(err.message ?: "Gagal menyimpan gambar.")
                            }
                        }
                    }
                    .testTag("asset_import_image_save_btn"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (saving) {
                    CircularProgressIndicator(color = Palette.OnAccent, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Glyph(LucideIcons.Check, Palette.OnAccent, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Simpan ke My Assets", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

@Composable
fun RecordAudioAssetDialog(
    folders: List<String>,
    defaultFolder: String,
    onDismiss: () -> Unit,
    onSaved: (UserAssetItem) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("Rekaman Suara") }
    var folder by remember { mutableStateOf(defaultFolder.ifBlank { UserAssetStore.DEFAULT_FOLDER }) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    LaunchedEffect(isRecording) {
        if (!isRecording) return@LaunchedEffect
        val startMs = System.currentTimeMillis()
        while (isActive && isRecording) {
            elapsedSec = (System.currentTimeMillis() - startMs) / 1000L
            delay(250L)
        }
    }

    fun stopAndSave(saveResult: Boolean) {
        val r = recorder
        recorder = null
        isRecording = false
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        val f = recordingFile
        recordingFile = null
        if (saveResult && f != null && f.isFile && f.length() > 256L) {
            scope.launch {
                val item = withContext(Threads.commands) {
                    UserAssetStore.saveRecordedAudioFile(context, f, title, folder)
                }
                onSaved(item)
            }
        } else if (f != null) {
            runCatching { f.delete() }
        }
    }

    fun startRecording() {
        if (!granted) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val out = File(UserAssetStore.filesDir(context), "rec_${UUID.randomUUID().toString().take(6)}.m4a")
        val r = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()).apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(44100)
            setAudioEncodingBitRate(128_000)
            setOutputFile(out.absolutePath)
        }
        runCatching {
            r.prepare()
            r.start()
            recorder = r
            recordingFile = out
            elapsedSec = 0L
            isRecording = true
        }.onFailure {
            runCatching { r.release() }
            runCatching { out.delete() }
            onError("Mikrofon tidak tersedia.")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (isRecording) stopAndSave(false)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (!isRecording) onDismiss()
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(LucideIcons.Mic, Palette.Accent, size = 18.dp)
                    Text("Rekam Suara / SFX", style = Type.Title.copy(fontSize = 16.sp))
                }
                Box(Modifier.size(36.dp).clip(CircleShape).clickable {
                    if (isRecording) stopAndSave(false)
                    onDismiss()
                }, contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Card)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (title.isEmpty()) Text("Nama rekaman...", style = Type.Small.copy(color = Palette.TextSecondary))
                BasicTextField(
                    value = title,
                    onValueChange = { title = it.take(40) },
                    singleLine = true,
                    textStyle = Type.Small.copy(color = Palette.Text),
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                folders.forEach { f ->
                    val active = f == folder
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) Palette.Accent else Palette.Card)
                            .clickable(enabled = !isRecording) { folder = f }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                    ) {
                        Text(f, style = Type.Tiny.copy(color = if (active) Palette.OnAccent else Palette.TextSecondary))
                    }
                }
            }

            Box(
                Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(if (isRecording) Palette.Danger else Palette.Accent)
                    .clickable {
                        if (isRecording) stopAndSave(true) else startRecording()
                    }
                    .testTag("record_audio_asset_btn"),
                contentAlignment = Alignment.Center,
            ) {
                if (isRecording) {
                    Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(Color.White))
                } else {
                    Glyph(LucideIcons.Mic, Color.White, size = 30.dp, description = "Rekam")
                }
            }

            Text(
                when {
                    !granted -> "Ketuk mikrofon untuk memberi izin rekam suara"
                    isRecording -> "Merekam ${elapsedSec}s • Ketuk kotak merah untuk simpan"
                    else -> "Ketuk tombol untuk mulai merekam ke My Assets"
                },
                style = Type.Small.copy(color = Palette.TextSecondary),
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}
