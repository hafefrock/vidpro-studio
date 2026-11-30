package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

data class AiChatSession(
    val id: String = "sess-${UUID.randomUUID().toString().take(8)}",
    val title: String = "Sesi Baru",
    val updatedAtMs: Long = System.currentTimeMillis(),
    val messages: List<AiChatMessage> = emptyList(),
)

/**
 * Local JSON persistence for multi-session AI Director chats and compressed reference images.
 */
object AiChatHistoryStore {
    private const val SESSIONS_FILE = "ai_director_sessions.json"
    private const val ATTACHMENTS_DIR = "ai_director_attachments"
    private const val MAX_SESSIONS = 25

    private fun sessionsFile(context: Context): File = File(context.filesDir, SESSIONS_FILE)

    private fun attachmentsDir(context: Context): File =
        File(context.filesDir, ATTACHMENTS_DIR).apply { mkdirs() }

    fun loadSessions(context: Context): List<AiChatSession> {
        val f = sessionsFile(context)
        if (!f.exists()) return emptyList()
        val raw = runCatching { f.readText() }.getOrNull().orEmpty()
        return parseSessionsJson(raw)
    }

    fun upsertSession(context: Context, session: AiChatSession): List<AiChatSession> {
        val current = loadSessions(context).toMutableList()
        val idx = current.indexOfFirst { it.id == session.id }
        if (idx >= 0) {
            current[idx] = session
        } else {
            current.add(0, session)
        }
        val sorted = current
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_SESSIONS)
        writeSessions(context, sorted)
        return sorted
    }

    fun deleteSession(context: Context, sessionId: String): List<AiChatSession> {
        val current = loadSessions(context)
        val removed = current.firstOrNull { it.id == sessionId }
        removed?.messages?.forEach { msg ->
            msg.imagePath?.let { path -> runCatching { File(path).delete() } }
        }
        val remaining = current.filterNot { it.id == sessionId }
        writeSessions(context, remaining)
        return remaining
    }

    fun saveAttachmentImage(context: Context, uri: Uri): String? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1024) sample *= 2

            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(
                    it,
                    null,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            } ?: return null

            val scale = if (max(decoded.width, decoded.height) > 1024) {
                1024f / max(decoded.width, decoded.height).toFloat()
            } else {
                1f
            }
            val finalBmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).roundToInt().coerceAtLeast(1),
                    (decoded.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                ).also {
                    if (it !== decoded && !decoded.isRecycled) decoded.recycle()
                }
            } else {
                decoded
            }

            val outFile = File(attachmentsDir(context), "img-${UUID.randomUUID().toString().take(8)}.jpg")
            FileOutputStream(outFile).use { fos ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 84, fos)
            }
            if (!finalBmp.isRecycled) finalBmp.recycle()
            outFile.absolutePath
        }.getOrNull()
    }

    fun parseSessionsJson(raw: String): List<AiChatSession> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { return@mapNotNull null }
            val title = o.optString("title", "Sesi Chat")
            val updated = o.optLong("updatedAtMs", System.currentTimeMillis())
            val msgArr = o.optJSONArray("messages") ?: JSONArray()
            val msgs = (0 until msgArr.length()).mapNotNull { m ->
                val mo = msgArr.optJSONObject(m) ?: return@mapNotNull null
                val role = if (mo.optString("role") == "USER") ChatRole.USER else ChatRole.DIRECTOR
                val text = mo.optString("text", "")
                val img = mo.optString("imagePath").ifBlank { null }
                val isErr = mo.optBoolean("isError", false)
                val missingKey = mo.optBoolean("missingKey", false)
                val revId = mo.optString("revisionTargetId").ifBlank { null }
                val revName = mo.optString("revisionTargetName").ifBlank { null }
                if (text.isBlank() && img == null) return@mapNotNull null
                AiChatMessage(
                    id = mo.optString("id").ifBlank { UUID.randomUUID().toString() },
                    role = role,
                    text = text,
                    isStreaming = false,
                    isError = isErr,
                    missingKey = missingKey,
                    imagePath = img,
                    revisionTargetId = revId,
                    revisionTargetName = revName,
                )
            }
            AiChatSession(id = id, title = title, updatedAtMs = updated, messages = msgs)
        }
    }

    fun serializeSessionsJson(sessions: List<AiChatSession>): String {
        val arr = JSONArray()
        sessions.forEach { s ->
            val msgsArr = JSONArray()
            s.messages.filter { !it.isStreaming }.forEach { m ->
                msgsArr.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("role", m.role.name)
                        .put("text", m.text)
                        .put("isError", m.isError)
                        .put("missingKey", m.missingKey)
                        .apply {
                            m.imagePath?.let { put("imagePath", it) }
                            m.revisionTargetId?.let { put("revisionTargetId", it) }
                            m.revisionTargetName?.let { put("revisionTargetName", it) }
                        },
                )
            }
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("updatedAtMs", s.updatedAtMs)
                    .put("messages", msgsArr),
            )
        }
        return arr.toString()
    }

    private fun writeSessions(context: Context, sessions: List<AiChatSession>) {
        runCatching {
            sessionsFile(context).writeText(serializeSessionsJson(sessions))
        }
    }
}
