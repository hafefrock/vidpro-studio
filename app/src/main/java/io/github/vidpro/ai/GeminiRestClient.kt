package io.github.vidpro.ai

import android.util.Base64
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class GeminiTurn(
    val role: String, // "user" | "model"
    val text: String,
    val imagePath: String? = null,
)

/**
 * Lightweight Gemini Developer REST SSE client supporting dynamic model IDs,
 * model discovery, multimodal image attachments, and API key connection testing.
 */
object GeminiRestClient {
    private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val PLACEHOLDER_KEY = "YOUR_GEMINI_API_KEY"

    fun isApiKeyConfigured(apiKey: String): Boolean {
        val trimmed = apiKey.trim()
        return trimmed.isNotEmpty() && trimmed != PLACEHOLDER_KEY
    }

    fun modelsListUrl(): String = "$BASE_URL?pageSize=100"

    fun streamUrl(modelId: String): String {
        val safeModel = ApiKeyStore.sanitizeModelId(modelId).ifBlank { ApiKeyStore.DEFAULT_MODEL_ID }
        return "$BASE_URL/$safeModel:streamGenerateContent?alt=sse"
    }

    fun generateUrl(modelId: String): String {
        val safeModel = ApiKeyStore.sanitizeModelId(modelId).ifBlank { ApiKeyStore.DEFAULT_MODEL_ID }
        return "$BASE_URL/$safeModel:generateContent"
    }

    fun parseModelsListResponse(rawJson: String): List<AiModelOption> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("models") ?: return emptyList()
        val out = mutableListOf<AiModelOption>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val methods = o.optJSONArray("supportedGenerationMethods") ?: continue
            var supportsGenerate = false
            for (m in 0 until methods.length()) {
                if (methods.optString(m) == "generateContent") {
                    supportsGenerate = true
                    break
                }
            }
            if (!supportsGenerate) continue
            val id = ApiKeyStore.sanitizeModelId(o.optString("name"))
            if (id.isBlank() || !id.contains("gemini", ignoreCase = true)) continue
            if (ApiKeyStore.isRemovedModelId(id)) continue
            if (id.contains("embedding", ignoreCase = true) || id.contains("aqa", ignoreCase = true)) continue
            val displayName = o.optString("displayName").trim().ifBlank { id }
            val desc = o.optString("description").trim().take(72).ifBlank { "Model Gemini dari API" }
            out.add(
                AiModelOption(
                    id = id,
                    label = displayName,
                    description = desc,
                    isBuiltIn = false,
                ),
            )
        }
        return out.distinctBy { it.id }.sortedByDescending { it.id }
    }

    suspend fun fetchAvailableModels(apiKey: String): Result<List<AiModelOption>> = withContext(Dispatchers.IO) {
        runCatching {
            require(isApiKeyConfigured(apiKey)) { "Api key masih kosong." }
            val conn = (URL(modelsListUrl()).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 20_000
                doInput = true
                setRequestProperty("x-goog-api-key", apiKey.trim())
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    val errText = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    throw IllegalStateException(extractErrorMessage(errText, code))
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseModelsListResponse(body)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun buildPartsArray(text: String, imagePath: String?): JSONArray {
        val parts = JSONArray()
        if (!imagePath.isNullOrBlank()) {
            val file = File(imagePath)
            if (file.exists() && file.length() in 1L..(18L * 1024L * 1024L)) {
                val bytes = runCatching { file.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    parts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/jpeg")
                                .put("data", b64),
                        ),
                    )
                }
            }
        }
        if (text.isNotBlank()) {
            parts.put(JSONObject().put("text", text))
        }
        return parts
    }

    fun buildRequestJson(
        systemInstruction: String,
        history: List<GeminiTurn>,
        userPrompt: String,
        userImagePath: String? = null,
    ): JSONObject {
        val contents = JSONArray()
        history.forEach { turn ->
            val parts = buildPartsArray(turn.text, turn.imagePath)
            if (parts.length() > 0) {
                contents.put(
                    JSONObject()
                        .put("role", turn.role)
                        .put("parts", parts),
                )
            }
        }
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", buildPartsArray(userPrompt, userImagePath)),
        )
        return JSONObject()
            .put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))),
            )
            .put("contents", contents)
    }

    fun extractTextFromSsePayload(jsonLine: String): String {
        val payload = jsonLine.trim()
        if (payload.isEmpty() || payload == "[DONE]") return ""
        val root = runCatching { JSONObject(payload) }.getOrNull() ?: return ""
        val candidates = root.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val content = candidates.optJSONObject(0)?.optJSONObject("content") ?: return ""
        val parts = content.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val t = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (t.isNotEmpty()) sb.append(t)
        }
        return sb.toString()
    }

    fun extractErrorMessage(errorBody: String, statusCode: Int): String {
        val parsed = runCatching {
            JSONObject(errorBody).optJSONObject("error")?.optString("message")
        }.getOrNull()
        return if (!parsed.isNullOrBlank()) {
            "Gemini API ($statusCode): $parsed"
        } else {
            "Gemini API gagal merespons (HTTP $statusCode)."
        }
    }

    suspend fun testConnection(apiKey: String, modelId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(isApiKeyConfigured(apiKey)) { "Api key masih kosong." }
            val safeModel = ApiKeyStore.sanitizeModelId(modelId).ifBlank { ApiKeyStore.DEFAULT_MODEL_ID }
            val conn = (URL(generateUrl(safeModel)).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 20_000
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("x-goog-api-key", apiKey.trim())
            }
            try {
                val payload = JSONObject()
                    .put(
                        "contents",
                        JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("parts", JSONArray().put(JSONObject().put("text", "Balas singkat: OK"))),
                        ),
                    )
                    .put(
                        "generationConfig",
                        JSONObject().put("maxOutputTokens", 12),
                    )
                    .toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload)
                    writer.flush()
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val errText = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    throw IllegalStateException(extractErrorMessage(errText, code))
                }
                "Terhubung ke $safeModel"
            } finally {
                conn.disconnect()
            }
        }
    }

    fun streamChat(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        history: List<GeminiTurn>,
        userPrompt: String,
        userImagePath: String? = null,
    ): Flow<String> = flow {
        val url = URL(streamUrl(modelId))
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 55_000
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("x-goog-api-key", apiKey.trim())
        }
        try {
            val body = buildRequestJson(systemInstruction, history, userPrompt, userImagePath).toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body)
                writer.flush()
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errText = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException(extractErrorMessage(errText, code))
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                val dataBuffer = StringBuilder()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("data:") -> {
                            dataBuffer.append(line.removePrefix("data:").trimStart())
                        }
                        line.isBlank() && dataBuffer.isNotEmpty() -> {
                            val chunkText = extractTextFromSsePayload(dataBuffer.toString())
                            dataBuffer.setLength(0)
                            if (chunkText.isNotEmpty()) emit(chunkText)
                        }
                    }
                }
                if (dataBuffer.isNotEmpty()) {
                    val chunkText = extractTextFromSsePayload(dataBuffer.toString())
                    if (chunkText.isNotEmpty()) emit(chunkText)
                }
            }
        } finally {
            conn.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun generateText(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        userPrompt: String,
        maxOutputTokens: Int = 8192,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(isApiKeyConfigured(apiKey)) { "API key Gemini belum diisi." }
            val safeModel = ApiKeyStore.sanitizeModelId(modelId).ifBlank { ApiKeyStore.DEFAULT_MODEL_ID }
            val conn = (URL(generateUrl(safeModel)).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 90_000
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("x-goog-api-key", apiKey.trim())
            }
            try {
                val bodyJson = buildRequestJson(systemInstruction, emptyList(), userPrompt, null)
                    .put(
                        "generationConfig",
                        JSONObject()
                            .put("temperature", 0.2)
                            .put("maxOutputTokens", maxOutputTokens),
                    )
                    .toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(bodyJson)
                    writer.flush()
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val errText = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    throw IllegalStateException(extractErrorMessage(errText, code))
                }
                val respRaw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val text = extractTextFromSsePayload(respRaw)
                if (text.isBlank()) throw IllegalStateException("AI tidak mengembalikan hasil.")
                text
            } finally {
                conn.disconnect()
            }
        }
    }
}
