package io.github.vidpro.ui.gameplay

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.vidpro.core.AnimCanvasRatio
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * **Gameplay Studio**: Import standalone HTML5 games or bundled `.zip` web games, play them offline
 * inside a sandboxed virtual host with optional on-screen gamepad controls, and capture clean
 * gameplay footage directly to MP4, My Assets, or the Video Editor timeline.
 */
@Composable
fun GameplayScreen(
    onBack: () -> Unit,
    onOpenInVideoEditor: (mp4File: File, title: String, ratio: AnimCanvasRatio) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val games = remember(GameplayStore.version.intValue) { GameplayStore.loadAll(context) }
    var activeGame by remember { mutableStateOf(games.firstOrNull()) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var jsError by remember { mutableStateOf<String?>(null) }

    // Recording state
    var recorder by remember { mutableStateOf<GameplayRecorder?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var finalizingRecording by remember { mutableStateOf(false) }
    var recordedClipFile by remember { mutableStateOf<File?>(null) }

    // Modals & sheets
    var showLibrarySheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var renamingGame by remember { mutableStateOf<GameplayProjectSpec?>(null) }
    var importingBusy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val webViewRef = remember { arrayOfNulls<WebView>(1) }

    DisposableEffect(Unit) {
        onDispose {
            recorder?.discard()
            recorder = null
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
        activeGame = spec
        reloadNonce++
    }

    fun startRecording() {
        val game = activeGame ?: return
        val wv = webViewRef[0] ?: return
        if (isRecording || finalizingRecording) return
        val rec = GameplayRecorder(
            context = context,
            webView = wv,
            ratio = game.canvasRatio,
            fps = game.fps,
            gameName = game.name,
            onElapsedMs = { elapsedMs = it },
        )
        recorder = rec
        elapsedMs = 0L
        isPaused = false
        isRecording = true
        rec.start(scope)
    }

    fun togglePauseRecording() {
        val rec = recorder ?: return
        val next = !isPaused
        isPaused = next
        rec.setPaused(next)
    }

    fun stopRecording() {
        val rec = recorder ?: return
        if (!isRecording || finalizingRecording) return
        finalizingRecording = true
        isRecording = false
        isPaused = false
        scope.launch {
            val file = runCatching { rec.stopAndFinish() }.getOrNull()
            recorder = null
            finalizingRecording = false
            if (file != null) {
                recordedClipFile = file
            } else {
                message = "Gagal menyelesaikan rekaman video."
            }
        }
    }

    val importGameLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importingBusy = true
            scope.launch {
                runCatching {
                    withContext(Threads.commands) { GameplayStore.importGameFromUri(context, uri) }
                }.onSuccess { imported ->
                    importingBusy = false
                    selectGame(imported)
                    message = if (imported.sourceKind == GameplaySourceKind.ZIP) {
                        "Bundle ZIP \"${imported.name}\" (${imported.fileCount} file) siap dimainkan"
                    } else {
                        "Game HTML \"${imported.name}\" siap dimainkan"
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
            recordedClipFile != null -> {
                runCatching { recordedClipFile?.delete() }
                recordedClipFile = null
            }
            renamingGame != null -> renamingGame = null
            showSettingsSheet -> showSettingsSheet = false
            showLibrarySheet -> showLibrarySheet = false
            else -> {
                recorder?.discard()
                recorder = null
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
                            recorder?.discard()
                            recorder = null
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
                                webViewRef[0]?.evaluateJavascript(
                                    "window.__VIDPRO_SET_MUTED && window.__VIDPRO_SET_MUTED($nextMuted);",
                                    null,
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

            // 2. Centered Interactive Game Stage (Isolated from HUD overlays for pure PixelCopy capture)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Palette.Black)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                val game = activeGame
                if (game == null) {
                    GameplayEmptyState(
                        onImport = ::launchImportPicker,
                    )
                } else {
                    val ratio = game.canvasRatio
                    val aspect = (ratio.widthPx.toFloat() / ratio.heightPx.toFloat()).coerceIn(0.45f, 1.9f)
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                width = if (isRecording) 2.dp else 1.dp,
                                color = if (isRecording) Color(0xFFFF4D4F) else Palette.Divider,
                                shape = RoundedCornerShape(12.dp),
                            ),
                    ) {
                        GameplayWebView(
                            spec = game,
                            reloadNonce = reloadNonce,
                            onWebViewReady = { webViewRef[0] = it },
                            onJsError = { jsError = it },
                        )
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

            // 3. Optional On-Screen Virtual Gamepad (sits below game stage so it never enters recorded video)
            AnimatedVisibility(visible = activeGame?.gamepadEnabled == true && activeGame != null) {
                Column {
                    HorizontalDivider(color = Palette.Divider, thickness = 1.dp)
                    VirtualGamepadBar { key, code, keyCode, down ->
                        val jsKey = key.replace("'", "\\'")
                        val jsCode = code.replace("'", "\\'")
                        webViewRef[0]?.evaluateJavascript(
                            "window.__VIDPRO_KEY && window.__VIDPRO_KEY('$jsKey', '$jsCode', $keyCode, $down);",
                            null,
                        )
                    }
                }
            }

            // 4. CapCut-style Capture & Tool Dock
            HorizontalDivider(color = Palette.Divider, thickness = 1.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.Timeline)
                    .navigationBarsPadding()
                    .height(68.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Left: Import Game (.html / .zip)
                Column(
                    Modifier
                        .width(74.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !isRecording && !finalizingRecording) { launchImportPicker() }
                        .testTag("gameplay_import_btn"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Glyph(
                        LucideIcons.Download,
                        if (isRecording) Palette.Disabled else Palette.DockText,
                        size = 20.dp,
                        description = "Impor Game",
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "Impor",
                        style = Type.DockLabel.copy(
                            color = if (isRecording) Palette.Disabled else Palette.TextSecondary,
                            fontSize = 10.5f.sp,
                        ),
                    )
                }

                // Center: REC / Timer + Pause + Stop Capture Controls
                if (!isRecording) {
                    val canRecord = activeGame != null && !finalizingRecording
                    Row(
                        Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (canRecord) Color(0xFFE53935) else Palette.Card)
                            .clickable(enabled = canRecord) { startRecording() }
                            .padding(horizontal = 20.dp)
                            .testTag("gameplay_record_btn"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(Color(0xFF2B161A))
                                .border(1.dp, Color(0xFFFF4D4F), RoundedCornerShape(19.dp))
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                    fontSize = 12.sp,
                                ),
                            )
                        }
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(Palette.Card)
                                .clickable { togglePauseRecording() }
                                .testTag("gameplay_pause_rec_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(
                                if (isPaused) LucideIcons.Play else LucideIcons.Pause,
                                Palette.Text,
                                size = 18.dp,
                                description = if (isPaused) "Lanjut" else "Jeda",
                            )
                        }
                        Box(
                            Modifier
                                .height(42.dp)
                                .clip(RoundedCornerShape(21.dp))
                                .background(Color(0xFFE53935))
                                .clickable { stopRecording() }
                                .padding(horizontal = 14.dp)
                                .testTag("gameplay_stop_rec_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "Selesai",
                                style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp),
                            )
                        }
                    }
                }

                // Right: Virtual Gamepad Toggle
                val padOn = activeGame?.gamepadEnabled == true
                Column(
                    Modifier
                        .width(74.dp)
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
                            .padding(horizontal = 12.dp, vertical = 3.dp),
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
                            fontSize = 10.5f.sp,
                        ),
                    )
                }
            }
        }

        // Game Library Sheet
        if (showLibrarySheet) {
            GameplayModalSheet(title = "Pustaka Game HTML & ZIP", onDismiss = { showLibrarySheet = false }) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Accent)
                        .clickable {
                            showLibrarySheet = false
                            launchImportPicker()
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("gameplay_sheet_import_btn"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Download, Palette.OnAccent, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Impor File .HTML atau Bundle .ZIP",
                        style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold),
                    )
                }

                if (games.isEmpty()) {
                    Text(
                        "Belum ada game tersimpan. Pilih file HTML atau arsip ZIP yang berisi index.html.",
                        style = Type.Tiny.copy(color = Palette.TextSecondary),
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    Column(
                        Modifier.fillMaxWidth().height(250.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        games.forEach { item ->
                            val selected = item.id == activeGame?.id
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color(0xFF17363F) else Palette.Card)
                                    .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                    .clickable {
                                        showLibrarySheet = false
                                        selectGame(item)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (item.sourceKind == GameplaySourceKind.ZIP) Color(0xFF231D3B) else Color(0xFF17363F))
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        item.sourceKind.badge,
                                        style = Type.Tiny.copy(
                                            color = if (item.sourceKind == GameplaySourceKind.ZIP) Color(0xFFC4B5FD) else Palette.Accent,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                        ),
                                    )
                                }
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        item.name,
                                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${item.ratioId} • ${item.fps}fps • ${item.fileCount} file",
                                        style = Type.Tiny.copy(color = Palette.TextSecondary),
                                    )
                                }
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).clickable {
                                        showLibrarySheet = false
                                        renamingGame = item
                                    },
                                    contentAlignment = Alignment.Center,
                                ) { Glyph(LucideIcons.Pencil, Palette.TextSecondary, size = 15.dp, description = "Ubah Nama") }
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).clickable {
                                        val remaining = GameplayStore.delete(context, item.id)
                                        if (activeGame?.id == item.id) {
                                            activeGame = remaining.firstOrNull()
                                            reloadNonce++
                                        }
                                        message = "Game dihapus"
                                    },
                                    contentAlignment = Alignment.Center,
                                ) { Glyph(LucideIcons.Trash2, Color(0xFFFF7A88), size = 15.dp, description = "Hapus") }
                            }
                        }
                    }
                }
            }
        }

        // Rename Game Modal
        renamingGame?.let { target ->
            var draftName by remember(target.id) { mutableStateOf(target.name) }
            GameplayModalSheet(title = "Ubah Nama Game", onDismiss = { renamingGame = null }) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = draftName,
                        onValueChange = { draftName = it.take(40) },
                        singleLine = true,
                        textStyle = Type.Body.copy(color = Palette.Text),
                        cursorBrush = SolidColor(Palette.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Accent)
                        .clickable {
                            val saved = GameplayStore.save(context, target.copy(name = draftName))
                            if (activeGame?.id == saved.id) activeGame = saved
                            renamingGame = null
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Check, Palette.OnAccent, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Simpan Nama", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                }
            }
        }

        // Canvas Ratio & FPS Settings Sheet
        if (showSettingsSheet) {
            val game = activeGame
            if (game != null) {
                GameplayModalSheet(title = "Setelan Layar & Rekam", onDismiss = { showSettingsSheet = false }) {
                    Text("Rasio Layar Game", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnimCanvasRatio.entries.forEach { ratio ->
                            val on = game.ratioId == ratio.id
                            val ratioIcon = when (ratio) {
                                AnimCanvasRatio.SQUARE -> LucideIcons.Square
                                AnimCanvasRatio.PORTRAIT -> LucideIcons.RectangleVertical
                                AnimCanvasRatio.LANDSCAPE -> LucideIcons.RectangleHorizontal
                            }
                            Row(
                                Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (on) Palette.Accent else Palette.Card)
                                    .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                    .clickable { persistGame(game.copy(ratioId = ratio.id)) }
                                    .padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Glyph(ratioIcon, if (on) Palette.OnAccent else Palette.Accent, size = 14.dp)
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    ratio.id,
                                    style = Type.Tiny.copy(
                                        color = if (on) Palette.OnAccent else Palette.Text,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                    ),
                                )
                            }
                        }
                    }

                    Text("Frame Rate Rekam", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(18, 24, 30).forEach { fps ->
                            val on = game.fps == fps
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (on) Palette.Accent else Palette.Card)
                                    .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                    .clickable { persistGame(game.copy(fps = fps)) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "$fps FPS",
                                    style = Type.Tiny.copy(
                                        color = if (on) Palette.OnAccent else Palette.Text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Post-Recording Action Sheet
        recordedClipFile?.let { clipFile ->
            val gameTitle = activeGame?.name ?: "Gameplay"
            val ratio = activeGame?.canvasRatio ?: AnimCanvasRatio.PORTRAIT
            GameplayModalSheet(
                title = "Rekaman Selesai (${formatElapsedMs(elapsedMs)})",
                onDismiss = {
                    runCatching { clipFile.delete() }
                    recordedClipFile = null
                },
            ) {
                GameplayActionRow(
                    icon = LucideIcons.Film,
                    title = "Masukkan ke Video Editor",
                    subtitle = "Buka klip gameplay langsung di timeline untuk diedit, potong, atau tambah efek",
                ) {
                    recordedClipFile = null
                    onOpenInVideoEditor(clipFile, gameTitle, ratio)
                }
                GameplayActionRow(
                    icon = LucideIcons.Shapes,
                    title = "Simpan ke My Assets",
                    subtitle = "Simpan klip video ke folder Gameplay di My Assets",
                ) {
                    scope.launch {
                        val saved = withContext(Threads.commands) {
                            GameplayRecorder.saveClipToAssets(context, clipFile, gameTitle)
                        }
                        runCatching { clipFile.delete() }
                        recordedClipFile = null
                        message = if (saved != null) "Tersimpan di My Assets -> Gameplay" else "Gagal menyimpan ke My Assets."
                    }
                }
                GameplayActionRow(
                    icon = LucideIcons.Download,
                    title = "Ekspor MP4 ke Galeri",
                    subtitle = "Simpan ke Movies/Vidpro studio dan juga My Assets",
                ) {
                    scope.launch {
                        val ok = withContext(Threads.commands) {
                            GameplayRecorder.saveClipToAssets(context, clipFile, gameTitle)
                            GameplayRecorder.publishMp4ToGallery(context, clipFile) != null
                        }
                        runCatching { clipFile.delete() }
                        recordedClipFile = null
                        message = if (ok) "Video MP4 gameplay tersimpan ke Galeri!" else "Gagal mengekspor MP4."
                    }
                }
                GameplayActionRow(
                    icon = LucideIcons.Trash2,
                    title = "Buang Rekaman",
                    subtitle = "Hapus rekaman ini dan lanjutkan bermain",
                    tint = Color(0xFFFF7A88),
                ) {
                    runCatching { clipFile.delete() }
                    recordedClipFile = null
                }
            }
        }

        // Importing ZIP/HTML Overlay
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
                        if (importingBusy) "Menyiapkan game..." else "Menyusun video MP4...",
                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }

        Toast(message) { message = null }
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
            "Impor file .html tunggal atau arsip .zip game (berisi index.html & aset) untuk dimainkan offline, pakai kontrol layar, lalu rekam ke Video Editor.",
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GameplayWebView(
    spec: GameplayProjectSpec,
    reloadNonce: Int,
    onWebViewReady: (WebView) -> Unit,
    onJsError: (String) -> Unit,
) {
    val latestSpec by rememberUpdatedState(spec)
    val latestOnError by rememberUpdatedState(onJsError)
    val latestOnReady by rememberUpdatedState(onWebViewReady)
    var lastLoadedKey by remember { mutableStateOf("") }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                )
                GameplayStore.configureGameplayWebSettings(settings)
                setBackgroundColor(AndroidColor.parseColor("#0D1018"))
                isFocusable = true
                isFocusableInTouchMode = true
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                        GameplayStore.interceptGameRequest(latestSpec, request)

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        view?.evaluateJavascript(
                            "window.__VIDPRO_SET_MUTED && window.__VIDPRO_SET_MUTED(${latestSpec.muted});",
                            null,
                        )
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: android.webkit.WebResourceError?,
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            latestOnError("Gagal memuat game: ${error?.description ?: "error"}")
                        }
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                        if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            latestOnError("${cm.message()} (L${cm.lineNumber()})")
                        }
                        return super.onConsoleMessage(cm)
                    }
                }
                latestOnReady(this)
            }
        },
        update = { wv ->
            val key = "${spec.id}:${spec.entryPath}:$reloadNonce"
            if (key != lastLoadedKey) {
                lastLoadedKey = key
                wv.loadUrl(GameplayStore.buildGameUrl(spec))
            }
            latestOnReady(wv)
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun GameplayActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color = Palette.Accent,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(icon, tint, size = 18.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary))
        }
    }
}

@Composable
private fun GameplayModalSheet(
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
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = Type.Title.copy(fontSize = 16.sp, color = Palette.Text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }
            content()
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
