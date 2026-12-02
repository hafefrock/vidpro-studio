package io.github.vidpro.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import io.github.vidpro.core.AnimBlendMode
import io.github.vidpro.core.AnimCameraPreset
import io.github.vidpro.core.AnimCanvasRatio
import io.github.vidpro.core.AnimFrameSpec
import io.github.vidpro.core.AnimFxPreset
import io.github.vidpro.core.AnimLayerEffect
import io.github.vidpro.core.AnimLayerSpec
import io.github.vidpro.core.AnimTweenEasing
import io.github.vidpro.core.CharacterAppearance
import io.github.vidpro.core.CharacterArtCache
import io.github.vidpro.core.CharacterSpec
import io.github.vidpro.core.CharacterStore
import io.github.vidpro.core.FrameAnimEngine
import io.github.vidpro.core.FrameAnimSpec
import io.github.vidpro.core.FrameAnimTimelineOps
import io.github.vidpro.core.MOTION_PRESETS
import io.github.vidpro.core.MobileSession
import io.github.vidpro.core.TranscriptLine
import io.github.vidpro.core.createProject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

enum class BlueprintKind(val label: String) {
    FRAME_ANIM("Frame-by-Frame"),
    PROCEDURAL_SCENE("Scene Prosedural"),
    CHARACTER_RIG("Character Rig 2D"),
    STORYBOARD("Storyboard Multi-Scene"),
}

data class ParsedDirectorBlueprint(
    val id: String = UUID.randomUUID().toString().take(8),
    val kind: BlueprintKind,
    val title: String,
    val summary: String,
    val warnings: List<String>,
    val rawJson: String,
    val featureBadges: List<String> = emptyList(),
) {
    val isClean: Boolean get() = warnings.isEmpty()
}

data class StoryboardProjectResult(
    val projectPath: String,
    val sceneCount: Int,
    val totalDurationSec: Float,
    val dubbingCount: Int = 0,
    val sfxCount: Int = 0,
    val transitionCount: Int = 0,
)

data class ParsedHtmlDeliverable(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val lineCount: Int,
    val rawHtml: String,
)

private data class ScenePoseValues(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val r: Float,
    val scale: Float,
    val rotationDeg: Float,
    val opacity: Float,
    val x2: Float,
    val y2: Float,
)

private data class SceneElementTrack(
    val type: String, // circle, rect, line, text, stickman
    val layerIndex: Int,
    val startFrame: Int,
    val endFrame: Int,
    val color: Int,
    val strokeColor: Int?,
    val strokeWidth: Float,
    val text: String,
    val easing: AnimTweenEasing,
    val controlPoint: Pair<Float, Float>?,
    val from: ScenePoseValues,
    val to: ScenePoseValues,
)

/**
 * Extracts, validates, revises, and materializes AI Director & Agent Antigravity
 * blueprints (FrameAnimSpec, Procedural Scene tracks, Character Rig 2D,
 * Multi-Scene Storyboards, and self-contained HTML5 apps/games).
 */
object SceneBlueprintBuilder {
    private val jsonFenceRegex = Regex("""```(?:json)?\s*([\s\S]*?)\s*```""", RegexOption.IGNORE_CASE)
    private val htmlFenceRegex = Regex("""```(?:html)?\s*([\s\S]*?)\s*```""", RegexOption.IGNORE_CASE)
    private val htmlTitleRegex = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    fun extractHtmlBlocksFromMessage(messageText: String): List<ParsedHtmlDeliverable> {
        if (messageText.isBlank()) return emptyList()
        val results = mutableListOf<ParsedHtmlDeliverable>()
        htmlFenceRegex.findAll(messageText).forEachIndexed { idx, match ->
            val fullHeader = match.value.lineSequence().firstOrNull().orEmpty().lowercase()
            val code = match.groupValues[1].trim()
            val looksHtml = fullHeader.contains("html") ||
                code.startsWith("<!doctype", ignoreCase = true) ||
                code.startsWith("<html", ignoreCase = true) ||
                (code.contains("<canvas", ignoreCase = true) && code.contains("<script", ignoreCase = true))
            if (looksHtml && code.isNotEmpty()) {
                val parsedTitle = htmlTitleRegex.find(code)?.groupValues?.getOrNull(1)
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    ?.take(36)
                    .orEmpty()
                val title = parsedTitle.ifBlank { "HTML5 Antigravity ${idx + 1}" }
                results.add(
                    ParsedHtmlDeliverable(
                        title = title,
                        lineCount = code.lines().size,
                        rawHtml = code,
                    ),
                )
            }
        }
        return results
    }

    fun parseBlueprintsFromMessage(messageText: String): List<ParsedDirectorBlueprint> {
        if (messageText.isBlank()) return emptyList()
        val candidates = mutableListOf<String>()
        jsonFenceRegex.findAll(messageText).forEach { m ->
            val block = m.groupValues[1].trim()
            if (block.startsWith("{")) candidates.add(block)
        }
        if (candidates.isEmpty()) {
            val trimmed = messageText.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                candidates.add(trimmed)
            }
        }
        return candidates.mapIndexedNotNull { idx, raw -> validateJson(raw, idx) }
    }

    fun buildRevisionContextSummary(spec: CharacterSpec): String {
        val out = JSONObject()
            .put("id", spec.id)
            .put("name", spec.name)
            .put("mode", spec.mode)

        if (spec.mode == "rig" || spec.frameAnim == null) {
            out.put("motionPreset", spec.motionPreset)
                .put("speed", spec.speed.toDouble())
                .put("loopDurationSec", spec.loopDurationSec.toDouble())
                .put("appearance", spec.appearance.toJson())
                .put("basePose", spec.basePose.toJson())
            val kfArr = JSONArray()
            spec.keyframes.take(12).forEach { kf -> kfArr.put(kf.toJson()) }
            out.put("keyframes", kfArr)
        } else {
            val fa = spec.frameAnim
            out.put("ratioId", fa.ratioId)
                .put("fps", fa.fps)
                .put("paperColor", fa.paperColor)
                .put("cameraPresetId", fa.cameraPresetId)
                .put("cameraIntensity", fa.cameraIntensity.toDouble())
                .put("fxPresetId", fa.fxPresetId)
                .put("fxIntensity", fa.fxIntensity.toDouble())
                .put("frameCount", fa.frames.size)
            val layersArr = JSONArray()
            fa.layers.forEach { l ->
                layersArr.put(
                    JSONObject()
                        .put("name", l.name)
                        .put("blendModeId", l.blendModeId)
                        .put("effectId", l.effectId)
                        .put("opacity", l.opacity.toDouble()),
                )
            }
            out.put("layers", layersArr)
        }
        return out.toString(2)
    }

    private fun validateJson(raw: String, index: Int): ParsedDirectorBlueprint? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val mode = obj.optString("mode").lowercase().trim()

        val scenesArr = obj.optJSONArray("scenes")
        if (mode == "storyboard" || (scenesArr != null && scenesArr.length() > 0)) {
            return validateStoryboardJson(obj, scenesArr, index)
        }

        val hasRigKeys = mode == "rig" || obj.has("basePose") || obj.has("keyframes") ||
            obj.has("motionPreset") || obj.has("appearance") || obj.has("characterRef")
        val faObj = obj.optJSONObject("frameAnim") ?: obj
        val hasProcedural = faObj.has("elements") || obj.has("elements") || faObj.has("proceduralFrames") || obj.has("proceduralFrames")
        val hasFrameAnimKeys = mode == "frame_anim" || obj.has("frameAnim") || hasProcedural ||
            faObj.has("ratioId") || faObj.has("fxPresetId") || faObj.has("cameraPresetId") || faObj.has("frames")

        if (!hasRigKeys && !hasFrameAnimKeys) return null

        val warnings = mutableListOf<String>()
        if (mode != "frame_anim" && !hasFrameAnimKeys && hasRigKeys) {
            val name = obj.optString("name").ifBlank { "Rig AI ${index + 1}" }
            val motion = obj.optString("motionPreset", "custom")
            if (motion != "custom" && MOTION_PRESETS.none { it.first == motion }) {
                warnings.add("motionPreset '$motion' tidak dikenal, akan memakai 'custom'.")
            }
            val kfCount = obj.optJSONArray("keyframes")?.length() ?: 2
            val speed = obj.optDouble("speed", 1.0)
            val dur = obj.optDouble("loopDurationSec", 2.4)
            val charRef = obj.optString("characterRef").trim()
            val badges = if (charRef.isNotBlank()) listOf("Locker: $charRef") else emptyList()
            val summary = "Rig 2D • Gerak: $motion • $kfCount keyframe • ${"%.1f".format(dur)}d (${"%.1f".format(speed)}x)"
            return ParsedDirectorBlueprint(
                kind = BlueprintKind.CHARACTER_RIG,
                title = name,
                summary = summary,
                warnings = warnings,
                rawJson = obj.toString(2),
                featureBadges = badges,
            )
        }

        val ratioId = faObj.optString("ratioId", "1:1")
        if (AnimCanvasRatio.entries.none { it.id == ratioId }) {
            warnings.add("ratioId '$ratioId' diganti ke default 1:1.")
        }
        val camId = faObj.optString("cameraPresetId", "none")
        if (AnimCameraPreset.entries.none { it.id == camId }) {
            warnings.add("cameraPresetId '$camId' tidak dikenal.")
        }
        val fxId = faObj.optString("fxPresetId", "none")
        if (AnimFxPreset.entries.none { it.id == fxId }) {
            warnings.add("fxPresetId '$fxId' tidak dikenal.")
        }
        val layersArr = faObj.optJSONArray("layers")
        if (layersArr != null) {
            for (i in 0 until layersArr.length()) {
                val lo = layersArr.optJSONObject(i) ?: continue
                val blend = lo.optString("blendModeId", "normal")
                if (AnimBlendMode.entries.none { it.id == blend }) {
                    warnings.add("blendModeId '$blend' pada layer ${i + 1} memakai normal.")
                }
                val eff = lo.optString("effectId", "none")
                if (AnimLayerEffect.entries.none { it.id == eff }) {
                    warnings.add("effectId '$eff' pada layer ${i + 1} memakai none.")
                }
            }
        }

        val frameCount = (faObj.optJSONArray("frames")?.length() ?: obj.optInt("frameCount", 0))
            .let { if (it > 0) it else faObj.optJSONArray("proceduralFrames")?.length() ?: 8 }
        val fps = faObj.optInt("fps", 12).coerceIn(2, 24)
        val elemCount = (faObj.optJSONArray("elements") ?: obj.optJSONArray("elements"))?.length() ?: 0
        val title = obj.optString("name").ifBlank {
            if (hasProcedural) "Scene AI ${index + 1}" else "Animasi AI ${index + 1}"
        }
        val kind = if (hasProcedural) BlueprintKind.PROCEDURAL_SCENE else BlueprintKind.FRAME_ANIM
        val camLabel = AnimCameraPreset.fromId(camId).shortLabel
        val fxLabel = AnimFxPreset.fromId(fxId).shortLabel
        val summary = buildString {
            append("${AnimCanvasRatio.fromId(ratioId).id} • $fps FPS • $frameCount frame")
            if (elemCount > 0) append(" • $elemCount objek")
            if (camId != "none") append(" • Cam: $camLabel")
            if (fxId != "none") append(" • FX: $fxLabel")
        }

        return ParsedDirectorBlueprint(
            kind = kind,
            title = title,
            summary = summary,
            warnings = warnings,
            rawJson = obj.toString(2),
        )
    }

    private fun validateStoryboardJson(
        obj: JSONObject,
        scenesArr: JSONArray?,
        index: Int,
    ): ParsedDirectorBlueprint? {
        if (scenesArr == null || scenesArr.length() == 0) return null
        val warnings = mutableListOf<String>()
        val ratioId = obj.optString("ratioId", "9:16")
        if (AnimCanvasRatio.entries.none { it.id == ratioId }) {
            warnings.add("ratioId '$ratioId' diganti ke 1:1.")
        }
        var totalDurSec = 0.0
        var dubbingCount = 0
        var transitionCount = 0
        var sfxCount = 0
        var usesLocker = obj.optString("characterRef").isNotBlank()

        val validCount = scenesArr.length().coerceAtMost(8)
        if (scenesArr.length() > 8) {
            warnings.add("Maksimal 8 scene akan dimasukkan ke proyek video.")
        }
        for (i in 0 until validCount) {
            val so = scenesArr.optJSONObject(i) ?: continue
            totalDurSec += so.optDouble("durationSec", 2.0).coerceIn(0.5, 15.0)
            val camId = so.optString("cameraPresetId", "none")
            if (camId != "none" && AnimCameraPreset.entries.none { it.id == camId }) {
                warnings.add("Scene ${i + 1}: cameraPresetId '$camId' tidak dikenal.")
            }
            val fxId = so.optString("fxPresetId", "none")
            if (fxId != "none" && AnimFxPreset.entries.none { it.id == fxId }) {
                warnings.add("Scene ${i + 1}: fxPresetId '$fxId' tidak dikenal.")
            }
            val dialogue = so.optString("dialogue").ifBlank { so.optString("narration") }.trim()
            if (dialogue.isNotEmpty()) {
                dubbingCount++
                val vId = so.optInt("voiceId", 1)
                if (vId !in 1..7) {
                    warnings.add("Scene ${i + 1}: voiceId $vId di luar 1..7 (akan disesuaikan).")
                }
            }
            val transRaw = so.optString("transitionIn", "").trim()
            if (i > 0 && transRaw.isNotEmpty() && !transRaw.equals("none", ignoreCase = true)) {
                if (StoryboardSfxGenerator.mapTransitionId(transRaw).isNotEmpty()) {
                    transitionCount++
                } else {
                    warnings.add("Scene ${i + 1}: transitionIn '$transRaw' tidak dikenal.")
                }
            }
            val sfxRaw = so.optString("sfx", "").trim()
            if (sfxRaw.isNotEmpty() && !sfxRaw.equals("none", ignoreCase = true)) {
                if (StoryboardSfxGenerator.normalizeSfxId(sfxRaw) != "none") {
                    sfxCount++
                } else {
                    warnings.add("Scene ${i + 1}: sfx '$sfxRaw' tidak dikenal.")
                }
            }
            if (so.optString("characterRef").isNotBlank()) usesLocker = true
        }
        val badges = buildList {
            if (dubbingCount > 0) add("Dubbing + Subtitle ($dubbingCount)")
            if (transitionCount > 0) add("Transisi ($transitionCount)")
            if (sfxCount > 0) add("SFX ($sfxCount)")
            if (usesLocker) add("Character Locker")
        }
        val title = obj.optString("name").ifBlank { "Storyboard AI ${index + 1}" }
        val summary = "${AnimCanvasRatio.fromId(ratioId).id} • $validCount scene • ${"%.1f".format(Locale.US, totalDurSec)}d total"
        return ParsedDirectorBlueprint(
            kind = BlueprintKind.STORYBOARD,
            title = title,
            summary = summary,
            warnings = warnings,
            rawJson = obj.toString(2),
            featureBadges = badges,
        )
    }

    fun buildDraftCharacterSpec(
        context: Context,
        blueprint: ParsedDirectorBlueprint,
        targetSpecId: String? = null,
        lockerProfiles: List<LockerCharacterProfile> = CharacterLockerStore.loadAll(context),
    ): CharacterSpec {
        val root = JSONObject(blueprint.rawJson)
        val existing = targetSpecId?.let { CharacterStore.findById(context, it) }
        return buildCharacterFromJsonObject(
            context = context,
            root = root,
            fallbackName = blueprint.title,
            existingTarget = existing,
            lockerProfiles = lockerProfiles,
            fallbackCharacterRef = "",
        ).also { saved ->
            CharacterStore.save(context, saved)
            io.github.vidpro.core.UserAssetStore.registerCharacterAsset(
                context = context,
                spec = saved,
                folder = io.github.vidpro.core.UserAssetStore.FOLDER_AI,
                sourceLabel = "AI Director",
            )
        }
    }

    fun buildStoryboardVideoProject(
        context: Context,
        blueprint: ParsedDirectorBlueprint,
        lockerProfiles: List<LockerCharacterProfile> = CharacterLockerStore.loadAll(context),
    ): StoryboardProjectResult {
        val root = JSONObject(blueprint.rawJson)
        val ratioId = root.optString("ratioId", "9:16")
        val ratio = AnimCanvasRatio.fromId(ratioId)
        val defaultFps = root.optInt("fps", 12).coerceIn(2, 24)
        val defaultPaper = root.optString("paperColor", "#141824").ifBlank { "#141824" }
        val rootCharRef = root.optString("characterRef").trim()
        val defaultVoiceId = root.optInt("voiceId", 1).coerceIn(1, 7)
        val scenesArr = root.optJSONArray("scenes") ?: JSONArray()
        val count = scenesArr.length().coerceIn(1, 8)

        val (projW, projH) = when (ratio) {
            AnimCanvasRatio.PORTRAIT -> 1080u to 1920u
            AnimCanvasRatio.LANDSCAPE -> 1920u to 1080u
            AnimCanvasRatio.SQUARE -> 1080u to 1080u
        }
        val stamp = SimpleDateFormat("MMdd", Locale.US).format(Date())
        val shortTitle = blueprint.title.trim().take(16).ifBlank { "Storyboard" }
        val project = createProject("$stamp-$shortTitle", projW, projH, 30u)

        var cursorUs = 0L
        var inserted = 0
        var dubbingCount = 0
        var sfxCount = 0
        var transitionCount = 0
        val captions = ArrayList<TranscriptLine>()

        val session = MobileSession.open(project.path)
        try {
            val bgColor = if (defaultPaper.startsWith("#")) defaultPaper else "#141824"
            session.setBackground(JSONObject().put("kind", "color").put("color", bgColor).toString())
            val mediaDir = session.projectMediaDir().apply { mkdirs() }

            for (i in 0 until count) {
                val sceneObj = scenesArr.optJSONObject(i) ?: continue
                if (!sceneObj.has("ratioId")) sceneObj.put("ratioId", ratio.id)
                if (!sceneObj.has("fps")) sceneObj.put("fps", defaultFps)
                if (!sceneObj.has("paperColor")) sceneObj.put("paperColor", defaultPaper)

                val sceneName = sceneObj.optString("name").ifBlank { "Scene ${i + 1}" }
                val baseDurSec = sceneObj.optDouble("durationSec", 2.0).coerceIn(0.5, 15.0)
                var durUs = (baseDurSec * 1_000_000.0).toLong().coerceAtLeast(500_000L)

                // 1. Build base character / scene animation spec (with optional Character Locker match)
                var sceneSpec = buildCharacterFromJsonObject(
                    context = context,
                    root = sceneObj,
                    fallbackName = sceneName,
                    existingTarget = null,
                    lockerProfiles = lockerProfiles,
                    fallbackCharacterRef = rootCharRef,
                )

                // 2. Dubbing Suara + Subtitle + Lip-Sync Otomatis
                val dialogue = sceneObj.optString("dialogue").ifBlank { sceneObj.optString("narration") }.trim()
                if (dialogue.isNotEmpty()) {
                    val voiceId = sceneObj.optInt("voiceId", defaultVoiceId).coerceIn(1, 7)
                    val ttsFile = File(mediaDir, "dub-s${i + 1}-${UUID.randomUUID().toString().take(6)}.wav")
                    val ttsDurUs = session.synthesizeSpeechWav(dialogue, voiceId, ttsFile).coerceAtLeast(500_000L)
                    durUs = max(durUs, ttsDurUs + 250_000L)
                    runCatching {
                        io.github.vidpro.core.UserAssetStore.saveGeneratedFile(
                            context = context,
                            srcFile = ttsFile,
                            kind = io.github.vidpro.core.AssetKind.AUDIO_SFX,
                            title = "Dubbing $sceneName",
                            folder = io.github.vidpro.core.UserAssetStore.FOLDER_AI,
                            sourceLabel = "AI Dubbing",
                        )
                    }

                    val peaks = session.extractWaveformPeaks(ttsFile.absolutePath, ttsDurUs, buckets = 48)
                    val importedDub = session.importSound(ttsFile.absolutePath)
                    session.addAudio(importedDub.id, cursorUs)

                    captions.add(TranscriptLine(cursorUs, cursorUs + ttsDurUs, dialogue))
                    sceneSpec = sceneSpec.copy(
                        rigAudioPath = ttsFile.absolutePath,
                        rigAudioTitle = "Dub S${i + 1}",
                        lipSyncEnabled = true,
                        lipSyncPeaks = peaks,
                        loopDurationSec = (durUs / 1_000_000f).coerceIn(0.6f, 15f),
                    )
                    dubbingCount++
                }

                // 3. Efek Suara (SFX) pada batas masuk scene
                val sfxId = StoryboardSfxGenerator.normalizeSfxId(sceneObj.optString("sfx", "none"))
                if (sfxId != "none") {
                    val sfxFile = File(mediaDir, "sfx-$sfxId-${i + 1}-${UUID.randomUUID().toString().take(5)}.wav")
                    StoryboardSfxGenerator.synthesizeSfxWav(sfxId, sfxFile)
                    runCatching {
                        io.github.vidpro.core.UserAssetStore.saveGeneratedFile(
                            context = context,
                            srcFile = sfxFile,
                            kind = io.github.vidpro.core.AssetKind.AUDIO_SFX,
                            title = "SFX $sfxId ($sceneName)",
                            folder = io.github.vidpro.core.UserAssetStore.FOLDER_AI,
                            sourceLabel = "AI SFX",
                        )
                    }
                    val importedSfx = session.importSound(sfxFile.absolutePath)
                    session.addAudio(importedSfx.id, cursorUs)
                    sfxCount++
                }

                // 4. Transisi antar-scene (scene ke-2 dst)
                val transRaw = sceneObj.optString("transitionIn", "").trim()
                val transitionId = if (i > 0) {
                    val mapped = StoryboardSfxGenerator.mapTransitionId(transRaw)
                    if (mapped.isNotEmpty()) {
                        transitionCount++
                    }
                    mapped
                } else {
                    ""
                }

                val savedSpec = CharacterStore.save(context, sceneSpec)
                io.github.vidpro.core.UserAssetStore.registerCharacterAsset(
                    context = context,
                    spec = savedSpec,
                    folder = io.github.vidpro.core.UserAssetStore.FOLDER_AI,
                    sourceLabel = "AI Storyboard",
                )
                session.addCharacterToMain(
                    durationUs = durUs,
                    characterJson = savedSpec.toJson().toString(),
                    name = savedSpec.name,
                    transitionId = transitionId,
                    transitionSec = 0.45,
                )
                cursorUs += durUs
                inserted++
            }

            if (captions.isNotEmpty()) {
                session.addTimedCaptions(captions, replaceExisting = false)
            }
            session.save()
        } finally {
            session.close()
        }

        return StoryboardProjectResult(
            projectPath = project.path,
            sceneCount = inserted,
            totalDurationSec = (cursorUs / 1_000_000f),
            dubbingCount = dubbingCount,
            sfxCount = sfxCount,
            transitionCount = transitionCount,
        )
    }

    private fun buildCharacterFromJsonObject(
        context: Context,
        root: JSONObject,
        fallbackName: String,
        existingTarget: CharacterSpec?,
        lockerProfiles: List<LockerCharacterProfile>,
        fallbackCharacterRef: String,
    ): CharacterSpec {
        val mode = root.optString("mode").lowercase().trim()
        val faJson = root.optJSONObject("frameAnim") ?: root
        val hasProcedural = faJson.has("elements") || root.has("elements") ||
            faJson.has("proceduralFrames") || root.has("proceduralFrames")
        val hasFrameAnimKeys = mode == "frame_anim" || root.has("frameAnim") || hasProcedural ||
            faJson.has("ratioId") || faJson.has("fxPresetId") || faJson.has("cameraPresetId") || faJson.has("frames")
        val hasRigKeys = mode == "rig" || root.has("basePose") || root.has("keyframes") ||
            root.has("motionPreset") || root.has("appearance") || root.has("characterRef")

        val requestedRef = root.optString("characterRef").trim().ifBlank { fallbackCharacterRef }
        val lockerMatch = CharacterLockerStore.findMatch(lockerProfiles, requestedRef)
        val newCharId = existingTarget?.id ?: "char-${UUID.randomUUID().toString().take(8)}"

        if (mode != "frame_anim" && !hasFrameAnimKeys && (hasRigKeys || lockerMatch != null)) {
            val base = CharacterSpec.fromJson(root)
            val safeMotion = if (base.motionPreset == "custom" || MOTION_PRESETS.any { it.first == base.motionPreset }) {
                base.motionPreset
            } else {
                "custom"
            }

            val mergedAppearance = if (lockerMatch != null) {
                val sceneExpr = root.optJSONObject("appearance")?.optString("expression")?.takeIf { it.isNotBlank() }
                lockerMatch.appearance.copy(
                    expression = sceneExpr ?: lockerMatch.appearance.expression,
                )
            } else {
                base.appearance
            }

            val inheritedParts = when {
                existingTarget != null -> existingTarget.parts
                lockerMatch?.sourceCharId != null -> {
                    val srcSpec = CharacterStore.findById(context, lockerMatch.sourceCharId)
                    if (srcSpec != null && srcSpec.hasCustomPartArt()) {
                        CharacterArtCache.copyCharacterParts(context, srcSpec, newCharId)
                    } else {
                        base.parts
                    }
                }
                else -> base.parts
            }

            return base.copy(
                id = newCharId,
                name = root.optString("name").ifBlank { fallbackName }.take(28),
                mode = "rig",
                motionPreset = safeMotion,
                appearance = mergedAppearance,
                parts = inheritedParts,
                rigAudioPath = existingTarget?.rigAudioPath ?: base.rigAudioPath,
                rigAudioTitle = existingTarget?.rigAudioTitle ?: base.rigAudioTitle,
                lipSyncEnabled = existingTarget?.lipSyncEnabled ?: base.lipSyncEnabled,
                lipSyncPeaks = existingTarget?.lipSyncPeaks ?: base.lipSyncPeaks,
            )
        }

        val animDirId = "fa-${UUID.randomUUID().toString().take(8)}"
        val animDir = FrameAnimEngine.animDir(context, animDirId)

        val ratio = AnimCanvasRatio.fromId(faJson.optString("ratioId", existingTarget?.frameAnim?.ratioId ?: "1:1"))
        val fps = faJson.optInt("fps", existingTarget?.frameAnim?.fps ?: 12).coerceIn(2, 24)
        val paperColor = faJson.optString("paperColor", existingTarget?.frameAnim?.paperColor ?: "transparent").ifBlank { "transparent" }
        val camPreset = AnimCameraPreset.fromId(faJson.optString("cameraPresetId", "none"))
        val camIntensity = faJson.optDouble("cameraIntensity", 0.6).toFloat().coerceIn(0f, 1f)
        val fxPreset = AnimFxPreset.fromId(faJson.optString("fxPresetId", "none"))
        val fxIntensity = faJson.optDouble("fxIntensity", 0.65).toFloat().coerceIn(0f, 1f)

        val parsedLayers = parseLayers(faJson.optJSONArray("layers"))
        val elementsArr = faJson.optJSONArray("elements") ?: root.optJSONArray("elements")
        val procFramesArr = faJson.optJSONArray("proceduralFrames") ?: root.optJSONArray("proceduralFrames")
        val rawFramesArr = faJson.optJSONArray("frames")

        val totalFrames = when {
            procFramesArr != null && procFramesArr.length() > 0 -> procFramesArr.length().coerceIn(1, 36)
            rawFramesArr != null && rawFramesArr.length() > 0 -> rawFramesArr.length().coerceIn(1, 36)
            else -> root.optInt("frameCount", 8).coerceIn(1, 36)
        }

        val frames = List(totalFrames) { idx ->
            val fo = rawFramesArr?.optJSONObject(idx)
            AnimFrameSpec(
                id = "f-${UUID.randomUUID().toString().take(6)}",
                holdFrames = fo?.optInt("holdFrames", 1)?.coerceIn(1, 12) ?: 1,
            )
        }

        val tracks = parseElementTracks(elementsArr, totalFrames, parsedLayers.size)

        val spec = FrameAnimSpec(
            animDirId = animDirId,
            animDirPath = animDir.absolutePath,
            ratioId = ratio.id,
            fps = fps,
            paperColor = paperColor,
            cameraPresetId = camPreset.id,
            cameraIntensity = camIntensity,
            fxPresetId = fxPreset.id,
            fxIntensity = fxIntensity,
            layers = parsedLayers,
            frames = frames,
        )

        renderProceduralFramesToDisk(context, spec, frames, parsedLayers, tracks, procFramesArr)
        FrameAnimEngine.rebuildAllComposites(context, spec)

        return CharacterSpec(
            id = newCharId,
            name = root.optString("name").ifBlank { fallbackName }.take(28),
            mode = "frame_anim",
            frameAnim = spec,
            appearance = lockerMatch?.appearance ?: existingTarget?.appearance ?: CharacterAppearance(archetype = "custom", faceOverlayMode = "none"),
        )
    }

    private fun parseLayers(arr: JSONArray?): List<AnimLayerSpec> {
        if (arr == null || arr.length() == 0) {
            return listOf(AnimLayerSpec(id = "l1", name = "Layer 1"))
        }
        return (0 until arr.length().coerceAtMost(6)).map { idx ->
            val lo = arr.optJSONObject(idx) ?: JSONObject()
            AnimLayerSpec(
                id = "l-${UUID.randomUUID().toString().take(6)}",
                name = lo.optString("name", "Layer ${idx + 1}").ifBlank { "Layer ${idx + 1}" },
                visible = lo.optBoolean("visible", true),
                opacity = lo.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
                alphaLock = lo.optBoolean("alphaLock", false),
                blendModeId = AnimBlendMode.fromId(lo.optString("blendModeId", "normal")).id,
                effectId = AnimLayerEffect.fromId(lo.optString("effectId", "none")).id,
            )
        }
    }

    private fun parseElementTracks(
        arr: JSONArray?,
        totalFrames: Int,
        layerCount: Int,
    ): List<SceneElementTrack> {
        if (arr == null || arr.length() == 0) return emptyList()
        val maxFrame = (totalFrames - 1).coerceAtLeast(0)
        return (0 until arr.length().coerceAtMost(32)).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val type = o.optString("type", "circle").lowercase().trim()
            val startF = o.optInt("startFrame", 0).coerceIn(0, maxFrame)
            val endF = o.optInt("endFrame", maxFrame).coerceIn(startF, maxFrame)
            val fromObj = o.optJSONObject("from") ?: o
            val toObj = o.optJSONObject("to") ?: fromObj
            val fromPose = parsePoseValues(fromObj, null)
            val toPose = parsePoseValues(toObj, fromPose)
            val cpObj = o.optJSONObject("controlPoint")
            val cp = if (cpObj != null) {
                cpObj.optDouble("x", ((fromPose.x + toPose.x) * 0.5).toDouble()).toFloat() to
                    cpObj.optDouble("y", ((fromPose.y + toPose.y) * 0.5).toDouble()).toFloat()
            } else {
                null
            }
            val easing = when (o.optString("easing", "ease_in_out").lowercase()) {
                "linear" -> AnimTweenEasing.LINEAR
                "ease_out" -> AnimTweenEasing.EASE_OUT
                else -> AnimTweenEasing.EASE_IN_OUT
            }
            SceneElementTrack(
                type = type,
                layerIndex = o.optInt("layerIndex", 0).coerceIn(0, (layerCount - 1).coerceAtLeast(0)),
                startFrame = startF,
                endFrame = endF,
                color = parseColorInt(o.optString("color", "#00CAE0"), Color.rgb(0, 202, 224)),
                strokeColor = o.optString("strokeColor", "").takeIf { it.isNotBlank() }?.let {
                    parseColorInt(it, Color.WHITE)
                },
                strokeWidth = o.optDouble("strokeWidth", 0.012).toFloat().coerceIn(0.002f, 0.08f),
                text = o.optString("text", ""),
                easing = easing,
                controlPoint = cp,
                from = fromPose,
                to = toPose,
            )
        }
    }

    private fun parsePoseValues(o: JSONObject, fallback: ScenePoseValues?): ScenePoseValues {
        val baseX = fallback?.x ?: 0.5f
        val baseY = fallback?.y ?: 0.5f
        return ScenePoseValues(
            x = o.optDouble("x", baseX.toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
            y = o.optDouble("y", baseY.toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
            w = o.optDouble("w", (fallback?.w ?: 0.2f).toDouble()).toFloat().coerceIn(0.01f, 2f),
            h = o.optDouble("h", (fallback?.h ?: 0.2f).toDouble()).toFloat().coerceIn(0.01f, 2f),
            r = o.optDouble("r", (fallback?.r ?: 0.1f).toDouble()).toFloat().coerceIn(0.01f, 1f),
            scale = o.optDouble("scale", (fallback?.scale ?: 1f).toDouble()).toFloat().coerceIn(0.05f, 5f),
            rotationDeg = o.optDouble("rotationDeg", (fallback?.rotationDeg ?: 0f).toDouble()).toFloat(),
            opacity = o.optDouble("opacity", (fallback?.opacity ?: 1f).toDouble()).toFloat().coerceIn(0f, 1f),
            x2 = o.optDouble("x2", (fallback?.x2 ?: (baseX + 0.2f)).toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
            y2 = o.optDouble("y2", (fallback?.y2 ?: baseY).toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
        )
    }

    private fun renderProceduralFramesToDisk(
        context: Context,
        spec: FrameAnimSpec,
        frames: List<AnimFrameSpec>,
        layers: List<AnimLayerSpec>,
        tracks: List<SceneElementTrack>,
        procFramesArr: JSONArray?,
    ) {
        val cw = spec.canvasW
        val ch = spec.canvasH
        val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        try {
            frames.forEachIndexed { fIdx, frame ->
                val frameProcItems = procFramesArr?.optJSONObject(fIdx)?.optJSONArray("elements")
                layers.forEachIndexed { lIdx, layer ->
                    canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
                    tracks.filter { it.layerIndex == lIdx && fIdx in it.startFrame..it.endFrame }
                        .forEach { tr ->
                            val span = (tr.endFrame - tr.startFrame).coerceAtLeast(1)
                            val rawT = if (tr.endFrame == tr.startFrame) 0f else (fIdx - tr.startFrame).toFloat() / span.toFloat()
                            val t = tr.easing.apply(rawT)
                            val pose = interpolateScenePose(tr.from, tr.to, t, tr.controlPoint)
                            drawPrimitive(canvas, cw.toFloat(), ch.toFloat(), tr, pose)
                        }
                    if (frameProcItems != null && lIdx == 0) {
                        val directTracks = parseElementTracks(frameProcItems, 1, 1)
                        directTracks.forEach { tr ->
                            drawPrimitive(canvas, cw.toFloat(), ch.toFloat(), tr, tr.from)
                        }
                    }
                    val dest = FrameAnimEngine.layerFile(context, spec.animDirId, frame.id, layer.id)
                    FrameAnimEngine.saveBitmap(bmp, dest)
                }
            }
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun interpolateScenePose(
        a: ScenePoseValues,
        b: ScenePoseValues,
        t: Float,
        ctrl: Pair<Float, Float>?,
    ): ScenePoseValues {
        val x = if (ctrl != null) FrameAnimTimelineOps.bezierPoint(a.x, ctrl.first, b.x, t) else a.x + (b.x - a.x) * t
        val y = if (ctrl != null) FrameAnimTimelineOps.bezierPoint(a.y, ctrl.second, b.y, t) else a.y + (b.y - a.y) * t
        return ScenePoseValues(
            x = x,
            y = y,
            w = a.w + (b.w - a.w) * t,
            h = a.h + (b.h - a.h) * t,
            r = a.r + (b.r - a.r) * t,
            scale = a.scale + (b.scale - a.scale) * t,
            rotationDeg = a.rotationDeg + (b.rotationDeg - a.rotationDeg) * t,
            opacity = (a.opacity + (b.opacity - a.opacity) * t).coerceIn(0f, 1f),
            x2 = a.x2 + (b.x2 - a.x2) * t,
            y2 = a.y2 + (b.y2 - a.y2) * t,
        )
    }

    private fun drawPrimitive(
        c: Canvas,
        w: Float,
        h: Float,
        tr: SceneElementTrack,
        p: ScenePoseValues,
    ) {
        val alphaInt = (p.opacity * 255f).toInt().coerceIn(0, 255)
        if (alphaInt <= 1) return
        val unit = min(w, h)
        val cx = p.x * w
        val cy = p.y * h

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tr.color
            alpha = alphaInt
            style = Paint.Style.FILL
        }
        val strokePaint = tr.strokeColor?.let { sc ->
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = sc
                alpha = alphaInt
                style = Paint.Style.STROKE
                strokeWidth = (tr.strokeWidth * unit).coerceAtLeast(2f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        }

        c.save()
        if (tr.type != "line") {
            c.translate(cx, cy)
            c.rotate(p.rotationDeg)
            c.scale(p.scale, p.scale)
        }
        when (tr.type) {
            "rect", "box" -> {
                val rw = p.w * w * 0.5f
                val rh = p.h * h * 0.5f
                val rect = RectF(-rw, -rh, rw, rh)
                val corner = min(rw, rh) * 0.16f
                c.drawRoundRect(rect, corner, corner, fillPaint)
                strokePaint?.let { c.drawRoundRect(rect, corner, corner, it) }
            }
            "line" -> {
                val linePaint = strokePaint ?: Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = tr.color
                    alpha = alphaInt
                    style = Paint.Style.STROKE
                    strokeWidth = (tr.strokeWidth * unit).coerceAtLeast(3f)
                    strokeCap = Paint.Cap.ROUND
                }
                c.drawLine(cx, cy, p.x2 * w, p.y2 * h, linePaint)
            }
            "text" -> {
                if (tr.text.isNotBlank()) {
                    val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = tr.color
                        alpha = alphaInt
                        textAlign = Paint.Align.CENTER
                        textSize = (p.h * h * 0.45f).coerceIn(16f, unit * 0.25f)
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    strokePaint?.let { sp ->
                        val outline = Paint(txtPaint).apply {
                            style = Paint.Style.STROKE
                            color = sp.color
                            strokeWidth = sp.strokeWidth
                        }
                        c.drawText(tr.text, 0f, txtPaint.textSize * 0.35f, outline)
                    }
                    c.drawText(tr.text, 0f, txtPaint.textSize * 0.35f, txtPaint)
                }
            }
            "stickman" -> {
                val limbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = tr.color
                    alpha = alphaInt
                    style = Paint.Style.STROKE
                    strokeWidth = (unit * 0.018f).coerceAtLeast(4f)
                    strokeCap = Paint.Cap.ROUND
                }
                val headR = p.r * unit * 0.42f
                c.drawCircle(0f, -headR * 2.1f, headR, fillPaint)
                c.drawLine(0f, -headR * 1.6f, 0f, headR * 0.9f, limbPaint)
                c.drawLine(-headR * 1.2f, -headR * 0.7f, headR * 1.2f, -headR * 0.7f, limbPaint)
                c.drawLine(0f, headR * 0.9f, -headR * 0.9f, headR * 2.6f, limbPaint)
                c.drawLine(0f, headR * 0.9f, headR * 0.9f, headR * 2.6f, limbPaint)
            }
            else -> {
                val rad = (p.r * unit).coerceAtLeast(4f)
                c.drawCircle(0f, 0f, rad, fillPaint)
                strokePaint?.let { c.drawCircle(0f, 0f, rad, it) }
            }
        }
        c.restore()
    }

    private fun parseColorInt(hex: String, fallback: Int): Int =
        runCatching { Color.parseColor(hex.trim()) }.getOrDefault(fallback)
}
