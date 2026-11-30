package io.github.artcraftandroid.capcraft.ui.code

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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.artcraftandroid.capcraft.ai.ApiKeyStore
import io.github.artcraftandroid.capcraft.core.AnimCanvasRatio
import io.github.artcraftandroid.capcraft.core.AssetKind
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.core.CodeAutoRigger
import io.github.artcraftandroid.capcraft.core.CodeProjectSpec
import io.github.artcraftandroid.capcraft.core.CodeStudioRenderer
import io.github.artcraftandroid.capcraft.core.CodeStudioStore
import io.github.artcraftandroid.capcraft.core.RigPresetId
import io.github.artcraftandroid.capcraft.core.RigSettings
import io.github.artcraftandroid.capcraft.core.UserAssetItem
import io.github.artcraftandroid.capcraft.core.UserAssetStore
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.common.Toast
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * **Code Studio**: Write or import HTML/CSS/JS animations, preview frame-accurately in real time,
 * reference files from My Assets (`https://assets.capcraft.local/...`), and bake directly into
 * CapCraft Video Editor overlays, My Assets packs, MP4 videos, or transparent GIFs.
 */
@Composable
fun CodeStudioScreen(
    initialProjectId: String? = null,
    onBack: () -> Unit,
    onOpenInVideoEditor: (CharacterSpec) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projects = remember(CodeStudioStore.version.intValue) { CodeStudioStore.loadAll(context) }
    val initialProject = remember(initialProjectId) {
        initialProjectId?.let { id -> projects.firstOrNull { it.id == id } } ?: projects.first()
    }
    var activeProject by remember(initialProjectId) { mutableStateOf(initialProject) }

    var activeTab by remember(initialProjectId) { mutableIntStateOf(if (initialProject.rig.enabled) 1 else 0) } // 0: Kode, 1: Rigging, 2: Template, 3: Setelan
    var playing by remember { mutableStateOf(true) }
    var previewTimeSec by remember { mutableFloatStateOf(0f) }
    var runNonce by remember { mutableIntStateOf(0) }
    var loadedHtml by remember(initialProjectId) { mutableStateOf(initialProject.htmlCode) }
    var jsError by remember { mutableStateOf<String?>(null) }
    var showSnippets by remember { mutableStateOf(false) }
    var aiRigBusy by remember { mutableStateOf(false) }
    var showAiKeyDialog by remember { mutableStateOf(false) }

    // Modals & sheets
    var showProjectsSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showAssetInsertSheet by remember { mutableStateOf(false) }
    var renamingProject by remember { mutableStateOf(false) }
    var renderProgress by remember { mutableFloatStateOf(0f) }
    var renderTitle by remember { mutableStateOf<String?>(null) }
    var cancelFlag by remember { mutableStateOf<AtomicBoolean?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val webViewRef = remember { arrayOfNulls<WebView>(1) }

    fun persistActive(updated: CodeProjectSpec = activeProject) {
        activeProject = updated
        CodeStudioStore.save(context, updated)
    }

    fun reloadPreview(project: CodeProjectSpec = activeProject) {
        jsError = null
        loadedHtml = project.htmlCode
        runNonce++
    }

    fun selectProject(spec: CodeProjectSpec) {
        activeProject = spec
        previewTimeSec = 0f
        playing = true
        reloadPreview(spec)
    }

    // Playback clock stepping `capcraftSeek(t, dur)` on every Compose animation frame
    LaunchedEffect(playing, activeProject.durationSec, runNonce) {
        if (!playing) return@LaunchedEffect
        var lastNs = 0L
        while (isActive) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.08f)
                    val dur = activeProject.durationSec.coerceAtLeast(0.5f)
                    previewTimeSec = (previewTimeSec + dt) % dur
                }
                lastNs = ns
            }
        }
    }

    // Push seek time into WebView whenever previewTimeSec changes
    LaunchedEffect(previewTimeSec, activeProject.durationSec, runNonce) {
        val wv = webViewRef[0] ?: return@LaunchedEffect
        wv.evaluateJavascript("window.capcraftSeek && window.capcraftSeek($previewTimeSec, ${activeProject.durationSec});", null)
    }

    val importHtmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Threads.commands) { CodeStudioStore.importHtmlFromUri(context, uri) }
                }.onSuccess { imported ->
                    activeTab = if (imported.rig.enabled) 1 else 0
                    selectProject(imported)
                    message = if (imported.rig.enabled) {
                        "\"${imported.name}\" dimuat • Auto-Rigging aktif!"
                    } else {
                        "File HTML \"${imported.name}\" dimuat"
                    }
                }.onFailure {
                    message = it.message ?: "Gagal membaca file HTML."
                }
            }
        }
    }

    val exportHtmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Threads.commands) {
                        CodeStudioStore.exportHtmlToUri(context, uri, activeProject.htmlCode)
                    }
                }.onSuccess {
                    message = "File HTML berhasil disimpan"
                }.onFailure {
                    message = it.message ?: "Gagal menyimpan file HTML."
                }
            }
        }
    }

    fun runAiAutoRigNow() {
        if (aiRigBusy) return
        aiRigBusy = true
        scope.launch {
            val res = CodeAutoRigger.refactorWithAi(context, activeProject.htmlCode)
            aiRigBusy = false
            res.onSuccess { refactoredHtml ->
                val analysis = CodeAutoRigger.analyzeHtml(refactoredHtml)
                val nextRig = activeProject.rig.copy(
                    enabled = true,
                    preset = if (activeProject.rig.preset == RigPresetId.NONE.id) RigPresetId.WALK_WAVE.id else activeProject.rig.preset,
                    detectedMode = analysis.mode.ifBlank { activeProject.rig.detectedMode },
                    detectedParts = if (analysis.parts.isNotEmpty()) analysis.parts else activeProject.rig.detectedParts,
                )
                val updated = activeProject.copy(htmlCode = refactoredHtml, rig = nextRig)
                persistActive(updated)
                reloadPreview(updated)
                message = "Sendi karakter berhasil dipisah oleh AI!"
            }.onFailure { err ->
                message = err.message ?: "Auto-Rig AI gagal."
            }
        }
    }

    val hasOverlay = renderTitle != null || showProjectsSheet || showExportSheet || showAssetInsertSheet || renamingProject || showAiKeyDialog
    BackHandler {
        when {
            renderTitle != null -> cancelFlag?.set(true)
            showAiKeyDialog -> showAiKeyDialog = false
            renamingProject -> renamingProject = false
            showAssetInsertSheet -> showAssetInsertSheet = false
            showExportSheet -> showExportSheet = false
            showProjectsSheet -> showProjectsSheet = false
            else -> {
                persistActive()
                onBack()
            }
        }
    }

    fun launchBakeAndOpenEditor() {
        persistActive()
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        renderProgress = 0f
        renderTitle = "Merender Kode ke Timeline..."
        scope.launch {
            runCatching {
                CodeStudioRenderer.bakeToFrameAnimSpec(
                    context = context,
                    project = activeProject,
                    onProgress = { renderProgress = it },
                    cancelled = flag,
                )
            }.onSuccess { spec ->
                renderTitle = null
                cancelFlag = null
                onOpenInVideoEditor(spec)
            }.onFailure { err ->
                renderTitle = null
                cancelFlag = null
                message = err.message ?: "Render kode gagal."
            }
        }
    }

    fun launchSaveToAssets() {
        persistActive()
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        renderProgress = 0f
        renderTitle = "Menyimpan ke My Assets..."
        scope.launch {
            runCatching {
                CodeStudioRenderer.bakeToFrameAnimSpec(
                    context = context,
                    project = activeProject,
                    onProgress = { renderProgress = it },
                    cancelled = flag,
                )
            }.onSuccess { spec ->
                renderTitle = null
                cancelFlag = null
                message = "\"${spec.name}\" tersimpan di My Assets -> Code Studio"
            }.onFailure { err ->
                renderTitle = null
                cancelFlag = null
                message = err.message ?: "Gagal menyimpan ke My Assets."
            }
        }
    }

    fun launchExportMp4() {
        persistActive()
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        renderProgress = 0f
        renderTitle = "Mengekspor Video MP4..."
        scope.launch {
            runCatching {
                CodeStudioRenderer.exportToMp4(
                    context = context,
                    project = activeProject,
                    shortSidePx = 720,
                    onProgress = { renderProgress = it },
                    cancelled = flag,
                )
            }.onSuccess {
                renderTitle = null
                cancelFlag = null
                message = "Video MP4 tersimpan ke Galeri & My Assets!"
            }.onFailure { err ->
                renderTitle = null
                cancelFlag = null
                message = err.message ?: "Ekspor MP4 gagal."
            }
        }
    }

    fun launchExportGif() {
        persistActive()
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        renderProgress = 0f
        renderTitle = "Mengekspor GIF..."
        scope.launch {
            runCatching {
                CodeStudioRenderer.exportToGif(
                    context = context,
                    project = activeProject,
                    shortSidePx = 480,
                    onProgress = { renderProgress = it },
                    cancelled = flag,
                )
            }.onSuccess {
                renderTitle = null
                cancelFlag = null
                message = "GIF tersimpan ke Galeri & My Assets!"
            }.onFailure { err ->
                renderTitle = null
                cancelFlag = null
                message = err.message ?: "Ekspor GIF gagal."
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // Top Studio Bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable {
                            persistActive()
                            onBack()
                        }
                        .testTag("code_studio_back_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.ChevronLeft, Palette.Text, size = 22.dp, description = "Kembali")
                }

                Spacer(Modifier.width(4.dp))
                Row(
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card)
                        .clickable { showProjectsSheet = true }
                        .padding(horizontal = 10.dp)
                        .testTag("code_studio_project_picker"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.SquarePlay, Palette.Accent, size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        activeProject.name,
                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Glyph(LucideIcons.ChevronDown, Palette.TextSecondary, size = 15.dp)
                }

                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Palette.Accent)
                        .clickable { showExportSheet = true }
                        .padding(horizontal = 12.dp)
                        .testTag("code_studio_export_btn"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Glyph(LucideIcons.Film, Palette.OnAccent, size = 14.dp)
                    Text("Pakai / Ekspor", style = Type.Tiny.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold, fontSize = 11.sp))
                }
            }

            // Live WebView Preview Stage
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A0D14))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                val ratio = activeProject.canvasRatio
                val aspect = (ratio.widthPx.toFloat() / ratio.heightPx.toFloat()).coerceIn(0.45f, 1.9f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(210.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp)),
                    ) {
                        if (activeProject.transparentBg) {
                            Canvas(Modifier.fillMaxSize()) {
                                val cell = 12.dp.toPx()
                                val cols = (size.width / cell).toInt() + 1
                                val rows = (size.height / cell).toInt() + 1
                                for (r in 0 until rows) {
                                    for (c in 0 until cols) {
                                        drawRect(
                                            color = if ((r + c) % 2 == 0) Color(0xFF232836) else Color(0xFF181C26),
                                            topLeft = Offset(c * cell, r * cell),
                                            size = Size(cell, cell),
                                        )
                                    }
                                }
                            }
                        }
                        CodePreviewWebView(
                            htmlCode = loadedHtml,
                            durationSec = activeProject.durationSec,
                            previewTimeSec = previewTimeSec,
                            transparentBg = activeProject.transparentBg,
                            rig = activeProject.rig,
                            runNonce = runNonce,
                            onWebViewReady = { webViewRef[0] = it },
                            onJsError = { jsError = it },
                        )
                    }

                    // Aspect & FPS pill badge
                    Text(
                        "${ratio.id} • ${activeProject.fps}fps",
                        style = Type.Tiny.copy(color = Color.White, fontSize = 10.sp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xAA000000))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )

                    jsError?.let { err ->
                        Row(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xDD441B22))
                                .clickable { jsError = null }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Glyph(LucideIcons.TriangleAlert, Color(0xFFFF8894), size = 13.dp)
                            Text(err, style = Type.Tiny.copy(color = Color(0xFFFFD0D5), fontSize = 10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // Scrubber + Play/Pause bar
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Palette.Card)
                            .clickable { playing = !playing }
                            .testTag("code_preview_play_btn"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(
                            if (playing) LucideIcons.Pause else LucideIcons.Play,
                            Palette.Accent,
                            size = 15.dp,
                            description = if (playing) "Jeda" else "Putar",
                        )
                    }
                    Slider(
                        value = previewTimeSec.coerceIn(0f, activeProject.durationSec),
                        onValueChange = {
                            playing = false
                            previewTimeSec = it
                        },
                        valueRange = 0f..activeProject.durationSec.coerceAtLeast(1f),
                        modifier = Modifier.weight(1f).height(28.dp).padding(horizontal = 6.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = Palette.Accent,
                            activeTrackColor = Palette.Accent,
                            inactiveTrackColor = Palette.CardPressed,
                        ),
                    )
                    Text(
                        String.format(Locale.US, "%.1fs / %.1fs", previewTimeSec, activeProject.durationSec),
                        style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp),
                    )
                }
            }

            // Bottom Workspace Tabs
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(Color(0xFF13161E))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("Kode", "Rigging", "Template", "Setelan").forEachIndexed { idx, label ->
                    val on = activeTab == idx
                    Box(
                        Modifier
                            .weight(1f)
                            .height(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) Palette.CardPressed else Color.Transparent)
                            .clickable { activeTab = idx }
                            .testTag("code_tab_$idx"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.Accent else Palette.TextSecondary,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 11.5f.sp,
                            ),
                        )
                    }
                }
            }

            // Workspace Tab Content
            Box(Modifier.weight(1f).fillMaxWidth().background(Palette.Panel)) {
                when (activeTab) {
                    0 -> CodeEditorTab(
                        htmlCode = activeProject.htmlCode,
                        showSnippets = showSnippets,
                        onCodeChange = { next ->
                            activeProject = activeProject.copy(htmlCode = next)
                        },
                        onRun = {
                            persistActive()
                            playing = true
                            previewTimeSec = 0f
                            reloadPreview()
                        },
                        onImportHtml = {
                            importHtmlLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "text/plain", "*/*"))
                        },
                        onPickAsset = { showAssetInsertSheet = true },
                        onToggleSnippets = { showSnippets = !showSnippets },
                        onInsertSnippet = { snippet ->
                            val appended = insertHtmlSnippet(activeProject.htmlCode, snippet)
                            activeProject = activeProject.copy(htmlCode = appended)
                            persistActive()
                            reloadPreview()
                            message = "Snippet ditambahkan"
                        },
                    )
                    1 -> CodeRiggingTab(
                        rig = activeProject.rig,
                        aiBusy = aiRigBusy,
                        onRigChange = { nextRig, needsReload ->
                            val updated = activeProject.copy(rig = nextRig)
                            persistActive(updated)
                            if (needsReload) {
                                reloadPreview(updated)
                            } else {
                                webViewRef[0]?.evaluateJavascript(
                                    "window.__CAPCRAFT_SET_RIG_CFG && window.__CAPCRAFT_SET_RIG_CFG(${CodeAutoRigger.rigConfigToJs(nextRig)});",
                                    null,
                                )
                            }
                        },
                        onRunLocalAutoRig = {
                            val analysis = CodeAutoRigger.analyzeHtml(activeProject.htmlCode)
                            if (!analysis.isRiggedCharacter) {
                                message = "Struktur karakter Three.js / SVG berlabel tidak ditemukan. Coba Pisah pakai AI."
                            } else {
                                val nextRig = activeProject.rig.copy(
                                    enabled = true,
                                    preset = if (activeProject.rig.preset == RigPresetId.NONE.id) RigPresetId.WALK_WAVE.id else activeProject.rig.preset,
                                    detectedMode = analysis.mode,
                                    detectedParts = analysis.parts,
                                )
                                val updated = activeProject.copy(rig = nextRig)
                                persistActive(updated)
                                reloadPreview(updated)
                                message = "Auto-Rig lokal aktif (${analysis.parts.size} bagian terdeteksi)"
                            }
                        },
                        onRunAiAutoRig = {
                            if (ApiKeyStore.hasApiKey(context)) {
                                runAiAutoRigNow()
                            } else {
                                showAiKeyDialog = true
                            }
                        },
                    )
                    2 -> TemplatesTab(
                        onApplyTemplate = { tpl ->
                            val updated = activeProject.copy(
                                name = tpl.title,
                                htmlCode = tpl.htmlCode,
                                ratioId = tpl.ratioId,
                                durationSec = tpl.durationSec,
                                fps = tpl.fps,
                                transparentBg = tpl.transparentBg,
                                rig = RigSettings(),
                            )
                            persistActive(updated)
                            selectProject(updated)
                            activeTab = 0
                            message = "Template \"${tpl.title}\" dimuat"
                        },
                    )
                    else -> SettingsTab(
                        project = activeProject,
                        onChange = { next ->
                            persistActive(next)
                            reloadPreview(next)
                        },
                        onImportHtml = { importHtmlLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "text/plain", "*/*")) },
                        onExportHtml = {
                            val clean = activeProject.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "code_video" }
                            exportHtmlLauncher.launch("$clean.html")
                        },
                    )
                }
            }
        }

        // Projects Manager Sheet
        if (showProjectsSheet) {
            CodeModalSheet(title = "Proyek Code Studio", onDismiss = { showProjectsSheet = false }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioPillAction(
                        icon = LucideIcons.Plus,
                        label = "Proyek Baru",
                        accent = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        val fresh = CodeStudioStore.save(
                            context,
                            CodeStudioStore.defaultStarterProject().copy(
                                id = "code-${UUID.randomUUID().toString().take(8)}",
                                name = "Proyek ${projects.size + 1}",
                            ),
                        )
                        showProjectsSheet = false
                        selectProject(fresh)
                    }
                    StudioPillAction(
                        icon = LucideIcons.Download,
                        label = "Impor .HTML",
                        modifier = Modifier.weight(1f),
                    ) {
                        showProjectsSheet = false
                        importHtmlLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "text/plain", "*/*"))
                    }
                    StudioPillAction(
                        icon = LucideIcons.Pencil,
                        label = "Ubah Nama",
                        modifier = Modifier.weight(1f),
                    ) {
                        showProjectsSheet = false
                        renamingProject = true
                    }
                }
                Spacer(Modifier.height(6.dp))
                Column(
                    Modifier.fillMaxWidth().height(250.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    projects.forEach { item ->
                        val selected = item.id == activeProject.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color(0xFF17363F) else Palette.Card)
                                .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                                .clickable {
                                    showProjectsSheet = false
                                    selectProject(item)
                                }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${item.ratioId} • ${item.durationSec}s • ${item.fps}fps", style = Type.Tiny.copy(color = Palette.TextSecondary))
                            }
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).clickable {
                                    val dup = CodeStudioStore.duplicate(context, item)
                                    selectProject(dup)
                                    message = "Proyek diduplikasi"
                                },
                                contentAlignment = Alignment.Center,
                            ) { Glyph(LucideIcons.Copy, Palette.TextSecondary, size = 15.dp, description = "Duplikasi") }
                            if (projects.size > 1) {
                                Box(
                                    Modifier.size(32.dp).clip(CircleShape).clickable {
                                        val rest = CodeStudioStore.delete(context, item.id)
                                        if (activeProject.id == item.id) selectProject(rest.first())
                                        message = "Proyek dihapus"
                                    },
                                    contentAlignment = Alignment.Center,
                                ) { Glyph(LucideIcons.Trash2, Color(0xFFFF7A88), size = 15.dp, description = "Hapus") }
                            }
                        }
                    }
                }
            }
        }

        // Rename Dialog
        if (renamingProject) {
            var draftName by remember(activeProject.id) { mutableStateOf(activeProject.name) }
            CodeModalSheet(title = "Ubah Nama Proyek", onDismiss = { renamingProject = false }) {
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
                StudioPillAction(LucideIcons.Check, "Simpan Nama", accent = true, modifier = Modifier.fillMaxWidth()) {
                    persistActive(activeProject.copy(name = draftName))
                    renamingProject = false
                }
            }
        }

        // Insert Asset URL from My Assets Sheet
        if (showAssetInsertSheet) {
            val assets = remember(UserAssetStore.version.intValue) {
                UserAssetStore.loadAll(context).filter { it.filePath.isNotBlank() && File(it.filePath).isFile }
            }
            CodeModalSheet(title = "Sisipkan Aset dari My Assets", onDismiss = { showAssetInsertSheet = false }) {
                if (assets.isEmpty()) {
                    Text("Belum ada file aset gambar, video, atau audio di My Assets.", style = Type.Small.copy(color = Palette.TextSecondary))
                } else {
                    Column(
                        Modifier.fillMaxWidth().height(260.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        assets.forEach { asset ->
                            val fileName = File(asset.filePath).name
                            val url = CodeStudioStore.assetUrlForFilename(fileName)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Palette.Card)
                                    .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                    .clickable {
                                        val tag = when (asset.kind) {
                                            AssetKind.IMAGE_STICKER -> "<img src=\"$url\" style=\"width:180px;height:auto;object-fit:contain;\" />"
                                            AssetKind.VIDEO_BG -> "<video src=\"$url\" autoplay muted loop style=\"width:100%;height:100%;object-fit:cover;\"></video>"
                                            AssetKind.AUDIO_SFX -> "<audio src=\"$url\" preload=\"auto\"></audio>"
                                            AssetKind.CHARACTER_ANIM -> ""
                                        }
                                        if (tag.isNotBlank()) {
                                            val next = insertHtmlSnippet(activeProject.htmlCode, tag)
                                            persistActive(activeProject.copy(htmlCode = next))
                                            reloadPreview()
                                            showAssetInsertSheet = false
                                            message = "Tag aset \"${asset.title}\" disisipkan"
                                        }
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Glyph(
                                    when (asset.kind) {
                                        AssetKind.IMAGE_STICKER -> LucideIcons.Image
                                        AssetKind.VIDEO_BG -> LucideIcons.Film
                                        AssetKind.AUDIO_SFX -> LucideIcons.Music2
                                        AssetKind.CHARACTER_ANIM -> LucideIcons.Sparkles
                                    },
                                    Palette.Accent,
                                    size = 18.dp,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(asset.title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(fileName, style = Type.Tiny.copy(color = Palette.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Glyph(LucideIcons.Plus, Palette.Accent, size = 16.dp)
                            }
                        }
                    }
                }
            }
        }

        // Export / Use Action Sheet
        if (showExportSheet) {
            CodeModalSheet(title = "Pakai & Ekspor \"${activeProject.name}\"", onDismiss = { showExportSheet = false }) {
                ExportChoiceRow(
                    icon = LucideIcons.Film,
                    title = "Masukkan ke Video Editor",
                    subtitle = if (activeProject.transparentBg) "Render frame transparan & buka di timeline Video Editor" else "Render klip video & buka langsung di Video Editor",
                ) {
                    showExportSheet = false
                    launchBakeAndOpenEditor()
                }
                ExportChoiceRow(
                    icon = LucideIcons.Shapes,
                    title = "Simpan ke My Assets",
                    subtitle = "Simpan sebagai aset animasi siap pakai di folder Code Studio",
                ) {
                    showExportSheet = false
                    launchSaveToAssets()
                }
                ExportChoiceRow(
                    icon = LucideIcons.Download,
                    title = "Ekspor Video MP4 ke Galeri",
                    subtitle = "Render video HD (${activeProject.fps}fps) ke Movies/CapCraft + My Assets",
                ) {
                    showExportSheet = false
                    launchExportMp4()
                }
                ExportChoiceRow(
                    icon = LucideIcons.Sparkles,
                    title = "Ekspor Stiker GIF ke Galeri",
                    subtitle = "Render GIF looping${if (activeProject.transparentBg) " (alpha transparan)" else ""} ke Pictures/CapCraft",
                ) {
                    showExportSheet = false
                    launchExportGif()
                }
            }
        }

        // Render Progress Overlay
        renderTitle?.let { title ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xB8000000))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth(0.84f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Palette.Panel)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(16.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(title, style = Type.Body.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                    LinearProgressIndicator(
                        progress = { renderProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                        color = Palette.Accent,
                        trackColor = Palette.CardPressed,
                    )
                    Text("${(renderProgress * 100).toInt()}%", style = Type.Small.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF3E1F24))
                            .clickable { cancelFlag?.set(true) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text("Batal", style = Type.Small.copy(color = Color(0xFFFF7A88), fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }

        // Optional inline Gemini API Key Prompt for AI Auto-Rigging
        if (showAiKeyDialog) {
            var draftKey by remember { mutableStateOf(ApiKeyStore.getSavedUserApiKey(context)) }
            CodeModalSheet(title = "Masukkan Gemini API Key", onDismiss = { showAiKeyDialog = false }) {
                Text(
                    "Diperlukan kunci API Gemini agar AI dapat menganalisis dan memisahkan struktur sendi HTML kustom.",
                    style = Type.Tiny.copy(color = Palette.TextSecondary),
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (draftKey.isEmpty()) {
                        Text("AIza...", style = Type.Small.copy(color = Palette.TextSecondary))
                    }
                    BasicTextField(
                        value = draftKey,
                        onValueChange = { draftKey = it.trim() },
                        singleLine = true,
                        textStyle = Type.Body.copy(color = Palette.Text),
                        cursorBrush = SolidColor(Palette.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                StudioPillAction(LucideIcons.Check, "Simpan & Jalankan Auto-Rig AI", accent = true, modifier = Modifier.fillMaxWidth()) {
                    if (draftKey.isNotBlank()) {
                        ApiKeyStore.saveApiKey(context, draftKey)
                        showAiKeyDialog = false
                        runAiAutoRigNow()
                    }
                }
            }
        }

        Toast(message) { message = null }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CodePreviewWebView(
    htmlCode: String,
    durationSec: Float,
    previewTimeSec: Float,
    transparentBg: Boolean,
    rig: RigSettings,
    runNonce: Int,
    onWebViewReady: (WebView) -> Unit,
    onJsError: (String) -> Unit,
) {
    val context = LocalContext.current
    val latestTime by androidx.compose.runtime.rememberUpdatedState(previewTimeSec)
    val latestDur by androidx.compose.runtime.rememberUpdatedState(durationSec)
    val latestOnError by androidx.compose.runtime.rememberUpdatedState(onJsError)
    val latestOnReady by androidx.compose.runtime.rememberUpdatedState(onWebViewReady)
    var lastLoadedKey by remember { mutableStateOf("") }
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                )
                CodeStudioRenderer.configureStudioWebSettings(settings)
                setBackgroundColor(if (transparentBg) AndroidColor.TRANSPARENT else AndroidColor.parseColor("#0D1018"))
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                        CodeStudioRenderer.interceptLocalAssetRequest(context, request)

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        view?.requestLayout()
                        view?.evaluateJavascript(
                            "window.capcraftSeek && window.capcraftSeek($latestTime, $latestDur);",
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
                            latestOnError("Gagal memuat HTML: ${error?.description ?: "error"}")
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
            wv.setBackgroundColor(if (transparentBg) AndroidColor.TRANSPARENT else AndroidColor.parseColor("#0D1018"))
            val key = "$runNonce:$durationSec:$transparentBg:${rig.enabled}:${rig.detectedMode}:${htmlCode.hashCode()}"
            if (key != lastLoadedKey) {
                lastLoadedKey = key
                val wrapped = CodeStudioStore.injectRuntimeHarness(htmlCode, durationSec, rig)
                wv.loadDataWithBaseURL("https://assets.capcraft.local/", wrapped, "text/html", "UTF-8", null)
            }
            latestOnReady(wv)
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun CodeEditorTab(
    htmlCode: String,
    showSnippets: Boolean,
    onCodeChange: (String) -> Unit,
    onRun: () -> Unit,
    onImportHtml: () -> Unit,
    onPickAsset: () -> Unit,
    onToggleSnippets: () -> Unit,
    onInsertSnippet: (String) -> Unit,
) {
    val snippets = remember { CodeStudioStore.snippets() }
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioPillAction(LucideIcons.Play, "Jalankan", accent = true, onClick = onRun)
            StudioPillAction(LucideIcons.Download, "Impor", onClick = onImportHtml)
            StudioPillAction(LucideIcons.Shapes, "+ Aset", onClick = onPickAsset)
            StudioPillAction(LucideIcons.Sparkles, "Snippet", onClick = onToggleSnippets)
            Spacer(Modifier.width(6.dp))
            Text(
                "${htmlCode.lines().size} baris",
                style = Type.Tiny.copy(color = Palette.TextSecondary),
            )
        }

        if (showSnippets) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                snippets.forEach { sn ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1A363E))
                            .border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .clickable { onInsertSnippet(sn.code) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text("+ ${sn.label}", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF0B0E14))
                .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(12.dp),
        ) {
            BasicTextField(
                value = htmlCode,
                onValueChange = onCodeChange,
                textStyle = TextStyle(
                    color = Color(0xFFE6EDF3),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                ),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxSize().testTag("code_editor_textfield"),
            )
        }
    }
}

@Composable
private fun TemplatesTab(
    onApplyTemplate: (io.github.artcraftandroid.capcraft.core.CodeTemplateSpec) -> Unit,
) {
    val templates = remember { CodeStudioStore.starterTemplates() }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Pilih Template Siap Pakai", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Bold))
        templates.forEach { tpl ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.Card)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                    .clickable { onApplyTemplate(tpl) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1A363E)),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.FileText, Palette.Accent, size = 18.dp)
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tpl.title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Bold))
                        Text(
                            tpl.badge,
                            style = Type.Tiny.copy(color = Palette.Accent, fontSize = 9.sp, fontWeight = FontWeight.SemiBold),
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF17363F))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    Text(tpl.subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary))
                }
                Text("Pakai", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF111622))
                .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Panduan Singkat JS API", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
            Text(
                "• window.renderFrame = function(t, dur, progress) { ... } dipanggil deterministik setiap frame ekspor.\n• Animasi CSS (@keyframes) & requestAnimationFrame juga otomatis disinkronkan dengan waktu t.\n• Gunakan tombol '+ Aset' untuk memakai gambar/video/audio dari My Assets.",
                style = Type.Tiny.copy(color = Palette.TextSecondary, lineHeight = 16.sp),
            )
        }
    }
}

@Composable
private fun SettingsTab(
    project: CodeProjectSpec,
    onChange: (CodeProjectSpec) -> Unit,
    onImportHtml: () -> Unit,
    onExportHtml: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Rasio Kanvas", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AnimCanvasRatio.entries.forEach { ratio ->
                val on = project.ratioId == ratio.id
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (on) Palette.Accent else Palette.Card)
                        .clickable { onChange(project.copy(ratioId = ratio.id)) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(ratio.label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.SemiBold))
                }
            }
        }

        Text("Frame Rate (FPS)", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(12, 24, 30).forEach { fps ->
                val on = project.fps == fps
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (on) Palette.Accent else Palette.Card)
                        .clickable { onChange(project.copy(fps = fps)) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$fps FPS", style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.SemiBold))
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Durasi (${String.format(Locale.US, "%.1f", project.durationSec)}s)", style = Type.Small.copy(color = Palette.Text), modifier = Modifier.width(104.dp))
            Slider(
                value = project.durationSec,
                onValueChange = { onChange(project.copy(durationSec = (it * 2f).toInt() / 2f)) },
                valueRange = 1.5f..12.0f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.Card)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Latar Transparan (Alpha)", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                Text("Cocok untuk overlay, lower third, & stiker GIF", style = Type.Tiny.copy(color = Palette.TextSecondary))
            }
            Switch(
                checked = project.transparentBg,
                onCheckedChange = { onChange(project.copy(transparentBg = it)) },
                colors = SwitchDefaults.colors(checkedThumbColor = Palette.OnAccent, checkedTrackColor = Palette.Accent),
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioPillAction(LucideIcons.Download, "Impor .HTML", modifier = Modifier.weight(1f), onClick = onImportHtml)
            StudioPillAction(LucideIcons.Upload, "Ekspor .HTML", modifier = Modifier.weight(1f), onClick = onExportHtml)
        }
    }
}

@Composable
private fun StudioPillAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (accent) Palette.Accent else Palette.Card)
            .border(1.dp, if (accent) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, if (accent) Palette.OnAccent else Palette.Text, size = 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(label, style = Type.Tiny.copy(color = if (accent) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun ExportChoiceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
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
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF17363F)), contentAlignment = Alignment.Center) {
            Glyph(icon, Palette.Accent, size = 18.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary))
        }
    }
}

@Composable
private fun CodeModalSheet(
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
                Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }
            content()
        }
    }
}

private fun insertHtmlSnippet(html: String, snippet: String): String {
    val bodyClose = Regex("</body>", RegexOption.IGNORE_CASE).find(html)
    return if (bodyClose != null) {
        html.replaceRange(bodyClose.range, "\n$snippet\n${bodyClose.value}")
    } else {
        "$html\n$snippet"
    }
}
