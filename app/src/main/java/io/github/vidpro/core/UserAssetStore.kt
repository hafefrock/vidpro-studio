package io.github.vidpro.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableIntStateOf
import io.github.vidpro.engine.Media
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

enum class AssetKind(val id: String, val label: String) {
    CHARACTER_ANIM("character_anim", "Karakter & Animasi"),
    IMAGE_STICKER("image_sticker", "Stiker & Gambar"),
    AUDIO_SFX("audio_sfx", "Audio & SFX"),
    VIDEO_BG("video_bg", "Video & BG");

    companion object {
        fun fromId(id: String): AssetKind =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: IMAGE_STICKER
    }
}

enum class BgRemovalMode(val id: String, val label: String) {
    NONE("none", "Asli"),
    AUTO_CORNER("auto_corner", "Hapus Latar Auto"),
    WHITE_BG("white_bg", "Hapus Putih"),
    BLACK_BG("black_bg", "Hapus Hitam"),
    CHROMA_GREEN("chroma_green", "Green Screen");

    companion object {
        fun fromId(id: String): BgRemovalMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: NONE
    }
}

enum class CropRatioOption(val id: String, val label: String, val aspect: Float?) {
    ORIGINAL("original", "Asli", null),
    SQUARE("1:1", "1:1", 1f),
    PORTRAIT("9:16", "9:16", 9f / 16f),
    LANDSCAPE("16:9", "16:9", 16f / 9f);

    companion object {
        fun fromId(id: String): CropRatioOption =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ORIGINAL
    }
}

data class UserAssetItem(
    val id: String = "ast-${UUID.randomUUID().toString().take(8)}",
    val title: String,
    val kind: AssetKind,
    val filePath: String = "",
    val characterId: String? = null,
    val folder: String = UserAssetStore.DEFAULT_FOLDER,
    val favorite: Boolean = false,
    val sourceLabel: String = "Upload Sendiri",
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis(),
)

/**
 * Unified local Asset Vault (`filesDir/user_assets/`) storing user uploads, studio creations,
 * AI Director dubbing/SFX, exported clips, folders, favorites, and `.zip` asset packs.
 */
object UserAssetStore {
    const val DEFAULT_FOLDER = "Umum"
    const val FOLDER_STUDIO = "Studio Animasi"
    const val FOLDER_EXPORTS = "Hasil Ekspor"
    const val FOLDER_AI = "AI Director"
    const val FOLDER_CODE_STUDIO = "Code Studio"
    const val FOLDER_GAMEPLAY = "Gameplay"

    private const val VAULT_DIR = "user_assets"
    private const val FILES_SUBDIR = "files"
    private const val INDEX_FILE = "index.json"
    private const val FOLDERS_FILE = "folders.json"
    private const val DISMISSED_CHARS_FILE = "dismissed_chars.json"
    private const val MAX_ITEMS = 400

    val version = mutableIntStateOf(0)

    fun vaultDir(context: Context): File = File(context.applicationContext.filesDir, VAULT_DIR).apply { mkdirs() }
    fun filesDir(context: Context): File = File(vaultDir(context), FILES_SUBDIR).apply { mkdirs() }
    private fun indexFile(context: Context): File = File(vaultDir(context), INDEX_FILE)
    private fun foldersFile(context: Context): File = File(vaultDir(context), FOLDERS_FILE)
    private fun dismissedFile(context: Context): File = File(vaultDir(context), DISMISSED_CHARS_FILE)

    @Synchronized
    fun loadAll(context: Context): List<UserAssetItem> {
        val f = indexFile(context)
        if (!f.exists()) return emptyList()
        val raw = runCatching { f.readText() }.getOrNull() ?: return emptyList()
        return parseIndexJson(raw).filter { item ->
            when {
                item.characterId != null -> true
                item.filePath.isNotBlank() -> File(item.filePath).exists()
                else -> false
            }
        }
    }

    @Synchronized
    private fun saveAll(context: Context, list: List<UserAssetItem>) {
        val trimmed = list.take(MAX_ITEMS)
        runCatching { indexFile(context).writeText(serializeIndexJson(trimmed)) }
        version.intValue++
    }

    @Synchronized
    fun loadFolders(context: Context): List<String> {
        val builtIn = listOf(DEFAULT_FOLDER, FOLDER_STUDIO, FOLDER_EXPORTS, FOLDER_AI, FOLDER_CODE_STUDIO, FOLDER_GAMEPLAY)
        val saved = runCatching {
            val f = foldersFile(context)
            if (f.exists()) parseFoldersJson(f.readText()) else emptyList()
        }.getOrDefault(emptyList())
        val fromItems = loadAll(context).map { it.folder.trim() }.filter { it.isNotEmpty() }
        return (builtIn + saved + fromItems).distinct()
    }

    @Synchronized
    fun createFolder(context: Context, name: String): List<String> {
        val clean = name.trim().take(28)
        if (clean.isEmpty()) return loadFolders(context)
        val existing = runCatching {
            val f = foldersFile(context)
            if (f.exists()) parseFoldersJson(f.readText()) else emptyList()
        }.getOrDefault(emptyList())
        val updated = (existing + clean).distinct()
        runCatching { foldersFile(context).writeText(serializeFoldersJson(updated)) }
        version.intValue++
        return loadFolders(context)
    }

    @Synchronized
    fun deleteFolder(context: Context, name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || clean == DEFAULT_FOLDER) return
        val items = loadAll(context).map {
            if (it.folder.equals(clean, ignoreCase = true)) it.copy(folder = DEFAULT_FOLDER) else it
        }
        saveAll(context, items)
        val saved = runCatching {
            val f = foldersFile(context)
            if (f.exists()) parseFoldersJson(f.readText()) else emptyList()
        }.getOrDefault(emptyList()).filterNot { it.equals(clean, ignoreCase = true) }
        runCatching { foldersFile(context).writeText(serializeFoldersJson(saved)) }
        version.intValue++
    }

    private fun loadDismissedChars(context: Context): Set<String> {
        val f = dismissedFile(context)
        if (!f.exists()) return emptySet()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
        }.getOrDefault(emptySet())
    }

    private fun saveDismissedChars(context: Context, set: Set<String>) {
        runCatching {
            val arr = JSONArray()
            set.forEach { arr.put(it) }
            dismissedFile(context).writeText(arr.toString())
        }
    }

    /**
     * Pulls all characters & frame animations created in Character Studio / AI Director
     * into the Asset Vault automatically without overwriting user renames/favorites/folders.
     */
    @Synchronized
    fun syncStudioCharacters(context: Context): List<UserAssetItem> {
        val specs = runCatching { CharacterStore.loadAll(context) }.getOrDefault(emptyList())
        val dismissed = loadDismissedChars(context)
        val current = loadAll(context).toMutableList()
        var changed = false

        val specById = specs.associateBy { it.id }
        // Remove character entries whose underlying CharacterSpec was deleted in Studio
        val iter = current.iterator()
        while (iter.hasNext()) {
            val item = iter.next()
            if (item.characterId != null && item.characterId !in specById) {
                iter.remove()
                changed = true
            }
        }

        val knownCharIds = current.mapNotNull { it.characterId }.toSet()
        specs.forEach { spec ->
            if (spec.id !in knownCharIds && spec.id !in dismissed) {
                val fa = spec.frameAnim
                val dims = if (fa != null) fa.canvasW to fa.canvasH else 512 to 512
                val durMs = if (fa != null) (fa.totalDurationSec() * 1000f).toLong() else (spec.loopDurationSec * 1000f).toLong()
                current.add(
                    0,
                    UserAssetItem(
                        title = spec.name.ifBlank { "Karakter" },
                        kind = AssetKind.CHARACTER_ANIM,
                        characterId = spec.id,
                        folder = FOLDER_STUDIO,
                        sourceLabel = if (spec.mode == "frame_anim") "Studio Animasi" else "Character Rig",
                        durationMs = durMs,
                        width = dims.first,
                        height = dims.second,
                    ),
                )
                changed = true
            }
        }

        if (changed) saveAll(context, current)
        return current
    }

    @Synchronized
    fun registerCharacterAsset(
        context: Context,
        spec: CharacterSpec,
        folder: String = FOLDER_STUDIO,
        sourceLabel: String = "Studio Animasi",
    ): UserAssetItem {
        val dismissed = loadDismissedChars(context)
        if (spec.id in dismissed) {
            saveDismissedChars(context, dismissed - spec.id)
        }
        val list = loadAll(context).toMutableList()
        val idx = list.indexOfFirst { it.characterId == spec.id }
        val fa = spec.frameAnim
        val dims = if (fa != null) fa.canvasW to fa.canvasH else 512 to 512
        val durMs = if (fa != null) (fa.totalDurationSec() * 1000f).toLong() else (spec.loopDurationSec * 1000f).toLong()
        val entry = if (idx >= 0) {
            list[idx].copy(
                title = spec.name.ifBlank { list[idx].title },
                durationMs = durMs,
                width = dims.first,
                height = dims.second,
            ).also { list[idx] = it }
        } else {
            UserAssetItem(
                title = spec.name.ifBlank { "Karakter" },
                kind = AssetKind.CHARACTER_ANIM,
                characterId = spec.id,
                folder = folder.ifBlank { DEFAULT_FOLDER },
                sourceLabel = sourceLabel,
                durationMs = durMs,
                width = dims.first,
                height = dims.second,
            ).also { list.add(0, it) }
        }
        saveAll(context, list)
        return entry
    }

    @Synchronized
    fun saveGeneratedFile(
        context: Context,
        srcFile: File,
        kind: AssetKind,
        title: String,
        folder: String = FOLDER_EXPORTS,
        sourceLabel: String = "Vidpro studio",
    ): UserAssetItem? {
        if (!srcFile.isFile || srcFile.length() <= 0L) return null
        val ext = srcFile.extension.lowercase().ifBlank {
            when (kind) {
                AssetKind.IMAGE_STICKER -> "png"
                AssetKind.AUDIO_SFX -> "wav"
                AssetKind.VIDEO_BG -> "mp4"
                AssetKind.CHARACTER_ANIM -> "mp4"
            }
        }
        val safeStem = Media.safeName(title.ifBlank { "asset" }).take(36)
        val dst = Media.uniqueFile(filesDir(context), "${safeStem}_${UUID.randomUUID().toString().take(5)}.$ext")
        runCatching { srcFile.copyTo(dst, overwrite = true) }.getOrNull() ?: return null

        val probe = if (kind != AssetKind.IMAGE_STICKER) runCatching { MediaAnalyzer.probe(dst.absolutePath) }.getOrNull() else null
        val bounds = if (kind == AssetKind.IMAGE_STICKER) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(dst.absolutePath, opts)
            opts.outWidth to opts.outHeight
        } else {
            (probe?.width ?: 0) to (probe?.height ?: 0)
        }
        val item = UserAssetItem(
            title = title.trim().ifBlank { dst.nameWithoutExtension }.take(40),
            kind = kind,
            filePath = dst.absolutePath,
            folder = folder.ifBlank { DEFAULT_FOLDER },
            sourceLabel = sourceLabel,
            durationMs = (probe?.durationUs ?: 0L) / 1000L,
            width = bounds.first,
            height = bounds.second,
        )
        val updated = loadAll(context).toMutableList().apply { add(0, item) }
        saveAll(context, updated)
        return item
    }

    fun importImageFromUri(
        context: Context,
        uri: Uri,
        title: String,
        folder: String,
        bgMode: BgRemovalMode = BgRemovalMode.NONE,
        cropRatio: CropRatioOption = CropRatioOption.ORIGINAL,
        tolerance: Int = 42,
    ): UserAssetItem {
        val rawName = resolveDisplayName(context, uri)
        val cleanTitle = title.trim().ifBlank { rawName.substringBeforeLast('.').ifBlank { "Gambar" } }.take(40)
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            decodeBoundedBitmap(stream.readBytes(), maxDim = 1440)
        } ?: throw IllegalStateException("Gagal membaca gambar.")

        val processed = applySimpleBgRemovalAndCrop(decoded, bgMode, cropRatio, tolerance)
        if (processed !== decoded && !decoded.isRecycled) decoded.recycle()

        val saved = saveBitmapAsset(
            context = context,
            bitmap = processed,
            title = cleanTitle,
            folder = folder,
            sourceLabel = if (bgMode != BgRemovalMode.NONE || cropRatio != CropRatioOption.ORIGINAL) {
                "Upload + Edit"
            } else {
                "Upload Sendiri"
            },
        )
        if (!processed.isRecycled) processed.recycle()
        return saved
    }

    @Synchronized
    fun saveBitmapAsset(
        context: Context,
        bitmap: Bitmap,
        title: String,
        folder: String = DEFAULT_FOLDER,
        sourceLabel: String = "Gambar Kustom",
    ): UserAssetItem {
        val cleanTitle = title.trim().ifBlank { "Stiker" }.take(40)
        val safeStem = Media.safeName(cleanTitle).take(32)
        val dst = Media.uniqueFile(filesDir(context), "${safeStem}_${UUID.randomUUID().toString().take(5)}.png")
        FileOutputStream(dst).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val item = UserAssetItem(
            title = cleanTitle,
            kind = AssetKind.IMAGE_STICKER,
            filePath = dst.absolutePath,
            folder = folder.ifBlank { DEFAULT_FOLDER },
            sourceLabel = sourceLabel,
            width = bitmap.width,
            height = bitmap.height,
        )
        val list = loadAll(context).toMutableList().apply { add(0, item) }
        saveAll(context, list)
        return item
    }

    @Synchronized
    fun importVideoFromUri(
        context: Context,
        uri: Uri,
        title: String = "",
        folder: String = DEFAULT_FOLDER,
    ): UserAssetItem {
        val rawName = resolveDisplayName(context, uri)
        val ext = rawName.substringAfterLast('.', "mp4").lowercase().ifBlank { "mp4" }
        val cleanTitle = title.trim().ifBlank { rawName.substringBeforeLast('.').ifBlank { "Video" } }.take(40)
        val dst = Media.uniqueFile(filesDir(context), "${Media.safeName(cleanTitle).take(32)}_${UUID.randomUUID().toString().take(5)}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dst).use { out -> input.copyTo(out, 1 shl 16) }
        } ?: throw IllegalStateException("Gagal membaca video.")

        val probe = runCatching { MediaAnalyzer.probe(dst.absolutePath) }.getOrNull()
        val item = UserAssetItem(
            title = cleanTitle,
            kind = AssetKind.VIDEO_BG,
            filePath = dst.absolutePath,
            folder = folder.ifBlank { DEFAULT_FOLDER },
            sourceLabel = "Upload Sendiri",
            durationMs = (probe?.durationUs ?: 0L) / 1000L,
            width = probe?.width ?: 0,
            height = probe?.height ?: 0,
        )
        val list = loadAll(context).toMutableList().apply { add(0, item) }
        saveAll(context, list)
        return item
    }

    @Synchronized
    fun importAudioFromUri(
        context: Context,
        uri: Uri,
        title: String = "",
        folder: String = DEFAULT_FOLDER,
        sourceLabel: String = "Upload Sendiri",
    ): UserAssetItem {
        val rawName = resolveDisplayName(context, uri)
        val ext = rawName.substringAfterLast('.', "m4a").lowercase().ifBlank { "m4a" }
        val cleanTitle = title.trim().ifBlank { rawName.substringBeforeLast('.').ifBlank { "Audio" } }.take(40)
        val dst = Media.uniqueFile(filesDir(context), "${Media.safeName(cleanTitle).take(32)}_${UUID.randomUUID().toString().take(5)}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dst).use { out -> input.copyTo(out, 1 shl 16) }
        } ?: throw IllegalStateException("Gagal membaca file audio.")

        val probe = runCatching { MediaAnalyzer.probe(dst.absolutePath) }.getOrNull()
        val item = UserAssetItem(
            title = cleanTitle,
            kind = AssetKind.AUDIO_SFX,
            filePath = dst.absolutePath,
            folder = folder.ifBlank { DEFAULT_FOLDER },
            sourceLabel = sourceLabel,
            durationMs = (probe?.durationUs ?: 0L) / 1000L,
        )
        val list = loadAll(context).toMutableList().apply { add(0, item) }
        saveAll(context, list)
        return item
    }

    @Synchronized
    fun saveRecordedAudioFile(
        context: Context,
        recordedFile: File,
        title: String,
        folder: String = DEFAULT_FOLDER,
    ): UserAssetItem {
        val cleanTitle = title.trim().ifBlank { "Rekaman Suara" }.take(40)
        val probe = runCatching { MediaAnalyzer.probe(recordedFile.absolutePath) }.getOrNull()
        val item = UserAssetItem(
            title = cleanTitle,
            kind = AssetKind.AUDIO_SFX,
            filePath = recordedFile.absolutePath,
            folder = folder.ifBlank { DEFAULT_FOLDER },
            sourceLabel = "Rekaman",
            durationMs = (probe?.durationUs ?: 0L) / 1000L,
        )
        val list = loadAll(context).toMutableList().apply { add(0, item) }
        saveAll(context, list)
        return item
    }

    @Synchronized
    fun toggleFavorite(context: Context, assetId: String) {
        val updated = loadAll(context).map {
            if (it.id == assetId) it.copy(favorite = !it.favorite) else it
        }
        saveAll(context, updated)
    }

    @Synchronized
    fun renameAndMove(context: Context, assetId: String, newTitle: String, newFolder: String) {
        val cleanTitle = newTitle.trim().take(40)
        val cleanFolder = newFolder.trim().ifBlank { DEFAULT_FOLDER }.take(28)
        createFolder(context, cleanFolder)
        val updated = loadAll(context).map {
            if (it.id == assetId) {
                it.copy(
                    title = if (cleanTitle.isNotEmpty()) cleanTitle else it.title,
                    folder = cleanFolder,
                )
            } else {
                it
            }
        }
        saveAll(context, updated)
    }

    @Synchronized
    fun delete(context: Context, assetId: String) {
        val list = loadAll(context)
        val target = list.firstOrNull { it.id == assetId }
        if (target?.filePath?.isNotBlank() == true) {
            val f = File(target.filePath)
            // Only delete files actually owned inside user_assets/files
            if (f.absolutePath.startsWith(filesDir(context).absolutePath)) {
                runCatching { f.delete() }
            }
        }
        if (target?.characterId != null) {
            saveDismissedChars(context, loadDismissedChars(context) + target.characterId)
        }
        saveAll(context, list.filterNot { it.id == assetId })
    }

    /**
     * Exports filtered/all user assets into a portable `.zip` pack via SAF URI.
     */
    fun exportPackToUri(
        context: Context,
        destUri: Uri,
        folderFilter: String? = null,
    ): Int {
        val all = loadAll(context)
        val selected = if (folderFilter.isNullOrBlank()) all else all.filter { it.folder.equals(folderFilter, ignoreCase = true) }
        if (selected.isEmpty()) throw IllegalStateException("Belum ada aset untuk diekspor.")

        val specs = runCatching { CharacterStore.loadAll(context) }.getOrDefault(emptyList()).associateBy { it.id }
        val manifest = JSONObject()
        manifest.put("version", 1)
        manifest.put("exportedAtMs", System.currentTimeMillis())
        val itemsArr = JSONArray()
        val charsArr = JSONArray()
        val addedEntries = mutableSetOf<String>()

        context.contentResolver.openOutputStream(destUri)?.use { os ->
            ZipOutputStream(os).use { zos ->
                selected.forEachIndexed { idx, item ->
                    val jo = itemToJson(item)
                    if (item.filePath.isNotBlank()) {
                        val f = File(item.filePath)
                        if (f.isFile) {
                            val relName = "files/${idx}_${Media.safeName(f.name)}"
                            jo.put("packFile", relName)
                            if (addedEntries.add(relName)) {
                                zos.putNextEntry(ZipEntry(relName))
                                f.inputStream().use { it.copyTo(zos, 1 shl 15) }
                                zos.closeEntry()
                            }
                        }
                    }
                    val charSpec = item.characterId?.let { specs[it] }
                    if (charSpec != null) {
                        val specJson = charSpec.toJson()
                        val charPrefix = "characters/${charSpec.id}"
                        // Bundle custom parts if any
                        charSpec.parts.forEach { (partId, partSpec) ->
                            val pf = File(partSpec.imagePath)
                            if (partSpec.imagePath.isNotBlank() && pf.isFile) {
                                val relPart = "$charPrefix/parts/$partId.png"
                                if (addedEntries.add(relPart)) {
                                    zos.putNextEntry(ZipEntry(relPart))
                                    pf.inputStream().use { it.copyTo(zos, 1 shl 14) }
                                    zos.closeEntry()
                                }
                                specJson.optJSONObject("parts")?.optJSONObject(partId)?.put("packPartFile", relPart)
                            }
                        }
                        charsArr.put(specJson)
                    }
                    itemsArr.put(jo)
                }
                manifest.put("items", itemsArr)
                manifest.put("characters", charsArr)
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        } ?: throw IllegalStateException("Gagal menulis file ZIP.")
        return selected.size
    }

    /**
     * Imports a `.zip` Asset Pack back into `filesDir/user_assets/` with Zip-Slip path sanitization.
     */
    fun importPackFromUri(context: Context, srcUri: Uri): Int {
        val tempDir = File(context.cacheDir, "asset_pack_${UUID.randomUUID().toString().take(6)}").apply { mkdirs() }
        try {
            context.contentResolver.openInputStream(srcUri)?.use { ins ->
                ZipInputStream(BufferedInputStream(ins)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && isSafeZipEntryPath(entry.name)) {
                            val out = File(tempDir, entry.name)
                            if (out.canonicalPath.startsWith(tempDir.canonicalPath + File.separator)) {
                                out.parentFile?.mkdirs()
                                FileOutputStream(out).use { zis.copyTo(it, 1 shl 15) }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: throw IllegalStateException("Gagal membuka file paket ZIP.")

            val manifestFile = File(tempDir, "manifest.json")
            if (!manifestFile.exists()) throw IllegalStateException("File ZIP bukan paket Asset Vidpro studio yang valid.")
            val manifest = JSONObject(manifestFile.readText())
            val charsArr = manifest.optJSONArray("characters") ?: JSONArray()
            val newCharIdMap = mutableMapOf<String, String>()

            for (i in 0 until charsArr.length()) {
                val co = charsArr.optJSONObject(i) ?: continue
                val oldId = co.optString("id")
                val parsed = CharacterSpec.fromJson(co)
                val newId = "char-${UUID.randomUUID().toString().take(8)}"
                val updatedParts = parsed.parts.toMutableMap()
                val partsObj = co.optJSONObject("parts")
                if (partsObj != null) {
                    parsed.parts.keys.forEach { partId ->
                        val rel = partsObj.optJSONObject(partId)?.optString("packPartFile").orEmpty()
                        if (rel.isNotBlank() && isSafeZipEntryPath(rel)) {
                            val srcPart = File(tempDir, rel)
                            if (srcPart.isFile) {
                                val dstPart = CharacterArtCache.partFile(context, newId, partId)
                                dstPart.parentFile?.mkdirs()
                                srcPart.copyTo(dstPart, overwrite = true)
                                val oldSpec = updatedParts[partId]
                                if (oldSpec != null) {
                                    updatedParts[partId] = oldSpec.copy(imagePath = dstPart.absolutePath)
                                }
                            }
                        }
                    }
                }
                val savedSpec = CharacterStore.save(
                    context,
                    parsed.copy(id = newId, parts = updatedParts, frameAnim = null),
                )
                if (oldId.isNotBlank()) newCharIdMap[oldId] = savedSpec.id
            }

            val itemsArr = manifest.optJSONArray("items") ?: JSONArray()
            val importedItems = mutableListOf<UserAssetItem>()
            for (i in 0 until itemsArr.length()) {
                val ioObj = itemsArr.optJSONObject(i) ?: continue
                val kind = AssetKind.fromId(ioObj.optString("kind"))
                val title = ioObj.optString("title", "Asset").trim().ifBlank { "Asset" }.take(40)
                val folder = ioObj.optString("folder", DEFAULT_FOLDER).trim().ifBlank { DEFAULT_FOLDER }.take(28)
                val relFile = ioObj.optString("packFile", "")
                var savedPath = ""
                if (relFile.isNotBlank() && isSafeZipEntryPath(relFile)) {
                    val srcFile = File(tempDir, relFile)
                    if (srcFile.isFile) {
                        val dst = Media.uniqueFile(filesDir(context), "${Media.safeName(title).take(28)}_${UUID.randomUUID().toString().take(4)}.${srcFile.extension.ifBlank { "dat" }}")
                        srcFile.copyTo(dst, overwrite = true)
                        savedPath = dst.absolutePath
                    }
                }
                val mappedCharId = ioObj.optString("characterId").takeIf { it.isNotBlank() }?.let { newCharIdMap[it] }
                if (savedPath.isBlank() && mappedCharId == null) continue
                createFolder(context, folder)
                importedItems.add(
                    UserAssetItem(
                        title = title,
                        kind = kind,
                        filePath = savedPath,
                        characterId = mappedCharId,
                        folder = folder,
                        favorite = ioObj.optBoolean("favorite", false),
                        sourceLabel = "Paket Impor",
                        durationMs = ioObj.optLong("durationMs", 0L),
                        width = ioObj.optInt("width", 0),
                        height = ioObj.optInt("height", 0),
                    ),
                )
            }
            if (importedItems.isEmpty()) throw IllegalStateException("Tidak ada aset yang berhasil diimpor dari paket.")
            val merged = importedItems + loadAll(context)
            saveAll(context, merged)
            return importedItems.size
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    /**
     * Simple Auto-Crop / Background Removal tool for uploaded images.
     */
    fun applySimpleBgRemovalAndCrop(
        src: Bitmap,
        bgMode: BgRemovalMode,
        cropRatio: CropRatioOption,
        tolerance: Int = 42,
    ): Bitmap {
        var current = cropBitmapRatio(src, cropRatio)
        if (bgMode == BgRemovalMode.NONE) return current

        val w = current.width
        val h = current.height
        val pixels = IntArray(w * h)
        current.getPixels(pixels, 0, w, 0, 0, w, h)

        val cornerColor = if (bgMode == BgRemovalMode.AUTO_CORNER) {
            sampleCornerAverageColor(pixels, w, h)
        } else {
            0
        }
        val tol = tolerance.coerceIn(10, 120)
        val cornerR = (cornerColor ushr 16) and 0xFF
        val cornerG = (cornerColor ushr 8) and 0xFF
        val cornerB = cornerColor and 0xFF

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            if (a == 0) continue
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF

            val remove = when (bgMode) {
                BgRemovalMode.WHITE_BG -> r >= 255 - tol && g >= 255 - tol && b >= 255 - tol
                BgRemovalMode.BLACK_BG -> r <= tol && g <= tol && b <= tol
                BgRemovalMode.CHROMA_GREEN -> g > 80 && (g - max(r, b)) > (tol / 2).coerceAtLeast(18)
                BgRemovalMode.AUTO_CORNER -> {
                    val dist = abs(r - cornerR) + abs(g - cornerG) + abs(b - cornerB)
                    dist <= tol * 2
                }
                BgRemovalMode.NONE -> false
            }
            if (remove) {
                pixels[i] = (r shl 16) or (g shl 8) or b // alpha 0
            }
        }

        val cleaned = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cleaned.setPixels(pixels, 0, w, 0, 0, w, h)
        if (current !== src && !current.isRecycled) current.recycle()
        return trimTransparentBounds(cleaned)
    }

    private fun cropBitmapRatio(src: Bitmap, ratio: CropRatioOption): Bitmap {
        val targetAspect = ratio.aspect ?: return src.copy(Bitmap.Config.ARGB_8888, true)
        val w = src.width.coerceAtLeast(1)
        val h = src.height.coerceAtLeast(1)
        val curAspect = w.toFloat() / h.toFloat()
        val cropW: Int
        val cropH: Int
        if (curAspect > targetAspect) {
            cropH = h
            cropW = (h * targetAspect).toInt().coerceIn(1, w)
        } else {
            cropW = w
            cropH = (w / targetAspect).toInt().coerceIn(1, h)
        }
        val x = ((w - cropW) / 2).coerceAtLeast(0)
        val y = ((h - cropH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(src, x, y, cropW, cropH)
    }

    private fun sampleCornerAverageColor(pixels: IntArray, w: Int, h: Int): Int {
        val pts = listOf(0, w - 1, (h - 1) * w, (h - 1) * w + (w - 1))
        var rs = 0
        var gs = 0
        var bs = 0
        var count = 0
        pts.forEach { idx ->
            if (idx in pixels.indices) {
                val c = pixels[idx]
                rs += (c ushr 16) and 0xFF
                gs += (c ushr 8) and 0xFF
                bs += c and 0xFF
                count++
            }
        }
        if (count == 0) return -1
        return (0xFF shl 24) or ((rs / count) shl 16) or ((gs / count) shl 8) or (bs / count)
    }

    private fun trimTransparentBounds(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                if (((pixels[rowOff + x] ushr 24) and 0xFF) > 12) {
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return src
        val pad = 4
        val left = (minX - pad).coerceAtLeast(0)
        val top = (minY - pad).coerceAtLeast(0)
        val right = (maxX + pad + 1).coerceAtMost(w)
        val bottom = (maxY + pad + 1).coerceAtMost(h)
        if (left == 0 && top == 0 && right == w && bottom == h) return src
        val trimmed = Bitmap.createBitmap(src, left, top, right - left, bottom - top)
        if (!src.isRecycled) src.recycle()
        return trimmed
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxSide = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (maxSide / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        if (max(bmp.width, bmp.height) <= maxDim) return bmp
        val sc = min(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
        val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * sc).toInt().coerceAtLeast(1), (bmp.height * sc).toInt().coerceAtLeast(1), true)
        if (scaled !== bmp && !bmp.isRecycled) bmp.recycle()
        return scaled
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: "asset"
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "asset"
    }

    fun isSafeZipEntryPath(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.startsWith("\\")) return false
        val normalized = name.replace('\\', '/')
        return !normalized.split('/').any { it == ".." }
    }

    fun itemToJson(item: UserAssetItem): JSONObject = JSONObject()
        .put("id", item.id)
        .put("title", item.title)
        .put("kind", item.kind.id)
        .put("filePath", item.filePath)
        .put("characterId", item.characterId ?: "")
        .put("folder", item.folder)
        .put("favorite", item.favorite)
        .put("sourceLabel", item.sourceLabel)
        .put("durationMs", item.durationMs)
        .put("width", item.width)
        .put("height", item.height)
        .put("createdAtMs", item.createdAtMs)

    fun serializeIndexJson(list: List<UserAssetItem>): String {
        val arr = JSONArray()
        list.forEach { arr.put(itemToJson(it)) }
        return arr.toString()
    }

    fun parseIndexJson(raw: String): List<UserAssetItem> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            val title = o.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
            UserAssetItem(
                id = id,
                title = title,
                kind = AssetKind.fromId(o.optString("kind")),
                filePath = o.optString("filePath", ""),
                characterId = o.optString("characterId").trim().ifBlank { null },
                folder = o.optString("folder", DEFAULT_FOLDER).trim().ifBlank { DEFAULT_FOLDER },
                favorite = o.optBoolean("favorite", false),
                sourceLabel = o.optString("sourceLabel", "Upload Sendiri"),
                durationMs = o.optLong("durationMs", 0L),
                width = o.optInt("width", 0),
                height = o.optInt("height", 0),
                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
            )
        }
    }

    fun serializeFoldersJson(folders: List<String>): String =
        JSONArray().apply { folders.forEach { put(it) } }.toString()

    fun parseFoldersJson(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }.distinct()
    }
}
