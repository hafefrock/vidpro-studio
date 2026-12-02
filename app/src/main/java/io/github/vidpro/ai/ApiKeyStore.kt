package io.github.vidpro.ai

import android.content.Context
import io.github.vidpro.BuildConfig
import org.json.JSONArray
import org.json.JSONObject

data class AiModelOption(
    val id: String,
    val label: String,
    val description: String,
    val isBuiltIn: Boolean = false,
)

enum class AiAgentMode(
    val id: String,
    val label: String,
    val shortBadge: String,
    val description: String,
) {
    DIRECTOR(
        id = "director",
        label = "AI Director",
        shortBadge = "Standar",
        description = "Asisten chat & pembuat blueprint animasi Vidpro",
    ),
    ANTIGRAVITY(
        id = "antigravity",
        label = "Agent Antigravity",
        shortBadge = "Antigravity",
        description = "Agen otonom multi-studio: susun rencana, storyboard video, karakter, & kode HTML5 game",
    );

    companion object {
        fun fromId(raw: String?): AiAgentMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: DIRECTOR
    }
}

object ApiKeyStore {
    private const val PREFS_NAME = "capcraft_ai_prefs"
    private const val KEY_GEMINI_API_KEY = "gemini_api_key"
    private const val KEY_SELECTED_MODEL = "selected_model_id"
    private const val KEY_SELECTED_AGENT_MODE = "selected_agent_mode"
    private const val KEY_CUSTOM_MODELS = "custom_models_json"
    private const val KEY_TOKEN_SAVER = "ai_token_saver_enabled"
    private const val KEY_CUSTOM_INSTRUCTION = "ai_custom_instruction"

    const val DEFAULT_MODEL_ID = "gemini-3.5-flash-lite"

    val BUILTIN_MODELS: List<AiModelOption> = listOf(
        AiModelOption(
            id = DEFAULT_MODEL_ID,
            label = "Gemini 3.5 Flash-Lite",
            description = "Default • Super cepat & hemat",
            isBuiltIn = true,
        ),
        AiModelOption(
            id = "gemini-3.8-flash",
            label = "Gemini 3.8 Flash",
            description = "Generasi 3.x serbaguna",
            isBuiltIn = true,
        ),
    )

    fun isRemovedModelId(rawId: String): Boolean {
        val id = sanitizeModelId(rawId).lowercase()
        return id == "gemini-2.5-flash" ||
            id == "gemini-2.5-pro" ||
            id.startsWith("gemini-2.5-")
    }

    fun getSavedUserApiKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty().trim()
    }

    fun getApiKey(context: Context): String {
        val userKey = getSavedUserApiKey(context)
        if (GeminiRestClient.isApiKeyConfigured(userKey)) return userKey
        val buildKey = BuildConfig.GEMINI_API_KEY.trim()
        return if (GeminiRestClient.isApiKeyConfigured(buildKey)) buildKey else ""
    }

    fun hasApiKey(context: Context): Boolean =
        GeminiRestClient.isApiKeyConfigured(getApiKey(context))

    fun saveApiKey(context: Context, rawKey: String) {
        val cleaned = rawKey.trim()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            if (cleaned.isEmpty()) {
                remove(KEY_GEMINI_API_KEY)
            } else {
                putString(KEY_GEMINI_API_KEY, cleaned)
            }
        }.apply()
    }

    fun clearApiKey(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_GEMINI_API_KEY).apply()
    }

    fun getSelectedModelId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_SELECTED_MODEL, DEFAULT_MODEL_ID)?.trim().orEmpty()
        if (saved.isEmpty() || isRemovedModelId(saved)) {
            if (isRemovedModelId(saved)) {
                prefs.edit().putString(KEY_SELECTED_MODEL, DEFAULT_MODEL_ID).apply()
            }
            return DEFAULT_MODEL_ID
        }
        return saved
    }

    fun saveSelectedModelId(context: Context, modelId: String) {
        val cleaned = sanitizeModelId(modelId)
            .takeIf { it.isNotBlank() && !isRemovedModelId(it) }
            ?: DEFAULT_MODEL_ID
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_MODEL, cleaned).apply()
    }

    fun getSelectedAgentMode(context: Context): AiAgentMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AiAgentMode.fromId(prefs.getString(KEY_SELECTED_AGENT_MODE, AiAgentMode.DIRECTOR.id))
    }

    fun saveSelectedAgentMode(context: Context, mode: AiAgentMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTED_AGENT_MODE, mode.id)
            .apply()
    }

    fun isTokenSaverEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_TOKEN_SAVER, false)

    fun setTokenSaverEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TOKEN_SAVER, enabled)
            .apply()
    }

    fun getCustomInstruction(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_INSTRUCTION, "")
            .orEmpty()
            .trim()

    fun saveCustomInstruction(context: Context, rawText: String) {
        val cleaned = rawText.trim().take(500)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .apply {
                if (cleaned.isEmpty()) remove(KEY_CUSTOM_INSTRUCTION) else putString(KEY_CUSTOM_INSTRUCTION, cleaned)
            }
            .apply()
    }

    fun getCustomModels(context: Context): List<AiModelOption> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CUSTOM_MODELS, "").orEmpty()
        return parseCustomModelsJson(raw)
    }

    fun getAllModels(context: Context): List<AiModelOption> =
        BUILTIN_MODELS + getCustomModels(context)

    fun getSelectedModelLabel(context: Context): String {
        val id = getSelectedModelId(context)
        return getAllModels(context).firstOrNull { it.id == id }?.label ?: id
    }

    fun getSelectedSummaryLabel(context: Context): String {
        val modelLabel = getSelectedModelLabel(context)
        val agent = getSelectedAgentMode(context)
        return if (agent == AiAgentMode.ANTIGRAVITY) {
            "${agent.label} • $modelLabel"
        } else {
            modelLabel
        }
    }

    fun addCustomModel(
        context: Context,
        rawId: String,
        rawLabel: String = "",
        rawDescription: String = "Model kustom",
    ): Boolean {
        val id = sanitizeModelId(rawId)
        if (id.isBlank() || isRemovedModelId(id)) return false
        if (BUILTIN_MODELS.any { it.id == id }) {
            saveSelectedModelId(context, id)
            return true
        }
        val current = getCustomModels(context).toMutableList()
        if (current.none { it.id == id }) {
            val label = rawLabel.trim().ifBlank { id }
            val desc = rawDescription.trim().ifBlank { "Model kustom" }
            current.add(AiModelOption(id = id, label = label, description = desc, isBuiltIn = false))
            saveCustomModelsList(context, current)
        }
        saveSelectedModelId(context, id)
        return true
    }

    fun removeCustomModel(context: Context, modelId: String) {
        val current = getCustomModels(context).filterNot { it.id == modelId }
        saveCustomModelsList(context, current)
        if (getSelectedModelId(context) == modelId) {
            saveSelectedModelId(context, DEFAULT_MODEL_ID)
        }
    }

    private fun saveCustomModelsList(context: Context, list: List<AiModelOption>) {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("label", m.label)
                    .put("description", m.description),
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_MODELS, arr.toString())
            .apply()
    }

    fun sanitizeModelId(raw: String): String =
        raw.trim().removePrefix("models/").replace(Regex("[^a-zA-Z0-9._-]"), "")

    fun parseCustomModelsJson(raw: String): List<AiModelOption> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = sanitizeModelId(o.optString("id"))
            if (id.isBlank() || isRemovedModelId(id)) return@mapNotNull null
            AiModelOption(
                id = id,
                label = o.optString("label").ifBlank { id },
                description = o.optString("description").ifBlank { "Model kustom" },
                isBuiltIn = false,
            )
        }
    }

    fun maskedPreview(rawKey: String): String {
        val key = rawKey.trim()
        if (!GeminiRestClient.isApiKeyConfigured(key)) return "Belum diisi"
        if (key.length <= 10) return "Terpasang"
        return "${key.take(4)}••••${key.takeLast(4)}"
    }
}
