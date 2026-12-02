package io.github.vidpro.ui.gameplay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.vidpro.core.AnimCanvasRatio
import io.github.vidpro.core.GameplayControlSlot
import io.github.vidpro.core.GameplayDetectedControls
import io.github.vidpro.core.GameplayProjectSpec
import io.github.vidpro.core.GameplayRecorder
import io.github.vidpro.core.GameplaySourceKind
import io.github.vidpro.core.GameplayStore
import io.github.vidpro.engine.Threads
import io.github.vidpro.ui.Gamepad2Icon
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette
import io.github.vidpro.ui.Type
import io.github.vidpro.ui.common.Toast
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * **Gameplay Studio**: Import standalone HTML5 games or large `.zip` web game bundles, play them
 * offline inside a full-resolution virtual display (keeping Portrait ergonomics even for 16:9 or
 * shrunk preview stages), auto-sync with standard W3C Gamepad API & Keyboard controls, snap 1080p
 * PNG thumbnails, tag highlight moments, and record MP4 clips with game+mic audio straight into
 * Video Editor (including automatic 9:16 blurred Shorts framing).
 */
@Composable
fun GameplayScreen(
    initialGameId: String? = null,
    onBack: () -> Unit,
    onOpenInVideoEditor: (
        mp4File: File,
        title: String,
        ratio: AnimCanvasRatio,
        editorMode: GameplayEditorMode,
        highlightMomentsMs: List<Long>,
    ) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val games = remember(GameplayStore.version.intValue) { GameplayStore.loadAll(context) }
    var activeGame by remember(initialGameId) {
        mutableStateOf(
            initialGameId?.let { id -> games.firstOrNull { it.id == id } } ?: games.firstOrNull(),
        )
    }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var jsError by remember { mutableStateOf<String?>(null) }
    var detectedControls by remember(activeGame?.id) { mutableStateOf(GameplayDetectedControls()) }

    // Recording & Highlight Markers
    var isRecording by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    val highlightMomentsMs = remember { mutableStateListOf<Long>() }
    var finalizingRecording by remember { mutableStateOf(false) }
    var recordedClipFile by remember { mutableStateOf<File?>(null) }
    var snapshotFile by remember { mutableStateOf<File?>(null) }

    // Modals & sheets
    var showLibrarySheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showCustomKeySheet by remember { mutableStateOf(false) }
    var renamingGame by remember { mutableStateOf<GameplayProjectSpec?>(null) }
    var importingBusy by remember { mutableStateOf(false) }
    var importProgressText by remember { mutableStateOf("Menyiapkan game...") }
    var message by remember { mutableStateOf<String?>(null) }

    val controllerRef = remember { arrayOfNulls<GameplaySessionController>(1) }

    DisposableEffect(Unit) {
        onDispose {
            controllerRef[0]?.discardRecording()
        }
    }

    fun persistGame(updated: GameplayProjectSpec) {
        activeGame = GameplayStore.save(context, updated)
    }

    fun selectGame(spec: GameplayProjectSpec) {
        if (isRecording) {
            message = "Hentikan rekaman sebelum mengganti game."
            return
        }
        jsError = null
        detectedControls = GameplayDetectedControls()
        activeGame = spec
        reloadNonce++
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val g = activeGame ?: return@rememberLauncherForActivityResult
        if (granted) {
            persistGame(g.copy(recordMicAudio = true))
            message = "Rekam Mic Komentar aktif"
        } else {
            persistGame(g.copy(recordMicAudio = false))
            message = "Izin mikrofon ditolak; hanya audio game yang direkam."
        }
    }

    fun handleSelectAudioMode(wantGameAudio: Boolean, wantMicAudio: Boolean) {
        val g = activeGame ?: return
        if (!wantMicAudio) {
            persistGame(g.copy(recordGameAudio = wantGameAudio, recordMicAudio = false))
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            persistGame(g.copy(recordGameAudio = wantGameAudio, recordMicAudio = true))
        } else {
            persistGame(g.copy(recordGameAudio = wantGameAudio, recordMicAudio = false))
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun startRecording() {
        val game = activeGame ?: return
        val ctrl = controllerRef[0] ?: return
        if (isRecording || finalizingRecording) return
        elapsedMs = 0L
        highlightMomentsMs.clear()
        isPaused = false
        val started = ctrl.startRecording(
            scope = scope,
            fps = game.fps,
            gameName = game.name,
            captureGameAudio = game.recordGameAudio,
            captureMicAudio = game.recordMicAudio,
            onElapsedMs = { elapsedMs = it },
        )
        if (started) {
            isRecording = true
        } else {
            message = "Gagal memulai perekam layar game."
        }
    }

    fun togglePauseRecording() {
        val ctrl = controllerRef[0] ?: return
        val next = !isPaused
        isPaused = next
        ctrl.setPaused(next)
    }

    fun markHighlightMoment() {
        if (!isRecording || isPaused) return
        val t = elapsedMs.coerceAtLeast(300L)
        val last = highlightMomentsMs.lastOrNull() ?: -1000L
        if (t - last >= 500L) {
            highlightMomentsMs.add(t)
            message = "Momen #${highlightMomentsMs.size} ditandai (${formatElapsedMs(t)})"
        }
    }

    fun stopRecording() {
        val ctrl = controllerRef[0] ?: return
        if (!isRecording || finalizingRecording) return
        finalizingRecording = true
        isRecording = false
        isPaused = false
        scope.launch {
            val file = runCatching { ctrl.stopRecording() }.getOrNull()
            finalizingRecording = false
            if (file != null) {
                recordedClipFile = file
            } else {
                message = "Gagal menyelesaikan rekaman video."
            }
        }
    }

    fun captureSnapshot() {
        val game = activeGame ?: return
        val ctrl = controllerRef[0] ?: return
        scope.launch {
            val file = runCatching { ctrl.captureSnapshotPng(game.name) }.getOrNull()
            if (file != null) {
                snapshotFile = file
            } else {
                message = "Gagal mengambil snapshot layar game."
            }
        }
    }

    val importGameLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importingBusy = true
            importProgressText = "Membuka arsip game..."
            scope.launch {
                runCatching {
                    withContext(Threads.commands) {
                        GameplayStore.importGameFromUri(context, uri) { files, bytes, entryName ->
                            val sizeTxt = GameplayStore.formatBytes(bytes)
                            val label = if (files > 0) {
                                "Mengekstrak $files file ($sizeTxt)${if (entryName.isNotBlank()) "\n$entryName" else ""}"
                            } else {
                                "Menyiapkan ${entryName.ifBlank { "game" }}..."
                            }
                            mainHandler.post { importProgressText = label }
                        }
                    }
                }.onSuccess { imported ->
                    importingBusy = false
                    selectGame(imported)
                    val sizeTxt = GameplayStore.formatBytes(imported.totalBytes)
                    message = if (imported.sourceKind == GameplaySourceKind.ZIP) {
                        "Bundle ZIP \"${imported.name}\" (${imported.fileCount} file • $sizeTxt) siap"
                    } else {
                        "Game HTML \"${imported.name}\" ($sizeTxt) siap"
                    }
                }.onFailure { err ->
                    importingBusy = false
                    message = err.message ?: "Gagal mengimpor file game."
                }
            }
        }
    }

    fun launchImportPicker() {
        importGameLauncher.launch(
            arrayOf(
                "application/zip",
                "application/x-zip-compressed",
                "text/html",
                "application/xhtml+xml",
                "*/*",
            ),
        )
    }

    BackHandler {
        when {
            snapshotFile != null -> {
                runCatching { snapshotFile?.delete() }
                snapshotFile = null
            }
            recordedClipFile != null -> {
                runCatching { recordedClipFile?.delete() }
                recordedClipFile = null
            }
            showCustomKeySheet -> showCustomKeySheet = false
            renamingGame != null -> renamingGame = null
            showSettingsSheet -> showSettingsSheet = false
            showLibrarySheet -> showLibrarySheet = false
            else -> {
                controllerRef[0]?.discardRecording()
                onBack()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.EditorTop)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // 1. Slim Studio Top Bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .background(Palette.EditorTop)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(40.dp, 48.dp)
                        .clip(CircleShape)
                        .clickable {
                            controllerRef[0]?.discardRecording()
                            onBack()
                        }
                        .testTag("gameplay_back_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.ChevronLeft, Palette.DockText, size = 22.dp, description = "Kembali")
                }

                Spacer(Modifier.width(2.dp))
                Row(
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Palette.Card)
                        .clickable { showLibrarySheet = true }
                        .padding(horizontal = 9.dp)
                        .testTag("gameplay_project_picker"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(Gamepad2Icon, Palette.Accent, size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        activeGame?.name ?: "Pilih Game HTML / ZIP",
                        style = Type.Small.copy(
                            color = if (activeGame != null) Palette.Text else Palette.TextSecondary,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Glyph(LucideIcons.ChevronDown, Palette.TextSecondary, size = 14.dp)
                }

                Spacer(Modifier.width(4.dp))
                val game = activeGame
                Box(
                    Modifier
                        .size(36.dp, 48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = game != null) {
                            jsError = null
                            reloadNonce++
                        }
                        .testTag("gameplay_restart_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(
                        LucideIcons.RotateCw,
                        if (game != null) Palette.DockText else Palette.Disabled,
                        size = 18.dp,
                        description = "Muat Ulang Game",
                    )
                }
                Box(
                    Modifier
                        .size(36.dp, 48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = game != null) {
                            game?.let { g ->
                                val nextMuted = !g.muted
                                persistGame(g.copy(muted = nextMuted))
                                controllerRef[0]?.evalJs(
                                    "window.__VIDPRO_SET_MUTED && window.__VIDPRO_SET_MUTED($nextMuted);",
                                )
                            }
                        }
                        .testTag("gameplay_mute_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    val muted = game?.muted == true
                    Glyph(
                        if (muted) LucideIcons.VolumeX else LucideIcons.Volume2,
                        when {
                            game == null -> Palette.Disabled
                            muted -> Color(0xFFFF7A88)
                            else -> Palette.DockText
                        },
                        size = 18.dp,
                        description = if (muted) "Suara Mati" else "Suara Hidup",
                    )
                }
                Box(
                    Modifier
                        .size(36.dp, 48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = game != null && !isRecording) { showSettingsSheet = true }
                        .testTag("gameplay_settings_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(
                        LucideIcons.Settings,
                        when {
                            game == null || isRecording -> Palette.Disabled
                            showSettingsSheet -> Palette.Accent
                            else -> Palette.DockText
                        },
                        size = 18.dp,
                        description = "Setelan Kanvas",
                    )
                }
            }

            // 2. Portrait-Safe Interactive Stage
            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Palette.Black)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val game = activeGame
                if (game == null) {
                    GameplayEmptyState(onImport = ::launchImportPicker)
                } else {
                    val ratio = game.canvasRatio
                    val aspect = (ratio.widthPx.toFloat() / ratio.heightPx.toFloat()).coerceIn(0.45f, 1.9f)
                    val (outW, outH) = game.exportDimensions()
                    val availW = maxWidth
                    val safeH = (maxHeight - 24.dp).coerceAtLeast(80.dp)
                    val availRatio = availW / safeH
                    val fitW = if (availRatio > aspect) safeH * aspect else availW
                    val fitH = if (availRatio > aspect) safeH else availW / aspect
                    val pScale = game.previewScale.coerceIn(0.45f, 1.0f)
                    val stageW = fitW * pScale
                    val stageH = fitH * pScale

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        val previewPct = (pScale * 100f).roundToInt()
                        val previewSuffix = if (previewPct < 99) " • Preview $previewPct%" else ""
                        val audioTag = when {
                            game.recordGameAudio && game.recordMicAudio -> " • Audio+Mic"
                            game.recordGameAudio -> " • Audio"
                            game.recordMicAudio -> " • Mic"
                            else -> ""
                        }
                        Text(
                            "${ratio.id} • ${outW}×${outH} • ${game.fps}fps$audioTag$previewSuffix",
                            style = Type.Tiny.copy(
                                color = if (isRecording) Color(0xFFFF8894) else Palette.TextSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            modifier = Modifier.padding(bottom = 5.dp),
                        )
                        Box(
                            Modifier
                                .width(stageW)
                                .height(stageH)
                                .clip(RoundedCornerShape(12.dp))
                                .border(
                                    width = if (isRecording) 2.dp else 1.dp,
                                    color = if (isRecording) Color(0xFFFF4D4F) else Palette.Divider,
                                    shape = RoundedCornerShape(12.dp),
                                ),
                        ) {
                            GameplayStageHost(
                                spec = game,
                                reloadNonce = reloadNonce,
                                onControllerReady = { controllerRef[0] = it },
                                onDetectedControls = { detectedControls = it },
                                onJsError = { jsError = it },
                            )
                        }
                    }
                }
            }

            jsError?.let { err ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xDD441B22))
                        .clickable { jsError = null }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Glyph(LucideIcons.TriangleAlert, Color(0xFFFF8894), size = 14.dp)
                    Text(
                        err,
                        style = Type.Tiny.copy(color = Color(0xFFFFD0D5), fontSize = 11.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 3. Hybrid Auto-Sync Virtual Gamepad (Below Game Stage -> Pure Video Capture)
            AnimatedVisibility(visible = activeGame?.gamepadEnabled == true && activeGame != null) {
                val g = activeGame
                if (g != null) {
                    Column {
                        HorizontalDivider(color = Palette.Divider, thickness = 1.dp)
                        VirtualGamepadBar(
                            profile = g.controller,
                            detected = detectedControls,
                            onProfileChange = { nextProfile ->
                                persistGame(g.copy(controller = nextProfile))
                            },
                            onKeyEvent = { binding, down, gpIdx ->
                                val jsKey = binding.key.replace("'", "\\'")
                                val jsCode = binding.code.replace("'", "\\'")
                                controllerRef[0]?.evalJs(
                                    "window.__VIDPRO_KEY && window.__VIDPRO_KEY('$jsKey', '$jsCode', ${binding.keyCode}, $down, $gpIdx);",
                                )
                            },
                            onAnalogMove = { lx, ly ->
                                val prof = g.controller
                                val up = prof.bindingFor(GameplayControlSlot.UP)
                                val down = prof.bindingFor(GameplayControlSlot.DOWN)
                                val left = prof.bindingFor(GameplayControlSlot.LEFT)
                                val right = prof.bindingFor(GameplayControlSlot.RIGHT)
                                controllerRef[0]?.evalJs(
                                    "window.__VIDPRO_ANALOG && window.__VIDPRO_ANALOG($lx, $ly, " +
                                        "'${up.key.replace("'", "\\'")}', '${up.code}', ${up.keyCode}, " +
                                        "'${down.key.replace("'", "\\'")}', '${down.code}', ${down.keyCode}, " +
                                        "'${left.key.replace("'", "\\'")}', '${left.code}', ${left.keyCode}, " +
                                        "'${right.key.replace("'", "\\'")}', '${right.code}', ${right.keyCode});",
                                )
                            },
                            onOpenCustomKeys = { showCustomKeySheet = true },
                        )
                    }
                }
            }

            // 4. CapCut-Style Capture & Tool Dock
            HorizontalDivider(color = Palette.Divider, thickness = 1.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.Timeline)
                    .navigationBarsPadding()
                    .height(68.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (!isRecording) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        DockIconAction(
                            icon = LucideIcons.Download,
                            label = "Impor",
                            enabled = !finalizingRecording,
                            tag = "gameplay_import_btn",
                            onClick = ::launchImportPicker,
                        )
                        DockIconAction(
                            icon = LucideIcons.Camera,
                            label = "Foto",
                            enabled = activeGame != null && !finalizingRecording,
                            tag = "gameplay_snapshot_btn",
                            onClick = ::captureSnapshot,
                        )
                    }

                    val canRecord = activeGame != null && !finalizingRecording
                    Row(
                        Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (canRecord) Color(0xFFE53935) else Palette.Card)
                            .clickable(enabled = canRecord) { startRecording() }
                            .padding(horizontal = 18.dp)
                            .testTag("gameplay_record_btn"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (canRecord) Color.White else Palette.Disabled),
                        )
                        Text(
                            if (finalizingRecording) "Menyimpan..." else "Rekam",
                            style = Type.Small.copy(
                                color = if (canRecord) Color.White else Palette.Disabled,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            ),
                        )
                    }
                } else {
                    Row(
                        Modifier.weight(1f).padding(end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(Color(0xFF2B161A))
                                .border(1.dp, Color(0xFFFF4D4F), RoundedCornerShape(19.dp))
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isPaused) Color(0xFFFFB800) else Color(0xFFFF4D4F)),
                            )
                            Text(
                                formatElapsedMs(elapsedMs),
                                style = Type.Small.copy(
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5f.sp,
                                ),
                            )
                        }
                        Box(
                            Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(Color(0xFF1A2A33))
                                .border(1.dp, Palette.Accent.copy(alpha = 0.55f), RoundedCornerShape(19.dp))
                                .clickable(enabled = !isPaused) { markHighlightMoment() }
                                .padding(horizontal = 10.dp)
                                .testTag("gameplay_mark_moment_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Glyph(LucideIcons.Flag, Palette.Accent, size = 14.dp, description = "Tandai Momen")
                                Text(
                                    if (highlightMomentsMs.isNotEmpty()) "${highlightMomentsMs.size}" else "Tandai",
                                    style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold, fontSize = 11.sp),
                                )
                            }
                        }
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Palette.Card)
                                .clickable { togglePauseRecording() }
                                .testTag("gameplay_pause_rec_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(
                                if (isPaused) LucideIcons.Play else LucideIcons.Pause,
                                Palette.Text,
                                size = 17.dp,
                                description = if (isPaused) "Lanjut" else "Jeda",
                            )
                        }
                        Box(
                            Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(Color(0xFFE53935))
                                .clickable { stopRecording() }
                                .padding(horizontal = 12.dp)
                                .testTag("gameplay_stop_rec_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "Selesai",
                                style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.5f.sp),
                            )
                        }
                    }
                }

                val padOn = activeGame?.gamepadEnabled == true
                Column(
                    Modifier
                        .width(64.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = activeGame != null) {
                            activeGame?.let { g ->
                                persistGame(g.copy(gamepadEnabled = !g.gamepadEnabled))
                            }
                        }
                        .testTag("gameplay_gamepad_toggle"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (padOn) Palette.DockSelected else Color.Transparent)
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Glyph(
                            Gamepad2Icon,
                            when {
                                activeGame == null -> Palette.Disabled
                                padOn -> Palette.Accent
                                else -> Palette.DockText
                            },
                            size = 20.dp,
                            description = "Gamepad Virtual",
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Kontrol",
                        style = Type.DockLabel.copy(
                            color = when {
                                activeGame == null -> Palette.Disabled
                                padOn -> Palette.Accent
                                else -> Palette.TextSecondary
                            },
                            fontWeight = if (padOn) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 10.sp,
                        ),
                    )
                }
            }
        }

        if (showLibrarySheet) {
            GameplayLibrarySheet(
                games = games,
                activeGameId = activeGame?.id,
                onDismiss = { showLibrarySheet = false },
                onImportNew = {
                    showLibrarySheet = false
                    launchImportPicker()
                },
                onSelectGame = {
                    showLibrarySheet = false
                    selectGame(it)
                },
                onChangeEntryHtml = { target, entry ->
                    val saved = GameplayStore.save(context, target.copy(entryPath = entry))
                    if (activeGame?.id == saved.id) {
                        activeGame = saved
                        reloadNonce++
                    }
                    message = "Entry diubah ke $entry"
                },
                onResetSaveData = { target ->
                    val nextVer = target.saveVersion + 1
                    val saved = GameplayStore.save(context, target.copy(saveVersion = nextVer))
                    if (activeGame?.id == saved.id) {
                        activeGame = saved
                        controllerRef[0]?.evalJs("window.__VIDPRO_CLEAR_SAVE && window.__VIDPRO_CLEAR_SAVE();")
                        reloadNonce++
                    }
                    message = "Save data \"${target.name}\" direset"
                },
                onRequestRename = {
                    showLibrarySheet = false
                    renamingGame = it
                },
                onDeleteGame = { target ->
                    val remaining = GameplayStore.delete(context, target.id)
                    if (activeGame?.id == target.id) {
                        activeGame = remaining.firstOrNull()
                        reloadNonce++
                    }
                    message = "Game dihapus"
                },
            )
        }

        renamingGame?.let { target ->
            GameplayRenameSheet(
                target = target,
                onDismiss = { renamingGame = null },
                onConfirm = { newName ->
                    val saved = GameplayStore.save(context, target.copy(name = newName))
                    if (activeGame?.id == saved.id) activeGame = saved
                    renamingGame = null
                },
            )
        }

        if (showSettingsSheet) {
            activeGame?.let { game ->
                GameplaySettingsSheet(
                    game = game,
                    onDismiss = { showSettingsSheet = false },
                    onUpdate = ::persistGame,
                    onSelectAudioMode = ::handleSelectAudioMode,
                    onOpenCustomKeys = {
                        showSettingsSheet = false
                        showCustomKeySheet = true
                    },
                )
            }
        }

        if (showCustomKeySheet) {
            activeGame?.let { game ->
                GameplayCustomKeySheet(
                    profile = game.controller,
                    onDismiss = { showCustomKeySheet = false },
                    onSave = { nextProfile -> persistGame(game.copy(controller = nextProfile)) },
                )
            }
        }

        recordedClipFile?.let { clipFile ->
            val gameTitle = activeGame?.name ?: "Gameplay"
            val ratio = activeGame?.canvasRatio ?: AnimCanvasRatio.PORTRAIT
            val moments = highlightMomentsMs.toList()
            GameplayPostRecordSheet(
                clipFile = clipFile,
                elapsedText = formatElapsedMs(elapsedMs),
                ratio = ratio,
                highlightCount = moments.size,
                onDismissDiscard = {
                    runCatching { clipFile.delete() }
                    recordedClipFile = null
                },
                onOpenInEditor = { editorMode ->
                    recordedClipFile = null
                    onOpenInVideoEditor(clipFile, gameTitle, ratio, editorMode, moments)
                },
                onSaveToAssets = {
                    scope.launch {
                        val saved = withContext(Threads.commands) {
                            GameplayRecorder.saveClipToAssets(context, clipFile, gameTitle)
                        }
                        runCatching { clipFile.delete() }
                        recordedClipFile = null
                        message = if (saved != null) "Tersimpan di My Assets -> Gameplay" else "Gagal menyimpan ke My Assets."
                    }
                },
                onExportToGallery = {
                    scope.launch {
                        val ok = withContext(Threads.commands) {
                            GameplayRecorder.saveClipToAssets(context, clipFile, gameTitle)
                            GameplayRecorder.publishMp4ToGallery(context, clipFile) != null
                        }
                        runCatching { clipFile.delete() }
                        recordedClipFile = null
                        message = if (ok) "Video MP4 gameplay tersimpan ke Galeri!" else "Gagal mengekspor MP4."
                    }
                },
            )
        }

        snapshotFile?.let { pngFile ->
            val gameTitle = activeGame?.name ?: "Snapshot"
            val resLabel = activeGame?.exportDimensions()?.let { "${it.first}×${it.second}" } ?: "HD"
            GameplaySnapshotSheet(
                resolutionLabel = resLabel,
                onDismissDiscard = {
                    runCatching { pngFile.delete() }
                    snapshotFile = null
                },
                onSaveAssetsAndGallery = {
                    scope.launch {
                        val ok = withContext(Threads.commands) {
                            GameplayRecorder.saveSnapshotToAssets(context, pngFile, "$gameTitle Snapshot")
                            GameplayRecorder.publishPngToGallery(context, pngFile) != null
                        }
                        runCatching { pngFile.delete() }
                        snapshotFile = null
                        message = if (ok) "Snapshot PNG $resLabel tersimpan ke Galeri & My Assets!" else "Gagal menyimpan snapshot."
                    }
                },
                onSaveAssetsOnly = {
                    scope.launch {
                        val saved = withContext(Threads.commands) {
                            GameplayRecorder.saveSnapshotToAssets(context, pngFile, "$gameTitle Snapshot")
                        }
                        runCatching { pngFile.delete() }
                        snapshotFile = null
                        message = if (saved != null) "Snapshot tersimpan di My Assets -> Gameplay" else "Gagal menyimpan snapshot."
                    }
                },
            )
        }

        if (importingBusy || finalizingRecording) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.Panel)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(30.dp), strokeWidth = 2.5.dp)
                    Text(
                        if (importingBusy) importProgressText else "Menyusun video MP4...",
                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        Toast(message) { message = null }
    }
}

@Composable
private fun DockIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(58.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Glyph(
            icon,
            if (enabled) Palette.DockText else Palette.Disabled,
            size = 19.dp,
            description = label,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            style = Type.DockLabel.copy(
                color = if (enabled) Palette.TextSecondary else Palette.Disabled,
                fontSize = 10.sp,
            ),
        )
    }
}

@Composable
private fun GameplayEmptyState(onImport: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth(0.86f)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF121620))
            .border(1.dp, Palette.Divider, RoundedCornerShape(18.dp))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF17363F)),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(Gamepad2Icon, Palette.Accent, size = 28.dp)
        }
        Text(
            "Mainkan & Rekam Game HTML / ZIP",
            style = Type.Body.copy(color = Palette.Text, fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Text(
            "Impor file .html tunggal atau arsip .zip game besar (hingga 1 GB aset) untuk dimainkan offline, sinkron otomatis ke gamepad & keyboard, lalu rekam 1080p dengan audio ke Video Editor.",
            style = Type.Small.copy(color = Palette.TextSecondary, lineHeight = 18.sp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .height(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.Accent)
                .clickable(onClick = onImport)
                .padding(horizontal = 20.dp)
                .testTag("gameplay_empty_import_btn"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Glyph(LucideIcons.Download, Palette.OnAccent, size = 16.dp)
            Text(
                "Impor Game (.HTML / .ZIP)",
                style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold),
            )
        }
    }
}

private fun formatElapsedMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val tenths = (ms % 1000L) / 100L
    return String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths)
}
