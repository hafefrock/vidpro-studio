package io.github.vidpro.core

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class CodeProjectSpec(
    val id: String = "code-${UUID.randomUUID().toString().take(8)}",
    val name: String = "Proyek Kode",
    val htmlCode: String,
    val ratioId: String = AnimCanvasRatio.PORTRAIT.id,
    val durationSec: Float = 4.0f,
    val fps: Int = 24,
    val transparentBg: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val rig: RigSettings = RigSettings(),
) {
    val canvasRatio: AnimCanvasRatio get() = AnimCanvasRatio.fromId(ratioId)
}

data class CodeSnippetSpec(
    val id: String,
    val label: String,
    val code: String,
)

/**
 * Local storage, snippets, and deterministic JS timing harness for **Code Studio**.
 */
object CodeStudioStore {
    private const val DIR_NAME = "code_studio"
    private const val INDEX_FILE = "projects.json"
    private const val MAX_PROJECTS = 60

    val version = mutableIntStateOf(0)

    private fun indexFile(context: Context): File =
        File(File(context.applicationContext.filesDir, DIR_NAME).apply { mkdirs() }, INDEX_FILE)

    @Synchronized
    fun loadAll(context: Context): List<CodeProjectSpec> {
        val f = indexFile(context)
        if (!f.exists()) {
            val starter = defaultStarterProject()
            save(context, starter)
            return listOf(starter)
        }
        val raw = runCatching { f.readText() }.getOrNull().orEmpty()
        val parsed = parseJson(raw)
        if (parsed.isEmpty()) {
            val starter = defaultStarterProject()
            save(context, starter)
            return listOf(starter)
        }
        return parsed
    }

    @Synchronized
    fun findById(context: Context, id: String): CodeProjectSpec? =
        loadAll(context).firstOrNull { it.id == id }

    @Synchronized
    fun save(context: Context, spec: CodeProjectSpec): CodeProjectSpec {
        val clean = spec.copy(
            name = spec.name.trim().ifBlank { "Proyek Kode" }.take(40),
            durationSec = spec.durationSec.coerceIn(1.0f, 15.0f),
            fps = spec.fps.coerceIn(10, 30),
            updatedAtMs = System.currentTimeMillis(),
        )
        val existing = runCatching {
            val f = indexFile(context)
            if (f.exists()) parseJson(f.readText()) else emptyList()
        }.getOrDefault(emptyList())
        val updated = (listOf(clean) + existing.filterNot { it.id == clean.id }).take(MAX_PROJECTS)
        runCatching { indexFile(context).writeText(serializeJson(updated)) }
        version.intValue++
        return clean
    }

    @Synchronized
    fun duplicate(context: Context, spec: CodeProjectSpec): CodeProjectSpec {
        val copy = spec.copy(
            id = "code-${UUID.randomUUID().toString().take(8)}",
            name = "${spec.name.take(30)} Copy",
            updatedAtMs = System.currentTimeMillis(),
        )
        return save(context, copy)
    }

    @Synchronized
    fun delete(context: Context, id: String): List<CodeProjectSpec> {
        val remaining = loadAll(context).filterNot { it.id == id }
        val finalList = if (remaining.isEmpty()) listOf(defaultStarterProject()) else remaining
        runCatching { indexFile(context).writeText(serializeJson(finalList)) }
        version.intValue++
        return finalList
    }

    fun exportHtmlToUri(context: Context, uri: Uri, html: String) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(html.toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("Gagal menyimpan file HTML.")
    }

    fun importHtmlFromUri(context: Context, uri: Uri, fallbackName: String = "Impor HTML"): CodeProjectSpec {
        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
            ?.substringBeforeLast('.')
            ?.trim()
            ?.take(36)
            ?.ifBlank { null }

        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Gagal membaca file HTML.")
        if (bytes.isEmpty()) throw IllegalStateException("File HTML kosong.")
        if (bytes.size > 8 shl 20) throw IllegalStateException("Ukuran file HTML maksimal 8 MB.")
        val raw = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        val titleMatch = Regex("<title>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(raw)?.groupValues?.get(1)?.trim()?.take(36)?.ifBlank { null }
        val autoRig = CodeAutoRigger.autoRigOnImport(raw)
        val wantsAlpha = raw.contains("background: transparent", ignoreCase = true) ||
            raw.contains("background:transparent", ignoreCase = true) ||
            raw.contains("background-color: transparent", ignoreCase = true) ||
            raw.contains("scene.background = null", ignoreCase = true) ||
            raw.contains("alpha: true", ignoreCase = true)
        val project = CodeProjectSpec(
            name = displayName ?: titleMatch ?: fallbackName,
            htmlCode = raw,
            ratioId = AnimCanvasRatio.PORTRAIT.id,
            durationSec = 4.0f,
            fps = 24,
            transparentBg = wantsAlpha,
            rig = autoRig,
        )
        return save(context, project)
    }

    fun defaultStarterProject(): CodeProjectSpec = CodeProjectSpec(
        name = "Proyek Baru",
        ratioId = AnimCanvasRatio.PORTRAIT.id,
        durationSec = 4.0f,
        fps = 24,
        transparentBg = false,
        htmlCode = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  html, body {
    width: 100vw;
    height: 100vh;
    overflow: hidden;
    background: #0D1018;
    display: flex;
    align-items: center;
    justify-content: center;
    font-family: system-ui, -apple-system, sans-serif;
    color: #FFFFFF;
  }
</style>
</head>
<body>
  <div id="stage"></div>
  <script>
    window.renderFrame = function(t, dur, p) {
      // Tulis animasi frame-demi-frame di sini (t = detik, p = 0..1)
    };
  </script>
</body>
</html>
""".trimIndent(),
    )

    /**
     * Injects Vidpro's deterministic timing harness into user HTML so both `window.renderFrame(t, dur, p)`
     * and CSS / Web Animations / `requestAnimationFrame` / `performance.now()` step cleanly frame-by-frame.
     */
    fun injectRuntimeHarness(
        userHtml: String,
        durationSec: Float,
        rig: RigSettings = RigSettings(),
    ): String {
        val patchedHtml = CodeAutoRigger.patchThreeJsModuleHookForPreview(userHtml.removePrefix("\uFEFF"), rig)
        val safeDur = durationSec.coerceIn(0.5f, 30f)
        val rigScript = if (rig.enabled) CodeAutoRigger.buildRuntimeRigScript(rig) else ""
        val harness = """
<style data-capcraft-base="1">
  :where(html, body) { margin: 0; }
  :where(body) { color: #F5F7FA; font-family: system-ui, -apple-system, sans-serif; }
</style>
<script data-capcraft-harness="1">
(function() {
  window.__CAPCRAFT_T = 0;
  window.__CAPCRAFT_DUR = $safeDur;
  window.__CAPCRAFT_BASE_MS = 1700000000000;
  var rafQueue = [];
  var rafId = 1;
  window.requestAnimationFrame = function(cb) {
    var id = rafId++;
    rafQueue.push({ id: id, cb: cb });
    return id;
  };
  window.cancelAnimationFrame = function(id) {
    rafQueue = rafQueue.filter(function(item) { return item.id !== id; });
  };
  if (window.performance && typeof window.performance.now === 'function') {
    window.performance.now = function() { return window.__CAPCRAFT_T * 1000; };
  }
  Date.now = function() { return window.__CAPCRAFT_BASE_MS + Math.floor(window.__CAPCRAFT_T * 1000); };

  window.capcraftSeek = function(tSec, durSec) {
    window.__CAPCRAFT_T = Number(tSec) || 0;
    if (typeof durSec === 'number' && durSec > 0) window.__CAPCRAFT_DUR = durSec;
    var d = window.__CAPCRAFT_DUR || $safeDur;
    var p = d > 0 ? Math.max(0, Math.min(1, window.__CAPCRAFT_T / d)) : 0;

    if (typeof document.getAnimations === 'function') {
      var anims = document.getAnimations();
      for (var i = 0; i < anims.length; i++) {
        try {
          anims[i].pause();
          anims[i].currentTime = window.__CAPCRAFT_T * 1000;
        } catch (e) {}
      }
    }
    if (typeof window.__CAPCRAFT_APPLY_RIG === 'function') {
      try {
        window.__CAPCRAFT_APPLY_RIG(window.__CAPCRAFT_T, d);
      } catch (errRig) {
        console.error('Rig error: ' + (errRig && errRig.message ? errRig.message : errRig));
      }
    }
    if (typeof window.renderFrame === 'function') {
      try {
        window.renderFrame(window.__CAPCRAFT_T, d, p);
      } catch (err) {
        console.error('renderFrame error: ' + (err && err.message ? err.message : err));
      }
    }
    var pending = rafQueue.splice(0, rafQueue.length);
    for (var j = 0; j < pending.length; j++) {
      try {
        pending[j].cb(window.__CAPCRAFT_T * 1000);
      } catch (err2) {
        console.error('rAF error: ' + (err2 && err2.message ? err2.message : err2));
      }
    }
    if (typeof window.__CAPCRAFT_THREE_FLUSH === 'function') {
      try { window.__CAPCRAFT_THREE_FLUSH(); } catch (errF) {}
    }
  };
  window.addEventListener('DOMContentLoaded', function() {
    setTimeout(function() { window.capcraftSeek(window.__CAPCRAFT_T, window.__CAPCRAFT_DUR); }, 25);
  });
  window.addEventListener('load', function() {
    setTimeout(function() { window.capcraftSeek(window.__CAPCRAFT_T, window.__CAPCRAFT_DUR); }, 10);
  });
})();
</script>
$rigScript
""".trimIndent()

        val headMatch = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(patchedHtml)
        val htmlMatch = Regex("<html[^>]*>", RegexOption.IGNORE_CASE).find(patchedHtml)
        return when {
            headMatch != null -> patchedHtml.replaceRange(headMatch.range, "${headMatch.value}\n$harness")
            htmlMatch != null -> patchedHtml.replaceRange(htmlMatch.range, "${htmlMatch.value}\n<head>$harness</head>")
            else -> "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">$harness</head><body style=\"margin:0;overflow:hidden;\">$patchedHtml</body></html>"
        }
    }

    fun assetUrlForFilename(filename: String): String =
        "https://assets.capcraft.local/${java.net.URLEncoder.encode(filename, "UTF-8").replace("+", "%20")}"

    fun serializeJson(list: List<CodeProjectSpec>): String {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("htmlCode", p.htmlCode)
                    .put("ratioId", p.canvasRatio.id)
                    .put("durationSec", p.durationSec.toDouble())
                    .put("fps", p.fps)
                    .put("transparentBg", p.transparentBg)
                    .put("updatedAtMs", p.updatedAtMs)
                    .put("rig", p.rig.toJson()),
            )
        }
        return arr.toString()
    }

    fun parseJson(raw: String): List<CodeProjectSpec> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            val html = o.optString("htmlCode")
            if (id.isEmpty() || html.isBlank()) return@mapNotNull null
            CodeProjectSpec(
                id = id,
                name = o.optString("name", "Proyek Kode").ifBlank { "Proyek Kode" },
                htmlCode = html,
                ratioId = AnimCanvasRatio.fromId(o.optString("ratioId", "9:16")).id,
                durationSec = o.optDouble("durationSec", 4.0).toFloat().coerceIn(1.0f, 15.0f),
                fps = o.optInt("fps", 24).coerceIn(10, 30),
                transparentBg = o.optBoolean("transparentBg", false),
                updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
                rig = RigSettings.fromJson(o.optJSONObject("rig")),
            )
        }
    }

    fun snippets(): List<CodeSnippetSpec> = listOf(
        CodeSnippetSpec(
            id = "raf_render",
            label = "renderFrame(t)",
            code = """
<script>
function easeOut(x) { return 1 - Math.pow(1 - Math.min(1, Math.max(0, x)), 3); }
window.renderFrame = function(t, dur, p) {
  const e = easeOut(p);
  // Ubah elemen DOM berdasarkan t (detik) & p (0..1)
  document.body.style.opacity = e;
};
</script>
""".trimIndent(),
        ),
    )
}
