package io.github.vidpro.ui.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vidpro.ai.AiAgentMode
import io.github.vidpro.ai.AiModelOption
import io.github.vidpro.ai.ApiKeyStore
import io.github.vidpro.ai.GeminiRestClient
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette
import kotlinx.coroutines.launch

private sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data class Success(val message: String) : ConnectionTestState
    data class Failure(val message: String) : ConnectionTestState
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiKeySettingsSheet(
    onDismiss: () -> Unit,
    onSaved: (message: String) -> Unit,
    sheetBg: Color = Palette.Panel,
    fieldBg: Color = Palette.Card,
    inkColor: Color = Palette.Text,
    mutedColor: Color = Palette.TextSecondary,
    dividerColor: Color = Palette.Divider,
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val existingUserKey = remember { ApiKeyStore.getSavedUserApiKey(context) }
    var keyInput by remember { mutableStateOf(existingUserKey) }
    var revealKey by remember { mutableStateOf(false) }

    var models by remember { mutableStateOf(ApiKeyStore.getAllModels(context)) }
    var selectedModelId by remember { mutableStateOf(ApiKeyStore.getSelectedModelId(context)) }
    var selectedAgentMode by remember { mutableStateOf(ApiKeyStore.getSelectedAgentMode(context)) }
    var customModelInput by remember { mutableStateOf("") }
    var testState by remember { mutableStateOf<ConnectionTestState>(ConnectionTestState.Idle) }

    var fetchingModels by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<AiModelOption>>(emptyList()) }
    var fetchError by remember { mutableStateOf<String?>(null) }

    var tokenSaverEnabled by remember { mutableStateOf(ApiKeyStore.isTokenSaverEnabled(context)) }
    var customInstruction by remember { mutableStateOf(ApiKeyStore.getCustomInstruction(context)) }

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
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(sheetBg)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .testTag("api_key_sheet"),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(36.dp, 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(dividerColor),
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Api key & Model AI",
                    color = inkColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = onDismiss)
                        .testTag("api_key_close"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, inkColor, size = 20.dp, description = "Tutup")
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "Masukkan Gemini API key kamu untuk AI Director. Key disimpan lokal di perangkat dan tidak ditanam di kode aplikasi.",
                    color = mutedColor,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(fieldBg)
                        .border(1.dp, dividerColor, RoundedCornerShape(10.dp))
                        .padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (keyInput.isEmpty()) {
                            Text(
                                text = "Tempel API key Gemini (AIza...)",
                                color = mutedColor,
                                fontSize = 14.sp,
                            )
                        }
                        BasicTextField(
                            value = keyInput,
                            onValueChange = {
                                keyInput = it.replace("\n", "").trim()
                                testState = ConnectionTestState.Idle
                            },
                            singleLine = true,
                            visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                            textStyle = TextStyle(color = inkColor, fontSize = 14.sp),
                            cursorBrush = SolidColor(Palette.Accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_key_input"),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .clickable { revealKey = !revealKey }
                            .testTag("api_key_toggle_visibility"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(
                            image = if (revealKey) LucideIcons.EyeOff else LucideIcons.Eye,
                            tint = mutedColor,
                            size = 18.dp,
                            description = if (revealKey) "Sembunyikan API key" else "Tampilkan API key",
                        )
                    }

                    if (keyInput.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .clickable {
                                    keyInput = ""
                                    testState = ConnectionTestState.Idle
                                }
                                .testTag("api_key_clear_field"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(LucideIcons.X, mutedColor, size = 16.dp, description = "Kosongkan")
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Tes Koneksi row
                val effectiveKey = keyInput.ifBlank { ApiKeyStore.getApiKey(context) }
                val hasEffectiveKey = GeminiRestClient.isApiKeyConfigured(effectiveKey)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val canTest = hasEffectiveKey && testState !is ConnectionTestState.Testing
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (canTest) fieldBg else fieldBg.copy(alpha = 0.5f))
                            .border(
                                1.dp,
                                if (canTest) Palette.Accent.copy(alpha = 0.5f) else dividerColor,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable(enabled = canTest) {
                                testState = ConnectionTestState.Testing
                                scope.launch {
                                    val res = GeminiRestClient.testConnection(effectiveKey, selectedModelId)
                                    testState = res.fold(
                                        onSuccess = { ConnectionTestState.Success(it) },
                                        onFailure = {
                                            ConnectionTestState.Failure(
                                                it.localizedMessage ?: "Koneksi gagal.",
                                            )
                                        },
                                    )
                                }
                            }
                            .padding(horizontal = 12.dp)
                            .testTag("api_key_test"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (testState is ConnectionTestState.Testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Palette.Accent,
                            )
                        } else {
                            Glyph(
                                image = LucideIcons.Activity,
                                tint = if (canTest) Palette.Accent else mutedColor,
                                size = 15.dp,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (testState is ConnectionTestState.Testing) "Menguji..." else "Tes Koneksi",
                            color = if (canTest) inkColor else mutedColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    when (val ts = testState) {
                        ConnectionTestState.Idle -> Unit
                        ConnectionTestState.Testing -> Unit
                        is ConnectionTestState.Success -> {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x1F28D17C))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Glyph(LucideIcons.CircleCheck, Color(0xFF28D17C), size = 14.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = ts.message,
                                    color = Color(0xFF28D17C),
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        is ConnectionTestState.Failure -> {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Palette.Danger.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Glyph(LucideIcons.TriangleAlert, Palette.Danger, size = 14.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = ts.message,
                                    color = Palette.Danger,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(dividerColor))
                Spacer(Modifier.height(14.dp))

                Text(
                    text = "Agent AI",
                    color = inkColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Pilih mode asisten. Agent Antigravity memakai model Gemini aktif untuk merencanakan & membuat kode multi-studio.",
                    color = mutedColor,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiAgentMode.entries.forEach { agent ->
                        val selected = selectedAgentMode == agent
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Palette.Accent.copy(alpha = 0.12f) else fieldBg)
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) Palette.Accent else dividerColor,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    selectedAgentMode = agent
                                    ApiKeyStore.saveSelectedAgentMode(context, agent)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("ai_agent_option_${agent.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) Palette.Accent else Color.Transparent)
                                    .border(
                                        1.5.dp,
                                        if (selected) Palette.Accent else mutedColor.copy(alpha = 0.55f),
                                        CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    Glyph(LucideIcons.Check, Palette.OnAccent, size = 12.dp)
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = agent.label,
                                        color = inkColor,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Palette.Accent.copy(alpha = 0.16f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = agent.shortBadge,
                                            color = Palette.Accent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                Text(
                                    text = agent.description,
                                    color = mutedColor,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(dividerColor))
                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Model AI",
                        color = inkColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )

                    val canFetch = hasEffectiveKey && !fetchingModels
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (canFetch) Palette.Accent.copy(alpha = 0.14f) else fieldBg)
                            .border(
                                1.dp,
                                if (canFetch) Palette.Accent.copy(alpha = 0.45f) else dividerColor,
                                RoundedCornerShape(8.dp),
                            )
                            .clickable(enabled = canFetch) {
                                fetchingModels = true
                                fetchError = null
                                scope.launch {
                                    val res = GeminiRestClient.fetchAvailableModels(effectiveKey)
                                    fetchingModels = false
                                    res.fold(
                                        onSuccess = { list ->
                                            val existingIds = models.map { it.id }.toSet()
                                            fetchedModels = list.filterNot { it.id in existingIds }
                                            if (list.isEmpty()) {
                                                fetchError = "Tidak ada model generateContent ditemukan."
                                            }
                                        },
                                        onFailure = {
                                            fetchError = it.localizedMessage ?: "Gagal memuat daftar model."
                                        },
                                    )
                                }
                            }
                            .padding(horizontal = 10.dp)
                            .testTag("ai_model_fetch_button"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (fetchingModels) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 2.dp,
                                color = Palette.Accent,
                            )
                            Spacer(Modifier.width(6.dp))
                        } else {
                            Glyph(
                                image = LucideIcons.RotateCcw,
                                tint = if (canFetch) Palette.Accent else mutedColor,
                                size = 13.dp,
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            text = if (fetchingModels) "Memuat..." else "Muat dari API",
                            color = if (canFetch) Palette.Accent else mutedColor,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Default memakai gemini-3.5-flash-lite. Pilih, muat dari API, atau tambahkan ID model baru.",
                    color = mutedColor,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )

                if (!fetchError.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = fetchError!!,
                        color = Palette.Danger,
                        fontSize = 11.5.sp,
                    )
                }

                if (fetchedModels.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Model tersedia dari akun API (ketuk untuk tambah & pakai):",
                        color = Palette.Accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        fetchedModels.take(12).forEach { fm ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(fieldBg)
                                    .border(1.dp, Palette.Accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (ApiKeyStore.addCustomModel(context, fm.id, fm.label, fm.description)) {
                                            models = ApiKeyStore.getAllModels(context)
                                            selectedModelId = ApiKeyStore.getSelectedModelId(context)
                                            fetchedModels = fetchedModels.filterNot { it.id == fm.id }
                                            testState = ConnectionTestState.Idle
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Glyph(LucideIcons.Plus, Palette.Accent, size = 12.dp)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = fm.id,
                                    color = inkColor,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    models.forEach { model ->
                        val selected = selectedModelId == model.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Palette.Accent.copy(alpha = 0.12f) else fieldBg)
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) Palette.Accent else dividerColor,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    selectedModelId = model.id
                                    ApiKeyStore.saveSelectedModelId(context, model.id)
                                    testState = ConnectionTestState.Idle
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("ai_model_option_${model.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) Palette.Accent else Color.Transparent)
                                    .border(
                                        1.5.dp,
                                        if (selected) Palette.Accent else mutedColor.copy(alpha = 0.55f),
                                        CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    Glyph(LucideIcons.Check, Palette.OnAccent, size = 12.dp)
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = model.label,
                                        color = inkColor,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = model.id,
                                        color = Palette.Accent,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = model.description,
                                    color = mutedColor,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!model.isBuiltIn) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            ApiKeyStore.removeCustomModel(context, model.id)
                                            models = ApiKeyStore.getAllModels(context)
                                            selectedModelId = ApiKeyStore.getSelectedModelId(context)
                                        }
                                        .testTag("ai_model_delete_${model.id}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Glyph(
                                        LucideIcons.Trash2,
                                        Palette.Danger,
                                        size = 16.dp,
                                        description = "Hapus model kustom",
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Add custom model input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fieldBg)
                            .border(1.dp, dividerColor, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            if (customModelInput.isEmpty()) {
                                Text(
                                    text = "Tambah model ID (mis. gemini-3.5-pro)",
                                    color = mutedColor,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = customModelInput,
                                onValueChange = { customModelInput = it.replace("\n", "").trim() },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = inkColor,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                ),
                                cursorBrush = SolidColor(Palette.Accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_model_custom_input"),
                            )
                        }
                    }

                    val sanitizedCustom = ApiKeyStore.sanitizeModelId(customModelInput)
                    val canAddModel = sanitizedCustom.isNotBlank() && !ApiKeyStore.isRemovedModelId(sanitizedCustom)
                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (canAddModel) Palette.Accent else fieldBg)
                            .border(
                                1.dp,
                                if (canAddModel) Palette.Accent else dividerColor,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable(enabled = canAddModel) {
                                if (ApiKeyStore.addCustomModel(context, customModelInput)) {
                                    customModelInput = ""
                                    models = ApiKeyStore.getAllModels(context)
                                    selectedModelId = ApiKeyStore.getSelectedModelId(context)
                                    testState = ConnectionTestState.Idle
                                }
                            }
                            .padding(horizontal = 12.dp)
                            .testTag("ai_model_add_button"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(
                            image = LucideIcons.Plus,
                            tint = if (canAddModel) Palette.OnAccent else mutedColor,
                            size = 15.dp,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Tambah",
                            color = if (canAddModel) Palette.OnAccent else mutedColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(dividerColor))
                Spacer(Modifier.height(14.dp))

                Text(
                    text = "Preferensi AI Director",
                    color = inkColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fieldBg)
                        .border(1.dp, dividerColor, RoundedCornerShape(12.dp))
                        .clickable { tokenSaverEnabled = !tokenSaverEnabled }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("ai_token_saver_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mode Hemat Token",
                            color = inkColor,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Batasi konteks riwayat ke 4 pesan terakhir agar kuota API lebih awet.",
                            color = mutedColor,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .width(44.dp)
                            .height(26.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (tokenSaverEnabled) Palette.Accent else dividerColor)
                            .padding(3.dp),
                        contentAlignment = if (tokenSaverEnabled) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fieldBg)
                        .border(1.dp, dividerColor, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "Instruksi Gaya Kustom (Opsional)",
                        color = inkColor,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        if (customInstruction.isEmpty()) {
                            Text(
                                text = "Misal: Selalu gunakan rasio 9:16, 12 FPS, dan warna neon...",
                                color = mutedColor,
                                fontSize = 12.5.sp,
                            )
                        }
                        BasicTextField(
                            value = customInstruction,
                            onValueChange = { customInstruction = it.take(500) },
                            maxLines = 3,
                            textStyle = TextStyle(color = inkColor, fontSize = 13.sp, lineHeight = 18.sp),
                            cursorBrush = SolidColor(Palette.Accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_custom_instruction_input"),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existingUserKey.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Danger.copy(alpha = 0.14f))
                            .border(1.dp, Palette.Danger.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .clickable {
                                ApiKeyStore.clearApiKey(context)
                                ApiKeyStore.saveSelectedModelId(context, selectedModelId)
                                ApiKeyStore.saveSelectedAgentMode(context, selectedAgentMode)
                                ApiKeyStore.setTokenSaverEnabled(context, tokenSaverEnabled)
                                ApiKeyStore.saveCustomInstruction(context, customInstruction)
                                onSaved("Api key dihapus")
                            }
                            .testTag("api_key_delete"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Hapus Key",
                            color = Palette.Danger,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1.6f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Accent)
                        .clickable {
                            ApiKeyStore.saveSelectedModelId(context, selectedModelId)
                            ApiKeyStore.saveSelectedAgentMode(context, selectedAgentMode)
                            ApiKeyStore.setTokenSaverEnabled(context, tokenSaverEnabled)
                            ApiKeyStore.saveCustomInstruction(context, customInstruction)
                            val agentTag = if (selectedAgentMode == AiAgentMode.ANTIGRAVITY) "Agent Antigravity • " else ""
                            if (keyInput.isNotBlank()) {
                                ApiKeyStore.saveApiKey(context, keyInput)
                                onSaved("Api key & ${agentTag}Model ($selectedModelId) disimpan")
                            } else {
                                onSaved("Pengaturan AI disimpan ($agentTag$selectedModelId)")
                            }
                        }
                        .testTag("api_key_save"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (keyInput.isNotBlank()) "Simpan" else "Simpan Pengaturan",
                        color = Palette.OnAccent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
