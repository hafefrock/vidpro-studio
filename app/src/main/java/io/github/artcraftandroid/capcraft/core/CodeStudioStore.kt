package io.github.artcraftandroid.capcraft.core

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

data class CodeTemplateSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String,
    val ratioId: String,
    val durationSec: Float,
    val fps: Int,
    val transparentBg: Boolean,
    val htmlCode: String,
)

data class CodeSnippetSpec(
    val id: String,
    val label: String,
    val code: String,
)

/**
 * Local storage, starter templates, snippets, and deterministic JS timing harness for **Code Studio**.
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

    fun defaultStarterProject(): CodeProjectSpec {
        val first = starterTemplates().first()
        return CodeProjectSpec(
            name = first.title,
            htmlCode = first.htmlCode,
            ratioId = first.ratioId,
            durationSec = first.durationSec,
            fps = first.fps,
            transparentBg = first.transparentBg,
        )
    }

    /**
     * Injects CapCraft's deterministic timing harness into user HTML so both `window.renderFrame(t, dur, p)`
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
        CodeSnippetSpec(
            id = "canvas_2d",
            label = "Canvas 2D",
            code = """
<canvas id="cv" style="width:100vw;height:100vh;display:block;"></canvas>
<script>
const cv = document.getElementById('cv');
const ctx = cv.getContext('2d');
window.renderFrame = function(t, dur, p) {
  cv.width = window.innerWidth;
  cv.height = window.innerHeight;
  ctx.clearRect(0, 0, cv.width, cv.height);
  const cx = cv.width * (0.2 + 0.6 * p);
  const cy = cv.height * 0.5 + Math.sin(t * 5) * 40;
  ctx.fillStyle = '#00CAE0';
  ctx.beginPath();
  ctx.arc(cx, cy, 42, 0, Math.PI * 2);
  ctx.fill();
};
</script>
""".trimIndent(),
        ),
        CodeSnippetSpec(
            id = "neon_title",
            label = "Judul Neon",
            code = """
<div id="title" style="position:fixed;inset:0;display:flex;align-items:center;justify-content:center;font:900 44px sans-serif;color:#fff;text-shadow:0 0 24px #00CAE0;">CAPCRAFT</div>
""".trimIndent(),
        ),
    )

    fun starterTemplates(): List<CodeTemplateSpec> = listOf(
        CodeTemplateSpec(
            id = "tpl_kinetic_title",
            title = "Kinetic Neon Intro",
            subtitle = "Judul intro bergaya motion graphic dengan garis aksen cyan",
            badge = "Video 9:16",
            ratioId = AnimCanvasRatio.PORTRAIT.id,
            durationSec = 3.5f,
            fps = 24,
            transparentBg = false,
            htmlCode = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    width: 100vw; height: 100vh; overflow: hidden;
    background: radial-gradient(circle at 30% 20%, #153147 0%, #0B0E17 70%);
    font-family: system-ui, -apple-system, sans-serif;
    display: flex; align-items: center; justify-content: center;
    color: #fff;
  }
  .wrap { width: 84%; text-align: left; }
  .tag {
    display: inline-block; padding: 6px 14px; border-radius: 999px;
    background: rgba(0, 202, 224, 0.18); border: 1px solid #00CAE0;
    color: #5CF0FF; font-size: 13px; font-weight: 700; letter-spacing: 1.5px;
    margin-bottom: 16px;
  }
  h1 { font-size: 46px; line-height: 1.05; font-weight: 900; letter-spacing: -1px; }
  .bar { height: 6px; border-radius: 999px; background: linear-gradient(90deg, #00CAE0, #7C5CFF); margin: 18px 0; transform-origin: left; }
  p { color: #B4C1D9; font-size: 18px; line-height: 1.4; }
</style>
</head>
<body>
  <div class="wrap" id="wrap">
    <div class="tag" id="tag">CODE STUDIO</div>
    <h1 id="headline">BUAT VIDEO<br>PAKAI KODE</h1>
    <div class="bar" id="bar"></div>
    <p id="sub">HTML + CSS + JS langsung jadi klip 24fps.</p>
  </div>
  <script>
    function easeOut(x) { return 1 - Math.pow(1 - Math.max(0, Math.min(1, x)), 3); }
    window.renderFrame = function(t, dur, p) {
      var e1 = easeOut(p / 0.35);
      var e2 = easeOut((p - 0.15) / 0.35);
      var e3 = easeOut((p - 0.30) / 0.35);
      var exit = p > 0.85 ? 1 - (p - 0.85) / 0.15 : 1;

      var tag = document.getElementById('tag');
      var h1 = document.getElementById('headline');
      var bar = document.getElementById('bar');
      var sub = document.getElementById('sub');
      var wrap = document.getElementById('wrap');

      wrap.style.opacity = exit;
      tag.style.opacity = e1;
      tag.style.transform = 'translateY(' + ((1 - e1) * 24) + 'px)';
      h1.style.opacity = e2;
      h1.style.transform = 'translateY(' + ((1 - e2) * 36) + 'px)';
      bar.style.transform = 'scaleX(' + e2 + ')';
      sub.style.opacity = e3;
      sub.style.transform = 'translateY(' + ((1 - e3) * 20) + 'px)';
    };
  </script>
</body>
</html>
""".trimIndent(),
        ),
        CodeTemplateSpec(
            id = "tpl_lower_third",
            title = "Lower Third Transparan",
            subtitle = "Overlay kartu nama/judul dengan latar tembus pandang untuk video",
            badge = "Overlay Alpha",
            ratioId = AnimCanvasRatio.LANDSCAPE.id,
            durationSec = 4.0f,
            fps = 24,
            transparentBg = true,
            htmlCode = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  html, body {
    width: 100vw; height: 100vh; overflow: hidden;
    background: transparent;
    font-family: system-ui, -apple-system, sans-serif;
  }
  .card {
    position: fixed; left: 32px; bottom: 32px;
    display: flex; align-items: stretch;
    border-radius: 14px; overflow: hidden;
    background: rgba(14, 18, 28, 0.92);
    border: 1px solid rgba(0, 202, 224, 0.55);
    box-shadow: 0 12px 30px rgba(0, 0, 0, 0.45);
  }
  .accent { width: 8px; background: linear-gradient(180deg, #00CAE0, #FF3B7F); }
  .text { padding: 14px 22px; }
  .name { color: #FFFFFF; font-size: 24px; font-weight: 800; }
  .role { color: #67EAFA; font-size: 14px; font-weight: 600; margin-top: 3px; }
</style>
</head>
<body>
  <div class="card" id="card">
    <div class="accent"></div>
    <div class="text">
      <div class="name">Nama Kreator</div>
      <div class="role">Video &amp; Motion Engineer</div>
    </div>
  </div>
  <script>
    function easeOut(x) { return 1 - Math.pow(1 - Math.max(0, Math.min(1, x)), 3); }
    window.renderFrame = function(t, dur, p) {
      var enter = easeOut(p / 0.22);
      var leave = p > 0.78 ? easeOut((1 - p) / 0.22) : 1;
      var k = Math.min(enter, leave);
      var card = document.getElementById('card');
      card.style.opacity = k;
      card.style.transform = 'translateX(' + ((1 - k) * -90) + 'px)';
    };
  </script>
</body>
</html>
""".trimIndent(),
        ),
        CodeTemplateSpec(
            id = "tpl_canvas_particles",
            title = "Canvas Neon Wave",
            subtitle = "Animasi gelombang & partikel HTML5 Canvas 2D tersinkron ke detik t",
            badge = "Canvas 2D",
            ratioId = AnimCanvasRatio.SQUARE.id,
            durationSec = 4.0f,
            fps = 24,
            transparentBg = false,
            htmlCode = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
  html, body { margin: 0; width: 100%; height: 100%; overflow: hidden; background: #090C14; }
  canvas { display: block; width: 100vw; height: 100vh; }
</style>
</head>
<body>
  <canvas id="cv"></canvas>
  <script>
    var cv = document.getElementById('cv');
    var ctx = cv.getContext('2d');
    window.renderFrame = function(t, dur, p) {
      var w = cv.width = window.innerWidth || 512;
      var h = cv.height = window.innerHeight || 512;
      ctx.fillStyle = '#090C14';
      ctx.fillRect(0, 0, w, h);

      // Gelombang neon berlapis
      for (var wave = 0; wave < 3; wave++) {
        ctx.beginPath();
        ctx.lineWidth = 3 - wave * 0.6;
        ctx.strokeStyle = wave === 0 ? '#00CAE0' : (wave === 1 ? '#7C5CFF' : '#FF477E');
        for (var x = 0; x <= w; x += 8) {
          var y = h * 0.5 + Math.sin(x * 0.02 + t * (2.5 + wave) + wave) * (46 + wave * 18);
          if (x === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
        }
        ctx.stroke();
      }

      // Partikel mengorbit
      for (var i = 0; i < 16; i++) {
        var ang = (i / 16) * Math.PI * 2 + p * Math.PI * 2;
        var rad = Math.min(w, h) * (0.24 + 0.06 * Math.sin(t * 2 + i));
        var px = w * 0.5 + Math.cos(ang) * rad;
        var py = h * 0.5 + Math.sin(ang) * rad;
        ctx.fillStyle = i % 2 === 0 ? '#5CF0FF' : '#FFB800';
        ctx.beginPath();
        ctx.arc(px, py, 5 + (i % 3) * 2, 0, Math.PI * 2);
        ctx.fill();
      }

      ctx.fillStyle = '#FFFFFF';
      ctx.font = '800 28px sans-serif';
      ctx.textAlign = 'center';
      ctx.fillText('NEON PULSE', w * 0.5, h * 0.16);
    };
  </script>
</body>
</html>
""".trimIndent(),
        ),
        CodeTemplateSpec(
            id = "tpl_chart_counter",
            title = "Grafik & Counter KPI",
            subtitle = "Animasi batang data & angka berjalan untuk konten edukasi/bisnis",
            badge = "Infografis",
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
  body {
    width: 100vw; height: 100vh; overflow: hidden;
    background: linear-gradient(160deg, #101726, #090D16);
    font-family: system-ui, -apple-system, sans-serif; color: #fff;
    display: flex; flex-direction: column; justify-content: center; padding: 28px;
  }
  .label { color: #67EAFA; font-size: 14px; font-weight: 700; letter-spacing: 1px; }
  .big { font-size: 58px; font-weight: 900; margin: 6px 0 26px; }
  .bars { display: flex; align-items: flex-end; gap: 12px; height: 240px; padding: 18px; border-radius: 16px; background: rgba(255,255,255,0.05); }
  .col { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: flex-end; height: 100%; gap: 8px; }
  .fill { width: 100%; border-radius: 8px 8px 3px 3px; background: linear-gradient(180deg, #00CAE0, #2563EB); }
  .cap { font-size: 12px; color: #9BB0C9; }
</style>
</head>
<body>
  <div class="label">PERTUMBUHAN BULANAN</div>
  <div class="big" id="kpi">+0%</div>
  <div class="bars">
    <div class="col"><div class="fill" id="b0"></div><div class="cap">Jan</div></div>
    <div class="col"><div class="fill" id="b1"></div><div class="cap">Feb</div></div>
    <div class="col"><div class="fill" id="b2"></div><div class="cap">Mar</div></div>
    <div class="col"><div class="fill" id="b3"></div><div class="cap">Apr</div></div>
  </div>
  <script>
    var targets = [35, 58, 76, 95];
    function easeOut(x) { return 1 - Math.pow(1 - Math.max(0, Math.min(1, x)), 3); }
    window.renderFrame = function(t, dur, p) {
      var k = easeOut(p / 0.65);
      document.getElementById('kpi').textContent = '+' + Math.round(248 * k) + '%';
      for (var i = 0; i < 4; i++) {
        var b = easeOut((p - i * 0.08) / 0.55);
        document.getElementById('b' + i).style.height = (targets[i] * b) + '%';
      }
    };
  </script>
</body>
</html>
""".trimIndent(),
        ),
        CodeTemplateSpec(
            id = "tpl_svg_badge",
            title = "SVG Badge Overlay",
            subtitle = "Lencana SVG vektor berputar transparan siap tempel di sudut video",
            badge = "SVG Alpha",
            ratioId = AnimCanvasRatio.SQUARE.id,
            durationSec = 3.0f,
            fps = 24,
            transparentBg = true,
            htmlCode = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
  html, body {
    margin: 0; width: 100vw; height: 100vh; overflow: hidden;
    background: transparent; display: flex; align-items: center; justify-content: center;
  }
</style>
</head>
<body>
  <svg width="320" height="320" viewBox="0 0 320 320">
    <g id="ring" transform="rotate(0 160 160)">
      <circle cx="160" cy="160" r="120" fill="rgba(12,16,26,0.85)" stroke="#00CAE0" stroke-width="10" stroke-dasharray="28 14"/>
    </g>
    <text x="160" y="154" text-anchor="middle" fill="#FFFFFF" font-family="sans-serif" font-size="34" font-weight="900">NEW</text>
    <text x="160" y="188" text-anchor="middle" fill="#67EAFA" font-family="sans-serif" font-size="18" font-weight="700">CAPCRAFT</text>
  </svg>
  <script>
    window.renderFrame = function(t, dur, p) {
      var deg = p * 360;
      document.getElementById('ring').setAttribute('transform', 'rotate(' + deg + ' 160 160)');
    };
  </script>
</body>
</html>
""".trimIndent(),
        ),
    )
}
