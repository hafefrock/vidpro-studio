package io.github.vidpro.ai

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.vidpro.core.CharacterAppearance
import io.github.vidpro.core.CharacterSpec
import io.github.vidpro.core.CharacterStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "AiDirectorVM"
private const val REQUEST_TIMEOUT_MS = 60_000L

enum class ChatRole {
    USER,
    DIRECTOR,
}

data class AiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: ChatRole,
    val text: String,
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val missingKey: Boolean = false,
    val imagePath: String? = null,
    val revisionTargetId: String? = null,
    val revisionTargetName: String? = null,
)

sealed interface DirectorUiState {
    data object Idle : DirectorUiState
    data object Thinking : DirectorUiState
    data object Streaming : DirectorUiState
    data class Error(val message: String) : DirectorUiState
}

class AiDirectorViewModel(application: Application) : AndroidViewModel(application) {
    private val _messages = MutableStateFlow<List<AiChatMessage>>(emptyList())
    val messages: StateFlow<List<AiChatMessage>> = _messages.asStateFlow()

    private val _uiState = MutableStateFlow<DirectorUiState>(DirectorUiState.Idle)
    val uiState: StateFlow<DirectorUiState> = _uiState.asStateFlow()

    private val _sessions = MutableStateFlow<List<AiChatSession>>(emptyList())
    val sessions: StateFlow<List<AiChatSession>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow(newSessionId())
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    private val _activeModelId = MutableStateFlow(ApiKeyStore.getSelectedModelId(application))
    val activeModelId: StateFlow<String> = _activeModelId.asStateFlow()

    private val _agentMode = MutableStateFlow(ApiKeyStore.getSelectedAgentMode(application))
    val agentMode: StateFlow<AiAgentMode> = _agentMode.asStateFlow()

    private val _pendingImagePath = MutableStateFlow<String?>(null)
    val pendingImagePath: StateFlow<String?> = _pendingImagePath.asStateFlow()

    private val _applyingBlueprintId = MutableStateFlow<String?>(null)
    val applyingBlueprintId: StateFlow<String?> = _applyingBlueprintId.asStateFlow()

    private val _availableDrafts = MutableStateFlow<List<CharacterSpec>>(emptyList())
    val availableDrafts: StateFlow<List<CharacterSpec>> = _availableDrafts.asStateFlow()

    private val _revisionTarget = MutableStateFlow<CharacterSpec?>(null)
    val revisionTarget: StateFlow<CharacterSpec?> = _revisionTarget.asStateFlow()

    private val _lockerProfiles = MutableStateFlow<List<LockerCharacterProfile>>(emptyList())
    val lockerProfiles: StateFlow<List<LockerCharacterProfile>> = _lockerProfiles.asStateFlow()

    private val _pinnedLockerIds = MutableStateFlow<Set<String>>(emptySet())
    val pinnedLockerIds: StateFlow<Set<String>> = _pinnedLockerIds.asStateFlow()

    private var activeJob: Job? = null
    private var lastFailedPrompt: String? = null
    private var lastFailedImagePath: String? = null
    private var lastFailedRevisionTarget: CharacterSpec? = null

    init {
        val loaded = AiChatHistoryStore.loadSessions(application)
        _sessions.value = loaded
        if (loaded.isNotEmpty()) {
            val latest = loaded.first()
            _activeSessionId.value = latest.id
            _messages.value = latest.messages
        }
        _lockerProfiles.value = CharacterLockerStore.loadAll(application)
    }

    fun hasConfiguredKey(): Boolean = ApiKeyStore.hasApiKey(getApplication())

    fun refreshSettings() {
        _activeModelId.value = ApiKeyStore.getSelectedModelId(getApplication())
        _agentMode.value = ApiKeyStore.getSelectedAgentMode(getApplication())
    }

    fun setAgentMode(mode: AiAgentMode) {
        ApiKeyStore.saveSelectedAgentMode(getApplication(), mode)
        _agentMode.value = mode
    }

    fun loadAvailableDrafts() {
        viewModelScope.launch {
            val drafts = withContext(Dispatchers.IO) {
                CharacterStore.loadAll(getApplication())
            }
            _availableDrafts.value = drafts
        }
    }

    fun selectRevisionDraft(spec: CharacterSpec?) {
        _revisionTarget.value = spec
    }

    fun clearRevisionDraft() {
        _revisionTarget.value = null
    }

    fun loadLockerProfiles() {
        val loaded = CharacterLockerStore.loadAll(getApplication())
        _lockerProfiles.value = loaded
        val validIds = loaded.map { it.id }.toSet()
        _pinnedLockerIds.update { it intersect validIds }
    }

    fun togglePinLockerProfile(profileId: String) {
        _pinnedLockerIds.update { cur ->
            if (profileId in cur) cur - profileId else cur + profileId
        }
    }

    fun saveDraftToLocker(spec: CharacterSpec): LockerCharacterProfile {
        val profile = CharacterLockerStore.createFromCharacterSpec(spec)
        val updated = CharacterLockerStore.upsert(getApplication(), profile)
        _lockerProfiles.value = updated
        _pinnedLockerIds.update { it + profile.id }
        return profile
    }

    fun createCustomLockerProfile(
        name: String,
        archetype: String,
        shirtColor: String,
        hairStyle: String,
        hairColor: String,
        skinColor: String,
        expression: String,
        notes: String = "",
    ): LockerCharacterProfile {
        val profile = LockerCharacterProfile(
            name = name.trim().ifBlank { "Karakter Baru" },
            appearance = CharacterAppearance(
                archetype = archetype,
                skinColor = skinColor,
                hairStyle = hairStyle,
                hairColor = hairColor,
                shirtColor = shirtColor,
                expression = expression,
                faceOverlayMode = if (archetype == "custom") "none" else "auto",
            ),
            notes = notes,
        )
        val updated = CharacterLockerStore.upsert(getApplication(), profile)
        _lockerProfiles.value = updated
        _pinnedLockerIds.update { it + profile.id }
        return profile
    }

    fun deleteLockerProfile(profileId: String) {
        _lockerProfiles.value = CharacterLockerStore.delete(getApplication(), profileId)
        _pinnedLockerIds.update { it - profileId }
    }

    fun attachImage(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                AiChatHistoryStore.saveAttachmentImage(getApplication(), uri)
            }
            if (savedPath != null) {
                _pendingImagePath.value?.let { old ->
                    if (old != savedPath) runCatching { File(old).delete() }
                }
                _pendingImagePath.value = savedPath
            } else {
                onError("Gagal memproses gambar referensi.")
            }
        }
    }

    fun clearPendingAttachment(deleteFile: Boolean = true) {
        val prev = _pendingImagePath.value
        _pendingImagePath.value = null
        if (deleteFile && !prev.isNullOrBlank()) {
            runCatching { File(prev).delete() }
        }
    }

    fun sendMessage(rawInput: String) {
        val attached = _pendingImagePath.value
        val targetDraft = _revisionTarget.value
        val prompt = rawInput.trim().ifBlank {
            when {
                targetDraft != null -> "Periksa draft '${targetDraft.name}' ini dan buatkan versi revisi yang lebih halus & dinamis dalam JSON."
                attached != null -> "Analisa gambar referensi ini dan buatkan blueprint animasi Vidpro studio JSON yang sesuai."
                else -> ""
            }
        }
        if (prompt.isBlank() && attached == null) return
        if (_uiState.value is DirectorUiState.Thinking || _uiState.value is DirectorUiState.Streaming) return

        _pendingImagePath.value = null
        sendInternal(prompt = prompt, imagePath = attached, revTarget = targetDraft)
    }

    private fun sendInternal(
        prompt: String,
        imagePath: String?,
        revTarget: CharacterSpec?,
    ) {
        val app = getApplication<Application>()
        val modelId = ApiKeyStore.getSelectedModelId(app)
        val currentAgentMode = ApiKeyStore.getSelectedAgentMode(app)
        _activeModelId.value = modelId
        _agentMode.value = currentAgentMode
        val maxTurns = if (ApiKeyStore.isTokenSaverEnabled(app)) 4 else 14
        val pinnedProfiles = _lockerProfiles.value.filter { it.id in _pinnedLockerIds.value }
        val systemInstruction = AnimationKnowledgePack.buildSystemInstruction(
            customInstruction = ApiKeyStore.getCustomInstruction(app),
            pinnedLockerProfiles = pinnedProfiles,
            agentMode = currentAgentMode,
        )

        val historyBeforeCurrent = buildChatHistory(_messages.value, maxTurns)
        val userMsg = AiChatMessage(
            role = ChatRole.USER,
            text = prompt,
            imagePath = imagePath,
            revisionTargetId = revTarget?.id,
            revisionTargetName = revTarget?.name,
        )
        val assistantMsgId = UUID.randomUUID().toString()
        val placeholderMsg = AiChatMessage(
            id = assistantMsgId,
            role = ChatRole.DIRECTOR,
            text = "",
            isStreaming = true,
            revisionTargetId = revTarget?.id,
            revisionTargetName = revTarget?.name,
        )

        lastFailedPrompt = null
        lastFailedImagePath = null
        lastFailedRevisionTarget = null
        _messages.update { it + userMsg + placeholderMsg }

        val apiKey = ApiKeyStore.getApiKey(app)
        if (!GeminiRestClient.isApiKeyConfigured(apiKey)) {
            Log.w(TAG, "API key is missing in ApiKeyStore")
            markMessageFailed(
                assistantMsgId = assistantMsgId,
                prompt = prompt,
                imagePath = imagePath,
                revTarget = revTarget,
                errorText = "Api key belum diisi. Buka Settings > Api key atau tekan tombol Api key di atas untuk memasukkan Gemini API key kamu.",
                missingKey = true,
            )
            return
        }

        val enrichedPrompt = if (revTarget != null) {
            val draftSummaryJson = SceneBlueprintBuilder.buildRevisionContextSummary(revTarget)
            "MODE REVISI DRAFT '${revTarget.name}' (ID: ${revTarget.id}). Berikut struktur JSON saat ini:\n```json\n$draftSummaryJson\n```\nPermintaan revisi user: $prompt\nBalas singkat lalu keluarkan tepat 1 blok ```json ... ``` versi revisi lengkap."
        } else {
            prompt
        }

        _uiState.value = DirectorUiState.Thinking

        activeJob = viewModelScope.launch {
            val accumulated = StringBuilder()
            try {
                withTimeout(REQUEST_TIMEOUT_MS) {
                    GeminiRestClient.streamChat(
                        apiKey = apiKey,
                        modelId = modelId,
                        systemInstruction = systemInstruction,
                        history = historyBeforeCurrent,
                        userPrompt = enrichedPrompt,
                        userImagePath = imagePath,
                    ).collect { piece ->
                        if (piece.isNotEmpty()) {
                            accumulated.append(piece)
                            _uiState.value = DirectorUiState.Streaming
                            val snapshot = accumulated.toString()
                            _messages.update { list ->
                                list.map { msg ->
                                    if (msg.id == assistantMsgId) {
                                        msg.copy(text = snapshot, isStreaming = true)
                                    } else {
                                        msg
                                    }
                                }
                            }
                        }
                    }
                }

                val finalText = accumulated.toString().trim()
                if (finalText.isNotEmpty()) {
                    _messages.update { list ->
                        list.map { msg ->
                            if (msg.id == assistantMsgId) {
                                msg.copy(text = finalText, isStreaming = false)
                            } else {
                                msg
                            }
                        }
                    }
                    _uiState.value = DirectorUiState.Idle
                    persistCurrentSession()
                } else {
                    markMessageFailed(
                        assistantMsgId = assistantMsgId,
                        prompt = prompt,
                        imagePath = imagePath,
                        revTarget = revTarget,
                        errorText = "AI Director tidak menerima teks jawaban. Coba kirim ulang.",
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI Director request timed out", e)
                markMessageFailed(
                    assistantMsgId = assistantMsgId,
                    prompt = prompt,
                    imagePath = imagePath,
                    revTarget = revTarget,
                    errorText = "Koneksi ke Gemini melebihi batas 60 detik. Periksa internet lalu coba lagi.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI Director inference failed", e)
                val errText = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Gagal terhubung ke Gemini API."
                markMessageFailed(
                    assistantMsgId = assistantMsgId,
                    prompt = prompt,
                    imagePath = imagePath,
                    revTarget = revTarget,
                    errorText = errText,
                )
            }
        }
    }

    fun retryLast() {
        val retryPrompt = lastFailedPrompt ?: return
        val retryImage = lastFailedImagePath
        val retryRev = lastFailedRevisionTarget
        _messages.update { list ->
            list.dropLastWhile { it.isError || (it.role == ChatRole.USER && it.text == retryPrompt) }
        }
        lastFailedPrompt = null
        lastFailedImagePath = null
        lastFailedRevisionTarget = null
        sendInternal(prompt = retryPrompt, imagePath = retryImage, revTarget = retryRev)
    }

    fun resetChat() {
        startNewSession()
    }

    fun startNewSession() {
        activeJob?.cancel()
        activeJob = null
        lastFailedPrompt = null
        lastFailedImagePath = null
        lastFailedRevisionTarget = null
        _revisionTarget.value = null
        clearPendingAttachment(deleteFile = true)
        _activeSessionId.value = newSessionId()
        _messages.value = emptyList()
        _uiState.value = DirectorUiState.Idle
    }

    fun selectSession(sessionId: String) {
        val target = _sessions.value.firstOrNull { it.id == sessionId } ?: return
        activeJob?.cancel()
        activeJob = null
        lastFailedPrompt = null
        lastFailedImagePath = null
        lastFailedRevisionTarget = null
        _revisionTarget.value = null
        clearPendingAttachment(deleteFile = true)
        _activeSessionId.value = target.id
        _messages.value = target.messages
        _uiState.value = DirectorUiState.Idle
    }

    fun deleteSession(sessionId: String) {
        val updated = AiChatHistoryStore.deleteSession(getApplication(), sessionId)
        _sessions.value = updated
        if (_activeSessionId.value == sessionId) {
            if (updated.isNotEmpty()) {
                val next = updated.first()
                _activeSessionId.value = next.id
                _messages.value = next.messages
            } else {
                startNewSession()
            }
        }
    }

    fun applyBlueprint(
        blueprint: ParsedDirectorBlueprint,
        replaceExistingId: String? = null,
        onSuccess: (charId: String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (_applyingBlueprintId.value != null) return
        _applyingBlueprintId.value = blueprint.id
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    SceneBlueprintBuilder.buildDraftCharacterSpec(
                        context = getApplication(),
                        blueprint = blueprint,
                        targetSpecId = replaceExistingId,
                        lockerProfiles = _lockerProfiles.value,
                    )
                }
                onSuccess(saved.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to materialize blueprint", e)
                onError(e.localizedMessage ?: "Gagal membuat draft animasi.")
            } finally {
                _applyingBlueprintId.value = null
            }
        }
    }

    fun applyStoryboard(
        blueprint: ParsedDirectorBlueprint,
        onSuccess: (projectPath: String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (_applyingBlueprintId.value != null) return
        _applyingBlueprintId.value = blueprint.id
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SceneBlueprintBuilder.buildStoryboardVideoProject(
                        context = getApplication(),
                        blueprint = blueprint,
                        lockerProfiles = _lockerProfiles.value,
                    )
                }
                onSuccess(result.projectPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to build storyboard project", e)
                onError(e.localizedMessage ?: "Gagal menyusun proyek storyboard video.")
            } finally {
                _applyingBlueprintId.value = null
            }
        }
    }

    private fun markMessageFailed(
        assistantMsgId: String,
        prompt: String,
        imagePath: String?,
        revTarget: CharacterSpec?,
        errorText: String,
        missingKey: Boolean = false,
    ) {
        lastFailedPrompt = prompt
        lastFailedImagePath = imagePath
        lastFailedRevisionTarget = revTarget
        _messages.update { list ->
            list.map { msg ->
                if (msg.id == assistantMsgId) {
                    msg.copy(text = errorText, isStreaming = false, isError = true, missingKey = missingKey)
                } else {
                    msg
                }
            }
        }
        _uiState.value = DirectorUiState.Error(errorText)
        persistCurrentSession()
    }

    private fun persistCurrentSession() {
        val currentMsgs = _messages.value.filter { !it.isStreaming }
        if (currentMsgs.isEmpty()) return
        val firstUserText = currentMsgs.firstOrNull { it.role == ChatRole.USER }?.text.orEmpty().trim()
        val title = when {
            firstUserText.isNotBlank() -> firstUserText.replace('\n', ' ').take(38)
            else -> "Gambar Referensi"
        }
        val session = AiChatSession(
            id = _activeSessionId.value,
            title = title,
            updatedAtMs = System.currentTimeMillis(),
            messages = currentMsgs,
        )
        _sessions.value = AiChatHistoryStore.upsertSession(getApplication(), session)
    }

    private fun buildChatHistory(existing: List<AiChatMessage>, maxTurns: Int): List<GeminiTurn> {
        return existing
            .filter { !it.isStreaming && !it.isError && (it.text.isNotBlank() || it.imagePath != null) }
            .takeLast(maxTurns)
            .map { msg ->
                val role = if (msg.role == ChatRole.USER) "user" else "model"
                GeminiTurn(role = role, text = msg.text, imagePath = msg.imagePath)
            }
    }

    private fun newSessionId(): String = "sess-${UUID.randomUUID().toString().take(8)}"
}
