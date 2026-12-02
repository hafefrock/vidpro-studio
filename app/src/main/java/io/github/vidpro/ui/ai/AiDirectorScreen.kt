package io.github.vidpro.ui.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.vidpro.R
import io.github.vidpro.ai.AiAgentMode
import io.github.vidpro.ai.AiChatMessage
import io.github.vidpro.ai.AiChatSession
import io.github.vidpro.ai.AiDirectorViewModel
import io.github.vidpro.ai.AnimationKnowledgePack
import io.github.vidpro.ai.ApiKeyStore
import io.github.vidpro.ai.BlueprintKind
import io.github.vidpro.ai.ChatRole
import io.github.vidpro.ai.DirectorQuickPrompt
import io.github.vidpro.ai.DirectorUiState
import io.github.vidpro.ai.ParsedDirectorBlueprint
import io.github.vidpro.ai.ParsedHtmlDeliverable
import io.github.vidpro.ai.SceneBlueprintBuilder
import io.github.vidpro.core.CharacterSpec
import io.github.vidpro.core.CodeProjectSpec
import io.github.vidpro.core.CodeStudioStore
import io.github.vidpro.core.GameplayStore
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette
import io.github.vidpro.ui.Type
import io.github.vidpro.ui.common.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AiDirectorScreen(
    onBack: () -> Unit,
    onOpenAnimationDraft: (charId: String) -> Unit,
    onOpenVideoProject: (projectPath: String) -> Unit,
    onOpenCodeStudio: (projectId: String) -> Unit = {},
    onOpenGameplay: (gameId: String) -> Unit = {},
    vm: AiDirectorViewModel = viewModel(),
) {
    val context = LocalContext.current
    val messages by vm.messages.collectAsStateWithLifecycle()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val activeSessionId by vm.activeSessionId.collectAsStateWithLifecycle()
    val activeModelId by vm.activeModelId.collectAsStateWithLifecycle()
    val agentMode by vm.agentMode.collectAsStateWithLifecycle()
    val pendingImagePath by vm.pendingImagePath.collectAsStateWithLifecycle()
    val applyingBlueprintId by vm.applyingBlueprintId.collectAsStateWithLifecycle()
    val availableDrafts by vm.availableDrafts.collectAsStateWithLifecycle()
    val revisionTarget by vm.revisionTarget.collectAsStateWithLifecycle()
    val lockerProfiles by vm.lockerProfiles.collectAsStateWithLifecycle()
    val pinnedLockerIds by vm.pinnedLockerIds.collectAsStateWithLifecycle()
    val pinnedProfiles = remember(lockerProfiles, pinnedLockerIds) {
        lockerProfiles.filter { it.id in pinnedLockerIds }
    }

    var inputText by remember { mutableStateOf("") }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var showApiKeySheet by remember { mutableStateOf(false) }
    var showSessionsSheet by remember { mutableStateOf(false) }
    var showDraftRevisionSheet by remember { mutableStateOf(false) }
    var showCharacterLockerSheet by remember { mutableStateOf(false) }
    var hasKey by remember { mutableStateOf(ApiKeyStore.hasApiKey(context)) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            vm.attachImage(uri) { err -> toastMsg = err }
        }
    }

    BackHandler(
        enabled = !showApiKeySheet && !showSessionsSheet && !showDraftRevisionSheet && !showCharacterLockerSheet,
        onBack = onBack,
    )

    val busy = uiState is DirectorUiState.Thinking || uiState is DirectorUiState.Streaming
    val listState = rememberLazyListState()

    val lastMsgLength = messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(messages.size, lastMsgLength) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun submit(text: String) {
        if ((text.isBlank() && pendingImagePath == null && revisionTarget == null) || busy) return
        inputText = ""
        vm.sendMessage(text)
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("AI Director", text))
        toastMsg = context.getString(R.string.ai_director_copied)
    }

    fun openDraftPicker() {
        vm.loadAvailableDrafts()
        showDraftRevisionSheet = true
    }

    fun openCharacterLocker() {
        vm.loadAvailableDrafts()
        vm.loadLockerProfiles()
        showCharacterLockerSheet = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Black),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            DirectorTopBar(
                hasMessages = messages.isNotEmpty(),
                hasApiKey = hasKey,
                activeModelId = activeModelId,
                agentMode = agentMode,
                sessionCount = sessions.size,
                onBack = onBack,
                onToggleAgentMode = {
                    val next = if (agentMode == AiAgentMode.ANTIGRAVITY) AiAgentMode.DIRECTOR else AiAgentMode.ANTIGRAVITY
                    vm.setAgentMode(next)
                    toastMsg = "Mode aktif: ${next.label}"
                },
                onOpenHistory = { showSessionsSheet = true },
                onOpenApiKey = { showApiKeySheet = true },
                onReset = { vm.startNewSession() },
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                if (messages.isEmpty()) {
                    DirectorEmptyState(
                        hasApiKey = hasKey,
                        activeModelId = activeModelId,
                        agentMode = agentMode,
                        pinnedLockerCount = pinnedProfiles.size,
                        totalLockerCount = lockerProfiles.size,
                        onSelectAgentMode = { next ->
                            vm.setAgentMode(next)
                        },
                        onOpenApiKey = { showApiKeySheet = true },
                        onOpenDraftPicker = ::openDraftPicker,
                        onOpenCharacterLocker = ::openCharacterLocker,
                        onPickPrompt = { quick -> submit(quick.prompt) },
                        modifier = Modifier
                            .widthIn(max = 640.dp)
                            .fillMaxSize(),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .widthIn(max = 640.dp)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            ChatBubble(
                                message = msg,
                                agentMode = agentMode,
                                applyingBlueprintId = applyingBlueprintId,
                                onCopy = { copyToClipboard(msg.text) },
                                onCopyJson = { json -> copyToClipboard(json) },
                                onApplyBlueprint = { bp, replaceId ->
                                    vm.applyBlueprint(
                                        blueprint = bp,
                                        replaceExistingId = replaceId,
                                        onSuccess = onOpenAnimationDraft,
                                        onError = { err -> toastMsg = err },
                                    )
                                },
                                onApplyStoryboard = { bp ->
                                    vm.applyStoryboard(
                                        blueprint = bp,
                                        onSuccess = onOpenVideoProject,
                                        onError = { err -> toastMsg = err },
                                    )
                                },
                                onOpenHtmlInCodeStudio = { html ->
                                    val saved = CodeStudioStore.save(
                                        context,
                                        CodeProjectSpec(
                                            name = html.title,
                                            htmlCode = html.rawHtml,
                                        ),
                                    )
                                    onOpenCodeStudio(saved.id)
                                },
                                onOpenHtmlInGameplay = { html ->
                                    val saved = GameplayStore.importFromHtmlContent(
                                        context = context,
                                        name = html.title,
                                        htmlCode = html.rawHtml,
                                    )
                                    onOpenGameplay(saved.id)
                                },
                                onRetry = { vm.retryLast() },
                                onOpenApiKey = { showApiKeySheet = true },
                            )
                        }
                    }
                }
            }

            DirectorComposerBar(
                value = inputText,
                onValueChange = { inputText = it },
                pendingImagePath = pendingImagePath,
                revisionTarget = revisionTarget,
                pinnedProfileNames = pinnedProfiles.map { it.name },
                busy = busy,
                onAttachImage = {
                    photoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                onPickDraft = ::openDraftPicker,
                onOpenLocker = ::openCharacterLocker,
                onClearRevision = { vm.clearRevisionDraft() },
                onRemoveImage = { vm.clearPendingAttachment() },
                onSend = { submit(inputText) },
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .align(Alignment.CenterHorizontally),
            )
        }

        if (showCharacterLockerSheet) {
            CharacterLockerSheet(
                profiles = lockerProfiles,
                pinnedIds = pinnedLockerIds,
                availableDrafts = availableDrafts,
                onTogglePin = { id -> vm.togglePinLockerProfile(id) },
                onImportDraft = { spec ->
                    val saved = vm.saveDraftToLocker(spec)
                    toastMsg = "'${saved.name}' disimpan & disematkan ke Character Locker"
                },
                onCreateCustom = { name, arch, shirt, hair, hairCol, skin, expr, notes ->
                    val saved = vm.createCustomLockerProfile(name, arch, shirt, hair, hairCol, skin, expr, notes)
                    toastMsg = "'${saved.name}' disematkan ke sesi ini"
                },
                onDelete = { id -> vm.deleteLockerProfile(id) },
                onDismiss = { showCharacterLockerSheet = false },
            )
        }

        if (showDraftRevisionSheet) {
            AiDraftRevisionSheet(
                drafts = availableDrafts,
                activeTargetId = revisionTarget?.id,
                onSelect = { draft ->
                    vm.selectRevisionDraft(draft)
                    showDraftRevisionSheet = false
                },
                onDismiss = { showDraftRevisionSheet = false },
            )
        }

        if (showSessionsSheet) {
            AiSessionsSheet(
                sessions = sessions,
                activeSessionId = activeSessionId,
                onSelect = { id ->
                    vm.selectSession(id)
                    showSessionsSheet = false
                },
                onNewSession = {
                    vm.startNewSession()
                    showSessionsSheet = false
                },
                onDelete = { id -> vm.deleteSession(id) },
                onDismiss = { showSessionsSheet = false },
            )
        }

        if (showApiKeySheet) {
            ApiKeySettingsSheet(
                onDismiss = {
                    showApiKeySheet = false
                    vm.refreshSettings()
                },
                onSaved = { msg ->
                    showApiKeySheet = false
                    hasKey = ApiKeyStore.hasApiKey(context)
                    vm.refreshSettings()
                    toastMsg = msg
                },
            )
        }

        Toast(toastMsg) { toastMsg = null }
    }
}

@Composable
private fun DirectorTopBar(
    hasMessages: Boolean,
    hasApiKey: Boolean,
    activeModelId: String,
    agentMode: AiAgentMode,
    sessionCount: Int,
    onBack: () -> Unit,
    onToggleAgentMode: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenApiKey: () -> Unit,
    onReset: () -> Unit,
) {
    val isAntigravity = agentMode == AiAgentMode.ANTIGRAVITY
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(Palette.Chrome)
            .border(width = 0.5.dp, color = Palette.Divider)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack)
                .testTag("ai_director_back"),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(
                image = LucideIcons.ChevronLeft,
                tint = Palette.Text,
                size = 22.dp,
                description = "Kembali",
            )
        }

        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.linearGradient(
                        if (isAntigravity) {
                            listOf(Palette.EffectClip, Palette.Accent)
                        } else {
                            listOf(Palette.Accent, Palette.EffectClip)
                        },
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(
                if (isAntigravity) LucideIcons.WandSparkles else LucideIcons.Sparkles,
                Color.White,
                size = 16.dp,
            )
        }

        Spacer(Modifier.width(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onOpenApiKey),
        ) {
            Text(
                text = if (isAntigravity) "Agent Antigravity" else stringResource(R.string.ai_director_title),
                style = Type.Title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = activeModelId,
                color = Palette.Accent,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier
                .height(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (isAntigravity) Palette.EffectClip.copy(alpha = 0.22f) else Palette.Card)
                .border(
                    1.dp,
                    if (isAntigravity) Palette.EffectClip else Palette.Divider,
                    RoundedCornerShape(9.dp),
                )
                .clickable(onClick = onToggleAgentMode)
                .padding(horizontal = 8.dp)
                .testTag("ai_agent_mode_toggle"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(
                image = if (isAntigravity) LucideIcons.WandSparkles else LucideIcons.Sparkles,
                tint = if (isAntigravity) Palette.Accent else Palette.TextSecondary,
                size = 12.dp,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = agentMode.shortBadge,
                color = if (isAntigravity) Palette.Text else Palette.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.width(4.dp))

        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenHistory)
                .testTag("ai_director_history"),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(
                image = LucideIcons.ScrollText,
                tint = Palette.TextSecondary,
                size = 18.dp,
                description = "Riwayat Chat",
            )
            if (sessionCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 8.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Palette.Accent),
                )
            }
        }

        Row(
            modifier = Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (hasApiKey) Palette.Card else Palette.Accent.copy(alpha = 0.16f))
                .border(
                    1.dp,
                    if (hasApiKey) Palette.Divider else Palette.Accent.copy(alpha = 0.55f),
                    RoundedCornerShape(10.dp),
                )
                .clickable(onClick = onOpenApiKey)
                .padding(horizontal = 9.dp)
                .testTag("ai_director_api_key"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (hasApiKey) Color(0xFF28D17C) else Palette.Beat),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "Api key",
                color = if (hasApiKey) Palette.Text else Palette.Accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        AnimatedVisibility(visible = hasMessages) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onReset)
                    .testTag("ai_director_reset"),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    image = LucideIcons.RotateCcw,
                    tint = Palette.TextSecondary,
                    size = 16.dp,
                    description = stringResource(R.string.ai_director_reset),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DirectorEmptyState(
    hasApiKey: Boolean,
    activeModelId: String,
    agentMode: AiAgentMode,
    pinnedLockerCount: Int,
    totalLockerCount: Int,
    onSelectAgentMode: (AiAgentMode) -> Unit,
    onOpenApiKey: () -> Unit,
    onOpenDraftPicker: () -> Unit,
    onOpenCharacterLocker: () -> Unit,
    onPickPrompt: (DirectorQuickPrompt) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isAntigravity = agentMode == AiAgentMode.ANTIGRAVITY
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!hasApiKey) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.Beat.copy(alpha = 0.12f))
                    .border(1.dp, Palette.Beat.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenApiKey)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag("ai_director_empty_apikey"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Settings2, Palette.Beat, size = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Api key belum diisi",
                        color = Palette.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Ketuk untuk memasukkan Gemini API key & memilih model.",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
                Glyph(LucideIcons.ChevronRight, Palette.TextSecondary, size = 18.dp)
            }
        }

        // Agent selector pill bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AiAgentMode.entries.forEach { mode ->
                val selected = agentMode == mode
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Palette.Accent.copy(alpha = 0.18f) else Color.Transparent)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) Palette.Accent else Color.Transparent,
                            shape = RoundedCornerShape(10.dp),
                        )
                        .clickable { onSelectAgentMode(mode) }
                        .testTag("ai_empty_agent_${mode.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Glyph(
                        image = if (mode == AiAgentMode.ANTIGRAVITY) LucideIcons.WandSparkles else LucideIcons.Sparkles,
                        tint = if (selected) Palette.Accent else Palette.TextSecondary,
                        size = 14.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = mode.label,
                        color = if (selected) Palette.Text else Palette.TextSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        if (isAntigravity) {
                            listOf(
                                Color(0xFF1E1436),
                                Color(0xFF0E2534),
                                Palette.Panel,
                            )
                        } else {
                            listOf(
                                Color(0xFF0E252B),
                                Color(0xFF1A1730),
                                Palette.Panel,
                            )
                        },
                    ),
                )
                .border(
                    1.dp,
                    if (isAntigravity) Palette.EffectClip.copy(alpha = 0.45f) else Palette.Accent.copy(alpha = 0.30f),
                    RoundedCornerShape(18.dp),
                )
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isAntigravity) Palette.EffectClip.copy(alpha = 0.24f) else Palette.Accent.copy(alpha = 0.20f),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(
                        if (isAntigravity) LucideIcons.WandSparkles else LucideIcons.Clapperboard,
                        Palette.Accent,
                        size = 20.dp,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = if (isAntigravity) "Agent Antigravity (Otonom)" else "Sutradara, Dubbing & Storyboard",
                        color = Palette.Text,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Model aktif: $activeModelId",
                        color = Palette.Accent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = if (isAntigravity) {
                    "Agen otonom multi-studio: susun rencana kerja otomatis, buat game HTML5 interaktif, animasi Canvas/WebGL untuk Code Studio, atau storyboard dubbing & rig karakter 2D."
                } else {
                    "Susun storyboard lengkap dengan dubbing TTS, subtitle, lip-sync, transisi, SFX, revisi draft studio, dan profil karakter konsisten."
                },
                style = Type.Body,
                color = Palette.DockText,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isAntigravity) {
                    CapabilityChip("Rencana -> Eksekusi")
                    CapabilityChip("Game HTML5")
                    CapabilityChip("Code Studio")
                    CapabilityChip("Storyboard & Rig")
                } else {
                    CapabilityChip("Dubbing + Lip-Sync")
                    CapabilityChip("Transisi & SFX")
                    CapabilityChip("Character Locker")
                    CapabilityChip("Revisi Draft")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.Panel)
                    .border(1.dp, Palette.EffectClip.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenDraftPicker)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .testTag("ai_empty_pick_draft"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Palette.EffectClip.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.Layers, Palette.EffectClip, size = 15.dp)
                }
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Revisi Draft",
                        color = Palette.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Perbaiki draft studio",
                        style = Type.Small,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.Panel)
                    .border(
                        1.dp,
                        if (pinnedLockerCount > 0) Palette.Accent else Palette.Accent.copy(alpha = 0.45f),
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(onClick = onOpenCharacterLocker)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .testTag("ai_empty_character_locker"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Palette.Accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.UserRound, Palette.Accent, size = 15.dp)
                }
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Karakter",
                        color = Palette.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (pinnedLockerCount > 0) "$pinnedLockerCount disematkan" else "$totalLockerCount di locker",
                        style = Type.Small,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Text(
            text = "Mulai Cepat",
            color = Palette.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp),
        )

        val activeQuickPrompts = if (isAntigravity) {
            AnimationKnowledgePack.antigravityQuickPrompts
        } else {
            AnimationKnowledgePack.quickPrompts
        }
        activeQuickPrompts.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.Panel)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
                    .clickable { onPickPrompt(item) }
                    .padding(horizontal = 14.dp, vertical = 14.dp)
                    .testTag("ai_prompt_${item.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.WandSparkles, Palette.Accent, size = 16.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.label,
                        color = Palette.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.prompt,
                        style = Type.Small,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CapabilityChip(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Card)
            .border(0.8.dp, Palette.Divider, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = Palette.DockText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ChatBubble(
    message: AiChatMessage,
    agentMode: AiAgentMode,
    applyingBlueprintId: String?,
    onCopy: () -> Unit,
    onCopyJson: (String) -> Unit,
    onApplyBlueprint: (ParsedDirectorBlueprint, replaceId: String?) -> Unit,
    onApplyStoryboard: (ParsedDirectorBlueprint) -> Unit,
    onOpenHtmlInCodeStudio: (ParsedHtmlDeliverable) -> Unit,
    onOpenHtmlInGameplay: (ParsedHtmlDeliverable) -> Unit,
    onRetry: () -> Unit,
    onOpenApiKey: () -> Unit,
) {
    val isUser = message.role == ChatRole.USER
    val blueprints = remember(message.text, message.isStreaming, message.isError, isUser) {
        if (!isUser && !message.isStreaming && !message.isError) {
            SceneBlueprintBuilder.parseBlueprintsFromMessage(message.text)
        } else {
            emptyList()
        }
    }
    val htmlDeliverables = remember(message.text, message.isStreaming, message.isError, isUser) {
        if (!isUser && !message.isStreaming && !message.isError) {
            SceneBlueprintBuilder.extractHtmlBlocksFromMessage(message.text)
        } else {
            emptyList()
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = if (isUser) 310.dp else 560.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp,
                    ),
                )
                .background(
                    when {
                        message.isError -> Palette.Danger.copy(alpha = 0.14f)
                        isUser -> Palette.Accent.copy(alpha = 0.18f)
                        else -> Palette.Panel
                    },
                )
                .border(
                    width = 1.dp,
                    color = when {
                        message.isError -> Palette.Danger.copy(alpha = 0.45f)
                        isUser -> Palette.Accent.copy(alpha = 0.42f)
                        else -> Palette.Divider
                    },
                    shape = RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp,
                    ),
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (!isUser) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val showAntigravityLabel = agentMode == AiAgentMode.ANTIGRAVITY || htmlDeliverables.isNotEmpty()
                        Glyph(
                            image = when {
                                message.isError -> LucideIcons.TriangleAlert
                                showAntigravityLabel -> LucideIcons.WandSparkles
                                else -> LucideIcons.Sparkles
                            },
                            tint = if (message.isError) Palette.Danger else Palette.Accent,
                            size = 14.dp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when {
                                message.isError -> "Perlu Perhatian"
                                showAntigravityLabel -> "Agent Antigravity"
                                else -> "AI Director"
                            },
                            color = if (message.isError) Palette.Danger else Palette.Accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (!message.isStreaming && !message.isError && message.text.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onCopy)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Glyph(LucideIcons.Copy, Palette.TextSecondary, size = 12.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ai_director_copy),
                                color = Palette.TextSecondary,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            if (!message.revisionTargetName.isNullOrBlank() && isUser) {
                Row(
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Palette.EffectClip.copy(alpha = 0.22f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Layers, Palette.Text, size = 11.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Revisi: ${message.revisionTargetName}",
                        color = Palette.Text,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (!message.imagePath.isNullOrBlank()) {
                AttachmentThumbnail(
                    imagePath = message.imagePath,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                if (message.text.isNotBlank()) Spacer(Modifier.height(8.dp))
            }

            if (message.text.isBlank() && message.isStreaming) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 4.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Palette.Accent,
                    )
                    Text(
                        text = if (agentMode == AiAgentMode.ANTIGRAVITY) {
                            "Agent Antigravity merancang & menulis..."
                        } else {
                            "Menyusun jawaban Animation..."
                        },
                        style = Type.Small,
                    )
                }
            } else if (message.text.isNotBlank()) {
                SelectionContainer {
                    Text(
                        text = if (message.isStreaming) "${message.text} ▍" else message.text,
                        color = Palette.Text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }

            if (blueprints.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    blueprints.forEach { bp ->
                        DirectorBlueprintCard(
                            blueprint = bp,
                            revisionTargetId = message.revisionTargetId,
                            revisionTargetName = message.revisionTargetName,
                            isApplying = applyingBlueprintId == bp.id,
                            onCopyJson = { onCopyJson(bp.rawJson) },
                            onApplyDraft = { replaceId -> onApplyBlueprint(bp, replaceId) },
                            onApplyStoryboard = { onApplyStoryboard(bp) },
                        )
                    }
                }
            }

            if (htmlDeliverables.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    htmlDeliverables.forEach { html ->
                        AntigravityHtmlCard(
                            deliverable = html,
                            onCopyHtml = { onCopyJson(html.rawHtml) },
                            onOpenCodeStudio = { onOpenHtmlInCodeStudio(html) },
                            onOpenGameplay = { onOpenHtmlInGameplay(html) },
                        )
                    }
                }
            }

            if (message.isError) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (message.missingKey) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Palette.Accent)
                                .clickable(onClick = onOpenApiKey)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .testTag("ai_director_error_apikey"),
                        ) {
                            Text(
                                text = "Atur Api key",
                                color = Palette.OnAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.Card)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                            .clickable(onClick = onRetry)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("ai_director_retry"),
                    ) {
                        Text(
                            text = "Coba Lagi",
                            color = Palette.Text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DirectorBlueprintCard(
    blueprint: ParsedDirectorBlueprint,
    revisionTargetId: String?,
    revisionTargetName: String?,
    isApplying: Boolean,
    onCopyJson: () -> Unit,
    onApplyDraft: (replaceId: String?) -> Unit,
    onApplyStoryboard: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("ai_blueprint_card_${blueprint.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(
                    image = when (blueprint.kind) {
                        BlueprintKind.CHARACTER_RIG -> LucideIcons.Spline
                        BlueprintKind.PROCEDURAL_SCENE -> LucideIcons.Clapperboard
                        BlueprintKind.FRAME_ANIM -> LucideIcons.Layers
                        BlueprintKind.STORYBOARD -> LucideIcons.Film
                    },
                    tint = Palette.Accent,
                    size = 15.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = blueprint.kind.label,
                    color = Palette.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (blueprint.isClean) Color(0x1F28D17C) else Palette.Beat.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (blueprint.isClean) "Valid" else "Penyesuaian",
                    color = if (blueprint.isClean) Color(0xFF28D17C) else Palette.Beat,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = blueprint.title,
            color = Palette.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = blueprint.summary,
            color = Palette.TextSecondary,
            fontSize = 12.sp,
        )

        if (blueprint.featureBadges.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                blueprint.featureBadges.forEach { badge ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Palette.Accent.copy(alpha = 0.14f))
                            .border(0.8.dp, Palette.Accent.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = badge,
                            color = Palette.Accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (blueprint.warnings.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            blueprint.warnings.take(2).forEach { w ->
                Text(
                    text = "• $w",
                    color = Palette.Beat,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (blueprint.kind == BlueprintKind.STORYBOARD) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Palette.Panel)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(9.dp))
                        .clickable(onClick = onCopyJson)
                        .padding(horizontal = 11.dp)
                        .testTag("ai_blueprint_copy_${blueprint.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Copy, Palette.TextSecondary, size = 13.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("JSON", color = Palette.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Palette.Accent)
                        .clickable(enabled = !isApplying, onClick = onApplyStoryboard)
                        .padding(horizontal = 12.dp)
                        .testTag("ai_blueprint_storyboard_${blueprint.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (isApplying) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                        Spacer(Modifier.width(6.dp))
                        Text("Menyusun Video...", color = Palette.OnAccent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Glyph(LucideIcons.Film, Palette.OnAccent, size = 14.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Buat Proyek Video",
                            color = Palette.OnAccent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Palette.Panel)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(9.dp))
                        .clickable(onClick = onCopyJson)
                        .padding(horizontal = 11.dp)
                        .testTag("ai_blueprint_copy_${blueprint.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Copy, Palette.TextSecondary, size = 13.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("JSON", color = Palette.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                if (!revisionTargetId.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Palette.Panel)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(9.dp))
                            .clickable(enabled = !isApplying) { onApplyDraft(null) }
                            .padding(horizontal = 10.dp)
                            .testTag("ai_blueprint_apply_new_${blueprint.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Draft Baru",
                            color = Palette.Text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Palette.Accent)
                            .clickable(enabled = !isApplying) { onApplyDraft(revisionTargetId) }
                            .padding(horizontal = 10.dp)
                            .testTag("ai_blueprint_apply_replace_${blueprint.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (isApplying) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Palette.OnAccent)
                        } else {
                            Glyph(LucideIcons.Check, Palette.OnAccent, size = 13.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Timpa ${revisionTargetName?.take(12) ?: "Draft"}",
                                color = Palette.OnAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Palette.Accent)
                            .clickable(enabled = !isApplying) { onApplyDraft(null) }
                            .padding(horizontal = 12.dp)
                            .testTag("ai_blueprint_apply_${blueprint.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (isApplying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Palette.OnAccent,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Merakit Scene...",
                                color = Palette.OnAccent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            Glyph(LucideIcons.Play, Palette.OnAccent, size = 13.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Buka Draft Animation",
                                color = Palette.OnAccent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AntigravityHtmlCard(
    deliverable: ParsedHtmlDeliverable,
    onCopyHtml: () -> Unit,
    onOpenCodeStudio: () -> Unit,
    onOpenGameplay: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.EffectClip.copy(alpha = 0.48f), RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("ai_html_card_${deliverable.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(LucideIcons.SquarePlay, Palette.Accent, size = 15.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Kode HTML5 Antigravity",
                    color = Palette.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x1F28D17C))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "${deliverable.lineCount} baris",
                    color = Color(0xFF28D17C),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = deliverable.title,
            color = Palette.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Siap dijalankan di Gameplay Studio atau diedit/ekspor di Code Studio.",
            color = Palette.TextSecondary,
            fontSize = 12.sp,
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .height(40.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Palette.Panel)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(9.dp))
                    .clickable(onClick = onCopyHtml)
                    .padding(horizontal = 10.dp)
                    .testTag("ai_html_copy_${deliverable.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Copy, Palette.TextSecondary, size = 13.dp)
                Spacer(Modifier.width(4.dp))
                Text("HTML", color = Palette.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Palette.Panel)
                    .border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                    .clickable(onClick = onOpenCodeStudio)
                    .padding(horizontal = 8.dp)
                    .testTag("ai_html_codestudio_${deliverable.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Glyph(LucideIcons.SquarePlay, Palette.Accent, size = 13.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Code Studio",
                    color = Palette.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Palette.Accent)
                    .clickable(onClick = onOpenGameplay)
                    .padding(horizontal = 8.dp)
                    .testTag("ai_html_gameplay_${deliverable.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Glyph(LucideIcons.Play, Palette.OnAccent, size = 13.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Gameplay",
                    color = Palette.OnAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AttachmentThumbnail(
    imagePath: String,
    modifier: Modifier = Modifier,
) {
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = imagePath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                BitmapFactory.decodeFile(
                    imagePath,
                    BitmapFactory.Options().apply { inSampleSize = 2 },
                )
            }.getOrNull()
        }
    }
    if (bmp != null) {
        Image(
            bitmap = bmp!!.asImageBitmap(),
            contentDescription = "Lampiran referensi",
            contentScale = ContentScale.Crop,
            modifier = modifier.background(Palette.Card),
        )
    } else {
        Box(
            modifier = modifier
                .height(84.dp)
                .background(Palette.Card),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(LucideIcons.Image, Palette.TextSecondary, size = 22.dp)
        }
    }
}

@Composable
private fun DirectorComposerBar(
    value: String,
    onValueChange: (String) -> Unit,
    pendingImagePath: String?,
    revisionTarget: CharacterSpec?,
    pinnedProfileNames: List<String>,
    busy: Boolean,
    onAttachImage: () -> Unit,
    onPickDraft: () -> Unit,
    onOpenLocker: () -> Unit,
    onClearRevision: () -> Unit,
    onRemoveImage: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canSend = (value.isNotBlank() || pendingImagePath != null || revisionTarget != null) && !busy
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Palette.Chrome)
            .border(width = 0.5.dp, color = Palette.Divider)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (pinnedProfileNames.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Accent.copy(alpha = 0.12f))
                    .border(1.dp, Palette.Accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenLocker)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.UserRound, Palette.Accent, size = 14.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    text = "Karakter Konsisten: ${pinnedProfileNames.joinToString(", ")}",
                    color = Palette.Text,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Ubah",
                    color = Palette.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (revisionTarget != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.EffectClip.copy(alpha = 0.16f))
                    .border(1.dp, Palette.EffectClip.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Layers, Palette.EffectClip, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Merevisi Draft: ${revisionTarget.name}",
                        color = Palette.Text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Ketik perubahan yang diinginkan, lalu simpan menimpa draft.",
                        color = Palette.TextSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClearRevision)
                        .testTag("ai_director_clear_revision"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 15.dp, description = "Batal revisi")
                }
            }
        }

        if (!pendingImagePath.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.Card)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AttachmentThumbnail(
                    imagePath = pendingImagePath,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Referensi Gambar Siap",
                        color = Palette.Text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Akan dikirim ke Gemini sebagai acuan pose/scene",
                        color = Palette.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onRemoveImage)
                        .testTag("ai_director_remove_image"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 16.dp, description = "Hapus gambar")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.Card)
                .border(1.dp, Palette.Divider, RoundedCornerShape(24.dp))
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy, onClick = onAttachImage)
                    .testTag("ai_director_attach_image"),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    image = LucideIcons.ImagePlus,
                    tint = if (pendingImagePath != null) Palette.Accent else Palette.TextSecondary,
                    size = 18.dp,
                    description = "Lampirkan Gambar Referensi",
                )
            }

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy, onClick = onPickDraft)
                    .testTag("ai_director_pick_draft"),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    image = LucideIcons.Layers,
                    tint = if (revisionTarget != null) Palette.EffectClip else Palette.TextSecondary,
                    size = 17.dp,
                    description = "Pilih Draft untuk Direvisi",
                )
            }

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy, onClick = onOpenLocker)
                    .testTag("ai_director_character_locker"),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    image = LucideIcons.UserRound,
                    tint = if (pinnedProfileNames.isNotEmpty()) Palette.Accent else Palette.TextSecondary,
                    size = 17.dp,
                    description = "Character Locker",
                )
                if (pinnedProfileNames.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 7.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(Palette.Accent),
                    )
                }
            }

            Spacer(Modifier.width(2.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = if (revisionTarget != null) {
                            "Minta revisi untuk ${revisionTarget.name}..."
                        } else {
                            stringResource(R.string.ai_director_input_hint)
                        },
                        color = Palette.TextTertiary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = TextStyle(
                        color = Palette.Text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    ),
                    cursorBrush = SolidColor(Palette.Accent),
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_director_input"),
                )
            }

            Spacer(Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (canSend) Palette.Accent else Palette.DockBack)
                    .clickable(enabled = canSend, onClick = onSend)
                    .testTag("ai_director_send"),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Palette.Text,
                    )
                } else {
                    Glyph(
                        image = LucideIcons.ChevronUp,
                        tint = if (canSend) Palette.OnAccent else Palette.TextTertiary,
                        size = 20.dp,
                        description = stringResource(R.string.ai_director_send),
                    )
                }
            }
        }
    }
}

@Composable
private fun AiDraftRevisionSheet(
    drafts: List<CharacterSpec>,
    activeTargetId: String?,
    onSelect: (CharacterSpec) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x73000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .testTag("ai_draft_revision_sheet"),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(36.dp, 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Palette.Divider),
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pilih Draft untuk Direvisi",
                        color = Palette.Text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "AI akan membaca parameter draft lalu menyiapkan versi revisinya.",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, Palette.Text, size = 18.dp, description = "Tutup")
                }
            }

            Spacer(Modifier.height(12.dp))

            if (drafts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Belum ada draft animasi tersimpan di studio.",
                        color = Palette.TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(drafts, key = { it.id }) { d ->
                        val isSelected = d.id == activeTargetId
                        val modeLabel = if (d.mode == "rig" || d.frameAnim == null) "Rig 2D" else "Frame-by-Frame"
                        val detail = if (d.frameAnim != null) {
                            "${d.frameAnim.ratioId} • ${d.frameAnim.frames.size} frame • ${d.frameAnim.fps} FPS"
                        } else {
                            "Gerak: ${d.motionPreset} • ${d.keyframes.size} keyframe"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) Palette.EffectClip.copy(alpha = 0.16f) else Palette.Card)
                                .border(
                                    1.dp,
                                    if (isSelected) Palette.EffectClip else Palette.Divider,
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable { onSelect(d) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("ai_draft_item_${d.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Palette.Panel),
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(
                                    image = if (d.mode == "rig") LucideIcons.Spline else LucideIcons.Layers,
                                    tint = Palette.Accent,
                                    size = 16.dp,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = d.name,
                                        color = Palette.Text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = modeLabel,
                                        color = Palette.Accent,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Text(
                                    text = detail,
                                    color = Palette.TextSecondary,
                                    fontSize = 11.5.sp,
                                )
                            }
                            Glyph(LucideIcons.ChevronRight, Palette.TextSecondary, size = 16.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiSessionsSheet(
    sessions: List<AiChatSession>,
    activeSessionId: String,
    onSelect: (String) -> Unit,
    onNewSession: () -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x73000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .testTag("ai_sessions_sheet"),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(36.dp, 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Palette.Divider),
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Riwayat Sesi AI",
                    color = Palette.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Palette.Accent)
                        .clickable(onClick = onNewSession)
                        .padding(horizontal = 10.dp)
                        .testTag("ai_session_new"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Plus, Palette.OnAccent, size = 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Sesi Baru",
                        color = Palette.OnAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (sessions.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Belum ada riwayat chat tersimpan.",
                        color = Palette.TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(sessions, key = { it.id }) { s ->
                        val isActive = s.id == activeSessionId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive) Palette.Accent.copy(alpha = 0.14f) else Palette.Card)
                                .border(
                                    width = 1.dp,
                                    color = if (isActive) Palette.Accent else Palette.Divider,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable { onSelect(s.id) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("ai_session_item_${s.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = s.title,
                                    color = Palette.Text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "${s.messages.size} pesan • ${formatRelativeTime(s.updatedAtMs)}",
                                    color = Palette.TextSecondary,
                                    fontSize = 11.5.sp,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable { onDelete(s.id) }
                                    .testTag("ai_session_delete_${s.id}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(LucideIcons.Trash2, Palette.Danger, size = 16.dp, description = "Hapus sesi")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatRelativeTime(ms: Long): String {
    val minutes = ((System.currentTimeMillis() - ms) / 60_000L).coerceAtLeast(0L)
    return when {
        minutes < 1 -> "baru saja"
        minutes < 60 -> "${minutes}m lalu"
        minutes < 60 * 24 -> "${minutes / 60}j lalu"
        else -> "${minutes / (60 * 24)}h lalu"
    }
}
