package io.github.vidpro.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.runtime.mutableIntStateOf
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

enum class GameplaySourceKind(val id: String, val badge: String) {
    HTML("html", "HTML"),
    ZIP("zip", "ZIP");

    companion object {
        fun fromId(id: String?): GameplaySourceKind =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: HTML
    }
}

enum class GameplayResolution(
    val id: String,
    val label: String,
    val shortSidePx: Int,
) {
    P540("540p", "540p", 540),
    P720("720p", "720p HD", 720),
    P1080("1080p", "1080p FHD", 1080);

    companion object {
        fun fromId(id: String?): GameplayResolution =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: P1080
    }
}

enum class GameplayScaleMode(
    val id: String,
    val label: String,
    val targetCssWidthPx: Int?,
) {
    AUTO("auto", "Auto", null),
    FIT_720P("fit_720p", "Fit 720p", 1280),
    FIT_1080P("fit_1080p", "Fit 1080p", 1920);

    companion object {
        fun fromId(id: String?): GameplayScaleMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
    }
}

enum class GameplayGamepadPreset(
    val id: String,
    val label: String,
) {
    ARROW("arrow", "Panah"),
    WASD("wasd", "WASD"),
    RPG("rpg", "RPG Z/X"),
    CUSTOM("custom", "Kustom");

    companion object {
        fun fromId(id: String?): GameplayGamepadPreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ARROW
    }
}

enum class GameplayControlSlot(val id: String, val defaultLabel: String) {
    UP("up", "Atas"),
    DOWN("down", "Bawah"),
    LEFT("left", "Kiri"),
    RIGHT("right", "Kanan"),
    BTN_A("a", "A"),
    BTN_B("b", "B"),
    BTN_SPACE("space", "Spasi"),
    BTN_START("start", "Menu");
}

data class KeyBinding(
    val key: String,
    val code: String,
    val keyCode: Int,
    val shortLabel: String,
)

data class GameplayControllerProfile(
    val preset: GameplayGamepadPreset = GameplayGamepadPreset.ARROW,
    val joystickMode: Boolean = false,
    val hapticEnabled: Boolean = true,
    val customOverrides: Map<GameplayControlSlot, KeyBinding> = emptyMap(),
) {
    fun bindingFor(slot: GameplayControlSlot): KeyBinding {
        if (preset == GameplayGamepadPreset.CUSTOM) {
            customOverrides[slot]?.let { return it }
        }
        return when (preset) {
            GameplayGamepadPreset.WASD -> when (slot) {
                GameplayControlSlot.UP -> KeyBinding("w", "KeyW", 87, "W")
                GameplayControlSlot.DOWN -> KeyBinding("s", "KeyS", 83, "S")
                GameplayControlSlot.LEFT -> KeyBinding("a", "KeyA", 65, "A")
                GameplayControlSlot.RIGHT -> KeyBinding("d", "KeyD", 68, "D")
                GameplayControlSlot.BTN_A -> KeyBinding("j", "KeyJ", 74, "J")
                GameplayControlSlot.BTN_B -> KeyBinding("k", "KeyK", 75, "K")
                GameplayControlSlot.BTN_SPACE -> KeyBinding(" ", "Space", 32, "SPASI")
                GameplayControlSlot.BTN_START -> KeyBinding("Escape", "Escape", 27, "ESC")
            }
            GameplayGamepadPreset.RPG -> when (slot) {
                GameplayControlSlot.UP -> KeyBinding("ArrowUp", "ArrowUp", 38, "↑")
                GameplayControlSlot.DOWN -> KeyBinding("ArrowDown", "ArrowDown", 40, "↓")
                GameplayControlSlot.LEFT -> KeyBinding("ArrowLeft", "ArrowLeft", 37, "←")
                GameplayControlSlot.RIGHT -> KeyBinding("ArrowRight", "ArrowRight", 39, "→")
                GameplayControlSlot.BTN_A -> KeyBinding("z", "KeyZ", 90, "Z")
                GameplayControlSlot.BTN_B -> KeyBinding("x", "KeyX", 88, "X")
                GameplayControlSlot.BTN_SPACE -> KeyBinding("Shift", "ShiftLeft", 16, "SHIFT")
                GameplayControlSlot.BTN_START -> KeyBinding("Escape", "Escape", 27, "ESC")
            }
            GameplayGamepadPreset.ARROW, GameplayGamepadPreset.CUSTOM -> when (slot) {
                GameplayControlSlot.UP -> KeyBinding("ArrowUp", "ArrowUp", 38, "↑")
                GameplayControlSlot.DOWN -> KeyBinding("ArrowDown", "ArrowDown", 40, "↓")
                GameplayControlSlot.LEFT -> KeyBinding("ArrowLeft", "ArrowLeft", 37, "←")
                GameplayControlSlot.RIGHT -> KeyBinding("ArrowRight", "ArrowRight", 39, "→")
                GameplayControlSlot.BTN_A -> KeyBinding("Enter", "Enter", 13, "A")
                GameplayControlSlot.BTN_B -> KeyBinding("x", "KeyX", 88, "B")
                GameplayControlSlot.BTN_SPACE -> KeyBinding(" ", "Space", 32, "SPASI")
                GameplayControlSlot.BTN_START -> KeyBinding("Escape", "Escape", 27, "ESC")
            }
        }
    }

    fun toJson(): JSONObject {
        val obj = JSONObject()
            .put("preset", preset.id)
            .put("joystickMode", joystickMode)
            .put("hapticEnabled", hapticEnabled)
        if (customOverrides.isNotEmpty()) {
            val mapObj = JSONObject()
            customOverrides.forEach { (slot, b) ->
                mapObj.put(
                    slot.id,
                    JSONObject()
                        .put("key", b.key)
                        .put("code", b.code)
                        .put("keyCode", b.keyCode)
                        .put("label", b.shortLabel),
                )
            }
            obj.put("custom", mapObj)
        }
        return obj
    }

    companion object {
        val BINDABLE_KEY_CHOICES: List<KeyBinding> = listOf(
            KeyBinding("ArrowUp", "ArrowUp", 38, "↑"),
            KeyBinding("ArrowDown", "ArrowDown", 40, "↓"),
            KeyBinding("ArrowLeft", "ArrowLeft", 37, "←"),
            KeyBinding("ArrowRight", "ArrowRight", 39, "→"),
            KeyBinding("w", "KeyW", 87, "W"),
            KeyBinding("a", "KeyA", 65, "A"),
            KeyBinding("s", "KeyS", 83, "S"),
            KeyBinding("d", "KeyD", 68, "D"),
            KeyBinding(" ", "Space", 32, "SPASI"),
            KeyBinding("Enter", "Enter", 13, "ENTER"),
            KeyBinding("z", "KeyZ", 90, "Z"),
            KeyBinding("x", "KeyX", 88, "X"),
            KeyBinding("c", "KeyC", 67, "C"),
            KeyBinding("j", "KeyJ", 74, "J"),
            KeyBinding("k", "KeyK", 75, "K"),
            KeyBinding("e", "KeyE", 69, "E"),
            KeyBinding("f", "KeyF", 70, "F"),
            KeyBinding("Shift", "ShiftLeft", 16, "SHIFT"),
            KeyBinding("Escape", "Escape", 27, "ESC"),
        )

        fun fromJson(obj: JSONObject?): GameplayControllerProfile {
            if (obj == null) return GameplayControllerProfile()
            val preset = GameplayGamepadPreset.fromId(obj.optString("preset", "arrow"))
            val joy = obj.optBoolean("joystickMode", false)
            val haptic = obj.optBoolean("hapticEnabled", true)
            val mapObj = obj.optJSONObject("custom")
            val overrides = LinkedHashMap<GameplayControlSlot, KeyBinding>()
            if (mapObj != null) {
                GameplayControlSlot.entries.forEach { slot ->
                    val bObj = mapObj.optJSONObject(slot.id) ?: return@forEach
                    val k = bObj.optString("key")
                    val c = bObj.optString("code")
                    val kc = bObj.optInt("keyCode", 0)
                    val lbl = bObj.optString("label", k.uppercase(Locale.US))
                    if (c.isNotBlank() && kc > 0) {
                        overrides[slot] = KeyBinding(k, c, kc, lbl.take(6))
                    }
                }
            }
            return GameplayControllerProfile(preset, joy, haptic, overrides)
        }
    }
}

data class GameplayDetectedControls(
    val usesGamepadApi: Boolean = false,
    val usesKeyboard: Boolean = false,
    val usesWasd: Boolean = false,
    val usesTouchControls: Boolean = false,
) {
    fun summaryBadge(): String = buildList {
        if (usesGamepadApi) add("Gamepad API")
        if (usesWasd) add("WASD")
        else if (usesKeyboard) add("Keyboard")
        if (usesTouchControls) add("Touch")
    }.joinToString(" + ").ifBlank { "Menunggu input game..." }
}

data class WebViewEngineInfo(
    val packageName: String,
    val versionName: String,
    val majorVersion: Int,
) {
    val isUnknown: Boolean get() = majorVersion <= 0
    val isModern: Boolean get() = majorVersion >= 110
    val isOutdated: Boolean get() = majorVersion in 1 until 110

    val friendlyEngineName: String
        get() = when {
            packageName.contains("chrome", ignoreCase = true) -> "Google Chrome WebView"
            packageName.contains("webview", ignoreCase = true) -> "Android System WebView"
            packageName.isNotBlank() -> packageName
            else -> "System WebView"
        }

    val badgeLabel: String
        get() = when {
            isModern -> "Chromium $majorVersion • Optimal"
            isOutdated -> "Chromium $majorVersion • Perlu Update"
            else -> "Versi tidak terdeteksi"
        }
}

data class GameplayProjectSpec(
    val id: String = "game-${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val sourceKind: GameplaySourceKind,
    val dirPath: String,
    val entryPath: String = "index.html",
    val ratioId: String = AnimCanvasRatio.PORTRAIT.id,
    val resolutionId: String = GameplayResolution.P1080.id,
    val scaleModeId: String = GameplayScaleMode.AUTO.id,
    val previewScale: Float = 1.0f,
    val lockTouchScroll: Boolean = true,
    val crossOriginIsolated: Boolean = false,
    val fps: Int = 30,
    val muted: Boolean = false,
    val gamepadEnabled: Boolean = false,
    val recordGameAudio: Boolean = true,
    val recordMicAudio: Boolean = false,
    val saveVersion: Int = 0,
    val controller: GameplayControllerProfile = GameplayControllerProfile(),
    val fileCount: Int = 1,
    val totalBytes: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val canvasRatio: AnimCanvasRatio get() = AnimCanvasRatio.fromId(ratioId)
    val resolution: GameplayResolution get() = GameplayResolution.fromId(resolutionId)
    val scaleMode: GameplayScaleMode get() = GameplayScaleMode.fromId(scaleModeId)

    fun exportDimensions(): Pair<Int, Int> {
        val ratio = canvasRatio
        val dims = exportSize(
            ratio.widthPx.toUInt(),
            ratio.heightPx.toUInt(),
            resolution.shortSidePx.toUInt(),
        )
        val w = (dims[0].toInt() / 2 * 2).coerceAtLeast(16)
        val h = (dims[1].toInt() / 2 * 2).coerceAtLeast(16)
        return w to h
    }
}

/**
 * Local storage, large HTML/ZIP extraction with progress, virtual host serving
 * (`https://game.vidpro.local`) with HTTP 206 Byte-Range streaming & `.br`/`.gz` compression support,
 * per-game isolated `localStorage` (resettable via [saveVersion]), audio PCM capture + mute bridge,
 * hybrid W3C `navigator.getGamepads()` + keyboard controller sync, and input auto-detection.
 */
object GameplayStore {
    const val GAME_HOST = "game.vidpro.local"
    private const val CODE_ASSET_HOST = "assets.capcraft.local"

    private const val DIR_NAME = "gameplay_studio"
    private const val GAMES_SUBDIR = "games"
    private const val INDEX_FILE = "games.json"
    private const val MAX_GAMES = 40
    const val MAX_ZIP_ENTRIES = 8000
    const val MAX_UNCOMPRESSED_BYTES = 1024L shl 20
    private const val MIN_FREE_SPACE_BUFFER_BYTES = 80L shl 20
    private const val MAX_SINGLE_HTML_BYTES = 25 shl 20

    val version = mutableIntStateOf(0)

    private fun rootDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR_NAME).apply { mkdirs() }

    private fun gamesDir(context: Context): File =
        File(rootDir(context), GAMES_SUBDIR).apply { mkdirs() }

    private fun indexFile(context: Context): File =
        File(rootDir(context), INDEX_FILE)

    @Synchronized
    fun loadAll(context: Context): List<GameplayProjectSpec> {
        val f = indexFile(context)
        if (!f.exists()) return emptyList()
        val raw = runCatching { f.readText() }.getOrNull().orEmpty()
        return parseJson(raw).filter { spec ->
            val dir = File(spec.dirPath)
            val entry = File(dir, spec.entryPath)
            dir.isDirectory && entry.isFile
        }
    }

    @Synchronized
    fun save(context: Context, spec: GameplayProjectSpec): GameplayProjectSpec {
        val clean = spec.copy(
            name = spec.name.trim().ifBlank { "Game HTML5" }.take(40),
            fps = spec.fps.coerceIn(12, 30),
            previewScale = spec.previewScale.coerceIn(0.45f, 1.0f),
            updatedAtMs = System.currentTimeMillis(),
        )
        val existing = loadAll(context)
        val updated = (listOf(clean) + existing.filterNot { it.id == clean.id }).take(MAX_GAMES)
        runCatching { indexFile(context).writeText(serializeJson(updated)) }
        version.intValue++
        return clean
    }

    @Synchronized
    fun delete(context: Context, id: String): List<GameplayProjectSpec> {
        val current = loadAll(context)
        current.firstOrNull { it.id == id }?.let { target ->
            runCatching { File(target.dirPath).deleteRecursively() }
        }
        val remaining = current.filterNot { it.id == id }
        runCatching { indexFile(context).writeText(serializeJson(remaining)) }
        version.intValue++
        return remaining
    }

    /**
     * Imports an HTML string directly (for launching creations from Code Studio straight into Gameplay Studio).
     */
    fun importFromHtmlContent(
        context: Context,
        name: String,
        htmlCode: String,
        ratioId: String = AnimCanvasRatio.PORTRAIT.id,
        fps: Int = 30,
    ): GameplayProjectSpec {
        val gameId = "game-${UUID.randomUUID().toString().take(8)}"
        val targetDir = File(gamesDir(context), gameId).apply { mkdirs() }
        return try {
            val cleanHtml = htmlCode.removePrefix("\uFEFF")
            val entryFile = File(targetDir, "index.html")
            entryFile.writeText(cleanHtml, StandardCharsets.UTF_8)
            val spec = GameplayProjectSpec(
                id = gameId,
                name = name.trim().ifBlank { "Code Game" }.take(36),
                sourceKind = GameplaySourceKind.HTML,
                dirPath = targetDir.absolutePath,
                entryPath = "index.html",
                ratioId = AnimCanvasRatio.fromId(ratioId).id,
                fps = fps.coerceIn(12, 30),
                fileCount = 1,
                totalBytes = entryFile.length(),
            )
            save(context, spec)
        } catch (t: Throwable) {
            runCatching { targetDir.deleteRecursively() }
            throw t
        }
    }

    fun importGameFromUri(
        context: Context,
        uri: Uri,
        onProgress: (filesExtracted: Int, bytesExtracted: Long, currentEntry: String) -> Unit = { _, _, _ -> },
    ): GameplayProjectSpec {
        val displayName = resolveDisplayName(context, uri)
        val lowerName = displayName.lowercase(Locale.US)
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)

        val sniff = ByteArray(4)
        val sniffLen = context.contentResolver.openInputStream(uri)?.use { it.read(sniff) } ?: 0
        val hasZipMagic = sniffLen >= 4 &&
            sniff[0] == 0x50.toByte() &&
            sniff[1] == 0x4B.toByte() &&
            (sniff[2] == 0x03.toByte() || sniff[2] == 0x05.toByte())
        val isZip = hasZipMagic || lowerName.endsWith(".zip") || mime.contains("zip")

        val rootGamesDir = gamesDir(context)
        val usableBytes = rootGamesDir.usableSpace
        if (usableBytes > 0L && usableBytes < MIN_FREE_SPACE_BUFFER_BYTES) {
            throw IllegalStateException("Ruang penyimpanan perangkat hampir penuh (sisa < 80 MB).")
        }
        val dynamicMaxBytes = if (usableBytes > MIN_FREE_SPACE_BUFFER_BYTES) {
            min(MAX_UNCOMPRESSED_BYTES, usableBytes - MIN_FREE_SPACE_BUFFER_BYTES)
        } else {
            MAX_UNCOMPRESSED_BYTES
        }

        val gameId = "game-${UUID.randomUUID().toString().take(8)}"
        val targetDir = File(rootGamesDir, gameId).apply { mkdirs() }

        return try {
            if (isZip) {
                val (fileCount, totalBytes) = context.contentResolver.openInputStream(uri)?.use { input ->
                    extractZipSafely(
                        input = input,
                        destDir = targetDir,
                        maxUncompressedBytes = dynamicMaxBytes,
                        onProgress = onProgress,
                    )
                } ?: throw IllegalStateException("Gagal membuka file ZIP.")

                val entry = findEntryHtml(targetDir)
                    ?: throw IllegalStateException("File index.html atau .html tidak ditemukan di dalam ZIP.")
                val entryHtml = runCatching { File(targetDir, entry).readText(StandardCharsets.UTF_8) }.getOrDefault("")
                val autoCoop = shouldAutoEnableCoopCoep(targetDir, entryHtml)
                val baseName = displayName.substringBeforeLast('.').trim().ifBlank { "Game ZIP" }.take(36)
                val spec = GameplayProjectSpec(
                    id = gameId,
                    name = baseName,
                    sourceKind = GameplaySourceKind.ZIP,
                    dirPath = targetDir.absolutePath,
                    entryPath = entry,
                    crossOriginIsolated = autoCoop,
                    fileCount = fileCount,
                    totalBytes = totalBytes,
                )
                save(context, spec)
            } else {
                onProgress(0, 0L, displayName)
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Gagal membaca file HTML.")
                if (bytes.isEmpty()) throw IllegalStateException("File HTML kosong.")
                if (bytes.size > MAX_SINGLE_HTML_BYTES) {
                    throw IllegalStateException("Ukuran file HTML tunggal maksimal 25 MB (pakai .ZIP untuk game aset besar).")
                }
                val html = String(bytes, StandardCharsets.UTF_8).removePrefix("\uFEFF")
                val entryFile = File(targetDir, "index.html")
                entryFile.writeText(html, StandardCharsets.UTF_8)
                onProgress(1, bytes.size.toLong(), "index.html")
                val titleMatch = Regex("<title>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(html)?.groupValues?.get(1)?.trim()?.take(36)?.ifBlank { null }
                val baseName = displayName.substringBeforeLast('.').trim().ifBlank { null }
                    ?: titleMatch
                    ?: "Game HTML"
                val autoCoop = shouldAutoEnableCoopCoep(targetDir, html)
                val spec = GameplayProjectSpec(
                    id = gameId,
                    name = baseName.take(36),
                    sourceKind = GameplaySourceKind.HTML,
                    dirPath = targetDir.absolutePath,
                    entryPath = "index.html",
                    crossOriginIsolated = autoCoop,
                    fileCount = 1,
                    totalBytes = bytes.size.toLong(),
                )
                save(context, spec)
            }
        } catch (t: Throwable) {
            runCatching { targetDir.deleteRecursively() }
            throw t
        }
    }

    internal fun extractZipSafely(
        input: InputStream,
        destDir: File,
        maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
        onProgress: (filesExtracted: Int, bytesExtracted: Long, currentEntry: String) -> Unit = { _, _, _ -> },
    ): Pair<Int, Long> {
        val canonicalRoot = destDir.canonicalFile
        var fileCount = 0
        var totalBytes = 0L
        var lastReportBytes = 0L
        val buffer = ByteArray(32_768)
        ZipInputStream(input.buffered(65_536)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val rawName = entry.name.orEmpty()
                if (!isSafeZipEntryPath(rawName)) {
                    zis.closeEntry()
                    throw IllegalStateException("ZIP mengandung jalur file yang tidak aman: $rawName")
                }
                val cleanRel = rawName.trimStart('/')
                if (entry.isDirectory || cleanRel.isBlank()) {
                    val dirTarget = File(canonicalRoot, cleanRel).canonicalFile
                    if (dirTarget.path.startsWith(canonicalRoot.path)) {
                        dirTarget.mkdirs()
                    }
                    zis.closeEntry()
                    continue
                }
                fileCount++
                if (fileCount > MAX_ZIP_ENTRIES) {
                    throw IllegalStateException("Jumlah file di dalam ZIP melebihi batas ($MAX_ZIP_ENTRIES).")
                }
                val outFile = File(canonicalRoot, cleanRel).canonicalFile
                if (!outFile.path.startsWith(canonicalRoot.path + File.separator)) {
                    throw IllegalStateException("ZIP mencoba keluar dari direktori game.")
                }
                outFile.parentFile?.mkdirs()
                if (fileCount == 1 || fileCount % 8 == 0) {
                    onProgress(fileCount, totalBytes, cleanRel.substringAfterLast('/'))
                }
                FileOutputStream(outFile).use { fos ->
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > maxUncompressedBytes) {
                            val mbLimit = max(1L, maxUncompressedBytes shr 20)
                            throw IllegalStateException("Total ekstrak melebihi batas ${mbLimit} MB atau ruang kosong habis.")
                        }
                        fos.write(buffer, 0, read)
                        if (totalBytes - lastReportBytes >= (2L shl 20)) {
                            lastReportBytes = totalBytes
                            onProgress(fileCount, totalBytes, cleanRel.substringAfterLast('/'))
                        }
                    }
                }
                zis.closeEntry()
            }
        }
        onProgress(fileCount, totalBytes, "")
        return fileCount to totalBytes
    }

    fun isSafeZipEntryPath(rawPath: String): Boolean {
        if (rawPath.isBlank()) return false
        if (rawPath.startsWith("/") || rawPath.startsWith("\\")) return false
        if (rawPath.contains("\\") || rawPath.contains("\u0000")) return false
        val segments = rawPath.split('/')
        return segments.none { it == ".." }
    }

    fun listHtmlEntries(gameDir: File): List<String> {
        if (!gameDir.isDirectory) return emptyList()
        val rootPath = gameDir.canonicalFile.toPath()
        return gameDir.walkTopDown()
            .filter { it.isFile }
            .mapNotNull { file ->
                val ext = file.extension.lowercase(Locale.US)
                if (ext != "html" && ext != "htm") return@mapNotNull null
                rootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
            }
            .sortedWith(
                compareBy<String>(
                    { !(it.equals("index.html", ignoreCase = true) || it.endsWith("/index.html", ignoreCase = true)) },
                    { it.count { ch -> ch == '/' } },
                    { it.length },
                ),
            )
            .toList()
    }

    internal fun findEntryHtml(gameDir: File): String? = listHtmlEntries(gameDir).firstOrNull()

    fun buildGameUrl(spec: GameplayProjectSpec): String {
        val cleanEntry = spec.entryPath.trimStart('/')
        return "https://$GAME_HOST/g/${spec.id}/$cleanEntry"
    }

    fun configureGameplayWebSettings(settings: WebSettings) {
        @Suppress("SetJavaScriptEnabled")
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setGeolocationEnabled(false)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }

    internal data class AssetMimeEncoding(
        val mime: String,
        val contentEncoding: String?,
    )

    internal fun resolveMimeAndEncoding(fileName: String): AssetMimeEncoding {
        val lower = fileName.lowercase(Locale.US)
        return when {
            lower.endsWith(".br") -> {
                val inner = lower.removeSuffix(".br")
                val innerExt = inner.substringAfterLast('.', "")
                AssetMimeEncoding(guessMime(innerExt), "br")
            }
            lower.endsWith(".gz") -> {
                val inner = lower.removeSuffix(".gz")
                val innerExt = inner.substringAfterLast('.', "")
                AssetMimeEncoding(guessMime(innerExt), "gzip")
            }
            else -> {
                val ext = lower.substringAfterLast('.', "")
                AssetMimeEncoding(guessMime(ext), null)
            }
        }
    }

    internal fun parseHttpByteRange(rangeHeader: String?, fileLength: Long): LongRange? {
        if (rangeHeader.isNullOrBlank() || fileLength <= 0L) return null
        val match = Regex("""bytes\s*=\s*(\d*)\s*-\s*(\d*)""", RegexOption.IGNORE_CASE).find(rangeHeader.trim())
            ?: return null
        val startStr = match.groupValues[1]
        val endStr = match.groupValues[2]
        if (startStr.isEmpty() && endStr.isEmpty()) return null
        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            val start = max(0L, fileLength - suffix)
            start until fileLength
        } else {
            val start = startStr.toLongOrNull() ?: return null
            if (start >= fileLength) return null
            val requestedEnd = endStr.toLongOrNull() ?: (fileLength - 1L)
            val end = min(requestedEnd, fileLength - 1L)
            if (end < start) return null
            start..end
        }
    }

    fun interceptGameRequest(
        spec: GameplayProjectSpec,
        request: WebResourceRequest?,
        context: Context? = null,
    ): WebResourceResponse? {
        val url = request?.url ?: return null
        if (!url.scheme.equals("https", ignoreCase = true)) return null
        if (url.host.equals(CODE_ASSET_HOST, ignoreCase = true) && context != null) {
            return CodeStudioRenderer.interceptLocalAssetRequest(context, request)
        }
        if (!url.host.equals(GAME_HOST, ignoreCase = true)) {
            return null
        }
        val rawPath = url.path.orEmpty().trimStart('/')
        val prefix = "g/${spec.id}/"
        val relPath = when {
            rawPath.startsWith(prefix) -> rawPath.removePrefix(prefix)
            rawPath == "g/${spec.id}" -> spec.entryPath
            else -> return notFoundResponse()
        }.ifBlank { spec.entryPath }

        if (!isSafeZipEntryPath(relPath)) return notFoundResponse()

        val rootDir = File(spec.dirPath).canonicalFile
        val target = File(rootDir, relPath).canonicalFile
        if (!target.path.startsWith(rootDir.path + File.separator) || !target.isFile) {
            return notFoundResponse()
        }

        val resolved = resolveMimeAndEncoding(target.name)
        val ext = target.extension.lowercase(Locale.US)
        val baseHeaders = buildGameResponseHeaders(spec, resolved.contentEncoding)

        if ((ext == "html" || ext == "htm") && resolved.contentEncoding == null) {
            val rawHtml = runCatching { target.readText(StandardCharsets.UTF_8) }.getOrElse { return notFoundResponse() }
            val injected = injectGameplayBridge(rawHtml, spec)
            return WebResourceResponse(
                resolved.mime,
                "UTF-8",
                200,
                "OK",
                baseHeaders,
                ByteArrayInputStream(injected.toByteArray(StandardCharsets.UTF_8)),
            )
        }

        val fileLen = target.length()
        val rangeHeader = request.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Range", ignoreCase = true) }
            ?.value
        val byteRange = parseHttpByteRange(rangeHeader, fileLen)
        if (byteRange != null) {
            val sliceLen = (byteRange.last - byteRange.first + 1L).coerceAtLeast(0L)
            val rangeHeaders = LinkedHashMap(baseHeaders).apply {
                put("Content-Range", "bytes ${byteRange.first}-${byteRange.last}/$fileLen")
                put("Content-Length", sliceLen.toString())
            }
            return runCatching {
                WebResourceResponse(
                    resolved.mime,
                    null,
                    206,
                    "Partial Content",
                    rangeHeaders,
                    BoundedFileSliceInputStream(target, byteRange.first, sliceLen),
                )
            }.getOrElse { notFoundResponse() }
        }

        if (fileLen >= 0L) {
            baseHeaders["Content-Length"] = fileLen.toString()
        }
        return runCatching {
            WebResourceResponse(resolved.mime, null, 200, "OK", baseHeaders, FileInputStream(target))
        }.getOrElse { notFoundResponse() }
    }

    fun injectGameplayBridge(rawHtml: String, spec: GameplayProjectSpec): String {
        val safeGameId = spec.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val initMuted = if (spec.muted) "true" else "false"
        val targetCssW = spec.scaleMode.targetCssWidthPx
        val saveVer = spec.saveVersion

        var workingHtml = rawHtml
        val viewportTag = if (targetCssW != null) {
            "<meta name=\"viewport\" content=\"width=$targetCssW, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\" />"
        } else {
            ""
        }
        if (viewportTag.isNotEmpty()) {
            workingHtml = workingHtml.replace(
                Regex("<meta[^>]*name\\s*=\\s*[\"']?viewport[\"']?[^>]*>", RegexOption.IGNORE_CASE),
                "",
            )
        }

        val touchLockCss = if (spec.lockTouchScroll) {
            """
            <style data-vidpro-touch-lock="1">
              html, body { overscroll-behavior: none !important; touch-action: none; }
            </style>
            """.trimIndent()
        } else {
            ""
        }

        val fitScaleJs = if (targetCssW != null) {
            """
            try {
              var fitTargetW = $targetCssW;
              function applyVpFit() {
                var vw = window.innerWidth || document.documentElement.clientWidth || fitTargetW;
                if (vw > 0 && Math.abs(vw - fitTargetW) > 4) {
                  document.documentElement.style.zoom = String(vw / fitTargetW);
                } else {
                  document.documentElement.style.zoom = "";
                }
              }
              document.addEventListener("DOMContentLoaded", applyVpFit);
              window.addEventListener("resize", applyVpFit);
            } catch (eFit) {}
            """.trimIndent()
        } else {
            ""
        }

        val staticGamepadHint = Regex("getGamepads|gamepadconnected", RegexOption.IGNORE_CASE).containsMatchIn(rawHtml)
        val staticWasdHint = Regex("KeyW|KeyA|KeyS|KeyD|['\"]w['\"]\\s*:\\s*true", RegexOption.IGNORE_CASE).containsMatchIn(rawHtml)
        val staticKeyHint = staticWasdHint || Regex("keydown|keyup|KeyboardEvent|ArrowUp", RegexOption.IGNORE_CASE).containsMatchIn(rawHtml)

        val bridge = """
$viewportTag
$touchLockCss
<script data-vidpro-gameplay-bridge="1">
(function() {
  if (window.__VIDPRO_GAMEPLAY_READY) return;
  window.__VIDPRO_GAMEPLAY_READY = true;

  // 1. Per-game isolated & resettable localStorage
  try {
    var nativeLs = window.localStorage;
    var prefix = "__vp_game_${safeGameId}_v${saveVer}__";
    var mem = {};
    var safeStore = {
      getItem: function(k) {
        try { return nativeLs.getItem(prefix + k); } catch (e) { return Object.prototype.hasOwnProperty.call(mem, k) ? mem[k] : null; }
      },
      setItem: function(k, v) {
        try { nativeLs.setItem(prefix + k, String(v)); } catch (e) { mem[k] = String(v); }
      },
      removeItem: function(k) {
        try { nativeLs.removeItem(prefix + k); } catch (e) { delete mem[k]; }
      },
      clear: function() {
        try {
          for (var i = nativeLs.length - 1; i >= 0; i--) {
            var key = nativeLs.key(i);
            if (key && key.indexOf(prefix) === 0) nativeLs.removeItem(key);
          }
        } catch (e) {}
        mem = {};
      },
      key: function(idx) {
        try {
          var matches = [];
          for (var i = 0; i < nativeLs.length; i++) {
            var k = nativeLs.key(i);
            if (k && k.indexOf(prefix) === 0) matches.push(k.slice(prefix.length));
          }
          return matches[idx] || null;
        } catch (e) { return null; }
      }
    };
    Object.defineProperty(safeStore, "length", {
      get: function() {
        try {
          var count = 0;
          for (var i = 0; i < nativeLs.length; i++) {
            var k = nativeLs.key(i);
            if (k && k.indexOf(prefix) === 0) count++;
          }
          return count;
        } catch (e) { return Object.keys(mem).length; }
      }
    });
    Object.defineProperty(window, "localStorage", { value: safeStore, configurable: true });
    window.__VIDPRO_CLEAR_SAVE = function() { safeStore.clear(); };
  } catch (errLs) {}

  // 2. Audio mute + Live PCM Recording Bridge (WebAudio + HTMLMediaElement)
  window.__VIDPRO_MUTED = $initMuted;
  window.__VIDPRO_REC_AUDIO = false;
  var masterGains = [];
  var mediaElWeak = typeof WeakSet !== "undefined" ? new WeakSet() : null;
  var firstCtx = null;

  function pcmEncodeAndSend(left, right, sampleRate) {
    if (!window.__VIDPRO_REC_AUDIO) return;
    var bridge = window.VidproAudioBridge;
    if (!bridge || !bridge.onAudioPcm) return;
    var n = left.length;
    if (n <= 0) return;
    var out = new Int16Array(n * 2);
    var hasSignal = false;
    for (var i = 0; i < n; i++) {
      var l = left[i];
      var r = right ? right[i] : l;
      if (l !== 0 || r !== 0) hasSignal = true;
      var sl = l < -1 ? -32768 : (l > 1 ? 32767 : (l * 32767) | 0);
      var sr = r < -1 ? -32768 : (r > 1 ? 32767 : (r * 32767) | 0);
      out[i * 2] = sl;
      out[i * 2 + 1] = sr;
    }
    if (!hasSignal) return;
    var bytes = new Uint8Array(out.buffer);
    var bin = "";
    for (var j = 0; j < bytes.length; j += 1024) {
      bin += String.fromCharCode.apply(null, bytes.subarray(j, Math.min(j + 1024, bytes.length)));
    }
    try { bridge.onAudioPcm(btoa(bin), sampleRate, 2); } catch (e) {}
  }

  var OriginalAudioCtx = window.AudioContext || window.webkitAudioContext;
  if (OriginalAudioCtx && !OriginalAudioCtx.__vpPatched) {
    var origCreateGain = OriginalAudioCtx.prototype.createGain;
    var origCreateScript = OriginalAudioCtx.prototype.createScriptProcessor;
    var PatchedCtx = function() {
      var ctx = new OriginalAudioCtx();
      if (!firstCtx) firstCtx = ctx;
      try {
        var realDest = ctx.destination;
        var master = origCreateGain.call(ctx);
        master.gain.value = window.__VIDPRO_MUTED ? 0 : 1;
        master.connect(realDest);
        masterGains.push(master);
        ctx.__vpMaster = master;

        if (origCreateScript) {
          var tap = origCreateScript.call(ctx, 2048, 2, 2);
          var silence = origCreateGain.call(ctx);
          silence.gain.value = 0;
          tap.onaudioprocess = function(ev) {
            if (!window.__VIDPRO_REC_AUDIO || window.__VIDPRO_MUTED) return;
            var ib = ev.inputBuffer;
            var l = ib.getChannelData(0);
            var r = ib.numberOfChannels > 1 ? ib.getChannelData(1) : l;
            pcmEncodeAndSend(l, r, ib.sampleRate || 44100);
          };
          master.connect(tap);
          tap.connect(silence);
          silence.connect(realDest);
        }

        Object.defineProperty(ctx, "destination", {
          get: function() { return master || realDest; },
          configurable: true
        });
      } catch (e) {}
      return ctx;
    };
    PatchedCtx.prototype = OriginalAudioCtx.prototype;
    PatchedCtx.__vpPatched = true;
    if (window.AudioContext) window.AudioContext = PatchedCtx;
    if (window.webkitAudioContext) window.webkitAudioContext = PatchedCtx;
  }

  if (typeof HTMLMediaElement !== "undefined" && !HTMLMediaElement.prototype.__vpHooked) {
    HTMLMediaElement.prototype.__vpHooked = true;
    var origPlay = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function() {
      try {
        this.muted = window.__VIDPRO_MUTED;
        if (firstCtx && mediaElWeak && !mediaElWeak.has(this)) {
          mediaElWeak.add(this);
          if (firstCtx.state === "suspended") firstCtx.resume();
          var src = firstCtx.createMediaElementSource(this);
          src.connect(firstCtx.__vpMaster || firstCtx.destination);
        }
      } catch (e) {}
      return origPlay.apply(this, arguments);
    };
  }

  window.__VIDPRO_SET_AUDIO_REC = function(on) {
    window.__VIDPRO_REC_AUDIO = !!on;
    try {
      if (on && firstCtx && firstCtx.state === "suspended") firstCtx.resume();
    } catch (e) {}
  };

  window.__VIDPRO_SET_MUTED = function(muted) {
    window.__VIDPRO_MUTED = !!muted;
    try {
      document.querySelectorAll("audio,video").forEach(function(el) {
        el.muted = window.__VIDPRO_MUTED;
      });
    } catch (e) {}
    for (var i = 0; i < masterGains.length; i++) {
      try { masterGains[i].gain.value = window.__VIDPRO_MUTED ? 0 : 1; } catch (e) {}
    }
  };
  document.addEventListener("DOMContentLoaded", function() {
    window.__VIDPRO_SET_MUTED(window.__VIDPRO_MUTED);
  });

  // 3. Auto-Sync Hybrid W3C Gamepad API + Keyboard Event Bridge + Auto-Detection
  var detected = {
    usesGamepadApi: ${if (staticGamepadHint) "true" else "false"},
    usesKeyboard: ${if (staticKeyHint) "true" else "false"},
    usesWasd: ${if (staticWasdHint) "true" else "false"},
    usesTouchControls: false
  };
  function notifyDetected() {
    try {
      if (window.VidproAudioBridge && window.VidproAudioBridge.onDetectedControls) {
        window.VidproAudioBridge.onDetectedControls(JSON.stringify(detected));
      }
    } catch (e) {}
  }

  var btnCount = 17;
  var gpButtons = [];
  for (var bi = 0; bi < btnCount; bi++) {
    gpButtons.push({ pressed: false, touched: false, value: 0 });
  }
  var virtualGamepad = {
    id: "Vidpro Virtual Controller (STANDARD GAMEPAD)",
    index: 0,
    connected: true,
    timestamp: performance.now ? performance.now() : Date.now(),
    mapping: "standard",
    axes: [0, 0, 0, 0],
    buttons: gpButtons
  };
  var gpAnnounced = false;
  function announceGamepadOnce() {
    if (gpAnnounced) return;
    gpAnnounced = true;
    try {
      var evt = new Event("gamepadconnected");
      evt.gamepad = virtualGamepad;
      window.dispatchEvent(evt);
    } catch (e) {}
  }

  var origGetGamepads = navigator.getGamepads ? navigator.getGamepads.bind(navigator) : null;
  try {
    navigator.getGamepads = function() {
      if (!detected.usesGamepadApi) {
        detected.usesGamepadApi = true;
        notifyDetected();
      }
      var list = origGetGamepads ? Array.prototype.slice.call(origGetGamepads()) : [null, null, null, null];
      if (!list[0]) list[0] = virtualGamepad;
      return list;
    };
  } catch (e) {}

  try {
    var origAddEv = EventTarget.prototype.addEventListener;
    EventTarget.prototype.addEventListener = function(type, fn, opts) {
      if (type === "gamepadconnected" || type === "gamepaddisconnected") {
        if (!detected.usesGamepadApi) { detected.usesGamepadApi = true; notifyDetected(); }
      } else if (type === "keydown" || type === "keyup") {
        if (!detected.usesKeyboard) { detected.usesKeyboard = true; notifyDetected(); }
      } else if (type === "touchstart" || type === "pointerdown") {
        if (this !== document && !detected.usesTouchControls) {
          detected.usesTouchControls = true;
          notifyDetected();
        }
      }
      return origAddEv.call(this, type, fn, opts);
    };
  } catch (e) {}

  document.addEventListener("DOMContentLoaded", function() {
    try {
      if (document.querySelectorAll("button,[role='button'],.dpad,.joystick,.controls").length > 0) {
        detected.usesTouchControls = true;
      }
    } catch (e) {}
    notifyDetected();
  });

  function setGpButton(idx, down) {
    if (idx >= 0 && idx < gpButtons.length) {
      gpButtons[idx].pressed = !!down;
      gpButtons[idx].touched = !!down;
      gpButtons[idx].value = down ? 1 : 0;
      virtualGamepad.timestamp = performance.now ? performance.now() : Date.now();
    }
  }

  window.__VIDPRO_KEY = function(key, code, keyCode, isDown, gpIndex) {
    announceGamepadOnce();
    if (typeof gpIndex === "number" && gpIndex >= 0) {
      setGpButton(gpIndex, isDown);
    } else {
      if (code === "ArrowUp" || code === "KeyW") { setGpButton(12, isDown); virtualGamepad.axes[1] = isDown ? -1 : 0; }
      else if (code === "ArrowDown" || code === "KeyS") { setGpButton(13, isDown); virtualGamepad.axes[1] = isDown ? 1 : 0; }
      else if (code === "ArrowLeft" || code === "KeyA") { setGpButton(14, isDown); virtualGamepad.axes[0] = isDown ? -1 : 0; }
      else if (code === "ArrowRight" || code === "KeyD") { setGpButton(15, isDown); virtualGamepad.axes[0] = isDown ? 1 : 0; }
      else if (code === "Enter" || code === "KeyZ" || code === "KeyJ") { setGpButton(0, isDown); }
      else if (code === "KeyX" || code === "KeyK") { setGpButton(1, isDown); }
      else if (code === "Space" || code === "ShiftLeft") { setGpButton(2, isDown); }
      else if (code === "Escape") { setGpButton(9, isDown); }
    }
    var type = isDown ? "keydown" : "keyup";
    var opts = {
      key: key,
      code: code,
      keyCode: keyCode,
      which: keyCode,
      bubbles: true,
      cancelable: true
    };
    try {
      var ev = new KeyboardEvent(type, opts);
      Object.defineProperty(ev, "keyCode", { get: function() { return keyCode; } });
      Object.defineProperty(ev, "which", { get: function() { return keyCode; } });
      window.dispatchEvent(ev);
      document.dispatchEvent(new KeyboardEvent(type, opts));
      if (document.activeElement && document.activeElement !== document.body) {
        document.activeElement.dispatchEvent(new KeyboardEvent(type, opts));
      }
    } catch (e) {}
  };

  var joyDirs = { up: false, down: false, left: false, right: false };
  window.__VIDPRO_ANALOG = function(lx, ly, upK, upC, upKc, downK, downC, downKc, leftK, leftC, leftKc, rightK, rightC, rightKc) {
    announceGamepadOnce();
    virtualGamepad.axes[0] = lx;
    virtualGamepad.axes[1] = ly;
    virtualGamepad.timestamp = performance.now ? performance.now() : Date.now();
    var th = 0.35;
    var nu = ly < -th, nd = ly > th, nl = lx < -th, nr = lx > th;
    setGpButton(12, nu); setGpButton(13, nd); setGpButton(14, nl); setGpButton(15, nr);
    if (nu !== joyDirs.up) { joyDirs.up = nu; window.__VIDPRO_KEY(upK, upC, upKc, nu, 12); }
    if (nd !== joyDirs.down) { joyDirs.down = nd; window.__VIDPRO_KEY(downK, downC, downKc, nd, 13); }
    if (nl !== joyDirs.left) { joyDirs.left = nl; window.__VIDPRO_KEY(leftK, leftC, leftKc, nl, 14); }
    if (nr !== joyDirs.right) { joyDirs.right = nr; window.__VIDPRO_KEY(rightK, rightC, rightKc, nr, 15); }
  };
  $fitScaleJs
})();
</script>
""".trimIndent()

        val headMatch = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(workingHtml)
        val htmlMatch = Regex("<html[^>]*>", RegexOption.IGNORE_CASE).find(workingHtml)
        return when {
            headMatch != null -> workingHtml.replaceRange(headMatch.range, "${headMatch.value}\n$bridge")
            htmlMatch != null -> workingHtml.replaceRange(htmlMatch.range, "${htmlMatch.value}\n<head>$bridge</head>")
            else -> "$bridge\n$workingHtml"
        }
    }

    fun buildGameResponseHeaders(
        spec: GameplayProjectSpec,
        contentEncoding: String? = null,
    ): LinkedHashMap<String, String> = LinkedHashMap<String, String>().apply {
        put("Access-Control-Allow-Origin", "*")
        put("Accept-Ranges", "bytes")
        put("Cache-Control", "no-store")
        if (spec.crossOriginIsolated) {
            put("Cross-Origin-Opener-Policy", "same-origin")
            put("Cross-Origin-Embedder-Policy", "require-corp")
            put("Cross-Origin-Resource-Policy", "cross-origin")
        }
        if (contentEncoding != null) {
            put("Content-Encoding", contentEncoding)
        }
    }

    internal fun shouldAutoEnableCoopCoep(gameDir: File, entryHtml: String = ""): Boolean {
        if (entryHtml.contains("SharedArrayBuffer", ignoreCase = true) ||
            entryHtml.contains("coi-serviceworker", ignoreCase = true)
        ) {
            return true
        }
        if (!gameDir.isDirectory) return false
        return runCatching {
            gameDir.walkTopDown().take(2000).any { f ->
                if (!f.isFile) return@any false
                val n = f.name.lowercase(Locale.US)
                n.endsWith(".wasm") ||
                    n.endsWith(".wasm.br") ||
                    n.endsWith(".wasm.gz") ||
                    n.contains("worker.js") ||
                    n.endsWith(".pck")
            }
        }.getOrDefault(false)
    }

    fun parseWebViewPackageInfo(packageName: String?, versionName: String?): WebViewEngineInfo {
        val pkg = packageName.orEmpty().trim().ifBlank { "com.google.android.webview" }
        val ver = versionName.orEmpty().trim()
        val major = ver.substringBefore('.').toIntOrNull() ?: 0
        return WebViewEngineInfo(
            packageName = pkg,
            versionName = ver.ifBlank { "-" },
            majorVersion = major,
        )
    }

    fun inspectSystemWebView(): WebViewEngineInfo = runCatching {
        val pkgInfo = WebView.getCurrentWebViewPackage()
        parseWebViewPackageInfo(pkgInfo?.packageName, pkgInfo?.versionName)
    }.getOrElse {
        parseWebViewPackageInfo(null, null)
    }

    private fun notFoundResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun guessMime(ext: String): String = when (ext.lowercase(Locale.US)) {
        "html", "htm" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json", "atlas", "tmj", "tmx", "gltf", "glb" -> "application/json"
        "wasm" -> "application/wasm"
        "pck", "data", "unityweb", "mem" -> "application/octet-stream"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "ico" -> "image/x-icon"
        "bmp" -> "image/bmp"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg" -> "audio/ogg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "txt", "glsl", "vert", "frag", "obj", "mtl" -> "text/plain"
        else -> "application/octet-stream"
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return queried?.takeIf { it.isNotBlank() } ?: (uri.lastPathSegment?.substringAfterLast('/') ?: "game.html")
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            val kb = max(1L, bytes / 1024L)
            "$kb KB"
        }
    }

    fun serializeJson(list: List<GameplayProjectSpec>): String {
        val arr = JSONArray()
        list.forEach { g ->
            arr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("name", g.name)
                    .put("sourceKind", g.sourceKind.id)
                    .put("dirPath", g.dirPath)
                    .put("entryPath", g.entryPath)
                    .put("ratioId", g.canvasRatio.id)
                    .put("resolutionId", g.resolution.id)
                    .put("scaleModeId", g.scaleMode.id)
                    .put("previewScale", g.previewScale.toDouble())
                    .put("lockTouchScroll", g.lockTouchScroll)
                    .put("crossOriginIsolated", g.crossOriginIsolated)
                    .put("fps", g.fps)
                    .put("muted", g.muted)
                    .put("gamepadEnabled", g.gamepadEnabled)
                    .put("recordGameAudio", g.recordGameAudio)
                    .put("recordMicAudio", g.recordMicAudio)
                    .put("saveVersion", g.saveVersion)
                    .put("controller", g.controller.toJson())
                    .put("fileCount", g.fileCount)
                    .put("totalBytes", g.totalBytes)
                    .put("updatedAtMs", g.updatedAtMs),
            )
        }
        return arr.toString()
    }

    fun parseJson(raw: String): List<GameplayProjectSpec> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            val dirPath = o.optString("dirPath").trim()
            if (id.isEmpty() || dirPath.isEmpty()) return@mapNotNull null
            GameplayProjectSpec(
                id = id,
                name = o.optString("name", "Game HTML5").ifBlank { "Game HTML5" },
                sourceKind = GameplaySourceKind.fromId(o.optString("sourceKind", "html")),
                dirPath = dirPath,
                entryPath = o.optString("entryPath", "index.html").ifBlank { "index.html" },
                ratioId = AnimCanvasRatio.fromId(o.optString("ratioId", "9:16")).id,
                resolutionId = GameplayResolution.fromId(o.optString("resolutionId", GameplayResolution.P1080.id)).id,
                scaleModeId = GameplayScaleMode.fromId(o.optString("scaleModeId", GameplayScaleMode.AUTO.id)).id,
                previewScale = o.optDouble("previewScale", 1.0).toFloat().coerceIn(0.45f, 1.0f),
                lockTouchScroll = o.optBoolean("lockTouchScroll", true),
                crossOriginIsolated = o.optBoolean("crossOriginIsolated", false),
                fps = o.optInt("fps", 30).coerceIn(12, 30),
                muted = o.optBoolean("muted", false),
                gamepadEnabled = o.optBoolean("gamepadEnabled", false),
                recordGameAudio = o.optBoolean("recordGameAudio", true),
                recordMicAudio = o.optBoolean("recordMicAudio", false),
                saveVersion = o.optInt("saveVersion", 0).coerceAtLeast(0),
                controller = GameplayControllerProfile.fromJson(o.optJSONObject("controller")),
                fileCount = o.optInt("fileCount", 1).coerceAtLeast(1),
                totalBytes = o.optLong("totalBytes", 0L).coerceAtLeast(0L),
                updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
            )
        }
    }
}

private class BoundedFileSliceInputStream(
    file: File,
    offset: Long,
    length: Long,
) : InputStream() {
    private val raf = RandomAccessFile(file, "r").apply { seek(offset) }
    private var remaining = length.coerceAtLeast(0L)

    override fun read(): Int {
        if (remaining <= 0L) return -1
        val b = raf.read()
        if (b >= 0) remaining--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0L) return -1
        val toRead = min(len.toLong(), remaining).toInt()
        if (toRead <= 0) return -1
        val read = raf.read(b, off, toRead)
        if (read > 0) remaining -= read
        return read
    }

    override fun close() {
        runCatching { raf.close() }
    }
}
