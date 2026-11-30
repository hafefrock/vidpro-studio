package io.github.artcraftandroid.capcraft.ui.character

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path as ComposePath
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.AnimBlendMode
import io.github.artcraftandroid.capcraft.core.AnimCameraPreset
import io.github.artcraftandroid.capcraft.core.AnimFrameSpec
import io.github.artcraftandroid.capcraft.core.AnimFxPreset
import io.github.artcraftandroid.capcraft.core.AnimLayerEffect
import io.github.artcraftandroid.capcraft.core.AnimLayerSpec
import io.github.artcraftandroid.capcraft.core.AnimPaletteManager
import io.github.artcraftandroid.capcraft.core.AnimTweenEasing
import io.github.artcraftandroid.capcraft.core.AnimTweenKeyframe
import io.github.artcraftandroid.capcraft.core.BonePartId
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.core.FrameAnimEffects
import io.github.artcraftandroid.capcraft.core.FrameAnimEngine
import io.github.artcraftandroid.capcraft.core.FrameAnimRoto
import io.github.artcraftandroid.capcraft.core.FrameAnimSpec
import io.github.artcraftandroid.capcraft.core.FrameAnimTimelineOps
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.io.File
import java.util.ArrayDeque
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val ANIM_FPS_OPTIONS = listOf(6, 8, 12, 16, 24)
val ANIM_PAPER_OPTIONS = listOf(
    "transparent" to "Transparan",
    "#ffffff" to "Putih",
    "#141824" to "Gelap",
    "#00d048" to "Green",
)

/**
 * Canvas-First Pro 2D Animation Studio:
 * - Multi-ratio artboard, Multi-Layer + Blend Modes + Alpha Lock + Static Background
 * - 4 Brush Engines + Stabilizer + HSB Picker + Lasso & Transform Box
 * - Audio Track with waveform & offset + Flipbook Scrubbing + Direct MP4 Export + Bone/Pivot Rig bridge
 */
@Composable
fun FrameAnimStudioScreen(
    spec: CharacterSpec,
    onUpdateSpec: (CharacterSpec) -> Unit,
    onSaveSpec: (CharacterSpec) -> CharacterSpec,
    onRequestRename: () -> Unit,
    onOpenProjectsSheet: () -> Unit,
    onSwitchToRigMode: () -> Unit,
    onSendPartToRig: (BonePartId, File) -> Unit,
    onUseOnMedia: (CharacterSpec) -> Unit,
    onUseOnBlankVideo: (CharacterSpec) -> Unit,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fa = spec.frameAnim ?: remember(spec.id) {
        val id = "fa-${UUID.randomUUID().toString().take(8)}"
        FrameAnimSpec(
            animDirId = id,
            animDirPath = FrameAnimEngine.animDir(context, id).absolutePath,
        )
    }
    val artW = fa.canvasW
    val artH = fa.canvasH

    var currentFrameIdx by remember(spec.id) { mutableIntStateOf(0) }
    var activeLayerId by remember(spec.id) { mutableStateOf(fa.layers.firstOrNull()?.id ?: "l1") }
    val safeFrameIdx = currentFrameIdx.coerceIn(0, (fa.frames.size - 1).coerceAtLeast(0))
    val activeFrame = fa.frames.getOrElse(safeFrameIdx) { AnimFrameSpec(id = "f1") }
    val activeLayer = fa.layers.firstOrNull { it.id == activeLayerId } ?: fa.layers.first()

    LaunchedEffect(fa.layers) {
        if (fa.layers.none { it.id == activeLayerId }) {
            activeLayerId = fa.layers.firstOrNull()?.id ?: "l1"
        }
    }

    // Tool & Popover state (Phase 2: 4 Brush Engines + Stabilizer + HSB + Stage Settings)
    var activeTool by remember { mutableStateOf(FrameTool.BRUSH) }
    var brushStyle by remember { mutableStateOf(AnimBrushStyle.INK) }
    var shapeSubTool by remember { mutableStateOf(ShapeSubTool.CIRCLE) }
    var activePopover by remember { mutableStateOf(StagePopover.NONE) }
    var brushColor by remember { mutableStateOf(if (fa.paperColor == "#141824") Color.White else Color(0xFF14161D)) }
    val recentColors = remember { mutableStateListOf<Color>() }
    val savedColors = remember {
        mutableStateListOf<Color>().apply {
            AnimPaletteManager.loadSavedColors(context).forEach { add(Color(it)) }
        }
    }
    var brushSize by remember { mutableFloatStateOf(14f) }
    var brushAlpha by remember { mutableFloatStateOf(1f) }
    var stabilizer by remember { mutableFloatStateOf(0.20f) }
    var filledShape by remember { mutableStateOf(false) }
    var holdToSnap by remember { mutableStateOf(true) }
    var symmetryMode by remember { mutableStateOf(AnimSymmetryMode.OFF) }
    var snapBadgeText by remember { mutableStateOf<String?>(null) }
    var onionSkin by remember { mutableStateOf(true) }
    var onionPrevCount by remember { mutableIntStateOf(1) }
    var onionNextCount by remember { mutableIntStateOf(1) }
    var onionOpacity by remember { mutableFloatStateOf(0.32f) }
    var gridMode by remember { mutableStateOf(StageGridMode.OFF) }
    var zenMode by remember { mutableStateOf(false) }
    var removeSolidBgOnImport by remember { mutableStateOf(true) }

    fun pushRecentColor(col: Color) {
        val argb = col.toArgb()
        recentColors.removeAll { it.toArgb() == argb }
        recentColors.add(0, col)
        while (recentColors.size > 6) recentColors.removeAt(recentColors.lastIndex)
    }

    // Stage Zoom, Pan & Lasso/Transform Selection & Auto-Tween
    var viewZoom by remember { mutableFloatStateOf(1f) }
    var viewPan by remember { mutableStateOf(Offset.Zero) }
    var stabilizerCursorArt by remember { mutableStateOf<Offset?>(null) }
    var activeSelection by remember { mutableStateOf<AnimSelectionState?>(null) }
    var clipboardSelection by remember { mutableStateOf<AnimClipboardItem?>(null) }
    var tweenStartKey by remember { mutableStateOf<AnimTweenKeyframe?>(null) }
    val lassoPoints = remember { mutableStateListOf<Offset>() }

    // Playback & Scrubbing state
    var playing by remember { mutableStateOf(false) }
    var playTimeSec by remember { mutableDoubleStateOf(0.0) }
    var isScrubbing by remember { mutableStateOf(false) }
    var audioPeaks by remember(fa.animDirId, fa.audioPath) { mutableStateOf(FloatArray(0)) }

    LaunchedEffect(fa.audioPath) {
        if (fa.audioEnabled) {
            audioPeaks = withContext(Threads.thumbnails) {
                FrameAnimEngine.computeWaveformPeaks(fa.audioPath, bars = 56)
            }
        } else {
            audioPeaks = FloatArray(0)
        }
    }

    // Sheets
    var showLayersSheet by remember { mutableStateOf(false) }
    var showPaperMenu by remember { mutableStateOf(false) }
    var showAudioSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showSendToRigSheet by remember { mutableStateOf(false) }
    var showTextSheet by remember { mutableStateOf(false) }
    var showTweenSheet by remember { mutableStateOf(false) }
    var showTimelineActions by remember { mutableStateOf(false) }
    var textInsertPosArt by remember { mutableStateOf<Offset?>(null) }

    // Working ARGB bitmap for (activeFrame.id, activeLayer.id) sized to artW x artH
    var canvasRev by remember { mutableIntStateOf(0) }
    val workBmp = remember(fa.animDirId, fa.ratioId, activeFrame.id, activeLayer.id) {
        FrameAnimEngine.init(context)
        val bmp = Bitmap.createBitmap(artW, artH, Bitmap.Config.ARGB_8888)
        val lf = FrameAnimEngine.layerFile(context, fa.animDirId, activeFrame.id, activeLayer.id)
        FrameAnimEngine.getBitmap(lf)?.let { existing ->
            AndroidCanvas(bmp).drawBitmap(
                existing,
                null,
                RectF(0f, 0f, artW.toFloat(), artH.toFloat()),
                AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG),
            )
        }
        bmp
    }
    val undoStack = remember(fa.animDirId, fa.ratioId, activeFrame.id, activeLayer.id) { mutableStateListOf<Bitmap>() }
    val redoStack = remember(fa.animDirId, fa.ratioId, activeFrame.id, activeLayer.id) { mutableStateListOf<Bitmap>() }

    DisposableEffect(workBmp) {
        onDispose {
            activeSelection?.let { sel ->
                if (!sel.floatingBmp.isRecycled) sel.floatingBmp.recycle()
                activeSelection = null
            }
            undoStack.forEach { if (!it.isRecycled) it.recycle() }
            undoStack.clear()
            redoStack.forEach { if (!it.isRecycled) it.recycle() }
            redoStack.clear()
            if (!workBmp.isRecycled) workBmp.recycle()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            clipboardSelection?.let { clip ->
                if (!clip.bitmap.isRecycled) clip.bitmap.recycle()
                clipboardSelection = null
            }
        }
    }

    var shapeStart by remember { mutableStateOf<Offset?>(null) }
    var shapeEnd by remember { mutableStateOf<Offset?>(null) }

    fun flushActiveLayer(targetSpec: FrameAnimSpec = fa, frameId: String = activeFrame.id, layerId: String = activeLayer.id) {
        if (workBmp.isRecycled) return
        val dest = FrameAnimEngine.layerFile(context, targetSpec.animDirId, frameId, layerId)
        FrameAnimEngine.saveBitmap(workBmp, dest)
        FrameAnimEngine.rebuildComposite(context, targetSpec, frameId)
    }

    fun pushUndoSnapshot() {
        if (workBmp.isRecycled) return
        val snap = workBmp.copy(Bitmap.Config.ARGB_8888, false)
        undoStack.add(snap)
        if (undoStack.size > 14) {
            val oldest = undoStack.removeAt(0)
            if (!oldest.isRecycled) oldest.recycle()
        }
        redoStack.forEach { if (!it.isRecycled) it.recycle() }
        redoStack.clear()
    }

    fun restoreWorkBitmap(src: Bitmap) {
        if (workBmp.isRecycled) return
        val c = AndroidCanvas(workBmp)
        c.drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.drawBitmap(src, 0f, 0f, null)
        canvasRev++
        flushActiveLayer()
    }

    fun commitActiveSelection(flush: Boolean = true) {
        val sel = activeSelection ?: return
        if (sel.fromPaste) pushUndoSnapshot()
        FrameAnimSelection.stampSelection(workBmp, sel)
        if (!sel.floatingBmp.isRecycled) sel.floatingBmp.recycle()
        activeSelection = null
        tweenStartKey = null
        canvasRev++
        if (flush) flushActiveLayer()
    }

    fun cancelActiveSelection() {
        val sel = activeSelection ?: return
        if (!sel.fromPaste && undoStack.isNotEmpty()) {
            val prev = undoStack.removeAt(undoStack.lastIndex)
            restoreWorkBitmap(prev)
            if (!prev.isRecycled) prev.recycle()
        }
        if (!sel.floatingBmp.isRecycled) sel.floatingBmp.recycle()
        activeSelection = null
        tweenStartKey = null
        canvasRev++
    }

    fun deleteActiveSelection() {
        val sel = activeSelection ?: return
        if (!sel.floatingBmp.isRecycled) sel.floatingBmp.recycle()
        activeSelection = null
        tweenStartKey = null
        canvasRev++
        flushActiveLayer()
        onToast("Area dihapus")
    }

    fun copyActiveSelection() {
        val sel = activeSelection ?: return
        if (sel.floatingBmp.isRecycled) return
        val copyBmp = sel.floatingBmp.copy(Bitmap.Config.ARGB_8888, false)
        val oldClip = clipboardSelection
        clipboardSelection = AnimClipboardItem(
            bitmap = copyBmp,
            baseWidth = sel.baseWidth,
            baseHeight = sel.baseHeight,
            scale = sel.scale,
            rotationDeg = sel.rotationDeg,
            flipX = sel.flipX,
            flipY = sel.flipY,
        )
        if (oldClip != null && !oldClip.bitmap.isRecycled) oldClip.bitmap.recycle()
        onToast("Disalin ke clipboard")
    }

    fun pasteFromClipboard() {
        val clip = clipboardSelection ?: return
        if (clip.bitmap.isRecycled) return
        commitActiveSelection(flush = true)
        val pastedBmp = clip.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        activeSelection = AnimSelectionState(
            floatingBmp = pastedBmp,
            baseWidth = clip.baseWidth,
            baseHeight = clip.baseHeight,
            centerX = artW * 0.5f,
            centerY = artH * 0.5f,
            scale = clip.scale,
            rotationDeg = clip.rotationDeg,
            flipX = clip.flipX,
            flipY = clip.flipY,
            fromPaste = true,
        )
        activeTool = FrameTool.LASSO
        activePopover = StagePopover.NONE
        onToast("Ditempel — geser/putar lalu centang")
    }

    fun selectWholeActiveLayer() {
        commitActiveSelection(flush = false)
        val sel = FrameAnimSelection.extractWholeLayerSelection(workBmp)
        if (sel == null) {
            onToast("${activeLayer.name} kosong")
            return
        }
        pushUndoSnapshot()
        AndroidCanvas(workBmp).drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
        activeSelection = sel
        canvasRev++
    }

    fun updateFrameAnim(
        transform: (FrameAnimSpec) -> FrameAnimSpec,
        rebuildFrameId: String? = null,
        rebuildAll: Boolean = false,
    ) {
        val nextFa = transform(fa)
        val nextSpec = spec.copy(mode = "frame_anim", frameAnim = nextFa)
        when {
            rebuildAll -> {
                FrameAnimEngine.rebuildComposite(context, nextFa, activeFrame.id)
                scope.launch {
                    withContext(Threads.thumbnails) {
                        nextFa.frames.forEach { f ->
                            if (f.id != activeFrame.id) {
                                FrameAnimEngine.rebuildComposite(context, nextFa, f.id)
                            }
                        }
                    }
                    FrameAnimEngine.cacheVersion.intValue++
                }
            }
            rebuildFrameId != null -> FrameAnimEngine.rebuildComposite(context, nextFa, rebuildFrameId)
        }
        onUpdateSpec(nextSpec)
    }

    fun undo() {
        if (activeSelection != null) {
            cancelActiveSelection()
            return
        }
        if (undoStack.isEmpty() || workBmp.isRecycled) return
        redoStack.add(workBmp.copy(Bitmap.Config.ARGB_8888, false))
        val prev = undoStack.removeAt(undoStack.lastIndex)
        restoreWorkBitmap(prev)
        if (!prev.isRecycled) prev.recycle()
    }

    fun redo() {
        commitActiveSelection(flush = true)
        if (redoStack.isEmpty() || workBmp.isRecycled) return
        undoStack.add(workBmp.copy(Bitmap.Config.ARGB_8888, false))
        val next = redoStack.removeAt(redoStack.lastIndex)
        restoreWorkBitmap(next)
        if (!next.isRecycled) next.recycle()
    }

    fun clearActiveLayer() {
        activeSelection?.let { sel ->
            if (!sel.floatingBmp.isRecycled) sel.floatingBmp.recycle()
            activeSelection = null
        }
        pushUndoSnapshot()
        AndroidCanvas(workBmp).drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvasRev++
        flushActiveLayer()
        activePopover = StagePopover.NONE
        onToast("Cleared ${activeLayer.name}")
    }

    fun selectFrame(newIdx: Int) {
        commitActiveSelection(flush = false)
        flushActiveLayer()
        playing = false
        currentFrameIdx = newIdx.coerceIn(0, (fa.frames.size - 1).coerceAtLeast(0))
    }

    fun addBlankFrame() {
        commitActiveSelection(flush = false)
        flushActiveLayer()
        playing = false
        val newFrame = AnimFrameSpec(id = "f-${UUID.randomUUID().toString().take(6)}")
        val insertAt = (safeFrameIdx + 1).coerceIn(0, fa.frames.size)
        val nextFrames = fa.frames.toMutableList().apply { add(insertAt, newFrame) }
        updateFrameAnim({ it.copy(frames = nextFrames) }, rebuildFrameId = newFrame.id)
        currentFrameIdx = insertAt
    }

    fun duplicateCurrentFrame() {
        commitActiveSelection(flush = false)
        flushActiveLayer()
        playing = false
        val newFrame = AnimFrameSpec(id = "f-${UUID.randomUUID().toString().take(6)}", holdFrames = activeFrame.holdFrames)
        FrameAnimEngine.duplicateFrameFiles(context, fa, activeFrame.id, newFrame.id)
        val insertAt = (safeFrameIdx + 1).coerceIn(0, fa.frames.size)
        val nextFrames = fa.frames.toMutableList().apply { add(insertAt, newFrame) }
        updateFrameAnim({ it.copy(frames = nextFrames) })
        currentFrameIdx = insertAt
        onToast("Frame duplicated")
    }

    fun cycleFrameHold() {
        val nextHold = if (activeFrame.holdFrames >= 4) 1 else activeFrame.holdFrames + 1
        val nextFrames = fa.frames.toMutableList()
        nextFrames[safeFrameIdx] = activeFrame.copy(holdFrames = nextHold)
        updateFrameAnim({ it.copy(frames = nextFrames) })
        onToast("Hold: ${nextHold}x")
    }

    fun deleteCurrentFrame() {
        if (fa.frames.size <= 1) {
            clearActiveLayer()
            return
        }
        activeSelection?.let { sel ->
            if (!sel.floatingBmp.isRecycled) sel.floatingBmp.recycle()
            activeSelection = null
        }
        playing = false
        val doomed = activeFrame
        FrameAnimEngine.deleteFrameFiles(context, fa, doomed.id)
        val nextFrames = fa.frames.toMutableList().apply { removeAt(safeFrameIdx) }
        updateFrameAnim({ it.copy(frames = nextFrames) })
        currentFrameIdx = safeFrameIdx.coerceIn(0, nextFrames.lastIndex)
        onToast("Frame deleted")
    }

    fun reverseAllFrames() {
        if (fa.frames.size < 2) return
        commitActiveSelection(flush = false)
        flushActiveLayer()
        playing = false
        val reversed = FrameAnimTimelineOps.reverseFrames(fa.frames)
        updateFrameAnim({ it.copy(frames = reversed) })
        currentFrameIdx = (reversed.size - 1 - safeFrameIdx).coerceIn(0, reversed.lastIndex)
        onToast("Urutan ${reversed.size} frame dibalik")
    }

    fun applyBoomerangLoop() {
        if (fa.frames.size < 2) return
        commitActiveSelection(flush = false)
        flushActiveLayer()
        playing = false
        val boom = FrameAnimTimelineOps.applyBoomerang(context, fa)
        val added = boom.size - fa.frames.size
        updateFrameAnim({ it.copy(frames = boom) })
        onToast("Bumerang aktif (+$added frame pantulan)")
    }

    fun drawWithAlphaLock(canvas: AndroidCanvas, block: (AndroidCanvas) -> Unit) {
        if (activeLayer.alphaLock) {
            val atop = AndroidPaint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
            val sc = canvas.saveLayer(0f, 0f, artW.toFloat(), artH.toFloat(), atop)
            block(canvas)
            canvas.restoreToCount(sc)
        } else {
            block(canvas)
        }
    }

    fun floodFillAt(px: Int, py: Int, targetArgb: Int): Boolean {
        val x0 = px.coerceIn(0, artW - 1)
        val y0 = py.coerceIn(0, artH - 1)
        val pixels = IntArray(artW * artH)
        workBmp.getPixels(pixels, 0, artW, 0, 0, artW, artH)
        val seed = pixels[y0 * artW + x0]
        val seedA = AndroidColor.alpha(seed)
        if (activeLayer.alphaLock && seedA < 16) {
            onToast("Alpha Lock aktif — isi hanya di area gambar")
            return false
        }
        val fillCol = AndroidColor.argb(
            (255f * brushAlpha).roundToInt().coerceIn(10, 255),
            AndroidColor.red(targetArgb),
            AndroidColor.green(targetArgb),
            AndroidColor.blue(targetArgb),
        )
        if (seed == fillCol) return false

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

        val visited = BooleanArray(artW * artH)
        val queue = ArrayDeque<Int>(artW * 2)
        val startIdx = y0 * artW + x0
        visited[startIdx] = true
        queue.add(startIdx)
        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            pixels[idx] = fillCol
            val x = idx % artW
            val y = idx / artW
            if (x > 0 && !visited[idx - 1] && matches(pixels[idx - 1])) { visited[idx - 1] = true; queue.add(idx - 1) }
            if (x < artW - 1 && !visited[idx + 1] && matches(pixels[idx + 1])) { visited[idx + 1] = true; queue.add(idx + 1) }
            if (y > 0 && !visited[idx - artW] && matches(pixels[idx - artW])) { visited[idx - artW] = true; queue.add(idx - artW) }
            if (y < artH - 1 && !visited[idx + artW] && matches(pixels[idx + artW])) { visited[idx + artW] = true; queue.add(idx + artW) }
        }
        workBmp.setPixels(pixels, 0, artW, 0, 0, artW, artH)
        canvasRev++
        return true
    }

    val layerPhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Threads.thumbnails) {
                    FrameAnimEngine.decodeUriForSelection(context, uri, removeSolidBgOnImport, artW, artH)
                }
                if (bmp != null && !bmp.isRecycled) {
                    commitActiveSelection(flush = true)
                    activeSelection = AnimSelectionState(
                        floatingBmp = bmp,
                        baseWidth = bmp.width.toFloat(),
                        baseHeight = bmp.height.toFloat(),
                        centerX = artW * 0.5f,
                        centerY = artH * 0.5f,
                        fromPaste = true,
                    )
                    activeTool = FrameTool.LASSO
                    activePopover = StagePopover.NONE
                    onToast("Geser/putar foto lalu tekan ✓")
                } else {
                    onToast("Gagal memuat gambar")
                }
            }
        }
    }

    val staticBgPhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val dest = FrameAnimEngine.staticBgFile(context, fa.animDirId)
                val ok = withContext(Threads.thumbnails) {
                    FrameAnimEngine.importUriToStaticBg(context, uri, dest, artW, artH)
                }
                if (ok) {
                    updateFrameAnim({ it.copy(staticBgEnabled = true, staticBgVisible = true) }, rebuildAll = true)
                    onToast("Background statis terpasang ke semua frame")
                } else {
                    onToast("Gagal memuat gambar background")
                }
            }
        }
    }

    val rotoMediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            onToast("Mengekstrak frame referensi...")
            scope.launch {
                val goal = if (fa.frames.size <= 1) 12 else fa.frames.size.coerceIn(6, 24)
                val extracted = withContext(Threads.thumbnails) {
                    FrameAnimRoto.importReferenceMedia(context, uri, fa, goal)
                }
                if (extracted > 0) {
                    val nextFrames = if (fa.frames.size <= 1 && extracted > 1) {
                        val list = fa.frames.toMutableList()
                        while (list.size < extracted) {
                            list.add(AnimFrameSpec(id = "f-${UUID.randomUUID().toString().take(6)}"))
                        }
                        list
                    } else {
                        fa.frames
                    }
                    updateFrameAnim({
                        it.copy(
                            rotoEnabled = true,
                            rotoVisible = true,
                            rotoFrameCount = extracted,
                            frames = nextFrames,
                        )
                    })
                    onToast("Rotoscoping siap ($extracted frame referensi)")
                } else {
                    onToast("Gagal membaca video / GIF referensi")
                }
            }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Threads.thumbnails) {
                    FrameAnimEngine.importAudioToAnimDir(context, uri, fa.animDirId)
                }
                if (res != null) {
                    val (path, title) = res
                    updateFrameAnim({
                        it.copy(audioPath = path, audioTitle = title, audioMuted = false, audioOffsetSec = 0f)
                    })
                    onToast("Audio dipasang: $title")
                } else {
                    onToast("Gagal memuat file audio")
                }
            }
        }
    }

    val audioPlayer = remember { MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose { runCatching { audioPlayer.release() } }
    }

    BackHandler(
        enabled = zenMode ||
            activeSelection != null ||
            activePopover != StagePopover.NONE ||
            showLayersSheet ||
            showPaperMenu ||
            showAudioSheet ||
            showExportSheet ||
            showSendToRigSheet ||
            showTextSheet ||
            showTweenSheet ||
            showTimelineActions,
    ) {
        when {
            zenMode -> zenMode = false
            showTweenSheet -> showTweenSheet = false
            showTimelineActions -> showTimelineActions = false
            showTextSheet -> showTextSheet = false
            activeSelection != null -> commitActiveSelection(flush = true)
            activePopover != StagePopover.NONE -> activePopover = StagePopover.NONE
            showLayersSheet -> showLayersSheet = false
            showPaperMenu -> showPaperMenu = false
            showAudioSheet -> showAudioSheet = false
            showExportSheet -> showExportSheet = false
            showSendToRigSheet -> showSendToRigSheet = false
        }
    }

    // Smooth FPS animation playback loop + synced Audio Track playback
    LaunchedEffect(playing, fa.fps, fa.frames.size, fa.audioPath, fa.audioMuted, fa.audioVolume, fa.audioOffsetSec) {
        if (!playing) {
            runCatching { if (audioPlayer.isPlaying) audioPlayer.pause() }
            return@LaunchedEffect
        }
        commitActiveSelection(flush = false)
        flushActiveLayer()
        activePopover = StagePopover.NONE

        var audioReady = false
        if (fa.audioEnabled && !fa.audioMuted) {
            runCatching {
                audioPlayer.reset()
                audioPlayer.setDataSource(fa.audioPath)
                audioPlayer.prepare()
                val v = fa.audioVolume.coerceIn(0f, 1f)
                audioPlayer.setVolume(v, v)
                val startMs = ((fa.audioOffsetSec + playTimeSec.toFloat()) * 1000f).roundToInt().coerceAtLeast(0)
                if (audioPlayer.duration > 0) {
                    audioPlayer.seekTo(startMs.coerceIn(0, (audioPlayer.duration - 20).coerceAtLeast(0)))
                }
                audioPlayer.start()
                audioReady = true
            }
        }

        val totalDurSec = fa.totalDurationSec().toDouble()
        var lastLoopIdx = (playTimeSec / totalDurSec).toInt()
        var lastNs = 0L
        try {
            while (playing) {
                withFrameNanos { ns ->
                    if (lastNs != 0L) {
                        val dt = ((ns - lastNs) / 1_000_000_000.0).coerceIn(0.0, 0.1)
                        playTimeSec += dt
                        val curLoopIdx = (playTimeSec / totalDurSec).toInt()
                        if (audioReady && curLoopIdx != lastLoopIdx) {
                            lastLoopIdx = curLoopIdx
                            runCatching {
                                val offMs = (fa.audioOffsetSec * 1000f).roundToInt().coerceAtLeast(0)
                                if (audioPlayer.duration > 0) {
                                    audioPlayer.seekTo(offMs.coerceIn(0, (audioPlayer.duration - 20).coerceAtLeast(0)))
                                    if (!audioPlayer.isPlaying) audioPlayer.start()
                                }
                            }
                        }
                    }
                    lastNs = ns
                }
            }
        } finally {
            runCatching { if (audioPlayer.isPlaying) audioPlayer.pause() }
        }
    }

    val playbackFrameIdx = if (playing) fa.frameIndexAtTime(playTimeSec) else safeFrameIdx
    val playbackFrame = fa.frames.getOrElse(playbackFrameIdx) { activeFrame }

    Box(Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // 1. Single Slim Studio Top Bar
            AnimatedVisibility(visible = !zenMode, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .background(Color(0xFF10131B))
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(42.dp).clip(CircleShape).clickable {
                            commitActiveSelection(flush = false)
                            flushActiveLayer()
                            onSaveSpec(spec)
                            onBack()
                        }.testTag("anim_back_btn"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.ChevronLeft, Palette.Text, size = 21.dp, description = "Back")
                    }

                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onRequestRename() }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                spec.name,
                                style = Type.Title.copy(fontSize = 14.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(4.dp))
                            Glyph(LucideIcons.Pencil, Palette.TextSecondary, size = 11.dp)
                        }
                        Text(
                            "${fa.canvasRatio.id} • ${fa.fps} fps",
                            style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp),
                        )
                    }

                    // Undo / Redo
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).clickable(enabled = undoStack.isNotEmpty() && !playing, onClick = ::undo),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.Undo2, if (undoStack.isNotEmpty() && !playing) Palette.Text else Palette.Disabled, size = 16.dp, description = "Undo")
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).clickable(enabled = redoStack.isNotEmpty() && !playing, onClick = ::redo),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.Redo2, if (redoStack.isNotEmpty() && !playing) Palette.Text else Palette.Disabled, size = 16.dp, description = "Redo")
                    }

                    // Compact Bone / Pivot Rig switch & cutout bridge icon
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable {
                                commitActiveSelection(flush = false)
                                flushActiveLayer()
                                activePopover = StagePopover.NONE
                                showSendToRigSheet = true
                            }
                            .testTag("anim_mode_rig_btn"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.Spline, Palette.TextSecondary, size = 16.dp, description = "Bone & Pivot mode")
                    }

                    // Projects button
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable {
                                commitActiveSelection(flush = false)
                                flushActiveLayer()
                                onSaveSpec(spec)
                                onOpenProjectsSheet()
                            }
                            .testTag("anim_projects_btn"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.LayoutTemplate, Palette.TextSecondary, size = 16.dp, description = "Projects")
                    }

                    // Layers pill with count
                    Box(
                        Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (showLayersSheet) Color(0xFF18363E) else Palette.Card)
                            .border(1.dp, if (showLayersSheet) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                            .clickable {
                                commitActiveSelection(flush = false)
                                flushActiveLayer()
                                activePopover = StagePopover.NONE
                                showLayersSheet = true
                            }
                            .testTag("anim_layers_btn")
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Glyph(LucideIcons.Layers2, Palette.Accent, size = 14.dp, description = "Layers")
                            Text("${fa.layers.size}", style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.Bold))
                        }
                    }

                    Spacer(Modifier.width(5.dp))

                    // Direct Export MP4 / Use CTA
                    Box(
                        Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.Accent)
                            .clickable {
                                commitActiveSelection(flush = false)
                                flushActiveLayer()
                                playing = false
                                activePopover = StagePopover.NONE
                                onSaveSpec(spec)
                                showExportSheet = true
                            }
                            .testTag("anim_use_btn")
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Glyph(LucideIcons.Film, Palette.OnAccent, size = 13.dp)
                            Text("Ekspor", style = Type.Tiny.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold, fontSize = 11.5.sp))
                        }
                    }
                }
            }

            // 2. Canvas-First Stage Area (Fills ~80% of screen!)
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color(0xFF0B0D12)),
                contentAlignment = Alignment.Center,
            ) {
                @Suppress("UNUSED_VARIABLE") val faVer = FrameAnimEngine.cacheVersion.intValue
                @Suppress("UNUSED_VARIABLE") val revNow = canvasRev

                // Compute fitted artboard rectangle for (artW x artH) inside viewport
                fun artRect(cw: Float, ch: Float): RectF {
                    val pad = if (zenMode) 12f else 28f
                    val availW = (cw - pad * 2f).coerceAtLeast(60f)
                    val availH = (ch - pad * 2f).coerceAtLeast(60f)
                    val baseScale = min(availW / artW.toFloat(), availH / artH.toFloat())
                    val drawW = artW * baseScale * viewZoom
                    val drawH = artH * baseScale * viewZoom
                    val ox = (cw - drawW) * 0.5f + viewPan.x
                    val oy = (ch - drawH) * 0.5f + viewPan.y
                    return RectF(ox, oy, ox + drawW, oy + drawH)
                }

                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(
                            fa.animDirId,
                            fa.ratioId,
                            activeFrame.id,
                            activeLayer.id,
                            activeLayer.alphaLock,
                            activeTool,
                            brushStyle,
                            shapeSubTool,
                            brushColor,
                            brushSize,
                            brushAlpha,
                            stabilizer,
                            holdToSnap,
                            symmetryMode,
                            filledShape,
                            playing,
                            zenMode,
                        ) {
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                if (activePopover != StagePopover.NONE) {
                                    activePopover = StagePopover.NONE
                                }
                                if (playing) {
                                    playing = false
                                    return@awaitEachGesture
                                }
                                if (!activeLayer.visible && activeTool != FrameTool.PICKER) {
                                    onToast("${activeLayer.name} is hidden")
                                    return@awaitEachGesture
                                }

                                val cw = size.width.toFloat().coerceAtLeast(1f)
                                val ch = size.height.toFloat().coerceAtLeast(1f)
                                val rect = artRect(cw, ch)
                                val rw = rect.width().coerceAtLeast(1f)
                                val rh = rect.height().coerceAtLeast(1f)

                                fun toArt(p: Offset): Offset = Offset(
                                    ((p.x - rect.left) / rw * artW).coerceIn(0f, artW.toFloat()),
                                    ((p.y - rect.top) / rh * artH).coerceIn(0f, artH.toFloat()),
                                )

                                val startArt = toArt(firstDown.position)
                                var isPinching = false
                                var twoFingerDownMs = 0L
                                var twoFingerPanTravel = 0f
                                var twoFingerZoomTravel = 0f
                                var undoPushed = false
                                var strokePath: AndroidPath? = null
                                var symPaths: List<AndroidPath> = emptyList()
                                val rawBrushPoints = ArrayList<Offset>(64)
                                var snappedHoldResult: HoldSnapResult? = null
                                var prevArt = startArt
                                var smoothedArt = startArt
                                var shapeEndArt = startArt
                                var moveDx = 0f
                                var moveDy = 0f

                                // Phase 3: Active Transform Box drag mode
                                val initSel = activeSelection
                                val sxView = rw / artW
                                val hitRadiusArt = (24.dp.toPx() / sxView).coerceAtLeast(16f)
                                val rotateStemArt = (26.dp.toPx() / sxView).coerceAtLeast(18f)
                                var transformMode = if (initSel != null) {
                                    FrameAnimSelection.hitTestTransformHandle(initSel, startArt, hitRadiusArt, rotateStemArt)
                                } else {
                                    TransformDragMode.NONE
                                }
                                val startingNewLassoOnOutsideTap = initSel != null &&
                                    transformMode == TransformDragMode.NONE &&
                                    activeTool == FrameTool.LASSO
                                if (startingNewLassoOnOutsideTap) {
                                    commitActiveSelection(flush = true)
                                }
                                val isTransformingSelection = initSel != null && transformMode != TransformDragMode.NONE

                                if (activeTool == FrameTool.TEXT && !isTransformingSelection && activeSelection == null) {
                                    textInsertPosArt = startArt
                                    showTextSheet = true
                                    firstDown.consume()
                                    return@awaitEachGesture
                                }

                                if (activeTool == FrameTool.PICKER && !isTransformingSelection) {
                                    val px = startArt.x.roundToInt().coerceIn(0, artW - 1)
                                    val py = startArt.y.roundToInt().coerceIn(0, artH - 1)
                                    var col = workBmp.getPixel(px, py)
                                    if (AndroidColor.alpha(col) < 12) {
                                        val comp = FrameAnimEngine.getBitmap(FrameAnimEngine.compositeFile(context, fa.animDirId, activeFrame.id))
                                        if (comp != null && !comp.isRecycled) col = comp.getPixel(px, py)
                                    }
                                    if (AndroidColor.alpha(col) > 10) {
                                        val picked = Color(AndroidColor.rgb(AndroidColor.red(col), AndroidColor.green(col), AndroidColor.blue(col)))
                                        brushColor = picked
                                        pushRecentColor(picked)
                                        activeTool = FrameTool.BRUSH
                                        onToast("Picked color")
                                    }
                                    firstDown.consume()
                                    return@awaitEachGesture
                                }

                                fun drawHoldSnapOntoWork(res: HoldSnapResult) {
                                    val c = AndroidCanvas(workBmp)
                                    val cleanSnap = undoStack.lastOrNull()
                                    if (cleanSnap != null && !cleanSnap.isRecycled) {
                                        c.drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
                                        c.drawBitmap(cleanSnap, 0f, 0f, null)
                                    }
                                    val drawSnapAction: (AndroidCanvas) -> Unit = { dc ->
                                        FrameAnimBrushes.drawStrokePath(
                                            dc,
                                            FrameAnimBrushes.buildHoldSnapPath(res),
                                            brushStyle, brushColor, brushSize, brushAlpha, isEraser = false,
                                        )
                                        when (symmetryMode) {
                                            AnimSymmetryMode.OFF -> Unit
                                            AnimSymmetryMode.VERTICAL -> FrameAnimBrushes.drawStrokePath(
                                                dc,
                                                FrameAnimBrushes.buildHoldSnapPath(res, flipX = true, artW = artW.toFloat(), artH = artH.toFloat()),
                                                brushStyle, brushColor, brushSize, brushAlpha, isEraser = false,
                                            )
                                            AnimSymmetryMode.HORIZONTAL -> FrameAnimBrushes.drawStrokePath(
                                                dc,
                                                FrameAnimBrushes.buildHoldSnapPath(res, flipY = true, artW = artW.toFloat(), artH = artH.toFloat()),
                                                brushStyle, brushColor, brushSize, brushAlpha, isEraser = false,
                                            )
                                            AnimSymmetryMode.QUAD -> {
                                                FrameAnimBrushes.drawStrokePath(
                                                    dc,
                                                    FrameAnimBrushes.buildHoldSnapPath(res, flipX = true, artW = artW.toFloat(), artH = artH.toFloat()),
                                                    brushStyle, brushColor, brushSize, brushAlpha, isEraser = false,
                                                )
                                                FrameAnimBrushes.drawStrokePath(
                                                    dc,
                                                    FrameAnimBrushes.buildHoldSnapPath(res, flipY = true, artW = artW.toFloat(), artH = artH.toFloat()),
                                                    brushStyle, brushColor, brushSize, brushAlpha, isEraser = false,
                                                )
                                                FrameAnimBrushes.drawStrokePath(
                                                    dc,
                                                    FrameAnimBrushes.buildHoldSnapPath(res, flipX = true, flipY = true, artW = artW.toFloat(), artH = artH.toFloat()),
                                                    brushStyle, brushColor, brushSize, brushAlpha, isEraser = false,
                                                )
                                            }
                                        }
                                    }
                                    drawWithAlphaLock(c, drawSnapAction)
                                    canvasRev++
                                }

                                val selInitCenter = if (initSel != null) Offset(initSel.centerX, initSel.centerY) else Offset.Zero
                                val selInitScale = initSel?.scale ?: 1f
                                val selInitRot = initSel?.rotationDeg ?: 0f
                                val selInitDist = max(8f, hypot(startArt.x - selInitCenter.x, startArt.y - selInitCenter.y))
                                val selInitAngle = FrameAnimSelection.computeAngleDeg(selInitCenter, startArt)

                                if (!isTransformingSelection && activeTool == FrameTool.LASSO && activeSelection == null) {
                                    lassoPoints.clear()
                                    lassoPoints.add(startArt)
                                }

                                while (true) {
                                    val shouldWaitSnap = holdToSnap &&
                                        activeTool == FrameTool.BRUSH &&
                                        !isPinching &&
                                        !isTransformingSelection &&
                                        activeSelection == null &&
                                        snappedHoldResult == null &&
                                        rawBrushPoints.size >= 6
                                    val event = if (shouldWaitSnap) {
                                        withTimeoutOrNull(420L) { awaitPointerEvent() }
                                    } else {
                                        awaitPointerEvent()
                                    }
                                    if (event == null) {
                                        val detected = FrameAnimBrushes.detectHoldSnap(rawBrushPoints)
                                        if (detected != null) {
                                            snappedHoldResult = detected
                                            snapBadgeText = "Snap: ${detected.kind.label}"
                                            drawHoldSnapOntoWork(detected)
                                        }
                                        continue
                                    }

                                    val pressedCount = event.changes.count { it.pressed }

                                    if (pressedCount >= 2 || isPinching) {
                                        if (!isPinching) {
                                            if (!isTransformingSelection && undoPushed && undoStack.isNotEmpty()) {
                                                val prev = undoStack.removeAt(undoStack.lastIndex)
                                                val c = AndroidCanvas(workBmp)
                                                c.drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
                                                c.drawBitmap(prev, 0f, 0f, null)
                                                if (!prev.isRecycled) prev.recycle()
                                                canvasRev++
                                            }
                                            shapeStart = null
                                            shapeEnd = null
                                            stabilizerCursorArt = null
                                            snapBadgeText = null
                                            snappedHoldResult = null
                                            lassoPoints.clear()
                                            twoFingerDownMs = System.currentTimeMillis()
                                            twoFingerPanTravel = 0f
                                            twoFingerZoomTravel = 0f
                                            isPinching = true
                                        }
                                        val z = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        twoFingerPanTravel += hypot(pan.x, pan.y)
                                        twoFingerZoomTravel += abs(z - 1f)
                                        if (twoFingerPanTravel > 12f || twoFingerZoomTravel > 0.04f) {
                                            viewZoom = (viewZoom * z).coerceIn(0.7f, 5.0f)
                                            val maxPanX = cw * 0.65f * viewZoom
                                            val maxPanY = ch * 0.65f * viewZoom
                                            viewPan = Offset(
                                                (viewPan.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                                (viewPan.y + pan.y).coerceIn(-maxPanY, maxPanY),
                                            )
                                        }
                                        event.changes.forEach { it.consume() }
                                        if (pressedCount == 0) {
                                            val elapsed = System.currentTimeMillis() - twoFingerDownMs
                                            if (elapsed <= 340L && twoFingerPanTravel < 18f && twoFingerZoomTravel < 0.06f) {
                                                if (activeSelection != null || undoStack.isNotEmpty()) {
                                                    undo()
                                                    onToast("Undo (2 jari)")
                                                }
                                            }
                                            break
                                        }
                                        continue
                                    }

                                    val chg = event.changes.firstOrNull { it.id == firstDown.id } ?: break
                                    if (!chg.pressed) break

                                    val curArt = toArt(chg.position)
                                    if (isTransformingSelection) {
                                        val curSel = activeSelection
                                        if (curSel != null) {
                                            when (transformMode) {
                                                TransformDragMode.MOVE -> {
                                                    val dx = curArt.x - startArt.x
                                                    val dy = curArt.y - startArt.y
                                                    activeSelection = curSel.copy(
                                                        centerX = selInitCenter.x + dx,
                                                        centerY = selInitCenter.y + dy,
                                                    )
                                                }
                                                TransformDragMode.SCALE -> {
                                                    val curDist = max(4f, hypot(curArt.x - selInitCenter.x, curArt.y - selInitCenter.y))
                                                    val nextScale = (selInitScale * (curDist / selInitDist)).coerceIn(0.12f, 5f)
                                                    activeSelection = curSel.copy(scale = nextScale)
                                                }
                                                TransformDragMode.ROTATE -> {
                                                    val curAngle = FrameAnimSelection.computeAngleDeg(selInitCenter, curArt)
                                                    val nextRot = FrameAnimSelection.snapRotation(selInitRot + (curAngle - selInitAngle))
                                                    activeSelection = curSel.copy(rotationDeg = nextRot)
                                                }
                                                TransformDragMode.NONE -> {}
                                            }
                                        }
                                        chg.consume()
                                        continue
                                    }

                                    if (activeSelection != null) {
                                        chg.consume()
                                        continue
                                    }

                                    when (activeTool) {
                                        FrameTool.BRUSH, FrameTool.ERASER -> {
                                            val isEraser = activeTool == FrameTool.ERASER
                                            val canIncrementalFast = (isEraser || (brushStyle == AnimBrushStyle.INK && brushAlpha >= 0.99f)) &&
                                                !activeLayer.alphaLock
                                            if (!undoPushed) {
                                                pushUndoSnapshot()
                                                undoPushed = true
                                                rawBrushPoints.clear()
                                                rawBrushPoints.add(startArt)
                                                strokePath = AndroidPath().apply { moveTo(startArt.x, startArt.y) }
                                                symPaths = FrameAnimBrushes.mirrorPoints(startArt, artW.toFloat(), artH.toFloat(), symmetryMode)
                                                    .map { mp -> AndroidPath().apply { moveTo(mp.x, mp.y) } }
                                                val c = AndroidCanvas(workBmp)
                                                val drawDotAction: (AndroidCanvas) -> Unit = { dc ->
                                                    FrameAnimBrushes.drawDot(dc, startArt.x, startArt.y, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                    FrameAnimBrushes.mirrorPoints(startArt, artW.toFloat(), artH.toFloat(), symmetryMode).forEach { mp ->
                                                        FrameAnimBrushes.drawDot(dc, mp.x, mp.y, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                    }
                                                }
                                                if (isEraser) drawDotAction(c) else drawWithAlphaLock(c, drawDotAction)
                                            }

                                            val activeSnap = snappedHoldResult
                                            if (activeSnap != null && !isEraser) {
                                                val updatedSnap = when (activeSnap.kind) {
                                                    SnappedShapeKind.LINE -> activeSnap.copy(end = curArt)
                                                    SnappedShapeKind.CIRCLE -> {
                                                        val r = max(10f, hypot(curArt.x - activeSnap.center.x, curArt.y - activeSnap.center.y))
                                                        activeSnap.copy(rx = r, ry = r)
                                                    }
                                                    SnappedShapeKind.ELLIPSE -> {
                                                        val dx = max(10f, abs(curArt.x - activeSnap.center.x))
                                                        val dy = max(10f, abs(curArt.y - activeSnap.center.y))
                                                        activeSnap.copy(rx = dx, ry = dy)
                                                    }
                                                }
                                                snappedHoldResult = updatedSnap
                                                drawHoldSnapOntoWork(updatedSnap)
                                                prevArt = curArt
                                            } else {
                                                val nextSmoothed = FrameAnimBrushes.stabilizePoint(smoothedArt, curArt, stabilizer)
                                                if (stabilizer > 0.12f) stabilizerCursorArt = nextSmoothed
                                                val stepDist = hypot(nextSmoothed.x - prevArt.x, nextSmoothed.y - prevArt.y)
                                                if (stepDist >= 1.5f) {
                                                    rawBrushPoints.add(nextSmoothed)
                                                    val mid = Offset((prevArt.x + nextSmoothed.x) * 0.5f, (prevArt.y + nextSmoothed.y) * 0.5f)
                                                    val symPrev = FrameAnimBrushes.mirrorPoints(prevArt, artW.toFloat(), artH.toFloat(), symmetryMode)
                                                    val symMid = FrameAnimBrushes.mirrorPoints(mid, artW.toFloat(), artH.toFloat(), symmetryMode)
                                                    val c = AndroidCanvas(workBmp)
                                                    if (canIncrementalFast) {
                                                        val seg = AndroidPath().apply {
                                                            moveTo(prevArt.x, prevArt.y)
                                                            quadTo(prevArt.x, prevArt.y, mid.x, mid.y)
                                                        }
                                                        FrameAnimBrushes.drawStrokePath(c, seg, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                        for (si in symPaths.indices) {
                                                            val mSeg = AndroidPath().apply {
                                                                moveTo(symPrev[si].x, symPrev[si].y)
                                                                quadTo(symPrev[si].x, symPrev[si].y, symMid[si].x, symMid[si].y)
                                                            }
                                                            FrameAnimBrushes.drawStrokePath(c, mSeg, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                            symPaths[si].quadTo(symPrev[si].x, symPrev[si].y, symMid[si].x, symMid[si].y)
                                                        }
                                                        strokePath?.quadTo(prevArt.x, prevArt.y, mid.x, mid.y)
                                                    } else {
                                                        strokePath?.quadTo(prevArt.x, prevArt.y, mid.x, mid.y)
                                                        for (si in symPaths.indices) {
                                                            symPaths[si].quadTo(symPrev[si].x, symPrev[si].y, symMid[si].x, symMid[si].y)
                                                        }
                                                        val cleanSnap = undoStack.lastOrNull()
                                                        if (cleanSnap != null && !cleanSnap.isRecycled) {
                                                            c.drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
                                                            c.drawBitmap(cleanSnap, 0f, 0f, null)
                                                        }
                                                        val drawStrokeAction: (AndroidCanvas) -> Unit = { dc ->
                                                            strokePath?.let {
                                                                FrameAnimBrushes.drawStrokePath(dc, it, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                            }
                                                            symPaths.forEach { mp ->
                                                                FrameAnimBrushes.drawStrokePath(dc, mp, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                            }
                                                        }
                                                        if (isEraser) drawStrokeAction(c) else drawWithAlphaLock(c, drawStrokeAction)
                                                    }
                                                    prevArt = nextSmoothed
                                                    smoothedArt = nextSmoothed
                                                    canvasRev++
                                                }
                                            }
                                        }
                                        FrameTool.LASSO -> {
                                            val last = lassoPoints.lastOrNull() ?: startArt
                                            if (hypot(curArt.x - last.x, curArt.y - last.y) >= 4f) {
                                                lassoPoints.add(curArt)
                                            }
                                        }
                                        FrameTool.MOVE -> {
                                            if (!undoPushed) {
                                                pushUndoSnapshot()
                                                undoPushed = true
                                            }
                                            val dx = curArt.x - prevArt.x
                                            val dy = curArt.y - prevArt.y
                                            if (abs(dx) > 0.25f || abs(dy) > 0.25f) {
                                                moveDx += dx
                                                moveDy += dy
                                                val cleanSnap = undoStack.lastOrNull()
                                                if (cleanSnap != null && !cleanSnap.isRecycled) {
                                                    val c = AndroidCanvas(workBmp)
                                                    c.drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
                                                    c.drawBitmap(cleanSnap, moveDx, moveDy, AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG))
                                                } else {
                                                    FrameAnimEngine.shiftLayerBitmap(workBmp, dx, dy)
                                                }
                                                prevArt = curArt
                                                canvasRev++
                                            }
                                        }
                                        FrameTool.SHAPE -> {
                                            if (!undoPushed) {
                                                pushUndoSnapshot()
                                                undoPushed = true
                                                shapeStart = startArt
                                            }
                                            shapeEndArt = curArt
                                            shapeEnd = curArt
                                        }
                                        FrameTool.FILL, FrameTool.PICKER, FrameTool.TEXT -> {}
                                    }
                                    chg.consume()
                                }

                                stabilizerCursorArt = null
                                snapBadgeText = null
                                if (!isPinching && !isTransformingSelection && activeSelection == null) {
                                    when (activeTool) {
                                        FrameTool.BRUSH, FrameTool.ERASER -> {
                                            val isEraser = activeTool == FrameTool.ERASER
                                            val committedSnap = snappedHoldResult
                                            if (committedSnap != null && !isEraser) {
                                                drawHoldSnapOntoWork(committedSnap)
                                            } else {
                                                val c = AndroidCanvas(workBmp)
                                                if (!undoPushed) {
                                                    pushUndoSnapshot()
                                                    val dotAction: (AndroidCanvas) -> Unit = { dc ->
                                                        FrameAnimBrushes.drawDot(dc, startArt.x, startArt.y, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                        FrameAnimBrushes.mirrorPoints(startArt, artW.toFloat(), artH.toFloat(), symmetryMode).forEach { mp ->
                                                            FrameAnimBrushes.drawDot(dc, mp.x, mp.y, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                        }
                                                    }
                                                    if (isEraser) dotAction(c) else drawWithAlphaLock(c, dotAction)
                                                } else {
                                                    val cleanSnap = undoStack.lastOrNull()
                                                    if (cleanSnap != null && !cleanSnap.isRecycled) {
                                                        c.drawColor(AndroidColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
                                                        c.drawBitmap(cleanSnap, 0f, 0f, null)
                                                    }
                                                    strokePath?.lineTo(prevArt.x, prevArt.y)
                                                    val symEnd = FrameAnimBrushes.mirrorPoints(prevArt, artW.toFloat(), artH.toFloat(), symmetryMode)
                                                    for (si in symPaths.indices) {
                                                        symPaths[si].lineTo(symEnd[si].x, symEnd[si].y)
                                                    }
                                                    val finishStrokeAction: (AndroidCanvas) -> Unit = { dc ->
                                                        strokePath?.let {
                                                            FrameAnimBrushes.drawStrokePath(dc, it, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                        }
                                                        symPaths.forEach { mp ->
                                                            FrameAnimBrushes.drawStrokePath(dc, mp, brushStyle, brushColor, brushSize, brushAlpha, isEraser)
                                                        }
                                                    }
                                                    if (isEraser) finishStrokeAction(c) else drawWithAlphaLock(c, finishStrokeAction)
                                                }
                                            }
                                            if (!isEraser) pushRecentColor(brushColor)
                                            canvasRev++
                                            flushActiveLayer()
                                        }
                                        FrameTool.LASSO -> {
                                            val pts = lassoPoints.toList()
                                            lassoPoints.clear()
                                            val extracted = FrameAnimSelection.extractLassoSelection(workBmp, pts)
                                            if (extracted == null) {
                                                if (pts.size > 4) onToast("Area kosong")
                                            } else {
                                                val (sel, lassoPath) = extracted
                                                pushUndoSnapshot()
                                                FrameAnimSelection.clearPathFromBitmap(workBmp, lassoPath)
                                                activeSelection = sel
                                                canvasRev++
                                            }
                                        }
                                        FrameTool.FILL -> {
                                            pushUndoSnapshot()
                                            var anyChanged = floodFillAt(startArt.x.roundToInt(), startArt.y.roundToInt(), brushColor.toArgb())
                                            FrameAnimBrushes.mirrorPoints(startArt, artW.toFloat(), artH.toFloat(), symmetryMode).forEach { mp ->
                                                if (floodFillAt(mp.x.roundToInt(), mp.y.roundToInt(), brushColor.toArgb())) {
                                                    anyChanged = true
                                                }
                                            }
                                            if (anyChanged) {
                                                pushRecentColor(brushColor)
                                                flushActiveLayer()
                                            } else if (undoStack.isNotEmpty()) {
                                                val unused = undoStack.removeAt(undoStack.lastIndex)
                                                if (!unused.isRecycled) unused.recycle()
                                            }
                                        }
                                        FrameTool.MOVE -> {
                                            if (undoPushed) flushActiveLayer()
                                        }
                                        FrameTool.SHAPE -> {
                                            shapeStart = null
                                            shapeEnd = null
                                            if (undoPushed) {
                                                val c = AndroidCanvas(workBmp)
                                                val paint = FrameAnimBrushes.createShapePaint(
                                                    brushColor,
                                                    brushSize,
                                                    brushAlpha,
                                                    filledShape && shapeSubTool != ShapeSubTool.LINE,
                                                )
                                                fun commitShape(dc: AndroidCanvas, a: Offset, b: Offset) {
                                                    when (shapeSubTool) {
                                                        ShapeSubTool.LINE -> dc.drawLine(a.x, a.y, b.x, b.y, paint)
                                                        ShapeSubTool.CIRCLE -> {
                                                            val r = hypot(b.x - a.x, b.y - a.y)
                                                            dc.drawCircle(a.x, a.y, r, paint)
                                                        }
                                                        ShapeSubTool.RECT -> {
                                                            val r = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
                                                            dc.drawRoundRect(r, 12f, 12f, paint)
                                                        }
                                                    }
                                                }
                                                drawWithAlphaLock(c) { dc ->
                                                    commitShape(dc, startArt, shapeEndArt)
                                                    val symA = FrameAnimBrushes.mirrorPoints(startArt, artW.toFloat(), artH.toFloat(), symmetryMode)
                                                    val symB = FrameAnimBrushes.mirrorPoints(shapeEndArt, artW.toFloat(), artH.toFloat(), symmetryMode)
                                                    for (si in symA.indices) {
                                                        commitShape(dc, symA[si], symB[si])
                                                    }
                                                }
                                                pushRecentColor(brushColor)
                                                canvasRev++
                                                flushActiveLayer()
                                            }
                                        }
                                        FrameTool.PICKER, FrameTool.TEXT -> {}
                                    }
                                } else {
                                    lassoPoints.clear()
                                }
                            }
                        },
                ) {
                    val rect = artRect(size.width, size.height)
                    val rw = rect.width()
                    val rh = rect.height()

                    // 1. Paper / Checkerboard inside aspect-ratio artboard
                    if (fa.paperColor == "transparent") {
                        val cols = if (artW >= artH) 14 else 10
                        val cell = rw / cols
                        val rows = max(1, (rh / cell).roundToInt())
                        val cA = Color(0xFF1E222D)
                        val cB = Color(0xFF282D3B)
                        for (r in 0 until rows) {
                            for (col in 0 until cols) {
                                val top = rect.top + r * cell
                                val hClip = min(cell + 0.5f, rect.bottom - top)
                                if (hClip > 0f) {
                                    drawRect(
                                        if ((r + col) % 2 == 0) cA else cB,
                                        topLeft = Offset(rect.left + col * cell, top),
                                        size = Size(min(cell + 0.5f, rect.right - (rect.left + col * cell)), hClip),
                                    )
                                }
                            }
                        }
                    } else {
                        val bgInt = runCatching { AndroidColor.parseColor(fa.paperColor) }.getOrDefault(AndroidColor.WHITE)
                        drawRect(Color(bgInt), topLeft = Offset(rect.left, rect.top), size = Size(rw, rh))
                    }

                    // Artboard subtle frame
                    drawRect(Color(0x55FFFFFF), topLeft = Offset(rect.left, rect.top), size = Size(rw, rh), style = Stroke(1.8f))

                    // 2. Static Background (All Frames) + Rotoscoping Guide + Onion Skin + Blended Active Layers
                    drawIntoCanvas { c ->
                        if (!playing && fa.staticBgEnabled && fa.staticBgVisible && fa.staticBgOpacity > 0.01f) {
                            FrameAnimEngine.getBitmap(FrameAnimEngine.staticBgFile(context, fa.animDirId))?.let { bgBmp ->
                                val bgPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
                                    alpha = (fa.staticBgOpacity * 255f).roundToInt().coerceIn(0, 255)
                                }
                                c.nativeCanvas.drawBitmap(bgBmp, null, rect, bgPaint)
                            }
                        }

                        if (!playing && fa.rotoEnabled && fa.rotoVisible && fa.rotoFrameCount > 0) {
                            FrameAnimEngine.getRotoBitmap(context, fa, safeFrameIdx)?.let { rotoBmp ->
                                val rotoPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
                                    alpha = (fa.rotoOpacity * 255f).roundToInt().coerceIn(10, 235)
                                }
                                c.nativeCanvas.drawBitmap(rotoBmp, null, rect, rotoPaint)
                            }
                        }

                        if (!playing && onionSkin && fa.frames.size >= 2) {
                            val seenIndices = mutableSetOf(safeFrameIdx)
                            // Previous frames (warm magenta/rose, outermost first, background-free)
                            val prevSteps = min(onionPrevCount, fa.frames.size - 1)
                            for (step in prevSteps downTo 1) {
                                val prevIdx = ((safeFrameIdx - step) % fa.frames.size + fa.frames.size) % fa.frames.size
                                if (!seenIndices.add(prevIdx)) continue
                                val prevF = fa.frames[prevIdx]
                                val fade = (1f - (step - 1) * 0.30f).coerceIn(0.25f, 1f)
                                FrameAnimEngine.getOnionBitmap(context, fa, prevF.id)?.let { pBmp ->
                                    val pPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
                                        alpha = (255f * onionOpacity * fade).roundToInt().coerceIn(14, 210)
                                        colorFilter = android.graphics.ColorMatrixColorFilter(
                                            android.graphics.ColorMatrix(
                                                floatArrayOf(
                                                    0f, 0f, 0f, 0f, 255f,
                                                    0f, 0f, 0f, 0f, 92f,
                                                    0f, 0f, 0f, 0f, 138f,
                                                    0f, 0f, 0f, 1f, 0f,
                                                ),
                                            ),
                                        )
                                    }
                                    c.nativeCanvas.drawBitmap(pBmp, null, rect, pPaint)
                                }
                            }
                            // Next frames (cool cyan, outermost first, background-free)
                            val nextSteps = min(onionNextCount, fa.frames.size - 1)
                            for (step in nextSteps downTo 1) {
                                val nextIdx = (safeFrameIdx + step) % fa.frames.size
                                if (!seenIndices.add(nextIdx)) continue
                                val nextF = fa.frames[nextIdx]
                                val fade = (1f - (step - 1) * 0.32f).coerceIn(0.25f, 1f)
                                FrameAnimEngine.getOnionBitmap(context, fa, nextF.id)?.let { nBmp ->
                                    val nPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
                                        alpha = (255f * onionOpacity * 0.85f * fade).roundToInt().coerceIn(12, 190)
                                        colorFilter = android.graphics.ColorMatrixColorFilter(
                                            android.graphics.ColorMatrix(
                                                floatArrayOf(
                                                    0f, 0f, 0f, 0f, 0f,
                                                    0f, 0f, 0f, 0f, 202f,
                                                    0f, 0f, 0f, 0f, 224f,
                                                    0f, 0f, 0f, 1f, 0f,
                                                ),
                                            ),
                                        )
                                    }
                                    c.nativeCanvas.drawBitmap(nBmp, null, rect, nPaint)
                                }
                            }
                        }

                        if (playing) {
                            val bmp = FrameAnimEngine.getBitmap(FrameAnimEngine.compositeFile(context, fa.animDirId, playbackFrame.id))
                            if (bmp != null && !bmp.isRecycled) {
                                val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
                                val cam = fa.evaluateCamera(playTimeSec)
                                c.nativeCanvas.save()
                                c.nativeCanvas.clipRect(rect)
                                if (cam.scale != 1f || cam.panXFrac != 0f || cam.panYFrac != 0f) {
                                    c.nativeCanvas.translate(cam.panXFrac * rw, cam.panYFrac * rh)
                                    c.nativeCanvas.scale(cam.scale, cam.scale, rect.centerX(), rect.centerY())
                                }
                                if (spec.appearance.flipX) c.nativeCanvas.scale(-1f, 1f, rect.centerX(), rect.centerY())
                                c.nativeCanvas.drawBitmap(bmp, null, rect, p)
                                c.nativeCanvas.restore()
                            }
                        } else {
                            val layerPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
                            fa.layers.forEach { l ->
                                if (!l.visible || l.opacity <= 0.01f) return@forEach
                                val bmp = if (l.id == activeLayer.id) {
                                    workBmp
                                } else {
                                    FrameAnimEngine.getBitmap(FrameAnimEngine.layerFile(context, fa.animDirId, activeFrame.id, l.id))
                                }
                                layerPaint.alpha = (l.opacity * 255f).roundToInt().coerceIn(0, 255)
                                layerPaint.blendMode = l.blendMode.androidBlendMode
                                if (bmp != null && !bmp.isRecycled) {
                                    FrameAnimEffects.drawLayerWithEffect(c.nativeCanvas, bmp, rect, layerPaint, l.effect)
                                }
                                if (l.id == activeLayer.id) {
                                    val sel = activeSelection
                                    if (sel != null && !sel.floatingBmp.isRecycled) {
                                        val m = FrameAnimSelection.buildMatrix(sel, rw / artW, rh / artH, rect.left, rect.top)
                                        c.nativeCanvas.drawBitmap(sel.floatingBmp, m, layerPaint)
                                    }
                                }
                            }
                            if (fa.fxPreset != AnimFxPreset.NONE) {
                                val progress01 = (safeFrameIdx + 0.5f) / fa.frames.size.coerceAtLeast(1).toFloat()
                                FrameAnimEffects.drawFxOverlay(c.nativeCanvas, rect, fa.fxPreset, fa.fxIntensity, progress01)
                            }
                        }
                    }

                    // 3. Stage Guides (Rule of Thirds or Square Grid)
                    if (!playing && gridMode != StageGridMode.OFF) {
                        val guideColor = Color(0x4D80E8FF)
                        when (gridMode) {
                            StageGridMode.THIRDS -> {
                                listOf(1f / 3f, 2f / 3f).forEach { frac ->
                                    val x = rect.left + rw * frac
                                    val y = rect.top + rh * frac
                                    drawLine(guideColor, Offset(x, rect.top), Offset(x, rect.bottom), strokeWidth = 1.4f)
                                    drawLine(guideColor, Offset(rect.left, y), Offset(rect.right, y), strokeWidth = 1.4f)
                                }
                                drawLine(Color(0x77FFFFFF), Offset(rect.centerX() - 10f, rect.centerY()), Offset(rect.centerX() + 10f, rect.centerY()), strokeWidth = 1.5f)
                                drawLine(Color(0x77FFFFFF), Offset(rect.centerX(), rect.centerY() - 10f), Offset(rect.centerX(), rect.centerY() + 10f), strokeWidth = 1.5f)
                            }
                            StageGridMode.GRID -> {
                                val stepPx = min(rw, rh) / 6f
                                if (stepPx >= 12f) {
                                    var x = rect.left + stepPx
                                    while (x < rect.right - 2f) {
                                        drawLine(guideColor, Offset(x, rect.top), Offset(x, rect.bottom), strokeWidth = 1f)
                                        x += stepPx
                                    }
                                    var y = rect.top + stepPx
                                    while (y < rect.bottom - 2f) {
                                        drawLine(guideColor, Offset(rect.left, y), Offset(rect.right, y), strokeWidth = 1f)
                                        y += stepPx
                                    }
                                }
                                drawLine(Color(0x6600CAE0), Offset(rect.centerX(), rect.top), Offset(rect.centerX(), rect.bottom), strokeWidth = 1.6f)
                                drawLine(Color(0x6600CAE0), Offset(rect.left, rect.centerY()), Offset(rect.right, rect.centerY()), strokeWidth = 1.6f)
                            }
                            StageGridMode.OFF -> {}
                        }
                    }

                    // 4. Symmetry axes
                    if (!playing && symmetryMode != AnimSymmetryMode.OFF) {
                        if (symmetryMode == AnimSymmetryMode.VERTICAL || symmetryMode == AnimSymmetryMode.QUAD) {
                            drawLine(
                                Color(0x8800CAE0),
                                Offset(rect.centerX(), rect.top),
                                Offset(rect.centerX(), rect.bottom),
                                strokeWidth = 2f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                            )
                        }
                        if (symmetryMode == AnimSymmetryMode.HORIZONTAL || symmetryMode == AnimSymmetryMode.QUAD) {
                            drawLine(
                                Color(0x8800CAE0),
                                Offset(rect.left, rect.centerY()),
                                Offset(rect.right, rect.centerY()),
                                strokeWidth = 2f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                            )
                        }
                    }

                    // 5. Live Shape preview
                    val sa = shapeStart
                    val sb = shapeEnd
                    if (sa != null && sb != null && !playing) {
                        val sx = rw / artW
                        val sy = rh / artH
                        val col = brushColor.copy(alpha = brushAlpha)
                        val st = Stroke(width = brushSize * sx)
                        fun previewArt(artA: Offset, artB: Offset) {
                            val p1 = Offset(rect.left + artA.x * sx, rect.top + artA.y * sy)
                            val p2 = Offset(rect.left + artB.x * sx, rect.top + artB.y * sy)
                            when (shapeSubTool) {
                                ShapeSubTool.LINE -> drawLine(col, p1, p2, strokeWidth = brushSize * sx)
                                ShapeSubTool.CIRCLE -> {
                                    val r = hypot(p2.x - p1.x, p2.y - p1.y)
                                    if (filledShape) drawCircle(col, r, p1) else drawCircle(col, r, p1, style = st)
                                }
                                ShapeSubTool.RECT -> {
                                    val tl = Offset(min(p1.x, p2.x), min(p1.y, p2.y))
                                    val sz = Size(abs(p2.x - p1.x), abs(p2.y - p1.y))
                                    if (filledShape) drawRect(col, tl, sz) else drawRect(col, tl, sz, style = st)
                                }
                            }
                        }
                        previewArt(sa, sb)
                        val symA = FrameAnimBrushes.mirrorPoints(sa, artW.toFloat(), artH.toFloat(), symmetryMode)
                        val symB = FrameAnimBrushes.mirrorPoints(sb, artW.toFloat(), artH.toFloat(), symmetryMode)
                        for (si in symA.indices) {
                            previewArt(symA[si], symB[si])
                        }
                    }

                    // 6. Active Stabilizer reticle while drawing
                    val stabPos = stabilizerCursorArt
                    if (stabPos != null && !playing) {
                        val sx = rw / artW
                        val sy = rh / artH
                        val cx = rect.left + stabPos.x * sx
                        val cy = rect.top + stabPos.y * sy
                        drawCircle(Color(0xAA00CAE0), radius = max(5f, brushSize * sx * 0.5f), center = Offset(cx, cy), style = Stroke(1.8f))
                    }

                    // 7. Phase 3 Live Lasso Path + Transform Box Overlay
                    if (!playing && lassoPoints.size >= 2) {
                        val sx = rw / artW
                        val sy = rh / artH
                        val cp = ComposePath().apply {
                            val p0 = lassoPoints.first()
                            moveTo(rect.left + p0.x * sx, rect.top + p0.y * sy)
                            for (i in 1 until lassoPoints.size) {
                                val pt = lassoPoints[i]
                                lineTo(rect.left + pt.x * sx, rect.top + pt.y * sy)
                            }
                        }
                        drawPath(cp, Color(0x2800CAE0))
                        drawPath(
                            cp,
                            Color(0xFF00CAE0),
                            style = Stroke(width = 2.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f))),
                        )
                    }

                    val selOverlay = activeSelection
                    if (!playing && selOverlay != null) {
                        val sx = rw / artW
                        val sy = rh / artH
                        fun toScreen(artPt: Offset) = Offset(rect.left + artPt.x * sx, rect.top + artPt.y * sy)
                        val hw = max(12f, selOverlay.baseWidth * selOverlay.scale * 0.5f)
                        val hh = max(12f, selOverlay.baseHeight * selOverlay.scale * 0.5f)
                        val corners = listOf(
                            toScreen(FrameAnimSelection.localToArtCoords(selOverlay, Offset(-hw, -hh))),
                            toScreen(FrameAnimSelection.localToArtCoords(selOverlay, Offset(hw, -hh))),
                            toScreen(FrameAnimSelection.localToArtCoords(selOverlay, Offset(hw, hh))),
                            toScreen(FrameAnimSelection.localToArtCoords(selOverlay, Offset(-hw, hh))),
                        )
                        val boxPath = ComposePath().apply {
                            moveTo(corners[0].x, corners[0].y)
                            lineTo(corners[1].x, corners[1].y)
                            lineTo(corners[2].x, corners[2].y)
                            lineTo(corners[3].x, corners[3].y)
                            close()
                        }
                        drawPath(boxPath, Color(0xAA000000), style = Stroke(3.6f))
                        drawPath(
                            boxPath,
                            Color(0xFF00CAE0),
                            style = Stroke(2.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))),
                        )

                        // Top rotation stem & knob
                        val topMid = toScreen(FrameAnimSelection.localToArtCoords(selOverlay, Offset(0f, -hh)))
                        val rotateStemArt = (26.dp.toPx() / sx).coerceAtLeast(18f)
                        val rotKnob = toScreen(FrameAnimSelection.localToArtCoords(selOverlay, Offset(0f, -hh - rotateStemArt)))
                        drawLine(Color(0xFF00CAE0), topMid, rotKnob, strokeWidth = 2f)
                        drawCircle(Color(0xFF00CAE0), radius = 8.dp.toPx(), center = rotKnob)
                        drawCircle(Color(0xFF10131B), radius = 4.5.dp.toPx(), center = rotKnob)

                        // 4 corner scale handles
                        corners.forEach { corner ->
                            drawCircle(Color.White, radius = 6.5.dp.toPx(), center = corner)
                            drawCircle(Color(0xFF00CAE0), radius = 6.5.dp.toPx(), center = corner, style = Stroke(2.2f))
                        }
                    }
                }

                // HUD: Frame, Layer & active mode badge (top-left)
                if (!zenMode) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 10.dp, top = 8.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isScrubbing) Color(0xDD18363E) else Color(0xB8141720))
                            .border(
                                if (isScrubbing) 1.dp else 0.dp,
                                if (isScrubbing) Palette.Accent else Color.Transparent,
                                RoundedCornerShape(14.dp),
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        val displayIdx = if (playing) playbackFrameIdx else safeFrameIdx
                        val badges = buildString {
                            if (isScrubbing) append("Flipbook • ")
                            if (activeLayer.alphaLock) append(" • Lock")
                            if (activeLayer.blendMode != AnimBlendMode.NORMAL) append(" • ${activeLayer.blendMode.label}")
                            if (symmetryMode != AnimSymmetryMode.OFF) append(" • Sym ${symmetryMode.shortLabel}")
                        }
                        val hudText = if (isScrubbing) {
                            "Flipbook F${displayIdx + 1}/${fa.frames.size}"
                        } else {
                            "F${displayIdx + 1}/${fa.frames.size} • ${activeLayer.name}$badges"
                        }
                        Text(
                            hudText,
                            style = Type.Tiny.copy(
                                color = if (isScrubbing) Palette.Accent else Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.5.sp,
                            ),
                        )
                    }
                }

                // Live Hold-to-Snap feedback pill
                if (!zenMode && snapBadgeText != null) {
                    Row(
                        Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 42.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xEE18363E))
                            .border(1.dp, Palette.Accent, RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Glyph(LucideIcons.Magnet, Palette.Accent, size = 12.dp)
                        Text(snapBadgeText!!, style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                    }
                }

                // Stage Top-Right Quick Controls + Zen Mode toggle
                Row(
                    Modifier.align(Alignment.TopEnd).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!zenMode) {
                        if (abs(viewZoom - 1f) > 0.05f || viewPan != Offset.Zero) {
                            Row(
                                Modifier
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(Color(0xCC18363E))
                                    .border(1.dp, Palette.Accent, RoundedCornerShape(15.dp))
                                    .clickable {
                                        viewZoom = 1f
                                        viewPan = Offset.Zero
                                    }
                                    .testTag("anim_zoom_reset_btn")
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Glyph(LucideIcons.ZoomIn, Palette.Accent, size = 12.dp)
                                Text("${(viewZoom * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                            }
                        }
                        StageIconChip(LucideIcons.Layers, onionSkin, "Onion Skin") { onionSkin = !onionSkin }
                        StageIconChip(
                            LucideIcons.Sparkles,
                            activePopover == StagePopover.FX || fa.fxPreset != AnimFxPreset.NONE,
                            "Efek FX",
                        ) {
                            activePopover = if (activePopover == StagePopover.FX) StagePopover.NONE else StagePopover.FX
                        }
                        StageIconChip(
                            LucideIcons.Camera,
                            activePopover == StagePopover.CAMERA || fa.cameraPreset != AnimCameraPreset.NONE,
                            "Kamera",
                        ) {
                            activePopover = if (activePopover == StagePopover.CAMERA) StagePopover.NONE else StagePopover.CAMERA
                        }
                        StageIconChip(
                            LucideIcons.SlidersHorizontal,
                            activePopover == StagePopover.STAGE || gridMode != StageGridMode.OFF || symmetryMode != AnimSymmetryMode.OFF,
                            "Stage Settings",
                        ) {
                            activePopover = if (activePopover == StagePopover.STAGE) StagePopover.NONE else StagePopover.STAGE
                        }
                        StageIconChip(LucideIcons.Palette, fa.paperColor != "transparent", "Paper") {
                            activePopover = StagePopover.NONE
                            showPaperMenu = true
                        }
                    }
                    StageIconChip(
                        icon = if (zenMode) LucideIcons.Minimize else LucideIcons.Expand,
                        active = zenMode,
                        description = if (zenMode) "Show tools" else "Fullscreen canvas",
                    ) {
                        activePopover = StagePopover.NONE
                        zenMode = !zenMode
                    }
                }

                // Floating Top-Right Stage & Onion Skin Settings Popover
                if (!zenMode) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = activePopover == StagePopover.STAGE,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 46.dp, end = 8.dp),
                    ) {
                        StageSettingsPopover(
                            onionSkin = onionSkin,
                            onToggleOnionSkin = { onionSkin = !onionSkin },
                            onionPrevCount = onionPrevCount,
                            onSelectOnionPrevCount = {
                                onionPrevCount = it
                                if (it > 0 && !onionSkin) onionSkin = true
                            },
                            onionNextCount = onionNextCount,
                            onSelectOnionNextCount = {
                                onionNextCount = it
                                if (it > 0 && !onionSkin) onionSkin = true
                            },
                            onionOpacity = onionOpacity,
                            onOnionOpacityChange = { onionOpacity = it },
                            gridMode = gridMode,
                            onSelectGridMode = { gridMode = it },
                            symmetryMode = symmetryMode,
                            onSelectSymmetryMode = { symmetryMode = it },
                            onClose = { activePopover = StagePopover.NONE },
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = activePopover == StagePopover.CAMERA,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 46.dp, end = 8.dp),
                    ) {
                        StageCameraPopover(
                            cameraPreset = fa.cameraPreset,
                            cameraIntensity = fa.cameraIntensity,
                            onSelectPreset = { preset ->
                                updateFrameAnim({ it.copy(cameraPresetId = preset.id) })
                            },
                            onIntensityChange = { v ->
                                updateFrameAnim({ it.copy(cameraIntensity = v) })
                            },
                            onClose = { activePopover = StagePopover.NONE },
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = activePopover == StagePopover.FX,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 46.dp, end = 8.dp),
                    ) {
                        StageFxPopover(
                            fxPreset = fa.fxPreset,
                            fxIntensity = fa.fxIntensity,
                            onSelectPreset = { preset ->
                                updateFrameAnim({ it.copy(fxPresetId = preset.id) }, rebuildAll = true)
                            },
                            onIntensityChange = { v ->
                                updateFrameAnim({ it.copy(fxIntensity = v) })
                            },
                            onIntensityChangeFinished = {
                                val snapFa = fa
                                scope.launch {
                                    withContext(Threads.thumbnails) { FrameAnimEngine.rebuildAllComposites(context, snapFa) }
                                    FrameAnimEngine.cacheVersion.intValue++
                                }
                            },
                            onClose = { activePopover = StagePopover.NONE },
                        )
                    }
                }

                // Left Floating Tool Rail + Tool/Color Popovers (hidden in Zen Mode)
                if (!zenMode) {
                    Row(
                        Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Floating Vertical Icon Rail
                        Column(
                            Modifier
                                .width(44.dp)
                                .heightIn(max = 430.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color(0xDC141721))
                                .border(1.dp, Color(0xFF2B3142), RoundedCornerShape(22.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            val brushIcon = when (brushStyle) {
                                AnimBrushStyle.INK -> LucideIcons.Paintbrush
                                AnimBrushStyle.PENCIL -> LucideIcons.Pencil
                                AnimBrushStyle.MARKER -> LucideIcons.Blend
                                AnimBrushStyle.GLOW -> LucideIcons.Sparkles
                            }
                            val shapeIcon = when (shapeSubTool) {
                                ShapeSubTool.LINE -> LucideIcons.Minus
                                ShapeSubTool.CIRCLE -> LucideIcons.Circle
                                ShapeSubTool.RECT -> LucideIcons.Square
                            }
                            listOf(
                                Triple(FrameTool.BRUSH, brushIcon, "Brush"),
                                Triple(FrameTool.ERASER, LucideIcons.Eraser, "Eraser"),
                                Triple(FrameTool.FILL, LucideIcons.PaintBucket, "Fill"),
                                Triple(FrameTool.LASSO, LucideIcons.CircleDashed, "Lasso"),
                                Triple(FrameTool.MOVE, LucideIcons.Maximize, "Move Layer"),
                                Triple(FrameTool.SHAPE, shapeIcon, "Shapes"),
                                Triple(FrameTool.TEXT, LucideIcons.Type, "Teks & Balon"),
                                Triple(FrameTool.PICKER, LucideIcons.Pipette, "Eyedropper"),
                            ).forEach { (tool, icon, desc) ->
                                val selected = activeTool == tool
                                Box(
                                    Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) Palette.Accent else Color.Transparent)
                                        .clickable {
                                            if (tool != FrameTool.LASSO && tool != FrameTool.MOVE) {
                                                commitActiveSelection(flush = true)
                                            }
                                            if (tool == FrameTool.TEXT) {
                                                activeTool = FrameTool.TEXT
                                                activePopover = StagePopover.NONE
                                                textInsertPosArt = null
                                                showTextSheet = true
                                            } else if (activeTool == tool && tool != FrameTool.PICKER && tool != FrameTool.MOVE && tool != FrameTool.LASSO) {
                                                activePopover = if (activePopover == StagePopover.TOOL) StagePopover.NONE else StagePopover.TOOL
                                            } else {
                                                activeTool = tool
                                                activePopover = if (tool == FrameTool.SHAPE) StagePopover.TOOL else StagePopover.NONE
                                            }
                                        }
                                        .testTag("anim_tool_${tool.name.lowercase()}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Glyph(icon, if (selected) Palette.OnAccent else Palette.Text, size = 15.dp, description = desc)
                                }
                            }

                            Box(Modifier.width(24.dp).height(1.dp).background(Color(0xFF2B3142)))

                            // Active Color Dot (opens full HSB Color Popover)
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(brushColor)
                                    .border(
                                        width = if (activePopover == StagePopover.COLOR) 2.5.dp else 1.8.dp,
                                        color = if (activePopover == StagePopover.COLOR) Palette.Accent else Color.White,
                                        shape = CircleShape,
                                    )
                                    .clickable {
                                        activePopover = if (activePopover == StagePopover.COLOR) StagePopover.NONE else StagePopover.COLOR
                                    }
                                    .testTag("anim_color_dot"),
                            )

                            // Size chip (opens Tool Popover)
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (activePopover == StagePopover.TOOL) Color(0xFF18363E) else Color(0xFF202534))
                                    .clickable {
                                        activePopover = if (activePopover == StagePopover.TOOL) StagePopover.NONE else StagePopover.TOOL
                                    }
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${brushSize.roundToInt()}",
                                    style = Type.Tiny.copy(color = Palette.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                )
                            }
                        }

                        // Floating Tool Settings Popover (Brush Styles + Stabilizer + Hold-to-Snap + Size/Opacity)
                        AnimatedVisibility(visible = activePopover == StagePopover.TOOL, enter = fadeIn(), exit = fadeOut()) {
                            StageToolPopover(
                                activeTool = activeTool,
                                brushStyle = brushStyle,
                                onSelectBrushStyle = { brushStyle = it },
                                shapeSubTool = shapeSubTool,
                                onSelectShapeSubTool = { shapeSubTool = it },
                                filledShape = filledShape,
                                onToggleFilledShape = { filledShape = !filledShape },
                                brushSize = brushSize,
                                onBrushSizeChange = { brushSize = it },
                                brushAlpha = brushAlpha,
                                onBrushAlphaChange = { brushAlpha = it },
                                stabilizer = stabilizer,
                                onStabilizerChange = { stabilizer = it },
                                holdToSnap = holdToSnap,
                                onToggleHoldToSnap = { holdToSnap = !holdToSnap },
                                onImportImage = {
                                    activePopover = StagePopover.NONE
                                    playing = false
                                    layerPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                                onClearLayer = { clearActiveLayer() },
                                onClose = { activePopover = StagePopover.NONE },
                            )
                        }

                        // Floating Full HSB Color Picker + Recent & Saved Swatches Popover
                        AnimatedVisibility(visible = activePopover == StagePopover.COLOR, enter = fadeIn(), exit = fadeOut()) {
                            StageColorPopover(
                                currentColor = brushColor,
                                recentColors = recentColors,
                                savedColors = savedColors,
                                onColorChange = { col ->
                                    brushColor = col
                                    if (activeTool == FrameTool.ERASER || activeTool == FrameTool.PICKER) {
                                        activeTool = FrameTool.BRUSH
                                    }
                                },
                                onSaveColor = { col ->
                                    val updated = AnimPaletteManager.addSavedColor(context, col.toArgb())
                                    savedColors.clear()
                                    updated.forEach { savedColors.add(Color(it)) }
                                    onToast("Warna disimpan ke palet")
                                },
                                onRemoveSavedColor = { col ->
                                    val updated = AnimPaletteManager.removeSavedColor(context, col.toArgb())
                                    savedColors.clear()
                                    updated.forEach { savedColors.add(Color(it)) }
                                    onToast("Warna dihapus dari palet")
                                },
                                onPickEyedropper = {
                                    activeTool = FrameTool.PICKER
                                    activePopover = StagePopover.NONE
                                    onToast("Tap canvas to pick color")
                                },
                                onClose = { activePopover = StagePopover.NONE },
                            )
                        }
                    }
                }

                // Floating Transform Action Bar (bottom-center of stage)
                val showTransformBar = !zenMode && !playing && (
                    activeSelection != null ||
                        activeTool == FrameTool.LASSO ||
                        activeTool == FrameTool.MOVE
                    )
                androidx.compose.animation.AnimatedVisibility(
                    visible = showTransformBar,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                ) {
                    val sel = activeSelection
                    StageTransformBar(
                        hasSelection = sel != null,
                        hasClipboard = clipboardSelection != null,
                        hasTweenStart = tweenStartKey != null,
                        rotationDeg = sel?.rotationDeg ?: 0f,
                        scale = sel?.scale ?: 1f,
                        onSelectAll = { selectWholeActiveLayer() },
                        onFlipH = { activeSelection = sel?.copy(flipX = !sel.flipX) },
                        onFlipV = { activeSelection = sel?.copy(flipY = !sel.flipY) },
                        onRotate90 = {
                            if (sel != null) {
                                activeSelection = sel.copy(rotationDeg = FrameAnimSelection.snapRotation(sel.rotationDeg + 90f))
                            }
                        },
                        onCopy = { copyActiveSelection() },
                        onPaste = { pasteFromClipboard() },
                        onTween = {
                            if (sel != null) {
                                if (tweenStartKey == null) {
                                    tweenStartKey = AnimTweenKeyframe(
                                        centerX = sel.centerX,
                                        centerY = sel.centerY,
                                        scale = sel.scale,
                                        rotationDeg = sel.rotationDeg,
                                        flipX = sel.flipX,
                                        flipY = sel.flipY,
                                    )
                                    onToast("Posisi awal tersimpan! Geser ke posisi akhir lalu tap Tween ✓")
                                } else {
                                    showTweenSheet = true
                                }
                            }
                        },
                        onDelete = { deleteActiveSelection() },
                        onCancel = { cancelActiveSelection() },
                        onApply = { commitActiveSelection(flush = true) },
                    )
                }
            }

            // 3. Slim Bottom Audio + Flipbook Scrubber + Frame Timeline Dock (Hidden in Zen Mode)
            AnimatedVisibility(visible = !zenMode, enter = fadeIn(), exit = fadeOut()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF10131B))
                        .padding(top = 4.dp, bottom = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Top Micro-Rail: Audio Track Pill + Flipbook Scrubbing Rail
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // Compact Audio Track Pill
                        Row(
                            Modifier
                                .height(22.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (fa.audioEnabled && !fa.audioMuted) Color(0xFF18363E) else Palette.Card)
                                .border(
                                    1.dp,
                                    if (fa.audioEnabled && !fa.audioMuted) Palette.Accent else Palette.Divider,
                                    RoundedCornerShape(11.dp),
                                )
                                .clickable {
                                    playing = false
                                    activePopover = StagePopover.NONE
                                    showAudioSheet = true
                                }
                                .testTag("anim_audio_track_btn")
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Glyph(
                                if (fa.audioEnabled && fa.audioMuted) LucideIcons.VolumeX else LucideIcons.Music2,
                                if (fa.audioEnabled && !fa.audioMuted) Palette.Accent else Palette.TextSecondary,
                                size = 12.dp,
                                description = "Audio Track",
                            )
                            Text(
                                if (fa.audioEnabled) fa.audioTitle.take(10) else "Audio",
                                style = Type.Tiny.copy(
                                    color = if (fa.audioEnabled && !fa.audioMuted) Palette.Accent else Palette.TextSecondary,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                maxLines = 1,
                            )
                        }

                        // Flipbook Scrubbing Bar (drag left/right to scrub frames instantly)
                        Box(
                            Modifier
                                .weight(1f)
                                .height(22.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(Color(0xFF171B27))
                                .border(
                                    1.dp,
                                    if (isScrubbing) Palette.Accent else Color(0xFF282E3F),
                                    RoundedCornerShape(11.dp),
                                )
                                .pointerInput(fa.frames.size, activeFrame.id, activeLayer.id) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        commitActiveSelection(flush = false)
                                        flushActiveLayer()
                                        playing = false
                                        isScrubbing = true
                                        val maxIdx = (fa.frames.size - 1).coerceAtLeast(0)
                                        fun pickAt(x: Float) {
                                            if (maxIdx <= 0) return
                                            val frac = (x / w).coerceIn(0f, 1f)
                                            val target = (frac * maxIdx).roundToInt().coerceIn(0, maxIdx)
                                            if (target != currentFrameIdx) currentFrameIdx = target
                                        }
                                        pickAt(down.position.x)
                                        down.consume()
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!ch.pressed) break
                                            pickAt(ch.position.x)
                                            ch.consume()
                                        }
                                        isScrubbing = false
                                    }
                                }
                                .testTag("anim_flipbook_scrubber"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                                val cy = size.height * 0.5f
                                val n = fa.frames.size.coerceAtLeast(1)
                                // Subtle waveform underlay if audio present
                                if (audioPeaks.isNotEmpty()) {
                                    val barCount = audioPeaks.size
                                    val bStep = size.width / barCount
                                    val barCol = if (fa.audioMuted) Color(0x286B7280) else Color(0x3600CAE0)
                                    for (bi in 0 until barCount) {
                                        val amp = (audioPeaks[bi] * size.height * 0.36f).coerceAtLeast(1.5f)
                                        val bx = bi * bStep + bStep * 0.5f
                                        drawLine(barCol, Offset(bx, cy - amp), Offset(bx, cy + amp), strokeWidth = (bStep * 0.5f).coerceIn(1.5f, 3f), cap = StrokeCap.Round)
                                    }
                                }
                                drawLine(Color(0xFF343B4F), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 2.5f, cap = StrokeCap.Round)
                                val displayIdx = if (playing) playbackFrameIdx else safeFrameIdx
                                val denom = (n - 1).coerceAtLeast(1).toFloat()
                                for (i in 0 until n) {
                                    val tx = if (n == 1) size.width * 0.5f else (i / denom) * size.width
                                    drawCircle(if (i == displayIdx) Palette.Accent else Color(0xFF6B738C), radius = if (i == displayIdx) 5.dp.toPx() else 2.2.dp.toPx(), center = Offset(tx, cy))
                                }
                            }
                        }
                    }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(62.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                    // Left: Play/Pause + FPS cycle
                    Column(
                        Modifier.width(52.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(31.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (playing) Palette.Accent else Palette.CardPressed)
                                .clickable {
                                    if (!playing) {
                                        flushActiveLayer()
                                        playTimeSec = 0.0
                                    }
                                    playing = !playing
                                }
                                .testTag("anim_play_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(
                                if (playing) LucideIcons.Pause else LucideIcons.Play,
                                if (playing) Palette.OnAccent else Palette.Accent,
                                size = 15.dp,
                                description = if (playing) "Pause" else "Play",
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(20.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Palette.Card)
                                .clickable {
                                    val idx = ANIM_FPS_OPTIONS.indexOf(fa.fps)
                                    val nextFps = ANIM_FPS_OPTIONS[(idx + 1) % ANIM_FPS_OPTIONS.size]
                                    updateFrameAnim({ it.copy(fps = nextFps) })
                                    onToast("$nextFps FPS")
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${fa.fps} fps", style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold))
                        }
                    }

                    // Middle: Proportional Frame Thumbnails + Add Frame
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        @Suppress("UNUSED_VARIABLE") val faVerThumb = FrameAnimEngine.cacheVersion.intValue
                        @Suppress("UNUSED_VARIABLE") val revThumb = canvasRev
                        val thumbW = when (fa.canvasRatio) {
                            io.github.artcraftandroid.capcraft.core.AnimCanvasRatio.PORTRAIT -> 34.dp
                            io.github.artcraftandroid.capcraft.core.AnimCanvasRatio.LANDSCAPE -> 64.dp
                            else -> 50.dp
                        }
                        val thumbH = when (fa.canvasRatio) {
                            io.github.artcraftandroid.capcraft.core.AnimCanvasRatio.PORTRAIT -> 54.dp
                            io.github.artcraftandroid.capcraft.core.AnimCanvasRatio.LANDSCAPE -> 38.dp
                            else -> 50.dp
                        }
                        fa.frames.forEachIndexed { idx, frame ->
                            val isSelected = idx == (if (playing) playbackFrameIdx else safeFrameIdx)
                            Box(
                                Modifier
                                    .size(thumbW, thumbH)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (fa.paperColor == "#ffffff") Color.White else Color(0xFF1F2432))
                                    .border(
                                        if (isSelected) 2.dp else 1.dp,
                                        if (isSelected) Palette.Accent else Color(0xFF33394B),
                                        RoundedCornerShape(7.dp),
                                    )
                                    .clickable { selectFrame(idx) }
                                    .testTag("anim_frame_$idx"),
                            ) {
                                val thumbBmp = FrameAnimEngine.getBitmap(FrameAnimEngine.compositeFile(context, fa.animDirId, frame.id))
                                if (thumbBmp != null && !thumbBmp.isRecycled) {
                                    Image(
                                        thumbBmp.asImageBitmap(),
                                        contentDescription = "Frame ${idx + 1}",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Box(
                                    Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(2.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xB8000000))
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                ) {
                                    Text("${idx + 1}", style = Type.Tiny.copy(color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Bold))
                                }
                                if (frame.holdFrames > 1) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(2.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Palette.Accent)
                                            .padding(horizontal = 3.dp, vertical = 1.dp),
                                    ) {
                                        Text("x${frame.holdFrames}", style = Type.Tiny.copy(color = Color.Black, fontSize = 8.sp, fontWeight = FontWeight.Bold))
                                    }
                                }
                            }
                        }

                        Box(
                            Modifier
                                .size(48.dp, 50.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Palette.Card)
                                .border(1.dp, Palette.Accent.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                .clickable { addBlankFrame() }
                                .testTag("anim_add_frame_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(LucideIcons.Plus, Palette.Accent, size = 20.dp, description = "Add Frame")
                        }
                    }

                    // Right: Dup / Hold / Tools / Delete
                    Column(
                        Modifier.width(72.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(25.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Palette.Card)
                                    .clickable { duplicateCurrentFrame() }
                                    .testTag("anim_dup_frame_btn"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(LucideIcons.Copy, Palette.Text, size = 12.dp, description = "Duplicate Frame")
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(25.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Palette.Card)
                                    .clickable { deleteCurrentFrame() }
                                    .testTag("anim_del_frame_btn"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(LucideIcons.Trash2, Color(0xFFFF6B7A), size = 12.dp, description = "Delete Frame")
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(25.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (activeFrame.holdFrames > 1) Color(0xFF18363E) else Palette.Card)
                                    .clickable { cycleFrameHold() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${activeFrame.holdFrames}x",
                                    style = Type.Tiny.copy(
                                        color = if (activeFrame.holdFrames > 1) Palette.Accent else Palette.TextSecondary,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(25.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Palette.Card)
                                    .clickable { showTimelineActions = true }
                                    .testTag("anim_timeline_tools_btn"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(LucideIcons.Ellipsis, Palette.Accent, size = 13.dp, description = "Alat Timeline")
                            }
                        }
                    }
                }
                }
            }
        }

        // Paper & Import Settings Sheet
        if (showPaperMenu) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { showPaperMenu = false },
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
                    Text("Latar Kanvas", style = Type.Title.copy(fontSize = 16.sp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ANIM_PAPER_OPTIONS.forEach { (hex, label) ->
                            val selected = fa.paperColor == hex
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color(0xFF18363E) else Palette.Card)
                                    .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                    .clickable {
                                        updateFrameAnim({ it.copy(paperColor = hex) }, rebuildAll = true)
                                        showPaperMenu = false
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val swatchColor = if (hex == "transparent") Color(0xFF282D38) else Color(AndroidColor.parseColor(hex))
                                Box(
                                    Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(swatchColor)
                                        .border(1.dp, Color(0x66FFFFFF), CircleShape),
                                )
                                Text(label, style = Type.Tiny.copy(color = if (selected) Palette.Accent else Palette.Text, fontSize = 10.sp), maxLines = 1)
                            }
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .clickable { removeSolidBgOnImport = !removeSolidBgOnImport }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Hapus background polos saat impor PNG", style = Type.Small)
                        Text(
                            if (removeSolidBgOnImport) "ON" else "OFF",
                            style = Type.Small.copy(color = if (removeSolidBgOnImport) Palette.Accent else Palette.TextSecondary, fontWeight = FontWeight.Bold),
                        )
                    }

                    // Quick Static Background Photo picker right inside Paper sheet
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (fa.staticBgEnabled) Color(0xFF18363E) else Palette.Card)
                            .border(1.dp, if (fa.staticBgEnabled) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable {
                                showPaperMenu = false
                                staticBgPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                            .testTag("anim_paper_static_bg_btn")
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Glyph(LucideIcons.ImagePlus, Palette.Accent, size = 16.dp)
                            Text(
                                if (fa.staticBgEnabled) "Ganti Foto Background Statis" else "Pasang Foto Background (Semua Frame)",
                                style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                            )
                        }
                        if (fa.staticBgEnabled) {
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Palette.Card)
                                    .clickable {
                                        val bgF = FrameAnimEngine.staticBgFile(context, fa.animDirId)
                                        if (bgF.exists()) runCatching { bgF.delete() }
                                        FrameAnimEngine.invalidate(bgF.absolutePath)
                                        updateFrameAnim({ it.copy(staticBgEnabled = false) }, rebuildAll = true)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(LucideIcons.Trash2, Color(0xFFFF6B7A), size = 14.dp, description = "Remove Static BG")
                            }
                        }
                    }
                }
            }
        }

        // Layers Drawer Sheet (Phase 4: Alpha Lock + Blend Modes + Pinned Static Background)
        if (showLayersSheet) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { showLayersSheet = false },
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
                        Text("Layers (${fa.layers.size}/5)", style = Type.Title.copy(fontSize = 16.sp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (fa.layers.size < 5) {
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Palette.Accent)
                                        .clickable {
                                            flushActiveLayer()
                                            val newLayer = AnimLayerSpec(
                                                id = "l-${UUID.randomUUID().toString().take(6)}",
                                                name = "Layer ${fa.layers.size + 1}",
                                            )
                                            updateFrameAnim({ it.copy(layers = it.layers + newLayer) })
                                            activeLayerId = newLayer.id
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Glyph(LucideIcons.Plus, Palette.OnAccent, size = 14.dp)
                                    Text("Add Layer", style = Type.Tiny.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                                }
                            }
                            Box(Modifier.size(32.dp).clip(CircleShape).clickable { showLayersSheet = false }, contentAlignment = Alignment.Center) {
                                Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp)
                            }
                        }
                    }

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val topDown = fa.layers.indices.reversed()
                        topDown.forEach { realIdx ->
                            val layer = fa.layers[realIdx]
                            val isActive = layer.id == activeLayer.id
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isActive) Color(0xFF18363E) else Palette.Card)
                                    .border(1.dp, if (isActive) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                    .clickable {
                                        flushActiveLayer()
                                        activeLayerId = layer.id
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).clickable {
                                            flushActiveLayer()
                                            val next = fa.layers.toMutableList()
                                            next[realIdx] = layer.copy(visible = !layer.visible)
                                            updateFrameAnim({ it.copy(layers = next) }, rebuildAll = true)
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(if (layer.visible) LucideIcons.Eye else LucideIcons.EyeOff, if (layer.visible) Palette.Accent else Palette.TextSecondary, size = 15.dp)
                                    }
                                    Text(
                                        layer.name,
                                        style = Type.Small.copy(color = if (isActive) Palette.Accent else Palette.Text, fontWeight = FontWeight.SemiBold),
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    // Alpha Lock toggle
                                    Box(
                                        Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(if (layer.alphaLock) Palette.Accent.copy(alpha = 0.22f) else Color.Transparent)
                                            .clickable {
                                                val next = fa.layers.toMutableList()
                                                next[realIdx] = layer.copy(alphaLock = !layer.alphaLock)
                                                updateFrameAnim({ it.copy(layers = next) })
                                                onToast(if (!layer.alphaLock) "${layer.name}: Alpha Lock ON" else "${layer.name}: Alpha Lock OFF")
                                            }
                                            .testTag("anim_layer_lock_$realIdx"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(
                                            if (layer.alphaLock) LucideIcons.Lock else LucideIcons.Unlock,
                                            if (layer.alphaLock) Palette.Accent else Palette.TextSecondary,
                                            size = 14.dp,
                                            description = "Alpha Lock",
                                        )
                                    }
                                    Box(
                                        Modifier.size(28.dp).clip(CircleShape).clickable(enabled = realIdx < fa.layers.lastIndex) {
                                            flushActiveLayer()
                                            val next = fa.layers.toMutableList()
                                            val swapped = next[realIdx + 1]
                                            next[realIdx + 1] = layer
                                            next[realIdx] = swapped
                                            updateFrameAnim({ it.copy(layers = next) }, rebuildAll = true)
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(LucideIcons.ChevronUp, if (realIdx < fa.layers.lastIndex) Palette.Text else Palette.Disabled, size = 14.dp)
                                    }
                                    Box(
                                        Modifier.size(28.dp).clip(CircleShape).clickable(enabled = realIdx > 0) {
                                            flushActiveLayer()
                                            val next = fa.layers.toMutableList()
                                            val swapped = next[realIdx - 1]
                                            next[realIdx - 1] = layer
                                            next[realIdx] = swapped
                                            updateFrameAnim({ it.copy(layers = next) }, rebuildAll = true)
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(LucideIcons.ChevronDown, if (realIdx > 0) Palette.Text else Palette.Disabled, size = 14.dp)
                                    }
                                    if (fa.layers.size > 1) {
                                        Box(
                                            Modifier.size(28.dp).clip(CircleShape).clickable {
                                                flushActiveLayer()
                                                fa.frames.forEach { fr ->
                                                    val lf = FrameAnimEngine.layerFile(context, fa.animDirId, fr.id, layer.id)
                                                    if (lf.exists()) {
                                                        runCatching { lf.delete() }
                                                        FrameAnimEngine.invalidate(lf.absolutePath)
                                                    }
                                                }
                                                val next = fa.layers.toMutableList().apply { removeAt(realIdx) }
                                                updateFrameAnim({ it.copy(layers = next) }, rebuildAll = true)
                                                activeLayerId = next.first().id
                                            },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Glyph(LucideIcons.Trash2, Color(0xFFFF6B7A), size = 13.dp)
                                        }
                                    }
                                }

                                // Blend Mode Pills (Normal / Multiply / Glow)
                                Row(Modifier.fillMaxWidth().padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Blend", style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp), modifier = Modifier.width(38.dp))
                                    AnimBlendMode.entries.forEach { mode ->
                                        val selected = layer.blendMode == mode
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (selected) Palette.Accent else Palette.CardPressed)
                                                .clickable {
                                                    flushActiveLayer()
                                                    val next = fa.layers.toMutableList()
                                                    next[realIdx] = layer.copy(blendModeId = mode.id)
                                                    updateFrameAnim({ it.copy(layers = next) }, rebuildAll = true)
                                                }
                                                .testTag("anim_layer_${realIdx}_blend_${mode.id}")
                                                .padding(vertical = 4.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                mode.label,
                                                style = Type.Tiny.copy(
                                                    color = if (selected) Palette.OnAccent else Palette.Text,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                            )
                                        }
                                    }
                                }

                                // Instant Layer Effect Pills (Polos / Bayangan / Cahaya)
                                Row(Modifier.fillMaxWidth().padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Efek", style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp), modifier = Modifier.width(38.dp))
                                    AnimLayerEffect.entries.forEach { eff ->
                                        val selected = layer.effect == eff
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (selected) Color(0xFF18363E) else Palette.CardPressed)
                                                .border(
                                                    1.dp,
                                                    if (selected) Palette.Accent else Color.Transparent,
                                                    RoundedCornerShape(6.dp),
                                                )
                                                .clickable {
                                                    flushActiveLayer()
                                                    val next = fa.layers.toMutableList()
                                                    next[realIdx] = layer.copy(effectId = eff.id)
                                                    updateFrameAnim({ it.copy(layers = next) }, rebuildAll = true)
                                                }
                                                .testTag("anim_layer_${realIdx}_eff_${eff.id}")
                                                .padding(vertical = 4.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                eff.label,
                                                style = Type.Tiny.copy(
                                                    color = if (selected) Palette.Accent else Palette.Text,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                            )
                                        }
                                    }
                                }

                                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Opacity ${(layer.opacity * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(78.dp))
                                    Slider(
                                        value = layer.opacity,
                                        onValueChange = { v ->
                                            val next = fa.layers.toMutableList()
                                            next[realIdx] = layer.copy(opacity = v)
                                            updateFrameAnim({ it.copy(layers = next) })
                                        },
                                        onValueChangeFinished = {
                                            val snapFa = fa
                                            scope.launch {
                                                withContext(Threads.thumbnails) { FrameAnimEngine.rebuildAllComposites(context, snapFa) }
                                                FrameAnimEngine.cacheVersion.intValue++
                                            }
                                        },
                                        valueRange = 0f..1f,
                                        modifier = Modifier.weight(1f).height(24.dp),
                                        colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                                    )
                                }
                            }
                        }

                        // Pinned Static Background (All Frames) card
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1A1E2A))
                                .border(1.dp, if (fa.staticBgEnabled) Palette.Accent.copy(alpha = 0.55f) else Palette.Divider, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (fa.staticBgEnabled) {
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).clickable {
                                            updateFrameAnim({ it.copy(staticBgVisible = !it.staticBgVisible) }, rebuildAll = true)
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(
                                            if (fa.staticBgVisible) LucideIcons.Eye else LucideIcons.EyeOff,
                                            if (fa.staticBgVisible) Palette.Accent else Palette.TextSecondary,
                                            size = 15.dp,
                                        )
                                    }
                                } else {
                                    Glyph(LucideIcons.ImagePlus, Palette.Accent, size = 15.dp)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Background Statis", style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.SemiBold))
                                    Text("Tampil di belakang semua frame", style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 9.5.sp))
                                }
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(Palette.Card)
                                        .clickable {
                                            staticBgPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                        }
                                        .testTag("anim_static_bg_import")
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Glyph(LucideIcons.ImagePlus, Palette.Accent, size = 12.dp)
                                    Text(if (fa.staticBgEnabled) "Ganti" else "Impor", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                                }
                                if (fa.staticBgEnabled) {
                                    Box(
                                        Modifier.size(28.dp).clip(CircleShape).clickable {
                                            val bgF = FrameAnimEngine.staticBgFile(context, fa.animDirId)
                                            if (bgF.exists()) runCatching { bgF.delete() }
                                            FrameAnimEngine.invalidate(bgF.absolutePath)
                                            updateFrameAnim({ it.copy(staticBgEnabled = false) }, rebuildAll = true)
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(LucideIcons.Trash2, Color(0xFFFF6B7A), size = 13.dp)
                                    }
                                }
                            }
                            if (fa.staticBgEnabled) {
                                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Opacity ${(fa.staticBgOpacity * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(78.dp))
                                    Slider(
                                        value = fa.staticBgOpacity,
                                        onValueChange = { v ->
                                            updateFrameAnim({ it.copy(staticBgOpacity = v) })
                                        },
                                        onValueChangeFinished = {
                                            val snapFa = fa
                                            scope.launch {
                                                withContext(Threads.thumbnails) { FrameAnimEngine.rebuildAllComposites(context, snapFa) }
                                                FrameAnimEngine.cacheVersion.intValue++
                                            }
                                        },
                                        valueRange = 0.05f..1f,
                                        modifier = Modifier.weight(1f).height(24.dp),
                                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                                    )
                                }
                            }
                        }

                        // Pinned Rotoscoping Reference Video / GIF Card (Tracing guide, never baked into exports)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1A1E2A))
                                .border(1.dp, if (fa.rotoEnabled) Palette.Accent.copy(alpha = 0.55f) else Palette.Divider, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (fa.rotoEnabled) {
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).clickable {
                                            updateFrameAnim({ it.copy(rotoVisible = !it.rotoVisible) })
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(
                                            if (fa.rotoVisible) LucideIcons.Eye else LucideIcons.EyeOff,
                                            if (fa.rotoVisible) Palette.Accent else Palette.TextSecondary,
                                            size = 15.dp,
                                        )
                                    }
                                } else {
                                    Glyph(LucideIcons.Clapperboard, Palette.Accent, size = 15.dp)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Video / GIF Referensi (Rotoscoping)", style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        if (fa.rotoEnabled) "${fa.rotoFrameCount} frame panduan jiplak" else "Panduan jiplak gerak frame demi frame",
                                        style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 9.5.sp),
                                    )
                                }
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(Palette.Card)
                                        .clickable {
                                            rotoMediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                        }
                                        .testTag("anim_roto_import")
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Glyph(LucideIcons.Clapperboard, Palette.Accent, size = 12.dp)
                                    Text(if (fa.rotoEnabled) "Ganti" else "Impor", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                                }
                                if (fa.rotoEnabled) {
                                    Box(
                                        Modifier.size(28.dp).clip(CircleShape).clickable {
                                            FrameAnimEngine.clearRotoFrames(context, fa.animDirId)
                                            updateFrameAnim({ it.copy(rotoEnabled = false, rotoFrameCount = 0) })
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Glyph(LucideIcons.Trash2, Color(0xFFFF6B7A), size = 13.dp)
                                    }
                                }
                            }
                            if (fa.rotoEnabled) {
                                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Opacity ${(fa.rotoOpacity * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(78.dp))
                                    Slider(
                                        value = fa.rotoOpacity,
                                        onValueChange = { v ->
                                            updateFrameAnim({ it.copy(rotoOpacity = v) })
                                        },
                                        valueRange = 0.08f..0.85f,
                                        modifier = Modifier.weight(1f).height(24.dp),
                                        colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showAudioSheet) {
            StageAudioSheet(
                fa = fa,
                waveformPeaks = audioPeaks,
                onPickAudio = { audioPicker.launch(arrayOf("audio/*")) },
                onToggleMute = { updateFrameAnim({ it.copy(audioMuted = !it.audioMuted) }) },
                onVolumeChange = { v -> updateFrameAnim({ it.copy(audioVolume = v) }) },
                onOffsetChange = { off -> updateFrameAnim({ it.copy(audioOffsetSec = off) }) },
                onRemoveAudio = {
                    FrameAnimEngine.removeAudioFromAnimDir(context, fa.animDirId)
                    updateFrameAnim({ it.copy(audioPath = "", audioTitle = "", audioMuted = false, audioOffsetSec = 0f) })
                    showAudioSheet = false
                    onToast("Audio dihapus")
                },
                onDismiss = { showAudioSheet = false },
            )
        }

        if (showExportSheet) {
            StageDirectExportSheet(
                context = context,
                spec = spec.copy(mode = "frame_anim", frameAnim = fa),
                fa = fa,
                onUseOnMedia = { s ->
                    showExportSheet = false
                    onUseOnMedia(s)
                },
                onUseOnBlankVideo = { s ->
                    showExportSheet = false
                    onUseOnBlankVideo(s)
                },
                onDismiss = { showExportSheet = false },
            )
        }

        if (showSendToRigSheet) {
            SendPartToRigSheet(
                layerName = activeLayer.name,
                onPickBonePart = { part ->
                    showSendToRigSheet = false
                    commitActiveSelection(flush = false)
                    flushActiveLayer()
                    val lf = FrameAnimEngine.layerFile(context, fa.animDirId, activeFrame.id, activeLayer.id)
                    onSendPartToRig(part, lf)
                },
                onOpenRigOnly = {
                    showSendToRigSheet = false
                    onSaveSpec(spec)
                    onSwitchToRigMode()
                },
                onDismiss = { showSendToRigSheet = false },
            )
        }

        if (showTextSheet) {
            FrameAnimTextSheet(
                initialColor = brushColor,
                artW = artW,
                onInsert = { bmp ->
                    showTextSheet = false
                    commitActiveSelection(flush = true)
                    val pos = textInsertPosArt ?: Offset(artW * 0.5f, artH * 0.42f)
                    textInsertPosArt = null
                    activeSelection = AnimSelectionState(
                        floatingBmp = bmp,
                        baseWidth = bmp.width.toFloat(),
                        baseHeight = bmp.height.toFloat(),
                        centerX = pos.x.coerceIn(24f, artW - 24f),
                        centerY = pos.y.coerceIn(24f, artH - 24f),
                        fromPaste = true,
                    )
                    activeTool = FrameTool.LASSO
                    onToast("Geser/putar teks lalu tekan ✓")
                },
                onDismiss = {
                    showTextSheet = false
                    textInsertPosArt = null
                },
            )
        }

        val startKeyNow = tweenStartKey
        val selNow = activeSelection
        if (showTweenSheet && startKeyNow != null && selNow != null) {
            val endKey = AnimTweenKeyframe(
                centerX = selNow.centerX,
                centerY = selNow.centerY,
                scale = selNow.scale,
                rotationDeg = selNow.rotationDeg,
                flipX = selNow.flipX,
                flipY = selNow.flipY,
            )
            FrameAnimTweenSheet(
                artW = artW,
                artH = artH,
                startKey = startKeyNow,
                endKey = endKey,
                onConfirm = { midSteps, easing, controlPoint ->
                    showTweenSheet = false
                    val createdFrames = FrameAnimTimelineOps.generateTweenFrames(
                        context = context,
                        spec = fa,
                        baseWorkBmp = workBmp,
                        baseFrame = activeFrame,
                        activeLayerId = activeLayer.id,
                        floatingBmp = selNow.floatingBmp,
                        start = startKeyNow,
                        end = endKey,
                        midSteps = midSteps,
                        easing = easing,
                        insertAfterIndex = safeFrameIdx,
                        controlPoint = controlPoint,
                    )
                    if (!selNow.floatingBmp.isRecycled) selNow.floatingBmp.recycle()
                    activeSelection = null
                    tweenStartKey = null
                    canvasRev++
                    updateFrameAnim({ it.copy(frames = createdFrames) })
                    currentFrameIdx = (safeFrameIdx + midSteps + 1).coerceIn(0, createdFrames.lastIndex)
                    onToast("Berhasil buat ${midSteps + 1} frame tween!")
                },
                onResetStartKey = {
                    tweenStartKey = null
                    showTweenSheet = false
                    onToast("Titik awal tween direset")
                },
                onDismiss = { showTweenSheet = false },
            )
        }

        if (showTimelineActions) {
            FrameTimelineActionsSheet(
                frameCount = fa.frames.size,
                currentIndex = safeFrameIdx,
                onDuplicate = {
                    showTimelineActions = false
                    duplicateCurrentFrame()
                },
                onReverseAll = {
                    showTimelineActions = false
                    reverseAllFrames()
                },
                onBoomerangAll = {
                    showTimelineActions = false
                    applyBoomerangLoop()
                },
                onDeleteCurrent = {
                    showTimelineActions = false
                    deleteCurrentFrame()
                },
                onDismiss = { showTimelineActions = false },
            )
        }
    }
}

@Composable
private fun StageIconChip(
    icon: ImageVector,
    active: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(if (active) Palette.Accent else Color(0xC8141721))
            .border(1.dp, if (active) Palette.Accent else Color(0xFF2B3142), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, if (active) Palette.OnAccent else Palette.Text, size = 14.dp, description = description)
    }
}
