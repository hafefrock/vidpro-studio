package io.github.vidpro.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import androidx.compose.runtime.mutableIntStateOf
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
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

data class GameplayProjectSpec(
    val id: String = "game-${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val sourceKind: GameplaySourceKind,
    val dirPath: String,
    val entryPath: String = "index.html",
    val ratioId: String = AnimCanvasRatio.PORTRAIT.id,
    val fps: Int = 24,
    val muted: Boolean = false,
    val gamepadEnabled: Boolean = false,
    val fileCount: Int = 1,
    val totalBytes: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val canvasRatio: AnimCanvasRatio get() = AnimCanvasRatio.fromId(ratioId)
}

/**
 * Local storage, safe HTML/ZIP extraction, virtual host serving (`https://game.vidpro.local`),
 * per-game isolated `localStorage`, audio mute bridge, and virtual keyboard bridge for **Gameplay Studio**.
 */
object GameplayStore {
    const val GAME_HOST = "game.vidpro.local"

    private const val DIR_NAME = "gameplay_studio"
    private const val GAMES_SUBDIR = "games"
    private const val INDEX_FILE = "games.json"
    private const val MAX_GAMES = 40
    private const val MAX_ZIP_ENTRIES = 1500
    private const val MAX_UNCOMPRESSED_BYTES = 150L shl 20
    private const val MAX_SINGLE_HTML_BYTES = 12 shl 20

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

    fun importGameFromUri(context: Context, uri: Uri): GameplayProjectSpec {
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

        val gameId = "game-${UUID.randomUUID().toString().take(8)}"
        val targetDir = File(gamesDir(context), gameId).apply { mkdirs() }

        return try {
            if (isZip) {
                val (fileCount, totalBytes) = context.contentResolver.openInputStream(uri)?.use { input ->
                    extractZipSafely(input, targetDir)
                } ?: throw IllegalStateException("Gagal membuka file ZIP.")

                val entry = findEntryHtml(targetDir)
                    ?: throw IllegalStateException("File index.html atau .html tidak ditemukan di dalam ZIP.")
                val baseName = displayName.substringBeforeLast('.').trim().ifBlank { "Game ZIP" }.take(36)
                val spec = GameplayProjectSpec(
                    id = gameId,
                    name = baseName,
                    sourceKind = GameplaySourceKind.ZIP,
                    dirPath = targetDir.absolutePath,
                    entryPath = entry,
                    fileCount = fileCount,
                    totalBytes = totalBytes,
                )
                save(context, spec)
            } else {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Gagal membaca file HTML.")
                if (bytes.isEmpty()) throw IllegalStateException("File HTML kosong.")
                if (bytes.size > MAX_SINGLE_HTML_BYTES) {
                    throw IllegalStateException("Ukuran file HTML tunggal maksimal 12 MB (pakai .ZIP untuk game besar).")
                }
                val html = String(bytes, StandardCharsets.UTF_8).removePrefix("\uFEFF")
                val entryFile = File(targetDir, "index.html")
                entryFile.writeText(html, StandardCharsets.UTF_8)
                val titleMatch = Regex("<title>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(html)?.groupValues?.get(1)?.trim()?.take(36)?.ifBlank { null }
                val baseName = displayName.substringBeforeLast('.').trim().ifBlank { null }
                    ?: titleMatch
                    ?: "Game HTML"
                val spec = GameplayProjectSpec(
                    id = gameId,
                    name = baseName.take(36),
                    sourceKind = GameplaySourceKind.HTML,
                    dirPath = targetDir.absolutePath,
                    entryPath = "index.html",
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

    internal fun extractZipSafely(input: InputStream, destDir: File): Pair<Int, Long> {
        val canonicalRoot = destDir.canonicalFile
        var fileCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(16_384)
        ZipInputStream(input.buffered(32_768)).use { zis ->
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
                FileOutputStream(outFile).use { fos ->
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                            throw IllegalStateException("Total ukuran ekstrak ZIP melebihi batas 150 MB.")
                        }
                        fos.write(buffer, 0, read)
                    }
                }
                zis.closeEntry()
            }
        }
        return fileCount to totalBytes
    }

    fun isSafeZipEntryPath(rawPath: String): Boolean {
        if (rawPath.isBlank()) return false
        if (rawPath.startsWith("/") || rawPath.startsWith("\\")) return false
        if (rawPath.contains("\\") || rawPath.contains("\u0000")) return false
        val segments = rawPath.split('/')
        return segments.none { it == ".." }
    }

    internal fun findEntryHtml(gameDir: File): String? {
        val rootPath = gameDir.canonicalFile.toPath()
        val htmlFiles = gameDir.walkTopDown()
            .filter { it.isFile }
            .mapNotNull { file ->
                val ext = file.extension.lowercase(Locale.US)
                if (ext != "html" && ext != "htm") return@mapNotNull null
                val rel = rootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
                rel
            }
            .toList()
        if (htmlFiles.isEmpty()) return null
        return htmlFiles.minWithOrNull(
            compareBy<String>(
                { !(it.equals("index.html", ignoreCase = true) || it.endsWith("/index.html", ignoreCase = true)) },
                { it.count { ch -> ch == '/' } },
                { it.length },
            ),
        )
    }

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

    /**
     * Resolves virtual `https://game.vidpro.local/g/<gameId>/<path>` requests directly against
     * the extracted offline game directory, injecting the Vidpro control & isolation bridge into HTML files.
     */
    fun interceptGameRequest(spec: GameplayProjectSpec, request: WebResourceRequest?): WebResourceResponse? {
        val url = request?.url ?: return null
        if (!url.scheme.equals("https", ignoreCase = true) || !url.host.equals(GAME_HOST, ignoreCase = true)) {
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

        val ext = target.extension.lowercase(Locale.US)
        val mime = guessMime(ext)
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store",
        )

        return if (ext == "html" || ext == "htm") {
            val rawHtml = runCatching { target.readText(StandardCharsets.UTF_8) }.getOrElse { return notFoundResponse() }
            val injected = injectGameplayBridge(rawHtml, spec)
            WebResourceResponse(
                mime,
                "UTF-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream(injected.toByteArray(StandardCharsets.UTF_8)),
            )
        } else {
            runCatching {
                WebResourceResponse(mime, null, 200, "OK", headers, FileInputStream(target))
            }.getOrElse { notFoundResponse() }
        }
    }

    fun injectGameplayBridge(rawHtml: String, spec: GameplayProjectSpec): String {
        val safeGameId = spec.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val initMuted = if (spec.muted) "true" else "false"
        val bridge = """
<script data-vidpro-gameplay-bridge="1">
(function() {
  if (window.__VIDPRO_GAMEPLAY_READY) return;
  window.__VIDPRO_GAMEPLAY_READY = true;

  // 1. Per-game isolated localStorage
  try {
    var nativeLs = window.localStorage;
    var prefix = "__vp_game_${safeGameId}__";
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
  } catch (errLs) {}

  // 2. Audio mute bridge (HTMLMediaElement + WebAudio)
  window.__VIDPRO_MUTED = $initMuted;
  var masterGains = [];
  var OriginalAudioCtx = window.AudioContext || window.webkitAudioContext;
  if (OriginalAudioCtx && !OriginalAudioCtx.__vpPatched) {
    var origConnect = OriginalAudioCtx.prototype.createGain;
    var PatchedCtx = function() {
      var ctx = new OriginalAudioCtx();
      try {
        var realDest = ctx.destination;
        var master = origConnect.call(ctx);
        master.gain.value = window.__VIDPRO_MUTED ? 0 : 1;
        master.connect(realDest);
        masterGains.push(master);
        var prevDest = ctx.destination;
        Object.defineProperty(ctx, "destination", {
          get: function() { return master || prevDest; },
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

  // 3. Virtual Gamepad Keyboard Bridge
  window.__VIDPRO_KEY = function(key, code, keyCode, isDown) {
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
})();
</script>
""".trimIndent()

        val headMatch = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(rawHtml)
        val htmlMatch = Regex("<html[^>]*>", RegexOption.IGNORE_CASE).find(rawHtml)
        return when {
            headMatch != null -> rawHtml.replaceRange(headMatch.range, "${headMatch.value}\n$bridge")
            htmlMatch != null -> rawHtml.replaceRange(htmlMatch.range, "${htmlMatch.value}\n<head>$bridge</head>")
            else -> "$bridge\n$rawHtml"
        }
    }

    private fun notFoundResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun guessMime(ext: String): String = when (ext.lowercase(Locale.US)) {
        "html", "htm" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json", "atlas", "tmj", "tmx", "gltf" -> "application/json"
        "wasm" -> "application/wasm"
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
        "mp4" -> "video/mp4"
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
                    .put("fps", g.fps)
                    .put("muted", g.muted)
                    .put("gamepadEnabled", g.gamepadEnabled)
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
                fps = o.optInt("fps", 24).coerceIn(12, 30),
                muted = o.optBoolean("muted", false),
                gamepadEnabled = o.optBoolean("gamepadEnabled", false),
                fileCount = o.optInt("fileCount", 1).coerceAtLeast(1),
                totalBytes = o.optLong("totalBytes", 0L).coerceAtLeast(0L),
                updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
            )
        }
    }
}
