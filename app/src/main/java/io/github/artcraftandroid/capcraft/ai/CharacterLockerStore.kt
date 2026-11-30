package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import io.github.artcraftandroid.capcraft.core.CharacterAppearance
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class LockerCharacterProfile(
    val id: String = "lock-${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val appearance: CharacterAppearance,
    val sourceCharId: String? = null,
    val notes: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Local persistent locker of consistent character profiles (`filesDir/character_locker.json`)
 * that can be pinned into AI Director context and referenced via `"characterRef"`.
 */
object CharacterLockerStore {
    private const val FILE_NAME = "character_locker.json"
    private const val MAX_PROFILES = 32

    private fun storeFile(context: Context): File = File(context.filesDir, FILE_NAME)

    fun loadAll(context: Context): List<LockerCharacterProfile> {
        val f = storeFile(context)
        if (!f.exists()) return emptyList()
        val raw = runCatching { f.readText() }.getOrNull() ?: return emptyList()
        return parseProfilesJson(raw)
    }

    fun upsert(context: Context, profile: LockerCharacterProfile): List<LockerCharacterProfile> {
        val existing = loadAll(context).toMutableList()
        val idx = existing.indexOfFirst { it.id == profile.id }
        val clean = profile.copy(
            name = profile.name.trim().ifBlank { "Karakter" }.take(32),
            notes = profile.notes.trim().take(120),
            updatedAtMs = System.currentTimeMillis(),
        )
        if (idx >= 0) existing[idx] = clean else existing.add(0, clean)
        val trimmed = existing.take(MAX_PROFILES)
        runCatching { storeFile(context).writeText(serializeProfilesJson(trimmed)) }
        return trimmed
    }

    fun delete(context: Context, profileId: String): List<LockerCharacterProfile> {
        val updated = loadAll(context).filterNot { it.id == profileId }
        runCatching { storeFile(context).writeText(serializeProfilesJson(updated)) }
        return updated
    }

    fun createFromCharacterSpec(
        spec: CharacterSpec,
        notes: String = "",
    ): LockerCharacterProfile {
        val app = if (spec.appearance.archetype == "custom" && !spec.hasCustomPartArt()) {
            spec.appearance.copy(archetype = "hero", faceOverlayMode = "auto")
        } else {
            spec.appearance
        }
        return LockerCharacterProfile(
            name = spec.name.ifBlank { "Karakter" }.take(32),
            appearance = app,
            sourceCharId = spec.id.takeIf { spec.hasCustomPartArt() },
            notes = notes.ifBlank {
                if (spec.hasCustomPartArt()) "Menggunakan gambar part kustom studio" else "Tampilan ${app.archetype}"
            },
        )
    }

    fun findMatch(
        profiles: List<LockerCharacterProfile>,
        ref: String,
    ): LockerCharacterProfile? {
        val key = ref.trim()
        if (key.isEmpty()) return null
        return profiles.firstOrNull { it.id.equals(key, ignoreCase = true) }
            ?: profiles.firstOrNull { it.name.equals(key, ignoreCase = true) }
            ?: profiles.firstOrNull { it.name.contains(key, ignoreCase = true) || key.contains(it.name, ignoreCase = true) }
    }

    fun buildContextPrompt(profiles: List<LockerCharacterProfile>): String {
        if (profiles.isEmpty()) return ""
        val arr = JSONArray()
        profiles.take(6).forEach { p ->
            arr.put(
                JSONObject()
                    .put("characterRef", p.name)
                    .put("id", p.id)
                    .put("appearance", p.appearance.toJson())
                    .apply { if (p.notes.isNotBlank()) put("notes", p.notes) },
            )
        }
        return buildString {
            appendLine("=== CHARACTER LOCKER AKTIF (JAGA KONSISTENSI VISUAL) ===")
            appendLine("User menyematkan profil karakter di bawah ini. Saat membuat Rig 2D atau Storyboard multi-scene:")
            appendLine("- Sertakan field \"characterRef\": \"<nama characterRef>\" pada tiap scene / rig yang memakai karakter tersebut.")
            appendLine("- Pertahankan warna baju, rambut, kulit, dan archetype persis seperti profil di bawah (boleh ubah \"expression\" per scene):")
            append(arr.toString(2))
        }
    }

    fun serializeProfilesJson(list: List<LockerCharacterProfile>): String {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("appearance", p.appearance.toJson())
                    .put("sourceCharId", p.sourceCharId ?: "")
                    .put("notes", p.notes)
                    .put("updatedAtMs", p.updatedAtMs),
            )
        }
        return arr.toString()
    }

    fun parseProfilesJson(raw: String): List<LockerCharacterProfile> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            LockerCharacterProfile(
                id = id,
                name = name,
                appearance = CharacterAppearance.fromJson(o.optJSONObject("appearance")),
                sourceCharId = o.optString("sourceCharId").trim().ifBlank { null },
                notes = o.optString("notes", ""),
                updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
            )
        }
    }
}
