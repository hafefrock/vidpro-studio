package io.github.artcraftandroid.capcraft.core

import android.content.Context
import io.github.artcraftandroid.capcraft.ai.ApiKeyStore
import io.github.artcraftandroid.capcraft.ai.GeminiRestClient
import org.json.JSONArray
import org.json.JSONObject

enum class RigPresetId(val id: String, val label: String) {
    NONE("none", "Diam"),
    IDLE("idle", "Napas"),
    WALK("walk", "Jalan"),
    WAVE("wave", "Melambai"),
    WALK_WAVE("walk_wave", "Jalan + Melambai");

    companion object {
        fun fromId(id: String?): RigPresetId =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

data class RigJointSpec(
    val key: String,
    val label: String,
)

data class RigSettings(
    val enabled: Boolean = false,
    val preset: String = RigPresetId.WALK_WAVE.id,
    val speed: Float = 1.0f,
    val strideDeg: Float = 26f,
    val waveDeg: Float = 22f,
    val walkForward: Boolean = false,
    val detectedMode: String = "", // "threejs" | "svg_dom" | ""
    val detectedParts: List<String> = emptyList(),
    val manualPoseDeg: Map<String, Float> = emptyMap(),
) {
    val presetEnum: RigPresetId get() = RigPresetId.fromId(preset)

    fun toJson(): JSONObject {
        val partsArr = JSONArray().apply { detectedParts.forEach { put(it) } }
        val poseObj = JSONObject().apply { manualPoseDeg.forEach { (k, v) -> put(k, v.toDouble()) } }
        return JSONObject()
            .put("enabled", enabled)
            .put("preset", preset)
            .put("speed", speed.toDouble())
            .put("strideDeg", strideDeg.toDouble())
            .put("waveDeg", waveDeg.toDouble())
            .put("walkForward", walkForward)
            .put("detectedMode", detectedMode)
            .put("detectedParts", partsArr)
            .put("manualPoseDeg", poseObj)
    }

    companion object {
        fun fromJson(o: JSONObject?): RigSettings {
            if (o == null) return RigSettings()
            val partsArr = o.optJSONArray("detectedParts")
            val parts = if (partsArr != null) {
                (0 until partsArr.length()).mapNotNull { partsArr.optString(it).takeIf(String::isNotBlank) }
            } else {
                emptyList()
            }
            val poseObj = o.optJSONObject("manualPoseDeg")
            val poseMap = mutableMapOf<String, Float>()
            if (poseObj != null) {
                val keys = poseObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    poseMap[k] = poseObj.optDouble(k, 0.0).toFloat().coerceIn(-120f, 120f)
                }
            }
            return RigSettings(
                enabled = o.optBoolean("enabled", false),
                preset = RigPresetId.fromId(o.optString("preset", RigPresetId.WALK_WAVE.id)).id,
                speed = o.optDouble("speed", 1.0).toFloat().coerceIn(0.3f, 2.5f),
                strideDeg = o.optDouble("strideDeg", 26.0).toFloat().coerceIn(5f, 50f),
                waveDeg = o.optDouble("waveDeg", 22.0).toFloat().coerceIn(5f, 45f),
                walkForward = o.optBoolean("walkForward", false),
                detectedMode = o.optString("detectedMode", ""),
                detectedParts = parts,
                manualPoseDeg = poseMap,
            )
        }
    }
}

data class RigAnalysisResult(
    val mode: String, // "threejs" | "svg_dom" | ""
    val parts: List<String>,
    val isRiggedCharacter: Boolean,
)

/**
 * Local & AI-assisted **Auto-Rigging** for imported HTML characters (both 3D Three.js procedural rigs
 * and 2D SVG/DOM labeled characters).
 */
object CodeAutoRigger {

    val JOINT_CONTROLS: List<RigJointSpec> = listOf(
        RigJointSpec("head", "Kepala"),
        RigJointSpec("torso", "Badan"),
        RigJointSpec("leftArm", "Lengan Kiri"),
        RigJointSpec("rightArm", "Lengan Kanan"),
        RigJointSpec("leftElbow", "Siku Kiri"),
        RigJointSpec("rightElbow", "Siku Kanan"),
        RigJointSpec("leftLeg", "Kaki Kiri"),
        RigJointSpec("rightLeg", "Kaki Kanan"),
        RigJointSpec("leftKnee", "Lutut Kiri"),
        RigJointSpec("rightKnee", "Lutut Kanan"),
    )

    fun analyzeHtml(html: String): RigAnalysisResult {
        val lower = html.lowercase()
        val hasThree = lower.contains("three.scene") ||
            lower.contains("from 'three'") ||
            lower.contains("from \"three\"") ||
            lower.contains("three.webglrenderer")
        if (hasThree) {
            val parts = mutableListOf<String>()
            if (lower.contains("head") || lower.contains("kepala")) parts += "Kepala"
            if (lower.contains("torso") || lower.contains("badan") || lower.contains("pelvis")) parts += "Badan"
            if (lower.contains("arm") || lower.contains("lengan") || lower.contains("hand") || lower.contains("tangan")) {
                parts += "Lengan Kiri"
                parts += "Lengan Kanan"
                parts += "Siku Kiri"
                parts += "Siku Kanan"
            }
            if (lower.contains("leg") || lower.contains("kaki") || lower.contains("shoe") || lower.contains("sepatu")) {
                parts += "Kaki Kiri"
                parts += "Kaki Kanan"
                parts += "Lutut Kiri"
                parts += "Lutut Kanan"
            }
            if (parts.isEmpty()) {
                parts += listOf("Kepala", "Badan", "Lengan", "Kaki")
            }
            return RigAnalysisResult(mode = "threejs", parts = parts, isRiggedCharacter = parts.size >= 2)
        }

        val partRegexes = listOf(
            "Kepala" to Regex("""(kepala|head|wajah|face)"""),
            "Badan" to Regex("""(badan|tubuh|torso|body|dada|chest)"""),
            "Lengan Kiri" to Regex("""((lengan|tangan|arm|hand)[^"'<>]{0,20}(kiri|left|_l\b|-l\b)|(kiri|left)[^"'<>]{0,20}(lengan|tangan|arm|hand))"""),
            "Lengan Kanan" to Regex("""((lengan|tangan|arm|hand)[^"'<>]{0,20}(kanan|right|_r\b|-r\b)|(kanan|right)[^"'<>]{0,20}(lengan|tangan|arm|hand))"""),
            "Kaki Kiri" to Regex("""((kaki|paha|betis|sepatu|leg|foot)[^"'<>]{0,20}(kiri|left|_l\b|-l\b)|(kiri|left)[^"'<>]{0,20}(kaki|paha|betis|sepatu|leg|foot))"""),
            "Kaki Kanan" to Regex("""((kaki|paha|betis|sepatu|leg|foot)[^"'<>]{0,20}(kanan|right|_r\b|-r\b)|(kanan|right)[^"'<>]{0,20}(kaki|paha|betis|sepatu|leg|foot))"""),
        )
        val found = partRegexes.filter { (_, rx) -> rx.containsMatchIn(lower) }.map { it.first }.toMutableList()
        if (found.none { it.startsWith("Lengan") } && Regex("""\b(lengan|tangan|arm|hand)\b""").containsMatchIn(lower)) {
            found += "Lengan"
        }
        if (found.none { it.startsWith("Kaki") } && Regex("""\b(kaki|leg|foot)\b""").containsMatchIn(lower)) {
            found += "Kaki"
        }
        val isSvgOrDom = (lower.contains("<svg") || lower.contains("<div")) && found.size >= 2
        return RigAnalysisResult(
            mode = if (isSvgOrDom) "svg_dom" else "",
            parts = found,
            isRiggedCharacter = isSvgOrDom,
        )
    }

    fun autoRigOnImport(html: String): RigSettings {
        val analysis = analyzeHtml(html)
        if (!analysis.isRiggedCharacter) {
            return RigSettings(enabled = false, detectedMode = analysis.mode, detectedParts = analysis.parts)
        }
        return RigSettings(
            enabled = true,
            preset = RigPresetId.WALK_WAVE.id,
            speed = 1.0f,
            strideDeg = 26f,
            waveDeg = 22f,
            walkForward = false,
            detectedMode = analysis.mode,
            detectedParts = analysis.parts,
        )
    }

    fun rigConfigToJs(rig: RigSettings): String = rig.toJson().toString()

    /**
     * Injects module hook for Three.js ES-module scripts so our runtime auto-rigger receives
     * `(THREE, scene, camera, renderer, character)` cleanly without modifying the user's saved code.
     */
    fun patchThreeJsModuleHookForPreview(html: String, rig: RigSettings): String {
        if (!rig.enabled) return html
        val hasThree = html.contains("THREE", ignoreCase = false)
        if (!hasThree) return html

        val sceneVar = Regex("""(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=\s*new\s+THREE\.Scene\b""").find(html)?.groupValues?.get(1)
        val rendererVar = Regex("""(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=\s*new\s+THREE\.WebGLRenderer\b""").find(html)?.groupValues?.get(1)
        val cameraVar = Regex("""(?:const|let|var)\s+([A-Za-z_$][\w$]*)\s*=\s*new\s+THREE\.(?:PerspectiveCamera|OrthographicCamera)\b""").find(html)?.groupValues?.get(1)
        val charVar = Regex("""(?:const|let|var)\s+(character|hero|avatar|model|charGroup|player)\s*=\s*new\s+THREE\.Group\b""").find(html)?.groupValues?.get(1)
        if (sceneVar == null || rendererVar == null || cameraVar == null) return html

        val moduleHook = """
;try {
  window.__CAPCRAFT_THREE_HOOK = {
    THREE: THREE,
    scene: $sceneVar,
    camera: $cameraVar,
    renderer: $rendererVar,
    character: ${charVar ?: "null"}
  };
  if (typeof window.__CAPCRAFT_INIT_THREE_RIG === 'function') {
    window.__CAPCRAFT_INIT_THREE_RIG(window.__CAPCRAFT_THREE_HOOK);
  }
} catch (ccErr) { console.error('ThreeRig hook error: ' + ccErr); }
""".trimIndent()

        // Find the module script closing </script> containing THREE.Scene / WebGLRenderer
        val renderCallIdx = html.indexOf("$rendererVar.render(")
        val searchFrom = if (renderCallIdx >= 0) renderCallIdx else html.indexOf("THREE.WebGLRenderer").coerceAtLeast(0)
        val closeIdx = html.indexOf("</script>", startIndex = searchFrom, ignoreCase = true)
        return if (closeIdx > 0) {
            html.substring(0, closeIdx) + "\n$moduleHook\n" + html.substring(closeIdx)
        } else {
            html
        }
    }

    /**
     * Builds the runtime JS block injected into `CodeStudioStore.injectRuntimeHarness` that separates
     * Three.js character geometry into shoulder/elbow/hip/knee pivots AND supports labeled SVG/DOM rigs.
     */
    fun buildRuntimeRigScript(rig: RigSettings): String {
        val cfgJson = rigConfigToJs(rig)
        return """
<script data-capcraft-rig="1">
(function() {
  window.__CAPCRAFT_RIG_CFG = $cfgJson;
  window.__CAPCRAFT_SET_RIG_CFG = function(cfg) {
    if (cfg && typeof cfg === 'object') {
      window.__CAPCRAFT_RIG_CFG = cfg;
      if (typeof window.capcraftSeek === 'function') {
        window.capcraftSeek(window.__CAPCRAFT_T || 0, window.__CAPCRAFT_DUR || 4);
      }
    }
  };

  function deg(v) { return (Number(v) || 0) * Math.PI / 180; }

  // -------------------------------------------------------
  // A. THREE.JS 3D AUTO-RIGGING (Splits arms/legs into pivots)
  // -------------------------------------------------------
  function splitGeometryByY(THREE, srcGeo, splitY) {
    var geo = srcGeo.index ? srcGeo.toNonIndexed() : srcGeo.clone();
    var pos = geo.attributes.position;
    if (!pos) return null;
    var norm = geo.attributes.normal;
    var uv = geo.attributes.uv;
    var upPos = [], upNorm = [], upUv = [];
    var loPos = [], loNorm = [], loUv = [];

    for (var i = 0; i + 2 < pos.count; i += 3) {
      var cy = (pos.getY(i) + pos.getY(i + 1) + pos.getY(i + 2)) / 3;
      var targetPos = cy >= splitY ? upPos : loPos;
      var targetNorm = cy >= splitY ? upNorm : loNorm;
      var targetUv = cy >= splitY ? upUv : loUv;
      for (var k = 0; k < 3; k++) {
        var idx = i + k;
        targetPos.push(pos.getX(idx), pos.getY(idx), pos.getZ(idx));
        if (norm) targetNorm.push(norm.getX(idx), norm.getY(idx), norm.getZ(idx));
        if (uv) targetUv.push(uv.getX(idx), uv.getY(idx));
      }
    }
    function makeGeo(p, n, u) {
      if (p.length === 0) return null;
      var g = new THREE.BufferGeometry();
      g.setAttribute('position', new THREE.Float32BufferAttribute(p, 3));
      if (n.length === p.length) g.setAttribute('normal', new THREE.Float32BufferAttribute(n, 3));
      else g.computeVertexNormals();
      if (u.length > 0) g.setAttribute('uv', new THREE.Float32BufferAttribute(u, 2));
      return g;
    }
    return {
      upper: makeGeo(upPos, upNorm, upUv),
      lower: makeGeo(loPos, loNorm, loUv)
    };
  }

  function makePivot(THREE, name, px, py, pz) {
    var g = new THREE.Group();
    g.name = name;
    g.position.set(px, py, pz);
    var holder = new THREE.Group();
    holder.position.set(-px, -py, -pz);
    g.add(holder);
    g.__holder = holder;
    return g;
  }

  function addIntoPivot(pivot, obj) {
    if (obj && pivot && pivot.__holder) {
      pivot.__holder.add(obj);
    }
  }

  var threeState = null;

  window.__CAPCRAFT_INIT_THREE_RIG = function(hook) {
    if (!hook || !hook.THREE || !hook.scene || threeState) return;
    var THREE = hook.THREE;
    var scene = hook.scene;
    var camera = hook.camera;
    var renderer = hook.renderer;
    var charRoot = hook.character;

    if (window.__CAPCRAFT_RIG_HANDLES) {
      threeState = {
        THREE: THREE, scene: scene, camera: camera, renderer: renderer,
        handles: window.__CAPCRAFT_RIG_HANDLES,
        baseRootPos: window.__CAPCRAFT_RIG_HANDLES.root ? window.__CAPCRAFT_RIG_HANDLES.root.position.clone() : new THREE.Vector3()
      };
      hookRenderLoop();
      return;
    }

    if (!charRoot) {
      var best = null, bestCount = -1;
      for (var i = 0; i < scene.children.length; i++) {
        var ch = scene.children[i];
        if (ch && ch.isGroup && ch.children && ch.children.length > bestCount) {
          best = ch; bestCount = ch.children.length;
        }
      }
      charRoot = best;
    }
    if (!charRoot) return;

    charRoot.updateMatrixWorld(true);
    var fullBox = new THREE.Box3().setFromObject(charRoot);
    if (fullBox.isEmpty()) return;
    var minY = fullBox.min.y, maxY = fullBox.max.y, H = Math.max(0.2, maxY - minY);
    var cxAll = (fullBox.min.x + fullBox.max.x) * 0.5;
    var W = Math.max(0.1, fullBox.max.x - fullBox.min.x);

    var children = charRoot.children.slice();
    var headObjs = [], torsoObjs = [], pelvisObjs = [];
    var lArmObjs = [], rArmObjs = [], lLegObjs = [], rLegObjs = [];

    for (var idx = 0; idx < children.length; idx++) {
      var obj = children[idx];
      var b = new THREE.Box3().setFromObject(obj);
      if (b.isEmpty()) continue;
      var cx = (b.min.x + b.max.x) * 0.5;
      var cy = (b.min.y + b.max.y) * 0.5;
      var dx = cx - cxAll;

      if (b.min.y >= minY + H * 0.80 && Math.abs(dx) < W * 0.28) {
        headObjs.push({ obj: obj, box: b });
      } else if (Math.abs(dx) < W * 0.20 && b.min.y >= minY + H * 0.48) {
        torsoObjs.push({ obj: obj, box: b });
      } else if (Math.abs(dx) < W * 0.22 && b.min.y >= minY + H * 0.39 && b.max.y <= minY + H * 0.56) {
        pelvisObjs.push({ obj: obj, box: b });
      } else if (dx <= -W * 0.20 && b.min.y >= minY + H * 0.36) {
        lArmObjs.push({ obj: obj, box: b });
      } else if (dx >= W * 0.20 && b.min.y >= minY + H * 0.36) {
        rArmObjs.push({ obj: obj, box: b });
      } else if (dx < 0 && b.max.y <= minY + H * 0.52) {
        lLegObjs.push({ obj: obj, box: b });
      } else if (dx >= 0 && b.max.y <= minY + H * 0.52) {
        rLegObjs.push({ obj: obj, box: b });
      } else {
        torsoObjs.push({ obj: obj, box: b });
      }
    }

    var rigRoot = new THREE.Group();
    rigRoot.name = 'capcraft_rig_root';
    charRoot.add(rigRoot);

    var waistY = minY + H * 0.49;
    var torsoPivot = makePivot(THREE, 'torso', cxAll, waistY, 0);
    rigRoot.add(torsoPivot);

    for (var t = 0; t < torsoObjs.length; t++) addIntoPivot(torsoPivot, torsoObjs[t].obj);
    for (var p = 0; p < pelvisObjs.length; p++) rigRoot.add(pelvisObjs[p].obj);

    var headY = headObjs.length ? headObjs[0].box.min.y + 0.02 * H : minY + H * 0.84;
    var headPivot = makePivot(THREE, 'head', cxAll, headY, 0);
    addIntoPivot(torsoPivot, headPivot);
    for (var h = 0; h < headObjs.length; h++) addIntoPivot(headPivot, headObjs[h].obj);

    function buildArmChain(armList, sideSign, labelPrefix) {
      if (!armList.length) return { shoulder: null, elbow: null };
      var armUnion = new THREE.Box3();
      for (var k = 0; k < armList.length; k++) armUnion.union(armList[k].box);
      var armCx = (armUnion.min.x + armUnion.max.x) * 0.5;
      var shoulderX = cxAll + (armCx - cxAll) * 0.80;
      var shoulderY = Math.max(minY + H * 0.72, armUnion.max.y - H * 0.025);
      var elbowY = minY + H * 0.585;
      var elbowX = (armUnion.min.x + armUnion.max.x) * 0.5;
      var elbowZ = (armUnion.min.z + armUnion.max.z) * 0.5;

      var shoulderPivot = makePivot(THREE, labelPrefix + 'Arm', shoulderX, shoulderY, 0);
      addIntoPivot(torsoPivot, shoulderPivot);
      var elbowPivot = makePivot(THREE, labelPrefix + 'Elbow', elbowX, elbowY, elbowZ);
      addIntoPivot(shoulderPivot, elbowPivot);

      for (var k = 0; k < armList.length; k++) {
        var entry = armList[k];
        var bh = entry.box.max.y - entry.box.min.y;
        if (entry.obj.isMesh && bh > H * 0.14 && entry.box.min.y < elbowY && entry.box.max.y > elbowY) {
          var split = splitGeometryByY(THREE, entry.obj.geometry, elbowY);
          if (split && split.upper && split.lower) {
            var upM = new THREE.Mesh(split.upper, entry.obj.material);
            upM.castShadow = entry.obj.castShadow; upM.receiveShadow = entry.obj.receiveShadow;
            var loM = new THREE.Mesh(split.lower, entry.obj.material);
            loM.castShadow = entry.obj.castShadow; loM.receiveShadow = entry.obj.receiveShadow;
            charRoot.remove(entry.obj);
            addIntoPivot(shoulderPivot, upM);
            addIntoPivot(elbowPivot, loM);
            continue;
          }
        }
        if ((entry.box.min.y + entry.box.max.y) * 0.5 >= elbowY) {
          addIntoPivot(shoulderPivot, entry.obj);
        } else {
          addIntoPivot(elbowPivot, entry.obj);
        }
      }
      return { shoulder: shoulderPivot, elbow: elbowPivot };
    }

    function buildLegChain(legList, sideSign, labelPrefix) {
      if (!legList.length) return { hip: null, knee: null };
      var legUnion = new THREE.Box3();
      for (var k = 0; k < legList.length; k++) legUnion.union(legList[k].box);
      var legX = (legUnion.min.x + legUnion.max.x) * 0.5;
      var hipY = Math.min(minY + H * 0.46, legUnion.max.y - H * 0.015);
      var kneeY = minY + H * 0.255;

      var hipPivot = makePivot(THREE, labelPrefix + 'Leg', legX, hipY, 0);
      rigRoot.add(hipPivot);
      var kneePivot = makePivot(THREE, labelPrefix + 'Knee', legX, kneeY, 0);
      addIntoPivot(hipPivot, kneePivot);

      for (var k = 0; k < legList.length; k++) {
        var entry = legList[k];
        var bh = entry.box.max.y - entry.box.min.y;
        if (entry.obj.isMesh && bh > H * 0.20 && entry.box.min.y < kneeY && entry.box.max.y > kneeY) {
          var split = splitGeometryByY(THREE, entry.obj.geometry, kneeY);
          if (split && split.upper && split.lower) {
            var upM = new THREE.Mesh(split.upper, entry.obj.material);
            upM.castShadow = entry.obj.castShadow; upM.receiveShadow = entry.obj.receiveShadow;
            var loM = new THREE.Mesh(split.lower, entry.obj.material);
            loM.castShadow = entry.obj.castShadow; loM.receiveShadow = entry.obj.receiveShadow;
            charRoot.remove(entry.obj);
            addIntoPivot(hipPivot, upM);
            addIntoPivot(kneePivot, loM);
            continue;
          }
        }
        if ((entry.box.min.y + entry.box.max.y) * 0.5 >= kneeY) {
          addIntoPivot(hipPivot, entry.obj);
        } else {
          addIntoPivot(kneePivot, entry.obj);
        }
      }
      return { hip: hipPivot, knee: kneePivot };
    }

    var lArm = buildArmChain(lArmObjs, -1, 'left');
    var rArm = buildArmChain(rArmObjs, 1, 'right');
    var lLeg = buildLegChain(lLegObjs, -1, 'left');
    var rLeg = buildLegChain(rLegObjs, 1, 'right');

    threeState = {
      THREE: THREE,
      scene: scene,
      camera: camera,
      renderer: renderer,
      H: H,
      baseRootPos: rigRoot.position.clone(),
      handles: {
        root: rigRoot,
        head: headPivot,
        torso: torsoPivot,
        leftArm: lArm.shoulder,
        rightArm: rArm.shoulder,
        leftElbow: lArm.elbow,
        rightElbow: rArm.elbow,
        leftLeg: lLeg.hip,
        rightLeg: rLeg.hip,
        leftKnee: lLeg.knee,
        rightKnee: rLeg.knee
      }
    };
    window.__CAPCRAFT_RIG_HANDLES = threeState.handles;
    hookRenderLoop();
    applyRigAtTime(window.__CAPCRAFT_T || 0, window.__CAPCRAFT_DUR || 4);
  };

  function hookRenderLoop() {
    if (!threeState || !threeState.renderer || threeState.__hooked) return;
    threeState.__hooked = true;
    var renderer = threeState.renderer;
    var origRender = renderer.render.bind(renderer);
    threeState.origRender = origRender;
    renderer.render = function(sc, cam) {
      threeState.renderedThisSeek = true;
      applyRigAtTime(window.__CAPCRAFT_T || 0, window.__CAPCRAFT_DUR || 4);
      return origRender(sc, cam);
    };
  }
  window.__CAPCRAFT_THREE_FLUSH = function() {
    if (threeState && threeState.origRender && threeState.scene && threeState.camera && !threeState.renderedThisSeek) {
      applyRigAtTime(window.__CAPCRAFT_T || 0, window.__CAPCRAFT_DUR || 4);
      threeState.origRender(threeState.scene, threeState.camera);
    }
    if (threeState) threeState.renderedThisSeek = false;
  };

  // -------------------------------------------------------
  // B. SVG / HTML DOM AUTO-RIGGING
  // -------------------------------------------------------
  var domState = null;
  function initDomRigIfNeeded() {
    if (domState || window.__CAPCRAFT_THREE_HOOK) return;
    var cfg = window.__CAPCRAFT_RIG_CFG;
    if (!cfg || !cfg.enabled || cfg.detectedMode !== 'svg_dom') return;

    function findPart(rx) {
      var all = document.querySelectorAll('[id],[class],[data-part],[aria-label]');
      for (var i = 0; i < all.length; i++) {
        var el = all[i];
        var sig = ((el.id || '') + ' ' + (el.getAttribute('class') || '') + ' ' + (el.getAttribute('data-part') || '') + ' ' + (el.getAttribute('aria-label') || '')).toLowerCase();
        if (rx.test(sig)) return el;
      }
      return null;
    }

    var map = {
      head: findPart(/(kepala|head|wajah|face)/),
      torso: findPart(/(badan|tubuh|torso|body|dada|chest)/),
      leftArm: findPart(/((lengan|tangan|arm|hand).*(kiri|left|_l\b|-l\b)|(kiri|left).*(lengan|tangan|arm|hand))/),
      rightArm: findPart(/((lengan|tangan|arm|hand).*(kanan|right|_r\b|-r\b)|(kanan|right).*(lengan|tangan|arm|hand))/),
      leftLeg: findPart(/((kaki|paha|betis|sepatu|leg|foot).*(kiri|left|_l\b|-l\b)|(kiri|left).*(kaki|paha|betis|sepatu|leg|foot))/),
      rightLeg: findPart(/((kaki|paha|betis|sepatu|leg|foot).*(kanan|right|_r\b|-r\b)|(kanan|right).*(kaki|paha|betis|sepatu|leg|foot))/)
    };
    var rootEl = findPart(/(karakter|character|hero|avatar)/) || document.querySelector('svg') || document.body;
    var entries = Object.keys(map).filter(function(k) { return !!map[k]; });
    if (entries.length === 0) return;

    entries.forEach(function(k) {
      var el = map[k];
      el.style.transformBox = 'fill-box';
      el.style.transformOrigin = k === 'head' ? '50% 85%' : (k === 'torso' ? '50% 50%' : '50% 10%');
    });
    domState = { root: rootEl, parts: map };
  }

  function applyRigAtTime(t, dur) {
    var cfg = window.__CAPCRAFT_RIG_CFG;
    if (!cfg || !cfg.enabled) return;

    var preset = cfg.preset || 'none';
    var speed = Number(cfg.speed) || 1.0;
    var stride = deg(cfg.strideDeg != null ? cfg.strideDeg : 26);
    var wave = deg(cfg.waveDeg != null ? cfg.waveDeg : 22);
    var pose = cfg.manualPoseDeg || {};
    var p = dur > 0 ? Math.max(0, Math.min(1, t / dur)) : 0;
    var ph = t * 6.4 * speed;

    var doWalk = (preset === 'walk' || preset === 'walk_wave');
    var doWave = (preset === 'wave' || preset === 'walk_wave');
    var doIdle = (preset === 'idle' || doWalk || doWave);

    if (threeState && threeState.handles) {
      var h = threeState.handles;
      var H = threeState.H || 1.75;
      var breath = doIdle ? Math.sin(t * 2.0 * speed) : 0;

      // Reset all joints cleanly first
      ['head','torso','leftArm','rightArm','leftElbow','rightElbow','leftLeg','rightLeg','leftKnee','rightKnee'].forEach(function(k) {
        if (h[k]) h[k].rotation.set(0, 0, 0);
      });
      if (h.root) {
        h.root.position.copy(threeState.baseRootPos);
        if (doWalk) {
          h.root.position.y += Math.abs(Math.sin(ph)) * (H * 0.022);
        }
        if (cfg.walkForward && doWalk) {
          h.root.position.x += (-0.65 + p * 1.30);
        }
      }

      if (h.torso) {
        h.torso.rotation.x = (doWalk ? 0.05 : 0) + breath * 0.02 + deg(pose.torso);
        h.torso.rotation.y = doWalk ? Math.sin(ph) * 0.07 : 0;
      }
      if (h.head) {
        h.head.rotation.x = breath * 0.025 + deg(pose.head);
        h.head.rotation.z = doWave ? Math.sin(t * 2.8 * speed) * 0.05 : 0;
      }

      // Legs
      var lLegSwing = doWalk ? -Math.sin(ph) * stride : 0;
      var rLegSwing = doWalk ? Math.sin(ph) * stride : 0;
      var lKneeBend = doWalk ? Math.max(0, Math.sin(ph + 0.6)) * (stride * 1.15) : 0;
      var rKneeBend = doWalk ? Math.max(0, -Math.sin(ph + 0.6)) * (stride * 1.15) : 0;

      if (h.leftLeg) h.leftLeg.rotation.x = lLegSwing + deg(pose.leftLeg);
      if (h.rightLeg) h.rightLeg.rotation.x = rLegSwing + deg(pose.rightLeg);
      if (h.leftKnee) h.leftKnee.rotation.x = lKneeBend + deg(pose.leftKnee);
      if (h.rightKnee) h.rightKnee.rotation.x = rKneeBend + deg(pose.rightKnee);

      // Left Arm (screen left / -X)
      if (h.leftArm) {
        h.leftArm.rotation.x = (doWalk ? Math.sin(ph) * stride * 0.85 : 0) + deg(pose.leftArm);
        h.leftArm.rotation.z = -0.05;
      }
      if (h.leftElbow) {
        h.leftElbow.rotation.x = (doWalk ? -0.28 - Math.max(0, -Math.sin(ph)) * 0.25 : -0.10) + deg(pose.leftElbow);
      }

      // Right Arm (screen right / +X): raises up and waves when doWave!
      if (h.rightArm) {
        if (doWave) {
          h.rightArm.rotation.z = 2.28 + Math.sin(t * 7.5 * speed) * (wave * 0.45);
          h.rightArm.rotation.x = -0.18 + deg(pose.rightArm);
        } else {
          h.rightArm.rotation.x = (doWalk ? -Math.sin(ph) * stride * 0.85 : 0) + deg(pose.rightArm);
          h.rightArm.rotation.z = 0.05;
        }
      }
      if (h.rightElbow) {
        if (doWave) {
          h.rightElbow.rotation.z = 0.25 + Math.sin(t * 9.5 * speed + 0.4) * wave;
          h.rightElbow.rotation.x = -0.22 + deg(pose.rightElbow);
        } else {
          h.rightElbow.rotation.x = (doWalk ? -0.28 - Math.max(0, Math.sin(ph)) * 0.25 : -0.10) + deg(pose.rightElbow);
        }
      }
    }

    initDomRigIfNeeded();
    if (domState && domState.parts) {
      var m = domState.parts;
      var sDeg = Number(cfg.strideDeg != null ? cfg.strideDeg : 26);
      var wDeg = Number(cfg.waveDeg != null ? cfg.waveDeg : 22);
      var lLegD = (doWalk ? Math.sin(ph) * sDeg : 0) + (Number(pose.leftLeg) || 0);
      var rLegD = (doWalk ? -Math.sin(ph) * sDeg : 0) + (Number(pose.rightLeg) || 0);
      var lArmD = (doWalk ? -Math.sin(ph) * sDeg * 0.8 : 0) + (Number(pose.leftArm) || 0);
      var rArmD = (doWave ? (-132 + Math.sin(t * 8.5 * speed) * wDeg) : (doWalk ? Math.sin(ph) * sDeg * 0.8 : 0)) + (Number(pose.rightArm) || 0);
      var headD = (doIdle ? Math.sin(t * 2 * speed) * 3 : 0) + (Number(pose.head) || 0);
      var torsoD = (doIdle ? Math.sin(t * 2 * speed) * 2 : 0) + (Number(pose.torso) || 0);

      if (m.head) m.head.style.transform = 'rotate(' + headD + 'deg)';
      if (m.torso) m.torso.style.transform = 'rotate(' + torsoD + 'deg)';
      if (m.leftArm) m.leftArm.style.transform = 'rotate(' + lArmD + 'deg)';
      if (m.rightArm) m.rightArm.style.transform = 'rotate(' + rArmD + 'deg)';
      if (m.leftLeg) m.leftLeg.style.transform = 'rotate(' + lLegD + 'deg)';
      if (m.rightLeg) m.rightLeg.style.transform = 'rotate(' + rLegD + 'deg)';
      if (domState.root) {
        var bounceY = doWalk ? -Math.abs(Math.sin(ph)) * 10 : 0;
        var shiftX = (cfg.walkForward && doWalk) ? (-90 + p * 180) : 0;
        domState.root.style.transform = 'translate(' + shiftX + 'px,' + bounceY + 'px)';
      }
    }
  }

  window.__CAPCRAFT_APPLY_RIG = applyRigAtTime;
})();
</script>
""".trimIndent()
    }

    /**
     * Option 2: Uses the configured Gemini model (`GeminiRestClient`) to structurally separate
     * and refactor complex or custom HTML/Three.js/SVG character code into clean pivot groups.
     */
    suspend fun refactorWithAi(context: Context, htmlCode: String): Result<String> {
        val apiKey = ApiKeyStore.getApiKey(context)
        if (!GeminiRestClient.isApiKeyConfigured(apiKey)) {
            return Result.failure(IllegalStateException("API key Gemini belum diisi. Atur dulu di AI Studio / AI Director."))
        }
        if (htmlCode.length > 90_000) {
            return Result.failure(IllegalStateException("Kode HTML terlalu panjang (> 90 KB) untuk diproses AI sekaligus."))
        }
        val modelId = ApiKeyStore.getSelectedModelId(context)
        val sysPrompt = """
You are an expert 3D/2D Web Character Rigging Engineer (Three.js, SVG, HTML/CSS).
Refactor the user's HTML character file so every limb is cleanly separated into hierarchical anatomical pivot groups WITHOUT changing the visual look, colors, textures, or transparent background.

Rules:
1. Keep ALL existing geometry, materials, lights, and transparent background intact.
2. Separate and wrap limbs into pivot groups at anatomical joints:
   - For Three.js: split single-mesh arms at the elbow and legs at the knee if needed, wrap into THREE.Group pivots centered at shoulder/elbow/hip/knee/waist/neck, and assign `window.__CAPCRAFT_RIG_HANDLES = { root, head, torso, leftArm, rightArm, leftElbow, rightElbow, leftLeg, rightLeg, leftKnee, rightKnee }`.
   - For SVG/HTML: separate elements into `<g>` or `<div>` with `data-cc-part` values (`head`, `torso`, `leftArm`, `rightArm`, `leftLeg`, `rightLeg`) and CSS `transform-box: fill-box; transform-origin` at each joint.
3. Keep `renderer.render(scene, camera)` inside `animate()` and ensure `window.renderFrame = function(t, dur, p) { ... }` updates cleanly if applicable.
4. Output ONLY the complete, valid HTML document (starting with `<!DOCTYPE html>`), with NO markdown fences and NO extra explanation.
""".trimIndent()

        val result = GeminiRestClient.generateText(
            apiKey = apiKey,
            modelId = modelId,
            systemInstruction = sysPrompt,
            userPrompt = "Rapikan dan pisahkan sendi rigging pada HTML karakter berikut:\n\n$htmlCode",
            maxOutputTokens = 16384,
        )
        return result.mapCatching { raw ->
            val cleaned = raw.trim()
                .removePrefix("```html")
                .removePrefix("```HTML")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            if (!cleaned.contains("<html", ignoreCase = true) &&
                !cleaned.contains("<svg", ignoreCase = true) &&
                !cleaned.contains("<script", ignoreCase = true)
            ) {
                throw IllegalStateException("Respons AI bukan HTML yang valid.")
            }
            cleaned
        }
    }
}
