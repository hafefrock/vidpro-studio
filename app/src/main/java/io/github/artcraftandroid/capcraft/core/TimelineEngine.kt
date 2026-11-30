package io.github.artcraftandroid.capcraft.core

import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin timeline document engine supporting immutable views, atomic batch commands,
 * gesture-folded undo/redo, main-track packing with linkage, keyframes, and captions.
 */
internal class TimelineEngine(val projectPath: String) {
    private val lock = Any()
    private val docFile = File(projectPath, "concat.json")
    private var doc: JSONObject = loadOrCreate()
    private var revision: ULong = 1uL
    private var lastCreatedId: String = ""

    private data class UndoEntry(val label: String, val snapshot: String)

    private val undoStack = ArrayList<UndoEntry>()
    private val redoStack = ArrayList<UndoEntry>()
    private var activeGesture: String? = null

    private fun loadOrCreate(): JSONObject {
        val loaded = runCatching {
            if (docFile.isFile) JSONObject(docFile.readText()) else null
        }.getOrNull()
        val d = loaded ?: newEmptyDocument(File(projectPath).name)
        ensureBaseStructure(d)
        VideoProxyManager.ensureProjectProxies(projectPath, d)
        return d
    }

    private fun ensureBaseStructure(d: JSONObject) {
        if (!d.has("tracks") || d.optJSONArray("tracks") == null) {
            d.put("tracks", JSONArray())
        }
        val tracks = d.getJSONArray("tracks")
        var hasMain = false
        for (i in 0 until tracks.length()) {
            if (tracks.optJSONObject(i)?.optString("kind") == "main") {
                hasMain = true
                break
            }
        }
        if (!hasMain) {
            tracks.put(
                0,
                JSONObject()
                    .put("trackId", "main")
                    .put("kind", "main")
                    .put("muted", false)
                    .put("visible", true)
                    .put("allVideos", false)
                    .put("clips", JSONArray()),
            )
        }
        if (!d.has("media") || d.optJSONObject("media") == null) d.put("media", JSONObject())
        if (!d.has("extras") || d.optJSONObject("extras") == null) d.put("extras", JSONObject())
        if (!d.has("fonts") || d.optJSONArray("fonts") == null) d.put("fonts", JSONArray())
        if (!d.has("background") || d.optJSONObject("background") == null) {
            d.put("background", JSONObject().put("kind", "color").put("color", "#000000"))
        }
        if (!d.has("width")) d.put("width", 1080)
        if (!d.has("height")) d.put("height", 1920)
        if (!d.has("fpsNum")) d.put("fpsNum", 30L)
        if (!d.has("fpsDen")) d.put("fpsDen", 1L)
    }

    fun snapshotDoc(): JSONObject = synchronized(lock) { JSONObject(doc.toString()) }

    fun view(): TimelineView = synchronized(lock) { buildView(lastCreatedId) }

    fun save() {
        val serialized = synchronized(lock) { doc.toString(2) }
        val tmp = File(projectPath, "concat.json.tmp")
        tmp.writeText(serialized)
        tmp.renameTo(docFile)
    }

    fun endGesture() = synchronized(lock) {
        activeGesture = null
    }

    fun undoName(): String = synchronized(lock) { undoStack.lastOrNull()?.label.orEmpty() }

    fun redoName(): String = synchronized(lock) { redoStack.lastOrNull()?.label.orEmpty() }

    fun undo(): TimelineView = synchronized(lock) {
        activeGesture = null
        val entry = undoStack.removeLastOrNull() ?: return@synchronized buildView("")
        redoStack.add(UndoEntry(entry.label, doc.toString()))
        doc = JSONObject(entry.snapshot)
        ensureBaseStructure(doc)
        revision++
        lastCreatedId = ""
        buildView("")
    }

    fun redo(): TimelineView = synchronized(lock) {
        activeGesture = null
        val entry = redoStack.removeLastOrNull() ?: return@synchronized buildView("")
        undoStack.add(UndoEntry(entry.label, doc.toString()))
        doc = JSONObject(entry.snapshot)
        ensureBaseStructure(doc)
        revision++
        lastCreatedId = ""
        buildView("")
    }

    private fun pushUndo(label: String, gesture: String? = null) {
        if (gesture != null && gesture == activeGesture && undoStack.isNotEmpty()) {
            return
        }
        activeGesture = gesture
        undoStack.add(UndoEntry(label, doc.toString()))
        if (undoStack.size > 64) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun importMedia(path: String, audioOnly: Boolean = false): MediaInfo {
        val file = File(path)
        val probed = MediaAnalyzer.probe(path)
        val kind = if (audioOnly) "audio" else probed.kind
        val id = "m-" + UUID.randomUUID().toString().take(8)
        synchronized(lock) {
            val mediaMap = doc.getJSONObject("media")
            val entry = JSONObject()
                .put("id", id)
                .put("kind", kind)
                .put("name", file.nameWithoutExtension.ifBlank { file.name })
                .put("path", relativeOrAbs(path))
                .put("durationUs", probed.durationUs)
                .put("width", probed.width)
                .put("height", probed.height)
                .put("hasAudio", probed.hasAudio)
            mediaMap.put(id, entry)
        }
        if (kind == "video") {
            VideoProxyManager.ensureProxyQueued(projectPath, Compositor.resolveMediaPath(projectPath, path), probed.width, probed.height)
        }
        return MediaInfo(
            id = id,
            kind = kind,
            durationUs = probed.durationUs,
            width = probed.width.coerceAtLeast(0).toUInt(),
            height = probed.height.coerceAtLeast(0).toUInt(),
            hasAudio = probed.hasAudio,
        )
    }

    fun addFont(path: String): List<FontFace> {
        val file = File(path)
        val family = file.nameWithoutExtension
            .replace(Regex("[-_](Regular|Bold|Italic|Medium|SemiBold|Light)$", RegexOption.IGNORE_CASE), "")
            .replace('_', ' ')
            .trim()
            .ifBlank { "Custom Font" }
        val stored = relativeOrAbs(path)
        synchronized(lock) {
            val fonts = doc.getJSONArray("fonts")
            var exists = false
            for (i in 0 until fonts.length()) {
                val f = fonts.optJSONObject(i) ?: continue
                if (f.optString("family").equals(family, ignoreCase = true)) {
                    f.put("path", stored)
                    exists = true
                    break
                }
            }
            if (!exists) {
                fonts.put(JSONObject().put("family", family).put("path", stored))
            }
            revision++
        }
        return listOf(FontFace(family, file.absolutePath))
    }

    fun projectFonts(): List<FontFace> = synchronized(lock) {
        val fonts = doc.optJSONArray("fonts") ?: return@synchronized emptyList()
        (0 until fonts.length()).mapNotNull { i ->
            val o = fonts.optJSONObject(i) ?: return@mapNotNull null
            val fam = o.optString("family")
            val p = Compositor.resolveMediaPath(projectPath, o.optString("path"))
            if (fam.isNotEmpty()) FontFace(fam, p) else null
        }
    }

    fun extra(key: String): String = synchronized(lock) {
        val extras = doc.optJSONObject("extras") ?: return@synchronized ""
        if (!extras.has(key) || extras.isNull(key)) return@synchronized ""
        val v = extras.get(key)
        when (v) {
            is JSONObject, is JSONArray -> v.toString()
            else -> v.toString()
        }
    }

    fun setExtra(key: String, value: Any?, label: String = "Edit"): TimelineView = synchronized(lock) {
        pushUndo(label)
        val extras = doc.getJSONObject("extras")
        if (value == null || value === JSONObject.NULL) extras.remove(key) else extras.put(key, value)
        revision++
        buildView("")
    }

    fun setCanvas(width: UInt, height: UInt): TimelineView = synchronized(lock) {
        pushUndo("Aspect ratio")
        doc.put("width", width.toInt().coerceAtLeast(2))
        doc.put("height", height.toInt().coerceAtLeast(2))
        revision++
        buildView("")
    }

    fun background(): String = synchronized(lock) {
        doc.optJSONObject("background")?.toString().orEmpty()
    }

    fun setBackground(json: String): TimelineView = synchronized(lock) {
        pushUndo("Background")
        if (json.isBlank()) {
            doc.put("background", JSONObject().put("kind", "color").put("color", "#000000"))
        } else {
            doc.put("background", JSONObject(json))
        }
        revision++
        buildView("")
    }

    fun clipBackground(clipId: String): String = synchronized(lock) {
        findClip(clipId)?.second?.optJSONObject("background")?.toString().orEmpty()
    }

    fun setClipBackground(clipId: String, json: String): TimelineView = synchronized(lock) {
        pushUndo("Clip background")
        val clip = findClip(clipId)?.second ?: throw MobileException("Clip not found.")
        if (json.isBlank()) clip.remove("background") else clip.put("background", JSONObject(json))
        revision++
        buildView("")
    }

    fun addToMain(mediaIds: List<String>, atUs: Long): TimelineView = synchronized(lock) {
        if (mediaIds.isEmpty()) return@synchronized buildView("")
        pushUndo("Add media")
        val main = mainTrack()
        val mainClips = main.getJSONArray("clips")
        val mediaMap = doc.getJSONObject("media")

        // Insert after the clip overlapping atUs (or append at end if atUs >= total)
        var insertIdx = mainClips.length()
        for (i in 0 until mainClips.length()) {
            val c = mainClips.getJSONObject(i)
            val s = c.optLong("startUs", 0L)
            val d = c.optLong("durationUs", 0L)
            if (atUs < s + d / 2) {
                insertIdx = i
                break
            } else if (atUs < s + d) {
                insertIdx = i + 1
                break
            }
        }

        val list = toList(mainClips)
        var created = ""
        val added = ArrayList<JSONObject>()
        for (mid in mediaIds) {
            val m = mediaMap.optJSONObject(mid) ?: continue
            val clip = newMediaClip(m)
            created = clip.getString("id")
            added.add(clip)
        }
        // Size canvas to first media if timeline was empty
        if (list.isEmpty() && added.isNotEmpty()) {
            val first = added.first()
            val mw = first.optInt("mediaWidth", 0)
            val mh = first.optInt("mediaHeight", 0)
            if (mw > 0 && mh > 0) {
                val aspect = mw.toDouble() / mh.toDouble()
                val (cw, ch) = if (aspect >= 1.0) {
                    val h = (1920.0 / aspect).toInt().coerceAtLeast(2) / 2 * 2
                    1920 to h
                } else {
                    val w = (1920.0 * aspect).toInt().coerceAtLeast(2) / 2 * 2
                    w to 1920
                }
                doc.put("width", cw)
                doc.put("height", ch)
            }
        }
        list.addAll(insertIdx.coerceIn(0, list.size), added)
        replaceClips(main, list)
        packMainAndLink()
        lastCreatedId = created
        revision++
        buildView(created)
    }

    fun addOverlay(mediaId: String, atUs: Long, initialScale: Double = 0.55): TimelineView = synchronized(lock) {
        val m = doc.getJSONObject("media").optJSONObject(mediaId) ?: throw MobileException("Media not found.")
        pushUndo("Add overlay")
        val clip = newMediaClip(m).apply {
            put("startUs", max(0L, atUs))
            put("scale", initialScale.coerceIn(0.05, 8.0))
        }
        val row = findOrAddTrackForClip("overlay", clip.optLong("startUs"), clip.optLong("durationUs"))
        row.getJSONArray("clips").put(clip)
        val cid = clip.getString("id")
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun addAudio(mediaId: String, atUs: Long): TimelineView = synchronized(lock) {
        val m = doc.getJSONObject("media").optJSONObject(mediaId) ?: throw MobileException("Sound not found.")
        pushUndo("Add audio")
        val clip = newMediaClip(m).apply {
            put("kind", "audio")
            put("startUs", max(0L, atUs))
        }
        val row = findOrAddTrackForClip("audio", clip.optLong("startUs"), clip.optLong("durationUs"))
        row.getJSONArray("clips").put(clip)
        val cid = clip.getString("id")
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun addText(atUs: Long, durationUs: Long, styleJson: String): TimelineView = synchronized(lock) {
        pushUndo("Add text")
        val cid = newClipId("txt")
        val textObj = if (styleJson.isNotBlank()) JSONObject(styleJson) else JSONObject().put("content", "Text")
        if (!textObj.has("content") || textObj.optString("content").isEmpty()) textObj.put("content", "Text")
        val dur = durationUs.coerceAtLeast(250_000L)
        val clip = JSONObject()
            .put("id", cid)
            .put("kind", "text")
            .put("name", textObj.optString("content", "Text").take(24))
            .put("startUs", max(0L, atUs))
            .put("durationUs", dur)
            .put("sourceStartUs", 0L)
            .put("mediaDurationUs", dur)
            .put("text", textObj)
            .put("offsetX", 0.0)
            .put("offsetY", 0.0)
            .put("scale", 1.0)
            .put("rotation", 0.0)
            .put("opacity", 1.0)
        val row = findOrAddTrackForClip("text", max(0L, atUs), dur)
        row.getJSONArray("clips").put(clip)
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun addShape(atUs: Long, durationUs: Long, styleJson: String, name: String): TimelineView = synchronized(lock) {
        pushUndo("Add shape")
        val cid = newClipId("shp")
        val shapeObj = if (styleJson.isNotBlank()) JSONObject(styleJson) else JSONObject().put("kind", "square").put("fill", "#ffffff")
        val dur = durationUs.coerceAtLeast(250_000L)
        val clip = JSONObject()
            .put("id", cid)
            .put("kind", "shape")
            .put("name", name.ifBlank { "Shape" })
            .put("startUs", max(0L, atUs))
            .put("durationUs", dur)
            .put("sourceStartUs", 0L)
            .put("mediaDurationUs", dur)
            .put("shape", shapeObj)
            .put("offsetX", 0.0)
            .put("offsetY", 0.0)
            .put("scale", 1.0)
            .put("rotation", 0.0)
            .put("opacity", 1.0)
        val row = findOrAddTrackForClip("text", max(0L, atUs), dur)
        row.getJSONArray("clips").put(clip)
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun addCharacter(atUs: Long, durationUs: Long, characterJson: String, name: String): TimelineView = synchronized(lock) {
        pushUndo("Add character")
        val cid = newClipId("chr")
        val charObj = if (characterJson.isNotBlank()) JSONObject(characterJson) else CharacterSpec().toJson()
        val dur = durationUs.coerceAtLeast(250_000L)
        val clip = JSONObject()
            .put("id", cid)
            .put("kind", "character")
            .put("name", name.ifBlank { charObj.optString("name", "Character") })
            .put("startUs", max(0L, atUs))
            .put("durationUs", dur)
            .put("sourceStartUs", 0L)
            .put("mediaDurationUs", dur)
            .put("character", charObj)
            .put("offsetX", 0.0)
            .put("offsetY", 0.0)
            .put("scale", 0.78)
            .put("rotation", 0.0)
            .put("opacity", 1.0)
        val row = findOrAddTrackForClip("text", max(0L, atUs), dur)
        row.getJSONArray("clips").put(clip)
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun addCharacterToMain(
        durationUs: Long,
        characterJson: String,
        name: String,
        transitionId: String = "",
        transitionSec: Double = 0.45,
    ): TimelineView = synchronized(lock) {
        pushUndo("Add storyboard scene")
        val cid = newClipId("chr")
        val charObj = if (characterJson.isNotBlank()) JSONObject(characterJson) else CharacterSpec().toJson()
        val dur = durationUs.coerceAtLeast(250_000L)
        val main = mainTrack()
        val mainClips = main.getJSONArray("clips")
        val clip = JSONObject()
            .put("id", cid)
            .put("kind", "character")
            .put("name", name.ifBlank { charObj.optString("name", "Scene") })
            .put("startUs", 0L)
            .put("durationUs", dur)
            .put("sourceStartUs", 0L)
            .put("mediaDurationUs", dur)
            .put("character", charObj)
            .put("offsetX", 0.0)
            .put("offsetY", 0.0)
            .put("scale", 1.15)
            .put("rotation", 0.0)
            .put("opacity", 1.0)
        if (transitionId.isNotBlank() && mainClips.length() > 0) {
            clip.put(
                "transitionIn",
                JSONObject()
                    .put("id", transitionId)
                    .put("duration", transitionSec.coerceIn(0.15, 1.5)),
            )
        }
        mainClips.put(clip)
        packMainAndLink()
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun addSticker(mediaId: String, atUs: Long, durationUs: Long): TimelineView = synchronized(lock) {
        val m = doc.getJSONObject("media").optJSONObject(mediaId) ?: throw MobileException("Sticker not found.")
        pushUndo("Add sticker")
        val dur = durationUs.coerceAtLeast(250_000L)
        val clip = newMediaClip(m).apply {
            put("startUs", max(0L, atUs))
            put("durationUs", dur)
            put("scale", 0.35)
        }
        val row = findOrAddTrackForClip("text", max(0L, atUs), dur)
        row.getJSONArray("clips").put(clip)
        val cid = clip.getString("id")
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun addLayer(effectId: String, name: String, atUs: Long, durationUs: Long): TimelineView = synchronized(lock) {
        pushUndo("Add $name")
        val kind = if (effectId.startsWith("lut.") || effectId.startsWith("capcraft.lut") || effectId == "concat.lut") "filter" else "effect"
        val cid = newClipId("fx")
        val dur = durationUs.coerceAtLeast(250_000L)
        val clip = JSONObject()
            .put("id", cid)
            .put("kind", kind)
            .put("name", name.ifBlank { effectId })
            .put("effectId", effectId)
            .put("startUs", max(0L, atUs))
            .put("durationUs", dur)
            .put("sourceStartUs", 0L)
            .put("mediaDurationUs", dur)
            .put("videoEffects", JSONArray().put(JSONObject().put("id", effectId).put("params", JSONObject())))
        val row = findOrAddTrackForClip(kind, max(0L, atUs), dur)
        row.getJSONArray("clips").put(clip)
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun applyCommand(commandJson: String, gesture: String?): TimelineView = synchronized(lock) {
        val cmd = JSONObject(commandJson)
        val op = cmd.optString("op")
        val label = labelForOp(op)
        pushUndo(label, gesture)
        lastCreatedId = ""
        executeOp(cmd)
        revision++
        buildView(lastCreatedId)
    }

    fun applyBatch(commandsJson: String): TimelineView = synchronized(lock) {
        val arr = JSONArray(commandsJson)
        if (arr.length() == 0) return@synchronized buildView("")
        pushUndo("Edit")
        lastCreatedId = ""
        for (i in 0 until arr.length()) {
            executeOp(arr.getJSONObject(i))
        }
        revision++
        buildView(lastCreatedId)
    }

    private fun executeOp(cmd: JSONObject) {
        when (cmd.optString("op")) {
            "batch" -> {
                val arr = cmd.optJSONArray("commands") ?: return
                for (i in 0 until arr.length()) executeOp(arr.getJSONObject(i))
            }
            "updateClip" -> {
                val cid = cmd.optString("clipId")
                val patch = cmd.optJSONObject("patch") ?: return
                val clip = findClip(cid)?.second ?: return
                val keys = patch.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = patch.get(k)
                    if (v === JSONObject.NULL) clip.remove(k) else clip.put(k, v)
                }
            }
            "setTimelineExtra" -> {
                val key = cmd.optString("key")
                val extras = doc.getJSONObject("extras")
                val v = if (cmd.has("value")) cmd.get("value") else JSONObject.NULL
                if (v === JSONObject.NULL) extras.remove(key) else extras.put(key, v)
            }
            "setTrackFlag" -> {
                val tid = cmd.optString("trackId")
                val flag = cmd.optString("flag")
                val value = cmd.optBoolean("value", false)
                val tracks = doc.getJSONArray("tracks")
                for (i in 0 until tracks.length()) {
                    val row = tracks.optJSONObject(i) ?: continue
                    if (row.optString("trackId") == tid) {
                        row.put(flag, value)
                        break
                    }
                }
            }
            "reattachAudio" -> {
                val cid = cmd.optString("clipId")
                val srcClip = findClip(cid)?.second
                srcClip?.put("volume", 1.0)
                val tracks = doc.getJSONArray("tracks")
                for (ti in tracks.length() - 1 downTo 0) {
                    val row = tracks.getJSONObject(ti)
                    val clips = row.optJSONArray("clips") ?: continue
                    val kept = ArrayList<JSONObject>()
                    for (ci in 0 until clips.length()) {
                        val c = clips.getJSONObject(ci)
                        if (c.optString("detachedFrom") != cid) kept.add(c)
                    }
                    replaceClips(row, kept)
                }
                pruneEmptyNonMainTracks()
            }
            "setClipTransform" -> {
                val cid = cmd.optString("clipId")
                val clip = findClip(cid)?.second ?: return
                if (cmd.has("offsetX")) clip.put("offsetX", cmd.getDouble("offsetX"))
                if (cmd.has("offsetY")) clip.put("offsetY", cmd.getDouble("offsetY"))
                if (cmd.has("scale")) clip.put("scale", cmd.getDouble("scale").coerceIn(0.05, 8.0))
                if (cmd.has("rotation")) clip.put("rotation", cmd.getDouble("rotation"))
            }
            "setClipSpeed" -> {
                val cid = cmd.optString("clipId")
                val (row, clip) = findClip(cid) ?: return
                val speed = cmd.optDouble("speed", 1.0).coerceIn(0.1, 32.0)
                val oldSpeed = clip.optDouble("speed", 1.0).coerceAtLeast(0.05)
                val oldDur = clip.optLong("durationUs", 1_000_000L).coerceAtLeast(100_000L)
                val srcSpan = (oldDur * oldSpeed).roundToLong()
                val newDur = (srcSpan / speed).roundToLong().coerceAtLeast(100_000L)
                clip.put("speed", speed)
                clip.remove("speedCurve")
                clip.put("durationUs", newDur)
                if (row.optString("kind") == "main") packMainAndLink()
            }
            "setClipSpeedCurve" -> {
                val cid = cmd.optString("clipId")
                val (row, clip) = findClip(cid) ?: return
                val curve = cmd.optJSONArray("curve") ?: return
                if (curve.length() < 2) return
                var sum = 0.0
                for (i in 0 until curve.length()) {
                    sum += curve.getJSONObject(i).optDouble("speed", 1.0)
                }
                val avgSpeed = (sum / curve.length()).coerceIn(0.1, 16.0)
                val oldSpeed = clip.optDouble("speed", 1.0).coerceAtLeast(0.05)
                val oldDur = clip.optLong("durationUs", 1_000_000L).coerceAtLeast(100_000L)
                val srcSpan = (oldDur * oldSpeed).roundToLong()
                val newDur = (srcSpan / avgSpeed).roundToLong().coerceAtLeast(100_000L)
                clip.put("speedCurve", curve)
                clip.put("speed", avgSpeed)
                clip.put("durationUs", newDur)
                if (row.optString("kind") == "main") packMainAndLink()
            }
            "setClipKey" -> {
                val cid = cmd.optString("clipId")
                val prop = cmd.optString("property")
                val at = cmd.optDouble("at", 0.0).coerceIn(0.0, 1.0)
                val valNum = cmd.optDouble("value", 0.0)
                val ease = cmd.optJSONArray("ease")
                val clip = findClip(cid)?.second ?: return
                val keys = clip.optJSONArray("keys") ?: JSONArray().also { clip.put("keys", it) }
                var updated = false
                for (i in 0 until keys.length()) {
                    val k = keys.getJSONObject(i)
                    if (k.optString("property") == prop && abs(k.optDouble("at", -1.0) - at) <= 0.004) {
                        k.put("at", at)
                        k.put("value", valNum)
                        if (ease != null) k.put("ease", ease)
                        updated = true
                        break
                    }
                }
                if (!updated) {
                    val entry = JSONObject().put("property", prop).put("at", at).put("value", valNum)
                    if (ease != null) entry.put("ease", ease)
                    keys.put(entry)
                }
            }
            "clearClipKeys" -> {
                val cid = cmd.optString("clipId")
                val prop = cmd.optString("property")
                val clip = findClip(cid)?.second ?: return
                val keys = clip.optJSONArray("keys") ?: return
                val next = JSONArray()
                for (i in 0 until keys.length()) {
                    val k = keys.getJSONObject(i)
                    if (k.optString("property") != prop) next.put(k)
                }
                clip.put("keys", next)
            }
            "addCutoutStroke" -> {
                val cid = cmd.optString("clipId")
                val stroke = cmd.optJSONObject("stroke") ?: return
                val clip = findClip(cid)?.second ?: return
                val cutout = clip.optJSONObject("cutout") ?: JSONObject().also { clip.put("cutout", it) }
                cutout.put("mode", "custom")
                val strokes = cutout.optJSONArray("strokes") ?: JSONArray().also { cutout.put("strokes", it) }
                strokes.put(stroke)
            }
        }
    }

    fun delete(clipIds: List<String>): TimelineView = synchronized(lock) {
        if (clipIds.isEmpty()) return@synchronized buildView("")
        pushUndo("Delete")
        val targetSet = clipIds.toSet()
        val tracks = doc.getJSONArray("tracks")
        var touchedMain = false
        for (ti in 0 until tracks.length()) {
            val row = tracks.getJSONObject(ti)
            val clips = row.optJSONArray("clips") ?: continue
            val kept = ArrayList<JSONObject>()
            for (ci in 0 until clips.length()) {
                val c = clips.getJSONObject(ci)
                if (c.optString("id") in targetSet) {
                    if (row.optString("kind") == "main") touchedMain = true
                } else {
                    kept.add(c)
                }
            }
            replaceClips(row, kept)
        }
        if (touchedMain) packMainAndLink()
        pruneEmptyNonMainTracks()
        lastCreatedId = ""
        revision++
        buildView("")
    }

    fun duplicate(clipId: String): TimelineView = synchronized(lock) {
        val (row, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        pushUndo("Duplicate")
        val copy = JSONObject(clip.toString())
        val newId = newClipId("dup")
        copy.put("id", newId)
        val endUs = clip.optLong("startUs", 0L) + clip.optLong("durationUs", 0L)
        if (row.optString("kind") == "main") {
            val list = toList(row.getJSONArray("clips"))
            val idx = list.indexOfFirst { it.optString("id") == clipId }.coerceAtLeast(0)
            list.add(idx + 1, copy)
            replaceClips(row, list)
            packMainAndLink()
        } else {
            copy.put("startUs", endUs)
            val targetRow = findOrAddTrackForClip(row.optString("kind"), endUs, copy.optLong("durationUs"))
            targetRow.getJSONArray("clips").put(copy)
        }
        lastCreatedId = newId
        revision++
        buildView(newId)
    }

    fun split(clipIds: List<String>, atUs: Long): TimelineView = synchronized(lock) {
        if (clipIds.isEmpty()) return@synchronized buildView("")
        pushUndo("Split")
        var created = ""
        var touchedMain = false
        for (cid in clipIds) {
            val (row, clip) = findClip(cid) ?: continue
            val s = clip.optLong("startUs", 0L)
            val d = clip.optLong("durationUs", 0L)
            if (atUs <= s + 50_000L || atUs >= s + d - 50_000L) continue
            val leftDur = atUs - s
            val rightDur = d - leftDur
            val speed = clip.optDouble("speed", 1.0).coerceAtLeast(0.05)
            val srcStart = clip.optLong("sourceStartUs", 0L)
            val rightSrcStart = if (clip.optString("kind") in setOf("image", "text", "shape", "character")) {
                srcStart
            } else {
                srcStart + (leftDur * speed).roundToLong()
            }

            val right = JSONObject(clip.toString())
            val rightId = newClipId("sp")
            right.put("id", rightId)
            right.put("startUs", atUs)
            right.put("durationUs", rightDur)
            right.put("sourceStartUs", rightSrcStart)
            right.remove("transitionIn")

            clip.put("durationUs", leftDur)
            val list = toList(row.getJSONArray("clips"))
            val idx = list.indexOfFirst { it.optString("id") == cid }
            if (idx >= 0) list.add(idx + 1, right) else list.add(right)
            replaceClips(row, list)
            created = rightId
            if (row.optString("kind") == "main") touchedMain = true
        }
        if (touchedMain) packMainAndLink()
        lastCreatedId = created
        revision++
        buildView(created)
    }

    fun trim(clipId: String, left: Boolean, deltaUs: Long): TimelineView = synchronized(lock) {
        val (row, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        pushUndo("Trim", gesture = "trim-$clipId-$left")
        val s = clip.optLong("startUs", 0L)
        val d = clip.optLong("durationUs", 1_000_000L)
        val srcStart = clip.optLong("sourceStartUs", 0L)
        val mediaDur = clip.optLong("mediaDurationUs", d).coerceAtLeast(d)
        val speed = clip.optDouble("speed", 1.0).coerceAtLeast(0.05)
        val isStatic = clip.optString("kind") in setOf("image", "text", "shape", "character", "effect", "filter")

        if (left) {
            val minDelta = if (isStatic) -s else -((srcStart / speed).toLong().coerceAtMost(s.takeIf { row.optString("kind") != "main" } ?: Long.MAX_VALUE / 4))
            val maxDelta = d - 100_000L
            val clamped = deltaUs.coerceIn(if (isStatic && row.optString("kind") == "main") -(d * 2) else minDelta, maxDelta)
            val newDur = (d - clamped).coerceAtLeast(100_000L)
            val actualDelta = d - newDur
            clip.put("durationUs", newDur)
            if (row.optString("kind") != "main") {
                clip.put("startUs", max(0L, s + actualDelta))
            }
            if (!isStatic) {
                clip.put("sourceStartUs", max(0L, srcStart + (actualDelta * speed).roundToLong()))
            }
        } else {
            val maxAdd = if (isStatic) 60_000_000L else max(0L, ((mediaDur - srcStart) / speed).toLong() - d)
            val newDur = (d + deltaUs).coerceIn(100_000L, d + maxAdd)
            clip.put("durationUs", newDur)
        }
        if (row.optString("kind") == "main") packMainAndLink()
        revision++
        buildView("")
    }

    fun reorderMain(clipId: String, toIndex: UInt): TimelineView = synchronized(lock) {
        val main = mainTrack()
        val list = toList(main.getJSONArray("clips"))
        val from = list.indexOfFirst { it.optString("id") == clipId }
        if (from < 0) return@synchronized buildView("")
        val to = toIndex.toInt().coerceIn(0, list.lastIndex)
        if (from == to) return@synchronized buildView("")
        pushUndo("Reorder")
        val item = list.removeAt(from)
        list.add(to, item)
        replaceClips(main, list)
        packMainAndLink()
        revision++
        buildView("")
    }

    fun moveClip(clipId: String, targetTrackId: String, startUs: Long): TimelineView = synchronized(lock) {
        val (srcRow, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        if (srcRow.optString("kind") == "main") return@synchronized buildView("")
        pushUndo("Move", gesture = "move-$clipId")
        val newStart = max(0L, startUs)
        clip.put("startUs", newStart)

        val tracks = doc.getJSONArray("tracks")
        var dstRow: JSONObject? = null
        for (i in 0 until tracks.length()) {
            val t = tracks.getJSONObject(i)
            if (t.optString("trackId") == targetTrackId) {
                dstRow = t
                break
            }
        }
        if (dstRow != null && dstRow !== srcRow && dstRow.optString("kind") == srcRow.optString("kind")) {
            val srcList = toList(srcRow.getJSONArray("clips")).filter { it.optString("id") != clipId }
            replaceClips(srcRow, srcList)
            dstRow.getJSONArray("clips").put(clip)
            pruneEmptyNonMainTracks()
        }
        revision++
        buildView("")
    }

    fun toOverlay(clipId: String): TimelineView = synchronized(lock) {
        val (srcRow, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        if (srcRow.optString("kind") != "main") return@synchronized buildView("")
        pushUndo("Switch to overlay")
        val mainList = toList(srcRow.getJSONArray("clips")).filter { it.optString("id") != clipId }
        replaceClips(srcRow, mainList)
        clip.remove("transitionIn")
        val dst = findOrAddTrackForClip("overlay", clip.optLong("startUs", 0L), clip.optLong("durationUs", 1_000_000L))
        dst.getJSONArray("clips").put(clip)
        packMainAndLink()
        revision++
        buildView("")
    }

    fun toMain(clipId: String): TimelineView = synchronized(lock) {
        val (srcRow, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        if (srcRow.optString("kind") == "main") return@synchronized buildView("")
        pushUndo("Switch to main track")
        val srcList = toList(srcRow.getJSONArray("clips")).filter { it.optString("id") != clipId }
        replaceClips(srcRow, srcList)
        val main = mainTrack()
        main.getJSONArray("clips").put(clip)
        packMainAndLink()
        pruneEmptyNonMainTracks()
        revision++
        buildView("")
    }

    fun extractAudio(clipId: String): TimelineView = synchronized(lock) {
        val (_, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        if (!clip.optBoolean("hasAudio", clip.optString("kind") == "video")) {
            throw MobileException("This clip has no sound to extract.")
        }
        pushUndo("Extract audio")
        val cid = newClipId("aud")
        val audioClip = JSONObject()
            .put("id", cid)
            .put("kind", "audio")
            .put("mediaId", clip.optString("mediaId"))
            .put("name", clip.optString("name", "Audio"))
            .put("path", clip.optString("path"))
            .put("startUs", clip.optLong("startUs", 0L))
            .put("durationUs", clip.optLong("durationUs", 1_000_000L))
            .put("sourceStartUs", clip.optLong("sourceStartUs", 0L))
            .put("mediaDurationUs", clip.optLong("mediaDurationUs", clip.optLong("durationUs", 1_000_000L)))
            .put("hasAudio", true)
            .put("volume", clip.optDouble("volume", 1.0))
            .put("speed", clip.optDouble("speed", 1.0))
            .put("detachedFrom", clipId)
        clip.put("volume", 0.0)
        val row = findOrAddTrackForClip("audio", audioClip.optLong("startUs"), audioClip.optLong("durationUs"))
        row.getJSONArray("clips").put(audioClip)
        lastCreatedId = cid
        revision++
        buildView(cid)
    }

    fun freeze(clipId: String, atUs: Long): TimelineView = synchronized(lock) {
        val (row, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        val rawPath = Compositor.resolveMediaPath(projectPath, clip.optString("path"))
        val srcUs = Compositor.mapClipSourceUs(clip, atUs)
        val bmp = MediaAnalyzer.decodeSourceBitmap(rawPath, srcUs, 1920, exactSync = true)
            ?: throw MobileException("Could not freeze frame.")
        val outFile = File(mediaFolder(projectPath), "freeze-${UUID.randomUUID().toString().take(8)}.jpg")
        outFile.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        val info = importMedia(outFile.absolutePath, audioOnly = false)

        synchronized(lock) {
            pushUndo("Freeze frame")
            val dur = 3_000_000L
            val mediaObj = doc.getJSONObject("media").getJSONObject(info.id)
            val frozen = newMediaClip(mediaObj).apply { put("durationUs", dur) }
            val fid = frozen.getString("id")
            if (row.optString("kind") == "main") {
                val list = toList(row.getJSONArray("clips"))
                val idx = list.indexOfFirst { it.optString("id") == clipId }.coerceAtLeast(0)
                list.add(idx + 1, frozen)
                replaceClips(row, list)
                packMainAndLink()
            } else {
                frozen.put("startUs", max(0L, atUs))
                findOrAddTrackForClip(row.optString("kind"), max(0L, atUs), dur).getJSONArray("clips").put(frozen)
            }
            lastCreatedId = fid
            revision++
            buildView(fid)
        }
    }

    fun reverse(clipId: String): TimelineView = synchronized(lock) {
        val (_, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
        pushUndo("Reverse")
        val cur = clip.optBoolean("reversed", false)
        clip.put("reversed", !cur)
        revision++
        buildView("")
    }

    fun replaceMedia(clipId: String, path: String): TimelineView {
        val info = importMedia(path, audioOnly = false)
        return synchronized(lock) {
            val (_, clip) = findClip(clipId) ?: throw MobileException("Clip not found.")
            pushUndo("Replace")
            val mediaObj = doc.getJSONObject("media").getJSONObject(info.id)
            clip.put("mediaId", info.id)
            clip.put("path", mediaObj.optString("path"))
            clip.put("name", mediaObj.optString("name"))
            clip.put("mediaDurationUs", info.durationUs)
            clip.put("mediaWidth", info.width.toInt())
            clip.put("mediaHeight", info.height.toInt())
            clip.put("hasAudio", info.hasAudio)
            clip.put("sourceStartUs", 0L)
            if (info.kind == "video" && clip.optLong("durationUs", 0L) > info.durationUs) {
                clip.put("durationUs", info.durationUs)
                packMainAndLink()
            }
            revision++
            buildView("")
        }
    }

    fun restack(clipId: String, step: Int): TimelineView = synchronized(lock) {
        val (srcRow, _) = findClip(clipId) ?: return@synchronized buildView("")
        val tracks = doc.getJSONArray("tracks")
        val idx = (0 until tracks.length()).firstOrNull { tracks.getJSONObject(it) === srcRow } ?: return@synchronized buildView("")
        val target = (idx + step).coerceIn(1, tracks.length() - 1)
        if (target == idx) return@synchronized buildView("")
        pushUndo("Arrange layers")
        val list = toList(tracks)
        val item = list.removeAt(idx)
        list.add(target, item)
        doc.put("tracks", JSONArray(list))
        revision++
        buildView("")
    }

    fun arrange(movingId: String, targetId: String, above: Boolean): TimelineView = synchronized(lock) {
        val (movingRow, _) = findClip(movingId) ?: return@synchronized buildView("")
        val (targetRow, _) = findClip(targetId) ?: return@synchronized buildView("")
        if (movingRow === targetRow) return@synchronized buildView("")
        pushUndo("Arrange layers")
        val tracks = toList(doc.getJSONArray("tracks"))
        val mIdx = tracks.indexOf(movingRow)
        val tIdx = tracks.indexOf(targetRow)
        if (mIdx < 0 || tIdx < 0) return@synchronized buildView("")
        val moved = tracks.removeAt(mIdx)
        val newTIdx = tracks.indexOf(targetRow)
        val insertAt = (if (above) newTIdx + 1 else newTIdx).coerceIn(1, tracks.size)
        tracks.add(insertAt, moved)
        doc.put("tracks", JSONArray(tracks))
        revision++
        buildView("")
    }

    fun setReach(clipId: String, allVideos: Boolean): TimelineView = synchronized(lock) {
        val (row, _) = findClip(clipId) ?: return@synchronized buildView("")
        pushUndo("Apply scope")
        row.put("allVideos", allVideos)
        revision++
        buildView("")
    }

    fun lastingText(clipId: String): TimelineView = synchronized(lock) {
        val (row, clip) = findClip(clipId) ?: return@synchronized buildView("")
        val total = computeDocumentDurationUs(doc).coerceAtLeast(3_000_000L)
        pushUndo("Set text duration")
        val s = clip.optLong("startUs", 0L)
        clip.put("durationUs", max(250_000L, total - s))
        row.optString("kind")
        revision++
        buildView("")
    }

    fun autoSplitText(clipId: String): TimelineView = synchronized(lock) {
        val (row, clip) = findClip(clipId) ?: return@synchronized buildView("")
        val textObj = clip.optJSONObject("text") ?: return@synchronized buildView("")
        val raw = textObj.optString("content")
        val parts = raw.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { raw.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() } }
        if (parts.size <= 1) return@synchronized buildView("")
        pushUndo("Split text")
        val s = clip.optLong("startUs", 0L)
        val totalDur = clip.optLong("durationUs", 3_000_000L)
        val totalChars = parts.sumOf { it.length }.coerceAtLeast(1)
        val list = toList(row.getJSONArray("clips"))
        val idx = list.indexOfFirst { it.optString("id") == clipId }.coerceAtLeast(0)
        list.removeAt(idx)
        var cursor = s
        parts.forEachIndexed { pi, part ->
            val partDur = if (pi == parts.lastIndex) (s + totalDur - cursor).coerceAtLeast(250_000L)
            else ((totalDur.toDouble() * part.length) / totalChars).roundToLong().coerceAtLeast(250_000L)
            val clone = JSONObject(clip.toString())
            val nid = if (pi == 0) clipId else newClipId("txt")
            clone.put("id", nid)
            clone.put("startUs", cursor)
            clone.put("durationUs", partDur)
            clone.put("name", part.take(24))
            clone.getJSONObject("text").put("content", part)
            list.add(idx + pi, clone)
            cursor += partDur
        }
        replaceClips(row, list)
        revision++
        buildView("")
    }

    fun toggleKeyframe(clipId: String, atUs: Long): TimelineView = synchronized(lock) {
        val (_, clip) = findClip(clipId) ?: return@synchronized buildView("")
        val s = clip.optLong("startUs", 0L)
        val d = clip.optLong("durationUs", 1L).coerceAtLeast(1L)
        if (atUs < s || atUs > s + d) return@synchronized buildView("")
        val atNorm = ((atUs - s).toDouble() / d.toDouble()).coerceIn(0.0, 1.0)
        pushUndo("Keyframe")
        val keys = clip.optJSONArray("keys") ?: JSONArray().also { clip.put("keys", it) }
        val remaining = JSONArray()
        var removedAny = false
        for (i in 0 until keys.length()) {
            val k = keys.getJSONObject(i)
            if (abs(k.optDouble("at", -1.0) - atNorm) <= 0.015) {
                removedAny = true
            } else {
                remaining.put(k)
            }
        }
        if (removedAny) {
            clip.put("keys", remaining)
        } else {
            val sx = Compositor.sampleKeyed(clip, "scale", atNorm, clip.optDouble("scale", 1.0))
            val ox = Compositor.sampleKeyed(clip, "offsetX", atNorm, clip.optDouble("offsetX", 0.0))
            val oy = Compositor.sampleKeyed(clip, "offsetY", atNorm, clip.optDouble("offsetY", 0.0))
            val rot = Compositor.sampleKeyed(clip, "rotation", atNorm, clip.optDouble("rotation", 0.0))
            remaining.put(JSONObject().put("property", "scale").put("at", atNorm).put("value", sx))
            remaining.put(JSONObject().put("property", "offsetX").put("at", atNorm).put("value", ox))
            remaining.put(JSONObject().put("property", "offsetY").put("at", atNorm).put("value", oy))
            remaining.put(JSONObject().put("property", "rotation").put("at", atNorm).put("value", rot))
            clip.put("keys", remaining)
        }
        revision++
        buildView("")
    }

    fun matchLoudness(clipId: String, on: Boolean): TimelineView = synchronized(lock) {
        val (_, clip) = findClip(clipId) ?: return@synchronized buildView("")
        pushUndo("Match loudness")
        if (!on) {
            clip.put("volume", 1.0)
            clip.put("loudnessMatched", false)
        } else {
            val rawPath = Compositor.resolveMediaPath(projectPath, clip.optString("path"))
            val (env, _) = MediaAnalyzer.decodeAudioMono(rawPath, clip.optLong("sourceStartUs", 0L), clip.optLong("sourceStartUs", 0L) + clip.optLong("durationUs", 3_000_000L), 100)
            val meanRms = if (env.isNotEmpty()) env.average().toFloat().coerceAtLeast(0.02f) else 0.15f
            val gain = (0.20f / meanRms).toDouble().coerceIn(0.4, 2.5)
            clip.put("volume", gain)
            clip.put("loudnessMatched", true)
        }
        revision++
        buildView("")
    }

    fun enterCaptions(words: String, atUs: Long): TimelineView = synchronized(lock) {
        val lines = words.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return@synchronized buildView("")
        pushUndo("Enter captions")
        val ids = captionIdsMutable()
        var cursor = max(0L, atUs)
        var lastId = ""
        for (line in lines) {
            val wordCount = line.split(Regex("\\s+")).count { it.isNotEmpty() }.coerceAtLeast(1)
            val dur = (wordCount * 420_000L).coerceIn(1_200_000L, 4_500_000L)
            val cid = addCaptionClipLocked(line, cursor, dur)
            ids.add(cid)
            lastId = cid
            cursor += dur + 80_000L
        }
        saveCaptionIdsLocked(ids)
        lastCreatedId = lastId
        revision++
        buildView(lastId)
    }

    fun addGeneratedCaptions(entries: List<TranscriptLine>, replaceExisting: Boolean): TimelineView = synchronized(lock) {
        pushUndo("Captions")
        val existingIds = captionIdsMutable()
        if (replaceExisting && existingIds.isNotEmpty()) {
            val set = existingIds.toSet()
            val tracks = doc.getJSONArray("tracks")
            for (ti in 0 until tracks.length()) {
                val row = tracks.getJSONObject(ti)
                val clips = row.optJSONArray("clips") ?: continue
                replaceClips(row, toList(clips).filter { it.optString("id") !in set })
            }
            existingIds.clear()
            pruneEmptyNonMainTracks()
        }
        var lastId = ""
        for (line in entries) {
            val dur = (line.endUs - line.startUs).coerceAtLeast(600_000L)
            val cid = addCaptionClipLocked(line.text, max(0L, line.startUs), dur)
            existingIds.add(cid)
            lastId = cid
        }
        saveCaptionIdsLocked(existingIds)
        lastCreatedId = lastId
        revision++
        buildView(lastId)
    }

    fun captionCount(): UInt = synchronized(lock) {
        val ids = captionIdsMutable()
        ids.count { findClip(it) != null }.toUInt()
    }

    fun captionsSrt(): String = synchronized(lock) {
        val ids = captionIdsMutable().toSet()
        val items = ArrayList<JSONObject>()
        val tracks = doc.getJSONArray("tracks")
        for (ti in 0 until tracks.length()) {
            val row = tracks.getJSONObject(ti)
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.getJSONObject(ci)
                if (c.optString("kind") == "text" && (ids.isEmpty() || c.optString("id") in ids)) {
                    items.add(c)
                }
            }
        }
        if (items.isEmpty()) throw MobileException("No captions on the timeline.")
        items.sortBy { it.optLong("startUs", 0L) }
        val sb = StringBuilder()
        items.forEachIndexed { idx, c ->
            val start = c.optLong("startUs", 0L)
            val end = start + c.optLong("durationUs", 1_000_000L)
            val txt = c.optJSONObject("text")?.optString("content").orEmpty()
            sb.append(idx + 1).append('\n')
            sb.append(formatSrtTime(start)).append(" --> ").append(formatSrtTime(end)).append('\n')
            sb.append(txt).append("\n\n")
        }
        sb.toString()
    }

    fun importCaptions(srtText: String): TimelineView {
        val parsed = parseSrtOrVtt(srtText)
        if (parsed.isEmpty()) throw MobileException("No captions found in that file.")
        return addGeneratedCaptions(parsed, replaceExisting = false)
    }

    fun cutRange(startUs: Long, endUs: Long): TimelineView = synchronized(lock) {
        if (endUs <= startUs) return@synchronized buildView("")
        pushUndo("Cut transcript")
        val main = mainTrack()
        val list = toList(main.getJSONArray("clips"))
        val out = ArrayList<JSONObject>()
        for (c in list) {
            val cs = c.optLong("startUs", 0L)
            val cd = c.optLong("durationUs", 0L)
            val ce = cs + cd
            if (ce <= startUs || cs >= endUs) {
                out.add(c)
            } else {
                val speed = c.optDouble("speed", 1.0).coerceAtLeast(0.05)
                val srcStart = c.optLong("sourceStartUs", 0L)
                if (cs < startUs) {
                    val left = JSONObject(c.toString())
                    left.put("durationUs", (startUs - cs).coerceAtLeast(100_000L))
                    out.add(left)
                }
                if (ce > endUs) {
                    val right = JSONObject(c.toString())
                    if (cs < startUs) right.put("id", newClipId("cut"))
                    val advance = ((endUs - cs) * speed).roundToLong()
                    right.put("sourceStartUs", srcStart + advance)
                    right.put("durationUs", (ce - endUs).coerceAtLeast(100_000L))
                    right.remove("transitionIn")
                    out.add(right)
                }
            }
        }
        replaceClips(main, out)
        packMainAndLink()
        revision++
        buildView("")
    }

    fun removePauses(minGapUs: Long, lines: List<TranscriptLine>): PausesRemoved {
        val sorted = lines.sortedBy { it.startUs }
        val gaps = ArrayList<Pair<Long, Long>>()
        var cursor = 0L
        for (l in sorted) {
            if (l.startUs - cursor >= minGapUs) {
                gaps.add(cursor to l.startUs)
            }
            cursor = max(cursor, l.endUs)
        }
        if (gaps.isEmpty()) {
            return PausesRemoved(view(), lines)
        }
        synchronized(lock) {
            pushUndo("Remove pauses")
            // Cut gaps from back to front so earlier timestamps remain accurate
            for ((gs, ge) in gaps.asReversed()) {
                val main = mainTrack()
                val list = toList(main.getJSONArray("clips"))
                val out = ArrayList<JSONObject>()
                for (c in list) {
                    val cs = c.optLong("startUs", 0L)
                    val cd = c.optLong("durationUs", 0L)
                    val ce = cs + cd
                    if (ce <= gs || cs >= ge) {
                        out.add(c)
                    } else {
                        val speed = c.optDouble("speed", 1.0).coerceAtLeast(0.05)
                        val srcStart = c.optLong("sourceStartUs", 0L)
                        if (cs < gs) {
                            val left = JSONObject(c.toString())
                            left.put("durationUs", (gs - cs).coerceAtLeast(100_000L))
                            out.add(left)
                        }
                        if (ce > ge) {
                            val right = JSONObject(c.toString())
                            if (cs < gs) right.put("id", newClipId("gap"))
                            right.put("sourceStartUs", srcStart + ((ge - cs) * speed).roundToLong())
                            right.put("durationUs", (ce - ge).coerceAtLeast(100_000L))
                            right.remove("transitionIn")
                            out.add(right)
                        }
                    }
                }
                replaceClips(main, out)
                packMainAndLink()
            }
            revision++
        }
        val shiftedLines = sorted.map { l ->
            val removedBefore = gaps.filter { it.second <= l.startUs }.sumOf { it.second - it.first }
            TranscriptLine(l.startUs - removedBefore, l.endUs - removedBefore, l.text)
        }
        return PausesRemoved(view(), shiftedLines)
    }

    private fun packMainAndLink() {
        val main = mainTrack()
        val clips = toList(main.getJSONArray("clips"))
        val unlinked = unlinkedMainSet()
        val shifts = ArrayList<Triple<Long, Long, Long>>() // oldStart, oldEnd, delta
        var cursor = 0L
        for (c in clips) {
            val oldStart = c.optLong("startUs", 0L)
            val dur = c.optLong("durationUs", 0L).coerceAtLeast(100_000L)
            val delta = cursor - oldStart
            if (delta != 0L && EngineState.linkageEnabled && c.optString("id") !in unlinked) {
                shifts.add(Triple(oldStart, oldStart + dur, delta))
            }
            c.put("startUs", cursor)
            cursor += dur
        }
        replaceClips(main, clips)

        if (shifts.isNotEmpty()) {
            val tracks = doc.getJSONArray("tracks")
            for (ti in 0 until tracks.length()) {
                val row = tracks.getJSONObject(ti)
                if (row.optString("kind") == "main") continue
                val rowClips = row.optJSONArray("clips") ?: continue
                for (ci in 0 until rowClips.length()) {
                    val rc = rowClips.getJSONObject(ci)
                    val s = rc.optLong("startUs", 0L)
                    val matched = shifts.firstOrNull { (os, oe, _) -> s in (os - 10_000L)..oe }
                    if (matched != null) {
                        rc.put("startUs", max(0L, s + matched.third))
                    }
                }
            }
        }
    }

    private fun unlinkedMainSet(): Set<String> {
        val note = doc.optJSONObject("extras")?.optJSONObject("capcraftLinkage") ?: return emptySet()
        val arr = note.optJSONArray("unlinked") ?: return emptySet()
        return (0 until arr.length()).map { arr.optString(it) }.toSet()
    }

    private fun addCaptionClipLocked(text: String, startUs: Long, durationUs: Long): String {
        val cid = newClipId("cap")
        val textObj = JSONObject()
            .put("content", text)
            .put("fontFamily", "Inter")
            .put("fontSize", 0.048)
            .put("fontWeight", 700)
            .put("color", "#ffffff")
            .put("strokeColor", "#000000")
            .put("strokeWidth", 0.003)
            .put("align", "center")
        val clip = JSONObject()
            .put("id", cid)
            .put("kind", "text")
            .put("name", text.take(24))
            .put("startUs", startUs)
            .put("durationUs", durationUs)
            .put("sourceStartUs", 0L)
            .put("mediaDurationUs", durationUs)
            .put("text", textObj)
            .put("offsetX", 0.0)
            .put("offsetY", 0.28)
            .put("scale", 1.0)
            .put("rotation", 0.0)
            .put("opacity", 1.0)
        findOrAddTrackForClip("text", startUs, durationUs).getJSONArray("clips").put(clip)
        return cid
    }

    private fun captionIdsMutable(): MutableList<String> {
        val raw = doc.optJSONObject("extras")?.opt("capcraftCaptions")
        val arr = when (raw) {
            is JSONArray -> raw
            is String -> runCatching { JSONArray(raw) }.getOrNull()
            else -> null
        } ?: return mutableListOf()
        return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotEmpty() }.toMutableList()
    }

    private fun saveCaptionIdsLocked(ids: List<String>) {
        doc.getJSONObject("extras").put("capcraftCaptions", JSONArray(ids))
    }

    private fun newMediaClip(m: JSONObject): JSONObject = JSONObject().apply {
        val kind = m.optString("kind", "video")
        val dur = m.optLong("durationUs", 3_000_000L).coerceAtLeast(100_000L)
        put("id", newClipId("c"))
        put("kind", kind)
        put("mediaId", m.optString("id"))
        put("name", m.optString("name", "Clip"))
        put("path", m.optString("path"))
        put("startUs", 0L)
        put("durationUs", dur)
        put("sourceStartUs", 0L)
        put("mediaDurationUs", dur)
        put("mediaWidth", m.optInt("width", 1080))
        put("mediaHeight", m.optInt("height", 1920))
        put("hasAudio", m.optBoolean("hasAudio", false))
        put("speed", 1.0)
        put("volume", 1.0)
        put("opacity", 1.0)
        put("scale", 1.0)
        put("offsetX", 0.0)
        put("offsetY", 0.0)
        put("rotation", 0.0)
    }

    private fun findClip(clipId: String): Pair<JSONObject, JSONObject>? {
        val tracks = doc.optJSONArray("tracks") ?: return null
        for (ti in 0 until tracks.length()) {
            val row = tracks.getJSONObject(ti)
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.getJSONObject(ci)
                if (c.optString("id") == clipId) return row to c
            }
        }
        return null
    }

    private fun mainTrack(): JSONObject {
        val tracks = doc.getJSONArray("tracks")
        for (i in 0 until tracks.length()) {
            val t = tracks.getJSONObject(i)
            if (t.optString("kind") == "main") return t
        }
        throw MobileException("Timeline has no main track.")
    }

    private fun findOrAddTrackForClip(kind: String, startUs: Long, durationUs: Long): JSONObject {
        val tracks = doc.getJSONArray("tracks")
        val endUs = startUs + durationUs
        for (i in 0 until tracks.length()) {
            val row = tracks.getJSONObject(i)
            if (row.optString("kind") != kind) continue
            val clips = row.optJSONArray("clips") ?: continue
            var overlaps = false
            for (ci in 0 until clips.length()) {
                val c = clips.getJSONObject(ci)
                val cs = c.optLong("startUs", 0L)
                val ce = cs + c.optLong("durationUs", 0L)
                if (startUs < ce && endUs > cs) {
                    overlaps = true
                    break
                }
            }
            if (!overlaps) return row
        }
        val row = JSONObject()
            .put("trackId", "$kind-${UUID.randomUUID().toString().take(6)}")
            .put("kind", kind)
            .put("muted", false)
            .put("visible", true)
            .put("allVideos", false)
            .put("clips", JSONArray())
        tracks.put(row)
        return row
    }

    private fun pruneEmptyNonMainTracks() {
        val tracks = doc.getJSONArray("tracks")
        val kept = JSONArray()
        for (i in 0 until tracks.length()) {
            val row = tracks.getJSONObject(i)
            val isMain = row.optString("kind") == "main"
            val count = row.optJSONArray("clips")?.length() ?: 0
            if (isMain || count > 0) kept.put(row)
        }
        doc.put("tracks", kept)
    }

    private fun buildView(createdId: String): TimelineView {
        val tracks = doc.getJSONArray("tracks")
        val rowViews = ArrayList<RowView>(tracks.length())
        var maxDur = 0L
        for (ti in 0 until tracks.length()) {
            val row = tracks.getJSONObject(ti)
            val tid = row.optString("trackId")
            val kindStr = row.optString("kind")
            val rowKind = when (kindStr) {
                "main" -> RowKind.MAIN
                "overlay" -> RowKind.OVERLAY
                "effect" -> RowKind.EFFECT
                "filter" -> RowKind.FILTER
                "text" -> RowKind.TEXT
                else -> RowKind.AUDIO
            }
            val rowMuted = row.optBoolean("muted", false)
            val rowVisible = row.optBoolean("visible", true)
            val allVideos = row.optBoolean("allVideos", false)
            val clipsJson = row.optJSONArray("clips") ?: JSONArray()
            val clipViews = ArrayList<ClipView>(clipsJson.length())
            for (ci in 0 until clipsJson.length()) {
                val c = clipsJson.getJSONObject(ci)
                val start = c.optLong("startUs", 0L)
                val dur = c.optLong("durationUs", 0L)
                if (start + dur > maxDur) maxDur = start + dur
                val absPath = Compositor.resolveMediaPath(projectPath, c.optString("path"))
                val trans = c.optJSONObject("transitionIn")
                val transId = trans?.optString("id").orEmpty()
                val transUs = ((trans?.optDouble("duration", 0.0) ?: 0.0) * 1_000_000.0).roundToLong()
                val curve = c.optJSONArray("speedCurve")
                val keysArr = c.optJSONArray("keys")
                val keyTimes = if (keysArr != null) {
                    (0 until keysArr.length()).map {
                        val atNorm = keysArr.getJSONObject(it).optDouble("at", 0.0).coerceIn(0.0, 1.0)
                        start + (atNorm * dur).roundToLong()
                    }.distinct().sorted()
                } else {
                    emptyList()
                }
                val txtContent = c.optJSONObject("text")?.optString("content").orEmpty()
                val effId = c.optString("effectId").ifEmpty {
                    c.optJSONArray("videoEffects")?.optJSONObject(0)?.optString("id").orEmpty()
                }
                val isAudible = c.optBoolean("hasAudio", c.optString("kind") == "audio")
                val vol = c.optDouble("volume", 1.0)
                val clipMuted = rowMuted || !isAudible || vol <= 0.001
                clipViews.add(
                    ClipView(
                        id = c.getString("id"),
                        trackId = tid,
                        kind = c.optString("kind"),
                        mediaId = c.optString("mediaId"),
                        name = c.optString("name"),
                        path = absPath,
                        startUs = start,
                        durationUs = dur,
                        sourceStartUs = c.optLong("sourceStartUs", 0L),
                        mediaDurationUs = c.optLong("mediaDurationUs", dur),
                        mediaWidth = c.optInt("mediaWidth", 0).coerceAtLeast(0).toUInt(),
                        mediaHeight = c.optInt("mediaHeight", 0).coerceAtLeast(0).toUInt(),
                        speed = c.optDouble("speed", 1.0),
                        curved = curve != null && curve.length() >= 2,
                        volume = vol,
                        fadeInUs = (c.optDouble("fadeIn", 0.0) * 1_000_000.0).roundToLong(),
                        fadeOutUs = (c.optDouble("fadeOut", 0.0) * 1_000_000.0).roundToLong(),
                        audible = isAudible,
                        muted = clipMuted,
                        text = txtContent,
                        effectId = effId,
                        transitionId = transId,
                        transitionUs = transUs,
                        keysUs = keyTimes,
                        json = c.toString(),
                    ),
                )
            }
            clipViews.sortBy { it.startUs }
            rowViews.add(RowView(tid, rowKind, rowMuted, rowVisible, allVideos, clipViews))
        }
        return TimelineView(
            revision = revision,
            name = doc.optString("name", "Project"),
            width = doc.optInt("width", 1080).coerceAtLeast(2).toUInt(),
            height = doc.optInt("height", 1920).coerceAtLeast(2).toUInt(),
            fpsNum = doc.optLong("fpsNum", 30L).coerceAtLeast(1L),
            fpsDen = doc.optLong("fpsDen", 1L).coerceAtLeast(1L),
            durationUs = maxDur,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            rows = rowViews,
            createdId = createdId,
        )
    }

    private fun newClipId(prefix: String): String = "$prefix-${UUID.randomUUID().toString().take(8)}"

    private fun relativeOrAbs(path: String): String {
        val proj = File(projectPath).absolutePath.trimEnd('/') + "/"
        val abs = File(path).absolutePath
        return if (abs.startsWith(proj)) abs.removePrefix(proj) else abs
    }

    private fun toList(arr: JSONArray): MutableList<JSONObject> =
        (0 until arr.length()).mapTo(ArrayList(arr.length())) { arr.getJSONObject(it) }

    private fun replaceClips(row: JSONObject, clips: List<JSONObject>) {
        row.put("clips", JSONArray(clips))
    }

    private fun labelForOp(op: String): String = when (op) {
        "updateClip" -> "Adjust"
        "setClipTransform" -> "Transform"
        "setClipSpeed", "setClipSpeedCurve" -> "Speed"
        "setClipKey", "clearClipKeys" -> "Keyframe"
        "addCutoutStroke" -> "Cutout"
        "reattachAudio" -> "Recover audio"
        "setTrackFlag" -> "Track"
        else -> "Edit"
    }

    private fun formatSrtTime(us: Long): String {
        val msTotal = (us.coerceAtLeast(0L) / 1000L)
        val ms = msTotal % 1000
        val s = (msTotal / 1000) % 60
        val m = (msTotal / 60_000) % 60
        val h = msTotal / 3_600_000
        return "%02d:%02d:%02d,%03d".format(h, m, s, ms)
    }

    private fun parseSrtOrVtt(raw: String): List<TranscriptLine> {
        val out = ArrayList<TranscriptLine>()
        val blocks = raw.replace("\r\n", "\n").split(Regex("\\n\\s*\\n"))
        val timeRegex = Regex("""(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})""")
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeIdx = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeIdx < 0) continue
            val m = timeRegex.find(lines[timeIdx]) ?: continue
            val sUs = parseTimestampUs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val eUs = parseTimestampUs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            val text = lines.drop(timeIdx + 1).joinToString(" ").replace(Regex("<[^>]+>"), "").trim()
            if (text.isNotEmpty() && eUs > sUs) {
                out.add(TranscriptLine(sUs, eUs, text))
            }
        }
        return out
    }

    private fun parseTimestampUs(hStr: String, mStr: String, sStr: String, msStr: String): Long {
        val h = hStr.trimEnd(':').toLongOrNull() ?: 0L
        val m = mStr.toLongOrNull() ?: 0L
        val s = sStr.toLongOrNull() ?: 0L
        val ms = msStr.toLongOrNull() ?: 0L
        return ((h * 3600L + m * 60L + s) * 1000L + ms) * 1000L
    }
}
