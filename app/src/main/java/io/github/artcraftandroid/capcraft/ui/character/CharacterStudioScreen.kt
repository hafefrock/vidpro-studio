package io.github.artcraftandroid.capcraft.ui.character

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.media.MediaPlayer
import androidx.compose.runtime.DisposableEffect
import io.github.artcraftandroid.capcraft.core.AnimCanvasRatio
import io.github.artcraftandroid.capcraft.core.AnimStarterTemplate
import io.github.artcraftandroid.capcraft.core.BonePartId
import io.github.artcraftandroid.capcraft.core.CharacterAppearance
import io.github.artcraftandroid.capcraft.core.CharacterArtCache
import io.github.artcraftandroid.capcraft.core.CharacterRig
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.core.CharacterStore
import io.github.artcraftandroid.capcraft.core.FrameAnimEngine
import io.github.artcraftandroid.capcraft.core.FrameAnimRigBaker
import io.github.artcraftandroid.capcraft.core.FrameAnimSpec
import io.github.artcraftandroid.capcraft.core.FrameAnimTemplates
import io.github.artcraftandroid.capcraft.core.JointId
import io.github.artcraftandroid.capcraft.core.MOTION_PRESETS
import io.github.artcraftandroid.capcraft.core.PartArtSpec
import io.github.artcraftandroid.capcraft.core.RigKeyframe
import io.github.artcraftandroid.capcraft.core.RigPose
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.common.Toast
import java.io.File
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unified Animation Studio Hub: opens into FlipaClip-style Multi-Layer Frame-by-Frame Drawing Studio
 * by default (`mode = "frame_anim"`), with optional switch to the 2D Cutout Bone Rig Studio (`mode = "rig"`).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CharacterStudioScreen(
    initialCharId: String? = null,
    onBack: () -> Unit,
    onUseOnMedia: (CharacterSpec) -> Unit,
    onUseOnBlankVideo: (CharacterSpec) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember(CharacterStore.version.intValue) { CharacterStore.loadAll(context) }

    fun buildBlankFrameAnimSpec(
        num: Int,
        name: String = "Anim $num",
        ratio: AnimCanvasRatio = AnimCanvasRatio.SQUARE,
        fps: Int = 12,
        paperColor: String = "transparent",
        template: AnimStarterTemplate = AnimStarterTemplate.BLANK,
    ): CharacterSpec {
        val faId = "fa-${UUID.randomUUID().toString().take(8)}"
        val dir = FrameAnimEngine.animDir(context, faId)
        val rawFa = FrameAnimSpec(
            animDirId = faId,
            animDirPath = dir.absolutePath,
            ratioId = ratio.id,
            fps = fps,
            paperColor = paperColor,
        )
        val faSpec = FrameAnimTemplates.populateStarterTemplate(context, rawFa, template)
        return CharacterSpec(
            id = "char-${UUID.randomUUID().toString().take(8)}",
            name = name.ifBlank { "Anim $num" },
            mode = "frame_anim",
            frameAnim = faSpec,
            appearance = CharacterAppearance(archetype = "custom", faceOverlayMode = "none"),
        )
    }

    var activeSpec by remember {
        mutableStateOf(
            initialCharId?.let { id -> library.firstOrNull { it.id == id } }
                ?: library.firstOrNull()
                ?: CharacterStore.save(context, buildBlankFrameAnimSpec(1)),
        )
    }
    var playing by remember { mutableStateOf(false) }
    var showRig by remember { mutableStateOf(true) }
    var onionSkin by remember { mutableStateOf(true) }
    var controlMode by remember { mutableStateOf(PuppetControlMode.IK) }
    val ikEnabled = controlMode == PuppetControlMode.IK
    var removeSolidBgOnImport by remember { mutableStateOf(true) }

    // 0: Parts (Draw/PNG/Layer), 1: Style, 2: Rig, 3: Animate
    var tab by remember { mutableIntStateOf(0) }
    var selectedPart by remember { mutableStateOf(BonePartId.HEAD) }
    var colorPart by remember { mutableIntStateOf(2) }
    var selectedKfIdx by remember { mutableIntStateOf(0) }
    var activeJoint by remember { mutableStateOf<JointId?>(null) }
    var copiedPose by remember { mutableStateOf<RigPose?>(null) }
    var animTimeSec by remember { mutableDoubleStateOf(0.0) }

    // Live Puppeteer Motion Recorder state
    var isRecordingMotion by remember { mutableStateOf(false) }
    var recordingElapsedSec by remember { mutableFloatStateOf(0f) }
    val recordedSamples = remember { mutableStateListOf<Pair<Float, RigPose>>() }

    // Modals
    var drawingPart by remember { mutableStateOf<BonePartId?>(null) }
    var pendingImportPart by remember { mutableStateOf<BonePartId?>(null) }
    var assetPickerPart by remember { mutableStateOf<BonePartId?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var showUseSheet by remember { mutableStateOf(false) }
    var showNewSheet by remember { mutableStateOf(false) }
    var showNewAnimSetup by remember { mutableStateOf(false) }
    var showProjectsSheet by remember { mutableStateOf(false) }
    var showTemplatesSheet by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<CharacterSpec?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun finishMotionRecording() {
        val current = activeSpec ?: return
        isRecordingMotion = false
        val totalDur = recordingElapsedSec.coerceIn(0.8f, 10.0f)
        if (recordedSamples.size >= 2) {
            val kfs = recordedSamples.map { (sec, pose) ->
                RigKeyframe(
                    t = (sec / totalDur).coerceIn(0f, 1f),
                    pose = pose,
                    easing = "linear",
                )
            }
            activeSpec = current.copy(
                motionPreset = "custom",
                loopDurationSec = totalDur,
                keyframes = kfs,
            )
            selectedKfIdx = 0
            playing = true
            animTimeSec = 0.0
            message = "Recorded ${kfs.size} motion keyframes"
        }
        recordedSamples.clear()
        recordingElapsedSec = 0f
    }

    val pngPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val part = pendingImportPart
        pendingImportPart = null
        val cur = activeSpec
        if (uri != null && part != null && cur != null) {
            scope.launch {
                val dest = CharacterArtCache.partFile(context, cur.id, part.id)
                val ok = withContext(Threads.thumbnails) {
                    CharacterArtCache.importUriToPartPng(context, uri, dest, removeSolidBgOnImport)
                }
                if (ok) {
                    val ps = cur.partSpec(part).copy(imagePath = dest.absolutePath, visible = true)
                    var updated = cur.withPart(part, ps)
                    if (part == BonePartId.HEAD && updated.appearance.archetype == "custom") {
                        updated = updated.copy(appearance = updated.appearance.copy(faceOverlayMode = "none"))
                    }
                    activeSpec = CharacterStore.save(context, updated)
                    message = "${part.label} image imported"
                } else {
                    message = "Could not load that image"
                }
            }
        }
    }

    val rigAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cur = activeSpec
        if (uri != null && cur != null) {
            scope.launch {
                val res = withContext(Threads.thumbnails) {
                    val imported = CharacterArtCache.importRigAudio(context, uri, cur.id) ?: return@withContext null
                    val peaks = FrameAnimEngine.computeWaveformPeaks(imported.first, bars = 48)
                    Triple(imported.first, imported.second, peaks.toList())
                }
                if (res != null) {
                    val (path, title, peaks) = res
                    val nextApp = if (cur.appearance.faceOverlayMode == "none") cur.appearance.copy(faceOverlayMode = "auto") else cur.appearance
                    activeSpec = CharacterStore.save(
                        context,
                        cur.copy(
                            appearance = nextApp,
                            rigAudioPath = path,
                            rigAudioTitle = title,
                            lipSyncEnabled = true,
                            lipSyncPeaks = peaks,
                        ),
                    )
                    message = "Lip-Sync aktif: $title"
                } else {
                    message = "Gagal memuat file audio"
                }
            }
        }
    }

    val rigAudioPlayer = remember { MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose { runCatching { rigAudioPlayer.release() } }
    }

    LaunchedEffect(playing, activeSpec?.id, activeSpec?.mode, activeSpec?.rigAudioPath, activeSpec?.lipSyncEnabled) {
        val cur = activeSpec
        if (!playing || cur == null || cur.mode != "rig" || !cur.hasRigAudio) {
            runCatching { if (rigAudioPlayer.isPlaying) rigAudioPlayer.pause() }
            return@LaunchedEffect
        }
        runCatching {
            rigAudioPlayer.reset()
            rigAudioPlayer.setDataSource(cur.rigAudioPath)
            rigAudioPlayer.isLooping = true
            rigAudioPlayer.prepare()
            rigAudioPlayer.start()
        }
    }

    BackHandler {
        when {
            drawingPart != null -> drawingPart = null
            showUseSheet -> showUseSheet = false
            showNewAnimSetup -> showNewAnimSetup = false
            showNewSheet -> showNewSheet = false
            showProjectsSheet -> showProjectsSheet = false
            showTemplatesSheet -> showTemplatesSheet = false
            renaming -> renaming = false
            menuFor != null -> menuFor = null
            isRecordingMotion -> finishMotionRecording()
            else -> {
                activeSpec?.let { CharacterStore.save(context, it) }
                onBack()
            }
        }
    }

    // 60fps animation & live recording ticker
    LaunchedEffect(playing, isRecordingMotion, activeSpec?.motionPreset, activeSpec?.speed, activeSpec?.loopDurationSec) {
        if (!playing && !isRecordingMotion) return@LaunchedEffect
        var lastNs = 0L
        var lastSampleSec = -1f
        while (playing || isRecordingMotion) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000.0).coerceIn(0.0, 0.1)
                    if (isRecordingMotion) {
                        recordingElapsedSec += dt.toFloat()
                        val cur = activeSpec
                        if (cur != null && (lastSampleSec < 0f || recordingElapsedSec - lastSampleSec >= 0.20f)) {
                            recordedSamples.add(recordingElapsedSec to cur.basePose)
                            lastSampleSec = recordingElapsedSec
                        }
                        if (recordingElapsedSec >= 6.0f) {
                            finishMotionRecording()
                        }
                    } else if (playing) {
                        animTimeSec += dt
                    }
                }
                lastNs = ns
            }
        }
    }

    fun selectCharacter(c: CharacterSpec) {
        activeSpec = c
        selectedKfIdx = 0
        animTimeSec = 0.0
        playing = false
    }

    fun createBlankAnimation(
        name: String = "Anim ${library.size + 1}",
        ratio: AnimCanvasRatio = AnimCanvasRatio.SQUARE,
        fps: Int = 12,
        paperColor: String = "transparent",
        template: AnimStarterTemplate = AnimStarterTemplate.BLANK,
    ) {
        val created = CharacterStore.save(
            context,
            buildBlankFrameAnimSpec(library.size + 1, name = name, ratio = ratio, fps = fps, paperColor = paperColor, template = template),
        )
        selectCharacter(created)
        message = if (template == AnimStarterTemplate.BLANK) {
            "${ratio.id} • ${fps}fps siap digambar"
        } else {
            "Template \"${template.title}\" siap diputar!"
        }
    }

    fun createBlankCharacter() {
        val nextNum = library.size + 1
        val created = CharacterSpec(
            id = "char-${UUID.randomUUID().toString().take(8)}",
            name = "Rig $nextNum",
            mode = "rig",
            frameAnim = null,
            appearance = CharacterAppearance(archetype = "custom", faceOverlayMode = "none"),
            motionPreset = "custom",
            keyframes = CharacterSpec.defaultKeyframes(),
        )
        CharacterStore.save(context, created)
        selectCharacter(created)
        tab = 0
        selectedPart = BonePartId.HEAD
        showRig = true
        message = "Blank rig created — tap Draw Part or Import PNG"
    }

    fun createFromTemplate(template: CharacterSpec) {
        val nextNum = library.size + 1
        val created = template.copy(
            id = "char-${UUID.randomUUID().toString().take(8)}",
            name = "${template.name.removeSuffix(" Base")} $nextNum",
            mode = "rig",
            frameAnim = null,
        )
        CharacterStore.save(context, created)
        selectCharacter(created)
        tab = 1
        message = "Loaded ${template.name}"
    }

    fun saveCurrent(silent: Boolean = false): CharacterSpec? {
        val cur = activeSpec ?: return null
        val saved = CharacterStore.save(context, cur)
        activeSpec = saved
        if (!silent) message = "Saved \"${saved.name}\""
        return saved
    }

    fun currentPoseForEditing(): RigPose {
        val cur = activeSpec ?: return RigPose()
        return if (tab == 3 && cur.motionPreset == "custom") {
            val kfs = cur.keyframes.sortedBy { it.t }
            if (kfs.isNotEmpty()) kfs[selectedKfIdx.coerceIn(0, kfs.lastIndex)].pose else cur.basePose
        } else {
            cur.basePose
        }
    }

    fun updateEditedPose(nextPose: RigPose) {
        val cur = activeSpec ?: return
        if (tab == 3 && cur.motionPreset == "custom" && !isRecordingMotion) {
            val kfs = cur.keyframes.sortedBy { it.t }.toMutableList()
            if (kfs.isNotEmpty()) {
                val idx = selectedKfIdx.coerceIn(0, kfs.lastIndex)
                kfs[idx] = kfs[idx].copy(pose = nextPose)
                activeSpec = cur.copy(keyframes = kfs)
            } else {
                activeSpec = cur.copy(basePose = nextPose)
            }
        } else {
            activeSpec = cur.copy(basePose = nextPose)
        }
    }

    fun startOrStopRecording() {
        val cur = activeSpec ?: return
        if (isRecordingMotion) {
            finishMotionRecording()
        } else {
            playing = false
            showRig = true
            recordedSamples.clear()
            recordingElapsedSec = 0f
            recordedSamples.add(0f to currentPoseForEditing())
            if (tab == 3 && cur.motionPreset == "custom") {
                activeSpec = cur.copy(basePose = currentPoseForEditing())
            }
            isRecordingMotion = true
            message = "Drag joints now to record motion!"
        }
    }

    fun addKeyframeFromCurrent() {
        val cur = activeSpec ?: return
        val kfs = cur.keyframes.sortedBy { it.t }.toMutableList()
        val pose = currentPoseForEditing()
        val insertIdx = (selectedKfIdx + 1).coerceIn(0, kfs.size)
        val prevT = kfs.getOrNull(insertIdx - 1)?.t ?: 0f
        val nextT = kfs.getOrNull(insertIdx)?.t ?: 1f
        val newT = if (kfs.isEmpty()) 0f else if (insertIdx >= kfs.size) ((prevT + 1f) * 0.5f).coerceAtMost(0.95f) else (prevT + nextT) * 0.5f
        kfs.add(insertIdx, RigKeyframe(newT, pose, null, easing = "ease"))
        val sorted = kfs.sortedBy { it.t }
        activeSpec = cur.copy(motionPreset = "custom", keyframes = sorted)
        selectedKfIdx = sorted.indexOfFirst { it.t == newT }.coerceAtLeast(0)
        playing = false
        message = "Keyframe added"
    }

    val openDrawPart = drawingPart
    val specNow = activeSpec
    if (openDrawPart != null && specNow != null) {
        val existingPath = specNow.partSpec(openDrawPart).imagePath
        val destFile = CharacterArtCache.partFile(context, specNow.id, openDrawPart.id)
        PartDrawScreen(
            part = openDrawPart,
            existingPath = existingPath,
            destFile = destFile,
            onCancel = { drawingPart = null },
            onSaved = { savedFile ->
                val ps = specNow.partSpec(openDrawPart).copy(imagePath = savedFile.absolutePath, visible = true)
                var updated = specNow.withPart(openDrawPart, ps)
                if (openDrawPart == BonePartId.HEAD && updated.appearance.archetype == "custom") {
                    updated = updated.copy(appearance = updated.appearance.copy(faceOverlayMode = "none"))
                }
                activeSpec = CharacterStore.save(context, updated)
                drawingPart = null
                message = "${openDrawPart.label} saved"
            },
        )
        return
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        if (specNow != null && (specNow.mode == "frame_anim" || specNow.frameAnim != null)) {
            FrameAnimStudioScreen(
                spec = specNow,
                onUpdateSpec = { activeSpec = it },
                onSaveSpec = { toSave -> CharacterStore.save(context, toSave).also { saved -> activeSpec = saved } },
                onRequestRename = { renaming = true },
                onOpenProjectsSheet = { showProjectsSheet = true },
                onSwitchToRigMode = {
                    val existingRig = library.firstOrNull { it.mode == "rig" && it.frameAnim == null }
                    if (existingRig != null) {
                        selectCharacter(existingRig)
                    } else {
                        createBlankCharacter()
                    }
                },
                onSendPartToRig = { part, srcFile ->
                    val curFaSpec = CharacterStore.save(context, specNow)
                    val targetName = "Puppet ${curFaSpec.name}".take(24)
                    val baseRig = library.firstOrNull { it.mode == "rig" && it.frameAnim == null && it.name == targetName }
                        ?: CharacterSpec(
                            id = "char-${UUID.randomUUID().toString().take(8)}",
                            name = targetName,
                            mode = "rig",
                            frameAnim = null,
                            appearance = CharacterAppearance(archetype = "custom", faceOverlayMode = "none"),
                            motionPreset = "custom",
                            keyframes = CharacterSpec.defaultKeyframes(),
                        )
                    val dest = CharacterArtCache.partFile(context, baseRig.id, part.id)
                    val hasSourceArt = srcFile.exists()
                    if (hasSourceArt) {
                        runCatching {
                            val srcBmp = android.graphics.BitmapFactory.decodeFile(srcFile.absolutePath)
                            if (srcBmp != null) {
                                val out = android.graphics.Bitmap.createBitmap(512, 512, android.graphics.Bitmap.Config.ARGB_8888)
                                val c = android.graphics.Canvas(out)
                                val pad = 512f * 0.08f
                                val avail = 512f - pad * 2f
                                val sc = kotlin.math.min(avail / srcBmp.width.coerceAtLeast(1), avail / srcBmp.height.coerceAtLeast(1))
                                val dw = srcBmp.width * sc
                                val dh = srcBmp.height * sc
                                val l = (512f - dw) * 0.5f
                                val t = (512f - dh) * 0.5f
                                c.drawBitmap(
                                    srcBmp,
                                    null,
                                    android.graphics.RectF(l, t, l + dw, t + dh),
                                    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG),
                                )
                                CharacterArtCache.saveBitmap(out, dest)
                                out.recycle()
                                srcBmp.recycle()
                            } else {
                                srcFile.copyTo(dest, overwrite = true)
                                CharacterArtCache.invalidate(dest.absolutePath)
                            }
                        }
                    }
                    val ps = if (hasSourceArt && dest.exists()) {
                        baseRig.partSpec(part).copy(imagePath = dest.absolutePath, visible = true)
                    } else {
                        baseRig.partSpec(part).copy(visible = true)
                    }
                    val savedRig = CharacterStore.save(context, baseRig.withPart(part, ps))
                    selectCharacter(savedRig)
                    selectedPart = part
                    tab = 2
                    controlMode = PuppetControlMode.PIVOT
                    showRig = true
                    message = if (hasSourceArt) {
                        "Dipasang ke ${part.label} — geser titik Pivot Bebas!"
                    } else {
                        "Layer masih kosong — gambar ${part.label} di tab Parts atau geser Pivot Bebas"
                    }
                },
                onUseOnMedia = { saved ->
                    activeSpec = saved
                    onUseOnMedia(saved)
                },
                onUseOnBlankVideo = { saved ->
                    activeSpec = saved
                    onUseOnBlankVideo(saved)
                },
                onBack = onBack,
                onToast = { message = it },
            )
        } else {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // Top Studio Bar
            Row(
                Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onBack)
                        .testTag("character_back_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.ChevronLeft, Palette.Text, size = 24.dp, description = "Back")
                }

                if (specNow != null) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { renaming = true }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            specNow.name,
                            style = Type.Title.copy(fontSize = 16.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(6.dp))
                        Glyph(LucideIcons.Pencil, Palette.TextSecondary, size = 14.dp, description = "Rename")
                    }

                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { showTemplatesSheet = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.LayoutTemplate, Palette.TextSecondary, size = 18.dp, description = "Base templates")
                    }

                    Spacer(Modifier.width(4.dp))

                    Box(
                        Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.CardPressed)
                            .clickable { saveCurrent() }
                            .testTag("character_save_btn")
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Glyph(LucideIcons.Check, Palette.Text, size = 14.dp, description = "Save")
                            Text("Save", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                        }
                    }

                    Spacer(Modifier.width(6.dp))

                    Box(
                        Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.Accent)
                            .clickable {
                                saveCurrent(silent = true)
                                showUseSheet = true
                            }
                            .testTag("character_use_btn")
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Glyph(LucideIcons.Film, Palette.OnAccent, size = 14.dp, description = "Use")
                            Text("Use", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                        }
                    }
                } else {
                    Text(
                        "Character Studio",
                        style = Type.Title.copy(fontSize = 17.sp),
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    )
                }
            }

            if (specNow == null) {
                // Clean Empty Studio Launch Screen (no forced characters)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF171A23))
                            .border(1.dp, Color(0xFF282D3B), RoundedCornerShape(20.dp))
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(Palette.Accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(LucideIcons.Paintbrush, Palette.Accent, size = 28.dp, description = "Studio")
                        }
                        Text("2D Rig & Animation Studio", style = Type.Title.copy(fontSize = 18.sp), textAlign = TextAlign.Center)
                        Text(
                            "Draw your own character parts on Canvas, import transparent PNGs onto articulated bones, and animate with keyframes.",
                            style = Type.Small.copy(color = Palette.TextSecondary),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Palette.Accent)
                                .clickable { createBlankCharacter() }
                                .testTag("character_empty_blank_btn"),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Glyph(LucideIcons.Plus, Palette.OnAccent, size = 18.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Create Blank Custom Rig", style = Type.Body.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Palette.Card)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                                .clickable { showTemplatesSheet = true }
                                .testTag("character_empty_template_btn"),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Glyph(LucideIcons.LayoutTemplate, Palette.Text, size = 17.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Load Base Rig Template", style = Type.Body.copy(color = Palette.Text, fontWeight = FontWeight.Medium))
                        }
                    }
                }
            } else {
                // Mode Pill Switcher + Saved Library Strip
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF141720))
                            .border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                            .padding(2.dp),
                    ) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    saveCurrent(silent = true)
                                    val existingFa = library.firstOrNull { it.mode == "frame_anim" || it.frameAnim != null }
                                    if (existingFa != null) selectCharacter(existingFa) else createBlankAnimation()
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text("Draw Frames", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.Medium))
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Palette.Accent)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text("Bone Rig", style = Type.Tiny.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .height(50.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { showNewSheet = true }
                            .testTag("character_new_btn")
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Glyph(LucideIcons.Plus, Palette.Accent, size = 16.dp, description = "New character")
                            Text("New", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium))
                        }
                    }

                    library.forEach { item ->
                        val active = item.id == specNow.id
                        val shownItem = if (active) specNow else item
                        @Suppress("UNUSED_VARIABLE") val artVer = CharacterArtCache.cacheVersion.intValue
                        Row(
                            Modifier
                                .height(50.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Color(0xFF18363E) else Palette.Card)
                                .border(
                                    if (active) 1.5.dp else 1.dp,
                                    if (active) Palette.Accent else Palette.Divider,
                                    RoundedCornerShape(10.dp),
                                )
                                .combinedClickable(
                                    onClick = { selectCharacter(item) },
                                    onLongClick = { menuFor = item },
                                )
                                .padding(start = 6.dp, end = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Canvas(Modifier.size(38.dp)) {
                                drawIntoCanvas { c ->
                                    CharacterRig.drawCharacter(
                                        c.nativeCanvas,
                                        shownItem,
                                        size.width,
                                        size.height,
                                        0.0,
                                        poseOverride = shownItem.basePose,
                                    )
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            Column {
                                Text(
                                    shownItem.name,
                                    style = Type.Small.copy(
                                        color = if (active) Palette.Accent else Palette.Text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                    ),
                                    maxLines = 1,
                                )
                                Text(
                                    MOTION_PRESETS.firstOrNull { it.first == shownItem.motionPreset }?.second ?: "Custom",
                                    style = Type.Tiny.copy(color = Palette.TextSecondary),
                                )
                            }
                        }
                    }
                }

                // Interactive Rig Stage
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.radialGradient(listOf(Color(0xFF232734), Color(0xFF121318))))
                        .border(
                            if (isRecordingMotion) 2.dp else 1.dp,
                            if (isRecordingMotion) Color(0xFFFF4D5E) else Color(0xFF2B2E3B),
                            RoundedCornerShape(16.dp),
                        ),
                ) {
                    val editingCustom = tab == 3 && specNow.motionPreset == "custom" && !isRecordingMotion
                    val rigVisible = showRig && !playing
                    @Suppress("UNUSED_VARIABLE") val artVer = CharacterArtCache.cacheVersion.intValue

                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(specNow.id, specNow.appearance.flipX, specNow.motionPreset, tab, selectedKfIdx, playing, showRig, controlMode, selectedPart, isRecordingMotion) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    val w = size.width.toFloat()
                                    val h = size.height.toFloat()
                                    if (w <= 0f || h <= 0f) return@awaitEachGesture

                                    if (controlMode == PuppetControlMode.PIVOT && !playing) {
                                        val unit = kotlin.math.min(w, h).coerceAtLeast(1f)
                                        val flip = if (specNow.appearance.flipX) -1f else 1f
                                        val startPs = specNow.partSpec(selectedPart)
                                        val startX = down.position.x
                                        val startY = down.position.y
                                        down.consume()
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            val curSpec = activeSpec ?: specNow
                                            val dxNorm = ((change.position.x - startX) / (unit * 0.42f)) * flip
                                            val dyNorm = ((change.position.y - startY) / (unit * 0.42f))
                                            val nextPs = startPs.copy(
                                                pivotX = (startPs.pivotX - dxNorm).coerceIn(-0.5f, 0.5f),
                                                pivotY = (startPs.pivotY - dyNorm).coerceIn(-0.5f, 0.5f),
                                            )
                                            activeSpec = curSpec.withPart(selectedPart, nextPs)
                                            change.consume()
                                        }
                                        return@awaitEachGesture
                                    }

                                    val hitPose = if (playing) CharacterRig.evaluatePose(specNow, animTimeSec).first else currentPoseForEditing()
                                    val joints = CharacterRig.computeJoints(specNow, hitPose, w, h)
                                    val hitRadius = 32.dp.toPx()
                                    val hit = joints.handlePoints()
                                        .minByOrNull { (_, pt) -> (pt - down.position).getDistance() }
                                        ?.takeIf { (_, pt) -> (pt - down.position).getDistance() <= hitRadius }
                                        ?.first ?: return@awaitEachGesture

                                    if (playing) {
                                        playing = false
                                        if (specNow.motionPreset != "custom") {
                                            activeSpec = specNow.copy(basePose = hitPose)
                                        }
                                    }
                                    showRig = true
                                    activeJoint = hit
                                    down.consume()

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        val base = currentPoseForEditing()
                                        val next = CharacterRig.dragJoint(specNow, base, hit, change.position.x, change.position.y, w, h, ikEnabled = ikEnabled)
                                        updateEditedPose(next)
                                        change.consume()
                                    }
                                    activeJoint = null
                                }
                            },
                    ) {
                        val w = size.width
                        val h = size.height
                        val gridColor = Color(0x14FFFFFF)
                        val step = w / 8f
                        var gx = step
                        while (gx < w) { drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), 1f); gx += step }
                        var gy = step
                        while (gy < h) { drawLine(gridColor, Offset(0f, gy), Offset(w, gy), 1f); gy += step }

                        drawIntoCanvas { c ->
                            // Dual Onion Skin (cyan prev KF + coral next KF)
                            if (!playing && editingCustom && onionSkin && specNow.keyframes.size >= 2) {
                                val sorted = specNow.keyframes.sortedBy { it.t }
                                val idx = selectedKfIdx.coerceIn(0, sorted.lastIndex)
                                val prevIdx = if (idx > 0) idx - 1 else sorted.lastIndex
                                val nextIdx = (idx + 1) % sorted.size
                                CharacterRig.drawCharacter(
                                    c.nativeCanvas, specNow, w, h, 0.0,
                                    poseOverride = sorted[prevIdx].pose,
                                    alphaScale = 0.24f,
                                    onionTintColor = 0xFF00CAE0.toInt(),
                                )
                                if (nextIdx != prevIdx) {
                                    CharacterRig.drawCharacter(
                                        c.nativeCanvas, specNow, w, h, 0.0,
                                        poseOverride = sorted[nextIdx].pose,
                                        alphaScale = 0.20f,
                                        onionTintColor = 0xFFFF5C8A.toInt(),
                                    )
                                }
                            }

                            val poseOverride = when {
                                playing -> null
                                isRecordingMotion -> specNow.basePose
                                editingCustom -> currentPoseForEditing()
                                tab == 2 || tab == 0 -> specNow.basePose
                                specNow.motionPreset == "custom" -> currentPoseForEditing()
                                else -> CharacterRig.evaluatePose(specNow, animTimeSec).first
                            }

                            CharacterRig.drawCharacter(
                                canvas = c.nativeCanvas,
                                spec = specNow,
                                w = w,
                                h = h,
                                timeSec = animTimeSec,
                                poseOverride = poseOverride,
                                showRig = rigVisible,
                                activeJoint = activeJoint,
                                highlightPart = if ((tab == 0 || controlMode == PuppetControlMode.PIVOT) && !playing) selectedPart else null,
                            )

                            if (controlMode == PuppetControlMode.PIVOT && !playing) {
                                val pivPt = CharacterRig.partPivotAnchor(specNow, poseOverride ?: specNow.basePose, selectedPart, w, h)
                                val arm = 18f
                                drawLine(Color(0xFFFFD60A), Offset(pivPt.x - arm, pivPt.y), Offset(pivPt.x + arm, pivPt.y), strokeWidth = 3f)
                                drawLine(Color(0xFFFFD60A), Offset(pivPt.x, pivPt.y - arm), Offset(pivPt.x, pivPt.y + arm), strokeWidth = 3f)
                                drawCircle(Color(0xFFFFD60A), radius = 10f, center = pivPt, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
                                drawCircle(Color.Black, radius = 3.5f, center = pivPt)
                            }
                        }
                    }

                    // Active Joint / Pivot / REC Badge
                    val jointNow = activeJoint
                    if (isRecordingMotion) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xDDE53935))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "REC ${String.format(java.util.Locale.US, "%.1fs", recordingElapsedSec)} / 6.0s — Drag joints!",
                                style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.Bold),
                            )
                        }
                    } else if (controlMode == PuppetControlMode.PIVOT && !playing) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xCC111318))
                                .border(1.dp, Color(0xFFFFD60A), RoundedCornerShape(20.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "Pivot Bebas: ${selectedPart.label} — Geser kanvas",
                                style = Type.Tiny.copy(color = Color(0xFFFFD60A), fontWeight = FontWeight.Bold),
                            )
                        }
                    } else if (jointNow != null) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xCC111318))
                                .border(1.dp, Palette.Accent, RoundedCornerShape(20.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(jointNow.label, style = Type.Small.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold))
                        }
                    }

                    // Stage Floating Controls
                    Row(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color(0xB8181A20))
                                .clickable {
                                    if (isRecordingMotion) finishMotionRecording() else playing = !playing
                                }
                                .testTag("character_play_toggle")
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Glyph(
                                if (playing) LucideIcons.Pause else LucideIcons.Play,
                                Palette.Accent,
                                size = 15.dp,
                                description = if (playing) "Pause" else "Play",
                            )
                            Text(if (playing) "Playing" else "Play", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium))
                        }
                    }

                    Row(
                        Modifier.align(Alignment.BottomEnd).padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StageIconPill(
                            icon = LucideIcons.Crosshair,
                            active = controlMode == PuppetControlMode.PIVOT,
                            description = "Pivot Bebas",
                        ) {
                            controlMode = if (controlMode == PuppetControlMode.PIVOT) PuppetControlMode.IK else PuppetControlMode.PIVOT
                        }
                        StageIconPill(
                            icon = LucideIcons.Spline,
                            active = ikEnabled,
                            description = if (ikEnabled) "IK mode" else "FK mode",
                        ) {
                            controlMode = if (ikEnabled) PuppetControlMode.FK else PuppetControlMode.IK
                        }
                        if (editingCustom) {
                            StageIconPill(icon = LucideIcons.Layers, active = onionSkin, description = "Onion skin") {
                                onionSkin = !onionSkin
                            }
                        }
                        StageIconPill(
                            icon = if (showRig && !playing) LucideIcons.Eye else LucideIcons.EyeOff,
                            active = showRig && !playing,
                            description = "Toggle rig",
                        ) { showRig = !showRig }
                        StageIconPill(
                            icon = LucideIcons.FlipHorizontal2,
                            active = specNow.appearance.flipX,
                            description = "Flip horizontally",
                        ) {
                            activeSpec = specNow.copy(appearance = specNow.appearance.copy(flipX = !specNow.appearance.flipX))
                        }
                    }
                }

                // Bottom Pro Studio Tabs & Panels
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(276.dp)
                        .background(Palette.Panel),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .background(Color(0xFF14151A))
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf("Parts", "Style", "Rig", "Animate").forEachIndexed { idx, label ->
                            val on = tab == idx
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) Palette.CardPressed else Color.Transparent)
                                    .clickable { tab = idx }
                                    .testTag("character_tab_${label.lowercase()}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    style = Type.Small.copy(
                                        color = if (on) Palette.Accent else Palette.TextSecondary,
                                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 13.sp,
                                    ),
                                )
                            }
                        }
                    }

                    when (tab) {
                        0 -> PartsTab(
                            spec = specNow,
                            selectedPart = selectedPart,
                            removeSolidBgOnImport = removeSolidBgOnImport,
                            onSelectPart = { selectedPart = it },
                            onToggleRemoveBg = { removeSolidBgOnImport = !removeSolidBgOnImport },
                            onDrawPart = { part ->
                                playing = false
                                drawingPart = part
                            },
                            onImportPng = { part ->
                                playing = false
                                pendingImportPart = part
                                pngPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onImportFromAsset = { part ->
                                playing = false
                                assetPickerPart = part
                            },
                            onClearPart = { part ->
                                val curPs = specNow.partSpec(part)
                                if (curPs.imagePath.isNotBlank()) {
                                    runCatching { File(curPs.imagePath).delete() }
                                    CharacterArtCache.invalidate(curPs.imagePath)
                                }
                                activeSpec = CharacterStore.save(
                                    context,
                                    specNow.withPart(part, curPs.copy(imagePath = "", scale = 1f, offsetX = 0f, offsetY = 0f, rotationDeg = 0f)),
                                )
                            },
                            onUpdatePart = { part, nextPs ->
                                activeSpec = specNow.withPart(part, nextPs)
                            },
                            onShiftLayer = { part, delta ->
                                val curPs = specNow.partSpec(part)
                                activeSpec = specNow.withPart(part, curPs.copy(zIndex = (curPs.zIndex + delta).coerceIn(0, 120)))
                            },
                        )
                        1 -> StyleTab(
                            spec = specNow,
                            colorPart = colorPart,
                            onColorPartChange = { colorPart = it },
                            onChange = { activeSpec = it },
                            onPickAudio = {
                                playing = false
                                rigAudioPicker.launch(arrayOf("audio/*"))
                            },
                            onRemoveAudio = {
                                playing = false
                                CharacterArtCache.removeRigAudio(context, specNow.id)
                                activeSpec = CharacterStore.save(
                                    context,
                                    specNow.copy(rigAudioPath = "", rigAudioTitle = "", lipSyncEnabled = false, lipSyncPeaks = emptyList()),
                                )
                                message = "Audio Lip-Sync dihapus"
                            },
                        )
                        2 -> RigTab(
                            controlMode = controlMode,
                            selectedPart = selectedPart,
                            copiedPose = copiedPose,
                            onSelectControlMode = { controlMode = it },
                            onSelectPart = { selectedPart = it },
                            onMirrorPose = {
                                playing = false
                                showRig = true
                                updateEditedPose(CharacterRig.mirrorPose(currentPoseForEditing()))
                            },
                            onCopyPose = {
                                copiedPose = currentPoseForEditing()
                                message = "Pose copied"
                            },
                            onPastePose = {
                                val p = copiedPose ?: return@RigTab
                                playing = false
                                showRig = true
                                updateEditedPose(p)
                            },
                            onResetPose = {
                                playing = false
                                showRig = true
                                updateEditedPose(RigPose())
                            },
                            onResetSelectedPivot = {
                                val cur = specNow.partSpec(selectedPart)
                                activeSpec = specNow.withPart(selectedPart, cur.copy(pivotX = 0f, pivotY = 0f))
                                message = "Pivot ${selectedPart.label} di-reset"
                            },
                            onApplyPosePreset = { pose ->
                                playing = false
                                showRig = true
                                updateEditedPose(pose)
                            },
                        )
                        else -> AnimateTab(
                            spec = specNow,
                            selectedKfIdx = selectedKfIdx,
                            isRecording = isRecordingMotion,
                            recordingSec = recordingElapsedSec,
                            copiedPose = copiedPose,
                            onSelectMotion = { id ->
                                activeSpec = specNow.copy(motionPreset = id)
                                playing = true
                                animTimeSec = 0.0
                            },
                            onToggleRecord = ::startOrStopRecording,
                            onSelectKf = { idx ->
                                selectedKfIdx = idx
                                playing = false
                                showRig = true
                            },
                            onAddKf = ::addKeyframeFromCurrent,
                            onDuplicateKf = {
                                val kfs = specNow.keyframes.sortedBy { it.t }.toMutableList()
                                val safe = selectedKfIdx.coerceIn(0, kfs.lastIndex)
                                val src = kfs[safe]
                                val newT = (src.t + 0.08f).coerceIn(0f, 1f)
                                kfs.add(src.copy(t = newT))
                                val sorted = kfs.sortedBy { it.t }
                                activeSpec = specNow.copy(keyframes = sorted)
                                selectedKfIdx = sorted.indexOfFirst { it.t == newT }.coerceAtLeast(0)
                            },
                            onMirrorKf = {
                                playing = false
                                updateEditedPose(CharacterRig.mirrorPose(currentPoseForEditing()))
                            },
                            onCopyKfPose = {
                                copiedPose = currentPoseForEditing()
                                message = "Keyframe pose copied"
                            },
                            onPasteKfPose = {
                                val p = copiedPose ?: return@AnimateTab
                                playing = false
                                updateEditedPose(p)
                            },
                            onDeleteKf = {
                                val kfs = specNow.keyframes.sortedBy { it.t }.toMutableList()
                                if (kfs.size > 2) {
                                    val idx = selectedKfIdx.coerceIn(0, kfs.lastIndex)
                                    kfs.removeAt(idx)
                                    activeSpec = specNow.copy(keyframes = kfs)
                                    selectedKfIdx = idx.coerceIn(0, kfs.lastIndex)
                                }
                            },
                            onUpdateKfTime = { newT ->
                                val kfs = specNow.keyframes.sortedBy { it.t }.toMutableList()
                                val idx = selectedKfIdx.coerceIn(0, kfs.lastIndex)
                                val updatedKf = kfs[idx].copy(t = newT.coerceIn(0f, 1f))
                                kfs[idx] = updatedKf
                                val sorted = kfs.sortedBy { it.t }
                                activeSpec = specNow.copy(keyframes = sorted)
                                selectedKfIdx = sorted.indexOf(updatedKf).coerceAtLeast(0)
                            },
                            onUpdateKfEasing = { easing ->
                                val kfs = specNow.keyframes.sortedBy { it.t }.toMutableList()
                                val idx = selectedKfIdx.coerceIn(0, kfs.lastIndex)
                                kfs[idx] = kfs[idx].copy(easing = easing)
                                activeSpec = specNow.copy(keyframes = kfs)
                            },
                            onUpdateKfExpression = { expr ->
                                val kfs = specNow.keyframes.sortedBy { it.t }.toMutableList()
                                val idx = selectedKfIdx.coerceIn(0, kfs.lastIndex)
                                kfs[idx] = kfs[idx].copy(expression = expr)
                                activeSpec = specNow.copy(keyframes = kfs)
                            },
                            onUpdateLoopDuration = { dur ->
                                activeSpec = specNow.copy(loopDurationSec = dur)
                            },
                            onUpdateSpeed = { sp ->
                                activeSpec = specNow.copy(speed = sp)
                            },
                        )
                    }
                }
            }
        }
        }

        // Rename Dialog
        if (renaming && specNow != null) {
            RenameCharacterDialog(
                initial = specNow.name,
                onDismiss = { renaming = false },
                onConfirm = { newName ->
                    val saved = CharacterStore.save(context, specNow.copy(name = newName))
                    activeSpec = saved
                    renaming = false
                },
            )
        }

        // Animation Projects Manager Sheet (from FrameAnimStudioScreen)
        if (showProjectsSheet) {
            StudioBottomSheet(title = "Proyek Animasi", onDismiss = { showProjectsSheet = false }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Accent)
                            .clickable {
                                showProjectsSheet = false
                                showNewAnimSetup = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Glyph(LucideIcons.Plus, Palette.OnAccent, size = 16.dp)
                            Text("Animasi Baru", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                        }
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable {
                                showProjectsSheet = false
                                showNewSheet = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Glyph(LucideIcons.Spline, Palette.Text, size = 15.dp)
                            Text("Bone Rig", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    library.forEach { item ->
                        val isCur = item.id == specNow?.id
                        val isAnim = item.mode == "frame_anim" || item.frameAnim != null
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isCur) Color(0xFF18363E) else Palette.Card)
                                .border(1.dp, if (isCur) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                .clickable {
                                    showProjectsSheet = false
                                    selectCharacter(item)
                                }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Canvas(Modifier.size(40.dp)) {
                                drawIntoCanvas { c ->
                                    CharacterRig.drawCharacter(c.nativeCanvas, item, size.width, size.height, 0.0, poseOverride = item.basePose)
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = Type.Small.copy(color = if (isCur) Palette.Accent else Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1)
                                Text(
                                    if (isAnim) "${item.frameAnim?.canvasRatio?.id ?: "1:1"} • ${item.frameAnim?.frames?.size ?: 1} frame • ${item.frameAnim?.fps ?: 12} fps" else "Bone Rig",
                                    style = Type.Tiny.copy(color = Palette.TextSecondary),
                                )
                            }
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).clickable {
                                    menuFor = item
                                    showProjectsSheet = false
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(LucideIcons.SlidersHorizontal, Palette.TextSecondary, size = 15.dp)
                            }
                        }
                    }
                }
            }
        }

        // New Animation Project Setup Sheet (Ratio 1:1 / 9:16 / 16:9, FPS, Paper, Starter Template)
        if (showNewAnimSetup) {
            var draftName by remember { mutableStateOf("Anim ${library.size + 1}") }
            var draftRatio by remember { mutableStateOf(AnimCanvasRatio.SQUARE) }
            var draftFps by remember { mutableIntStateOf(12) }
            var draftPaper by remember { mutableStateOf("transparent") }
            var draftTemplate by remember { mutableStateOf(AnimStarterTemplate.BLANK) }

            StudioBottomSheet(title = "Proyek Animasi Baru", onDismiss = { showNewAnimSetup = false }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text("Nama Proyek", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Spacer(Modifier.height(4.dp))
                    BasicTextField(
                        value = draftName,
                        onValueChange = { if (it.length <= 24) draftName = it },
                        singleLine = true,
                        cursorBrush = SolidColor(Palette.Accent),
                        textStyle = TextStyle(color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                    Spacer(Modifier.height(10.dp))

                    Text("Template Pemula", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnimStarterTemplate.entries.forEach { tpl ->
                            val selected = draftTemplate == tpl
                            Column(
                                Modifier
                                    .width(126.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color(0xFF18363E) else Palette.Card)
                                    .border(1.5.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                    .clickable { draftTemplate = tpl }
                                    .testTag("anim_tpl_${tpl.id}")
                                    .padding(horizontal = 9.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    tpl.title,
                                    style = Type.Tiny.copy(color = if (selected) Palette.Accent else Palette.Text, fontWeight = FontWeight.Bold, fontSize = 11.sp),
                                    maxLines = 1,
                                )
                                Text(
                                    tpl.subtitle,
                                    style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 9.sp),
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    Text("Rasio Kanvas", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnimCanvasRatio.entries.forEach { ratio ->
                            val selected = draftRatio == ratio
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) Color(0xFF18363E) else Palette.Card)
                                    .border(1.5.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(12.dp))
                                    .clickable { draftRatio = ratio }
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                val boxW = when (ratio) {
                                    AnimCanvasRatio.SQUARE -> 22.dp
                                    AnimCanvasRatio.PORTRAIT -> 14.dp
                                    AnimCanvasRatio.LANDSCAPE -> 28.dp
                                }
                                val boxH = when (ratio) {
                                    AnimCanvasRatio.SQUARE -> 22.dp
                                    AnimCanvasRatio.PORTRAIT -> 24.dp
                                    AnimCanvasRatio.LANDSCAPE -> 16.dp
                                }
                                Box(
                                    Modifier
                                        .size(boxW, boxH)
                                        .clip(RoundedCornerShape(4.dp))
                                        .border(1.5.dp, if (selected) Palette.Accent else Palette.TextSecondary, RoundedCornerShape(4.dp)),
                                )
                                Text(ratio.label, style = Type.Tiny.copy(color = if (selected) Palette.Accent else Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 10.sp))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    Text("Frame Per Detik (FPS)", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ANIM_FPS_OPTIONS.forEach { fps ->
                            val selected = draftFps == fps
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Palette.Accent else Palette.Card)
                                    .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                                    .clickable { draftFps = fps }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("$fps", style = Type.Small.copy(color = if (selected) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    Text("Latar Awal", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ANIM_PAPER_OPTIONS.forEach { (hex, label) ->
                            val selected = draftPaper == hex
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Color(0xFF18363E) else Palette.Card)
                                    .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                                    .clickable { draftPaper = hex }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(label, style = Type.Tiny.copy(color = if (selected) Palette.Accent else Palette.Text, fontSize = 10.sp), maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.Accent)
                            .clickable {
                                showNewAnimSetup = false
                                createBlankAnimation(
                                    name = draftName.trim().ifBlank { "Anim ${library.size + 1}" },
                                    ratio = draftRatio,
                                    fps = draftFps,
                                    paperColor = draftPaper,
                                    template = draftTemplate,
                                )
                            }
                            .testTag("anim_create_confirm_btn"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (draftTemplate == AnimStarterTemplate.BLANK) "Mulai Menggambar" else "Buat Dari Template",
                            style = Type.Body.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
        }

        // New Project Type Picker Sheet
        if (showNewSheet) {
            StudioBottomSheet(title = "Proyek Baru", onDismiss = { showNewSheet = false }) {
                SheetOptionRow(
                    icon = LucideIcons.Film,
                    title = "Animasi Frame-by-Frame",
                    subtitle = "Pilih rasio 1:1, 9:16, atau 16:9 lalu gambar bebas tiap frame",
                ) {
                    showNewSheet = false
                    showNewAnimSetup = true
                }
                Spacer(Modifier.height(10.dp))
                SheetOptionRow(
                    icon = LucideIcons.Paintbrush,
                    title = "Blank Bone Rig",
                    subtitle = "Draw your own parts or import PNG images onto articulated bones",
                ) {
                    showNewSheet = false
                    createBlankCharacter()
                }
                Spacer(Modifier.height(10.dp))
                SheetOptionRow(
                    icon = LucideIcons.LayoutTemplate,
                    title = "From Base Rig Template",
                    subtitle = "Start from Hero, Chibi, or Stickman rig proportions",
                ) {
                    showNewSheet = false
                    showTemplatesSheet = true
                }
            }
        }

        // Optional Base Templates Sheet
        if (showTemplatesSheet) {
            StudioBottomSheet(title = "Base Rig Templates", onDismiss = { showTemplatesSheet = false }) {
                CharacterStore.starterTemplates().forEachIndexed { idx, tpl ->
                    if (idx > 0) Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.Card)
                            .clickable {
                                showTemplatesSheet = false
                                createFromTemplate(tpl)
                            }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Canvas(Modifier.size(44.dp)) {
                            drawIntoCanvas { c ->
                                CharacterRig.drawCharacter(c.nativeCanvas, tpl, size.width, size.height, 0.0, poseOverride = tpl.basePose)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tpl.name, style = Type.Body.copy(fontWeight = FontWeight.SemiBold))
                            Text("Editable rig base (${tpl.appearance.archetype})", style = Type.Tiny.copy(color = Palette.TextSecondary))
                        }
                        Glyph(LucideIcons.Plus, Palette.Accent, size = 18.dp)
                    }
                }
            }
        }

        // Character Actions Sheet (Duplicate / Delete)
        menuFor?.let { target ->
            StudioBottomSheet(title = target.name, onDismiss = { menuFor = null }) {
                SheetActionRow(LucideIcons.Copy, "Duplicate character") {
                    val dup = CharacterStore.duplicate(context, target)
                    selectCharacter(dup)
                    menuFor = null
                    message = "Duplicated"
                }
                Spacer(Modifier.height(6.dp))
                SheetActionRow(LucideIcons.Trash2, "Delete character", danger = true) {
                    CharacterStore.delete(context, target.id)
                    menuFor = null
                    val remaining = CharacterStore.loadAll(context)
                    activeSpec = remaining.firstOrNull() ?: CharacterStore.save(context, buildBlankFrameAnimSpec(1))
                    message = "Deleted"
                }
            }
        }

        // Use Character in Video Sheet
        if (showUseSheet && specNow != null) {
            val saved = remember(specNow) { CharacterStore.save(context, specNow) }
            StudioBottomSheet(title = "Use \"${saved.name}\" in Video", onDismiss = { showUseSheet = false }) {
                SheetOptionRow(
                    icon = LucideIcons.ImagePlus,
                    title = "Add to Video or Photo",
                    subtitle = "Pick clips from your phone and animate ${saved.name} over them",
                ) {
                    showUseSheet = false
                    onUseOnMedia(saved)
                }
                Spacer(Modifier.height(10.dp))
                SheetOptionRow(
                    icon = LucideIcons.Film,
                    title = "Blank Studio Video (5s)",
                    subtitle = "Start a clean animation canvas with ${saved.name} ready to edit",
                ) {
                    showUseSheet = false
                    onUseOnBlankVideo(saved)
                }
                Spacer(Modifier.height(10.dp))
                SheetOptionRow(
                    icon = LucideIcons.WandSparkles,
                    title = "Bake ke Frame-by-Frame (12 Frame)",
                    subtitle = "Konversi gerak bone rig ini menjadi gambar frame agar bisa ditambah efek manual",
                ) {
                    showUseSheet = false
                    val baked = FrameAnimRigBaker.bakeRigToFrameAnim(context, saved, frameCount = 12, fps = 12)
                    val savedBaked = CharacterStore.save(context, baked)
                    selectCharacter(savedBaked)
                    message = "Rig berhasil di-bake ke 12 frame!"
                }
            }
        }

        assetPickerPart?.let { targetPart ->
            val cur = specNow
            io.github.artcraftandroid.capcraft.ui.assets.AssetStickerPickerDialog(
                onPick = { asset ->
                    assetPickerPart = null
                    if (cur != null && asset.filePath.isNotBlank()) {
                        scope.launch {
                            val dest = CharacterArtCache.partFile(context, cur.id, targetPart.id)
                            val ok = withContext(Threads.thumbnails) {
                                runCatching {
                                    dest.parentFile?.mkdirs()
                                    File(asset.filePath).copyTo(dest, overwrite = true)
                                    CharacterArtCache.invalidate(dest.absolutePath)
                                    true
                                }.getOrDefault(false)
                            }
                            if (ok) {
                                val ps = cur.partSpec(targetPart).copy(imagePath = dest.absolutePath, visible = true)
                                var updated = cur.withPart(targetPart, ps)
                                if (targetPart == BonePartId.HEAD && updated.appearance.archetype == "custom") {
                                    updated = updated.copy(appearance = updated.appearance.copy(faceOverlayMode = "none"))
                                }
                                activeSpec = CharacterStore.save(context, updated)
                                message = "\"${asset.title}\" dipasang ke ${targetPart.label}"
                            } else {
                                message = "Gagal memakai gambar aset"
                            }
                        }
                    }
                },
                onDismiss = { assetPickerPart = null },
            )
        }

        Toast(message) { message = null }
    }
}

@Composable
private fun StageIconPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (active) Palette.Accent else Color(0xB8181A20))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, if (active) Palette.OnAccent else Palette.Text, size = 16.dp, description = description)
    }
}

@Composable
private fun StudioBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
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
                .padding(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = Type.Title.copy(fontSize = 16.sp))
                Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Close")
                }
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SheetOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(Palette.Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(icon, Palette.Accent, size = 20.dp, description = title)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Body.copy(fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary))
        }
        Glyph(LucideIcons.ChevronRight, Palette.TextSecondary, size = 18.dp)
    }
}

@Composable
private fun SheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, if (danger) Color(0xFFFF4D5E) else Palette.Text, size = 18.dp, description = label)
        Spacer(Modifier.width(12.dp))
        Text(label, style = Type.Body.copy(color = if (danger) Color(0xFFFF4D5E) else Palette.Text, fontWeight = FontWeight.Medium))
    }
}

@Composable
private fun RenameCharacterDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xAA000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(18.dp),
        ) {
            Text("Rename Character", style = Type.Title)
            Spacer(Modifier.height(12.dp))
            BasicTextField(
                value = draft,
                onValueChange = { if (it.length <= 24) draft = it },
                singleLine = true,
                cursorBrush = SolidColor(Palette.Accent),
                textStyle = TextStyle(color = Palette.Text, fontSize = 16.sp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Card)
                    .padding(14.dp)
                    .focusRequester(focus),
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text("Cancel", style = Type.Small.copy(color = Palette.TextSecondary))
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Palette.Accent)
                        .clickable {
                            val clean = draft.trim()
                            if (clean.isNotEmpty()) onConfirm(clean)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text("Save", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}
