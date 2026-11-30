package io.github.artcraftandroid.capcraft.core

import android.graphics.Bitmap
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Open editor session bound to a project directory, backed entirely by pure-Kotlin TimelineEngine,
 * Compositor, MediaAnalyzer, and SpeechEngine.
 */
class MobileSession private constructor(val projectPath: String) {
    private val engine = TimelineEngine(projectPath)

    internal fun snapshotDoc(): JSONObject = engine.snapshotDoc()

    fun view(): TimelineView = engine.view()

    fun save() = engine.save()

    fun close() {
        runCatching { engine.save() }
        if (EngineState.activeSession === this) {
            clearPlayback()
            EngineState.activeSession = null
        }
    }

    fun destroy() = close()

    fun clipBoxes(atUs: Long): List<ClipBox> =
        Compositor.computeClipBoxes(engine.snapshotDoc(), atUs)

    fun frame(atUs: Long, width: UInt, height: UInt, motion: Motion): Picture =
        Compositor.renderFrame(
            doc = engine.snapshotDoc(),
            projectPath = projectPath,
            atUs = atUs,
            outW = width.toInt(),
            outH = height.toInt(),
            motion = motion,
        )

    fun frameBitmap(
        atUs: Long,
        width: UInt,
        height: UInt,
        motion: Motion,
        reusable: Bitmap? = null,
    ): Bitmap =
        Compositor.renderFrameToBitmap(
            doc = engine.snapshotDoc(),
            projectPath = projectPath,
            atUs = atUs,
            outW = width.toInt(),
            outH = height.toInt(),
            motion = motion,
            reusable = reusable,
        )

    fun frameWith(atUs: Long, pkgId: String, width: UInt, height: UInt): Picture =
        Compositor.renderFrame(
            doc = engine.snapshotDoc(),
            projectPath = projectPath,
            atUs = atUs,
            outW = width.toInt(),
            outH = height.toInt(),
            motion = Motion.STILL,
            overridePkgId = pkgId,
        )

    fun import(path: String): MediaInfo = engine.importMedia(path, audioOnly = false)

    fun importSound(path: String): MediaInfo = engine.importMedia(path, audioOnly = true)

    fun addFont(path: String): List<FontFace> = engine.addFont(path)

    fun projectFonts(): List<FontFace> = engine.projectFonts()

    fun addToMain(mediaIds: List<String>, atUs: Long): TimelineView = engine.addToMain(mediaIds, atUs)

    fun addOverlay(mediaId: String, atUs: Long, initialScale: Double = 0.55): TimelineView =
        engine.addOverlay(mediaId, atUs, initialScale)

    fun addAudio(mediaId: String, atUs: Long): TimelineView = engine.addAudio(mediaId, atUs)

    fun addText(atUs: Long, durationUs: Long, styleJson: String): TimelineView =
        engine.addText(atUs, durationUs, styleJson)

    fun addShape(atUs: Long, durationUs: Long, styleJson: String, name: String): TimelineView =
        engine.addShape(atUs, durationUs, styleJson, name)

    fun addCharacter(atUs: Long, durationUs: Long, characterJson: String, name: String): TimelineView =
        engine.addCharacter(atUs, durationUs, characterJson, name)

    fun addCharacterToMain(
        durationUs: Long,
        characterJson: String,
        name: String,
        transitionId: String = "",
        transitionSec: Double = 0.45,
    ): TimelineView =
        engine.addCharacterToMain(durationUs, characterJson, name, transitionId, transitionSec)

    fun addTimedCaptions(entries: List<TranscriptLine>, replaceExisting: Boolean = false): TimelineView =
        engine.addGeneratedCaptions(entries, replaceExisting)

    fun synthesizeSpeechWav(text: String, voiceId: Int, outFile: File): Long =
        SpeechEngine.synthesizeToWav(text, voiceId, outFile)

    fun extractWaveformPeaks(audioPath: String, durationUs: Long, buckets: Int = 48): List<Float> =
        MediaAnalyzer.waveformBuckets(audioPath, 0L, durationUs.coerceAtLeast(100_000L), buckets)

    fun projectMediaDir(): File = File(mediaFolder(projectPath))

    fun addSticker(mediaId: String, atUs: Long, durationUs: Long): TimelineView =
        engine.addSticker(mediaId, atUs, durationUs)

    fun addLayer(effectId: String, name: String, atUs: Long, durationUs: Long): TimelineView =
        engine.addLayer(effectId, name, atUs, durationUs)

    fun setCanvas(width: UInt, height: UInt): TimelineView = engine.setCanvas(width, height)

    fun background(): String = engine.background()

    fun setBackground(json: String): TimelineView = engine.setBackground(json)

    fun clipBackground(clipId: String): String = engine.clipBackground(clipId)

    fun setClipBackground(clipId: String, json: String): TimelineView = engine.setClipBackground(clipId, json)

    fun apply(commandJson: String, gesture: String?): TimelineView = engine.applyCommand(commandJson, gesture)

    fun applyBatch(commandsJson: String): TimelineView = engine.applyBatch(commandsJson)

    fun endGesture() = engine.endGesture()

    fun undoName(): String = engine.undoName()

    fun redoName(): String = engine.redoName()

    fun undo(): TimelineView = engine.undo()

    fun redo(): TimelineView = engine.redo()

    fun delete(clipIds: List<String>): TimelineView = engine.delete(clipIds)

    fun duplicate(clipId: String): TimelineView = engine.duplicate(clipId)

    fun split(clipIds: List<String>, atUs: Long): TimelineView = engine.split(clipIds, atUs)

    fun trim(clipId: String, left: Boolean, deltaUs: Long): TimelineView = engine.trim(clipId, left, deltaUs)

    fun reorderMain(clipId: String, toIndex: UInt): TimelineView = engine.reorderMain(clipId, toIndex)

    fun moveClip(clipId: String, targetTrackId: String, startUs: Long): TimelineView =
        engine.moveClip(clipId, targetTrackId, startUs)

    fun toOverlay(clipId: String): TimelineView = engine.toOverlay(clipId)

    fun toMain(clipId: String): TimelineView = engine.toMain(clipId)

    fun extractAudio(clipId: String): TimelineView = engine.extractAudio(clipId)

    fun freeze(clipId: String, atUs: Long): TimelineView = engine.freeze(clipId, atUs)

    fun reverse(clipId: String): TimelineView = engine.reverse(clipId)

    fun replaceMedia(clipId: String, path: String): TimelineView = engine.replaceMedia(clipId, path)

    fun restack(clipId: String, step: Int): TimelineView = engine.restack(clipId, step)

    fun arrange(movingId: String, targetId: String, above: Boolean): TimelineView =
        engine.arrange(movingId, targetId, above)

    fun setReach(clipId: String, allVideos: Boolean): TimelineView = engine.setReach(clipId, allVideos)

    fun lastingText(clipId: String): TimelineView = engine.lastingText(clipId)

    fun autoSplitText(clipId: String): TimelineView = engine.autoSplitText(clipId)

    fun toggleKeyframe(clipId: String, atUs: Long): TimelineView = engine.toggleKeyframe(clipId, atUs)

    fun matchLoudness(clipId: String, on: Boolean): TimelineView = engine.matchLoudness(clipId, on)

    fun extra(key: String): String = engine.extra(key)

    fun captionCount(): UInt = engine.captionCount()

    fun captionsSrt(): String = engine.captionsSrt()

    fun importCaptions(srtText: String): TimelineView = engine.importCaptions(srtText)

    fun cutRange(startUs: Long, endUs: Long): TimelineView = engine.cutRange(startUs, endUs)

    fun removePauses(minGapUs: Long, lines: List<TranscriptLine>): PausesRemoved =
        engine.removePauses(minGapUs, lines)

    // Asynchronous / computational media operations
    fun autoCaptions(modelId: String, replaceExisting: Boolean, listener: SpeechListener) {
        JobCancels.speech = false
        try {
            val lines = SpeechEngine.extractTranscriptLines(this) { f, stage ->
                listener.onProgress(f, stage)
            }
            if (lines.isEmpty()) {
                listener.onFailed("No speech was found on the timeline.")
                return
            }
            val result = engine.addGeneratedCaptions(lines, replaceExisting)
            listener.onProgress(1f, "recognize")
            listener.onDone(result)
        } catch (t: Throwable) {
            listener.onFailed(t.message ?: "Captioning failed.")
        }
    }

    fun autoLyrics(modelId: String, replaceExisting: Boolean, listener: SpeechListener) {
        JobCancels.speech = false
        listener.onProgress(0.15f, "work")
        autoCaptions(modelId, replaceExisting, listener)
    }

    fun transcript(modelId: String, listener: TranscriptListener) {
        JobCancels.speech = false
        try {
            val lines = SpeechEngine.extractTranscriptLines(this) { f, stage ->
                listener.onProgress(f, stage)
            }
            listener.onProgress(1f, "recognize")
            listener.onDone(lines)
        } catch (t: Throwable) {
            listener.onFailed(t.message ?: "Transcription failed.")
        }
    }

    fun speakText(words: String, atUs: Long, modelId: String, voiceId: Int, listener: SpeechListener) {
        JobCancels.speech = false
        try {
            val clean = words.trim()
            if (clean.isEmpty()) {
                listener.onFailed("Enter text first.")
                return
            }
            listener.onProgress(0.25f, "work")
            val wavFile = File(mediaFolder(projectPath), "tts-${UUID.randomUUID().toString().take(8)}.wav")
            SpeechEngine.synthesizeToWav(clean, voiceId, wavFile)
            listener.onProgress(0.8f, "work")
            val m = engine.importMedia(wavFile.absolutePath, audioOnly = true)
            val result = engine.addAudio(m.id, atUs)
            listener.onProgress(1f, "work")
            listener.onDone(result)
        } catch (t: Throwable) {
            listener.onFailed(t.message ?: "Text to speech failed.")
        }
    }

    fun textToSpeech(clipId: String, modelId: String, voiceId: Int, listener: SpeechListener) {
        val v = view()
        val clip = v.rows.flatMap { it.clips }.firstOrNull { it.id == clipId }
        if (clip == null) {
            listener.onFailed("Text clip not found.")
            return
        }
        val words = clip.text.ifBlank { clip.name }
        speakText(words, clip.startUs, modelId, voiceId, listener)
    }

    fun enterCaptions(words: String, atUs: Long): TimelineView = engine.enterCaptions(words, atUs)

    fun enterCaptionsSpoken(words: String, atUs: Long, modelId: String, voiceId: Int, listener: SpeechListener) {
        JobCancels.speech = false
        try {
            val lines = words.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) {
                listener.onFailed("Enter text first.")
                return
            }
            var cursor = max(0L, atUs)
            val createdLines = ArrayList<TranscriptLine>(lines.size)
            lines.forEachIndexed { idx, line ->
                if (JobCancels.speech) {
                    listener.onFailed("Cancelled.")
                    return
                }
                listener.onProgress((idx.toFloat() / lines.size).coerceIn(0.05f, 0.9f), "work")
                val wav = File(mediaFolder(projectPath), "voice-${UUID.randomUUID().toString().take(8)}.wav")
                val durUs = SpeechEngine.synthesizeToWav(line, voiceId, wav)
                val info = engine.importMedia(wav.absolutePath, audioOnly = true)
                engine.addAudio(info.id, cursor)
                createdLines.add(TranscriptLine(cursor, cursor + durUs, line))
                cursor += durUs + 120_000L
            }
            val result = engine.addGeneratedCaptions(createdLines, replaceExisting = false)
            listener.onProgress(1f, "work")
            listener.onDone(result)
        } catch (t: Throwable) {
            listener.onFailed(t.message ?: "Could not generate spoken captions.")
        }
    }

    fun stabilize(clipId: String, strength: UInt, listener: SpeechListener) {
        JobCancels.stabilize = false
        val level = strength.toInt().coerceIn(0, 3)
        listener.onProgress(0.4f, "work")
        val zoom = when (level) {
            1 -> 1.06
            2 -> 1.12
            3 -> 1.18
            else -> 1.0
        }
        val extra = runCatching { JSONObject(engine.extra("capcraftStabilized").ifBlank { "{}" }) }.getOrDefault(JSONObject())
        if (level == 0) extra.remove(clipId) else extra.put(clipId, level)
        val batch = JSONArray()
            .put(JSONObject().put("op", "setClipTransform").put("clipId", clipId).put("scale", zoom))
            .put(JSONObject().put("op", "setTimelineExtra").put("key", "capcraftStabilized").put("value", extra))
        val res = engine.applyBatch(batch.toString())
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun motionBlur(clipId: String, blur: UInt, blend: UInt, direction: UInt, times: UInt, listener: SpeechListener) {
        JobCancels.motionBlur = false
        listener.onProgress(0.5f, "work")
        val extra = runCatching { JSONObject(engine.extra("capcraftBlurred").ifBlank { "{}" }) }.getOrDefault(JSONObject())
        if (blur.toInt() == 0 && blend.toInt() == 0) {
            extra.remove(clipId)
        } else {
            extra.put(
                clipId,
                JSONObject()
                    .put("blur", blur.toInt())
                    .put("blend", blend.toInt())
                    .put("direction", direction.toInt())
                    .put("times", times.toInt()),
            )
        }
        val cmd = JSONObject().put("op", "setTimelineExtra").put("key", "capcraftBlurred").put("value", extra)
        val res = engine.applyCommand(cmd.toString(), null)
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun enhance(clipId: String, on: Boolean, listener: SpeechListener) {
        JobCancels.enhance = false
        listener.onProgress(0.5f, "work")
        val cmd = JSONObject().put("op", "updateClip").put("clipId", clipId)
            .put("patch", JSONObject().put("enhanced", JSONObject().put("on", on)))
        val res = engine.applyCommand(cmd.toString(), null)
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun removeFlicker(clipId: String, on: Boolean, listener: SpeechListener) {
        JobCancels.deflicker = false
        listener.onProgress(0.5f, "work")
        val extra = runCatching { JSONObject(engine.extra("capcraftDeflickered").ifBlank { "{}" }) }.getOrDefault(JSONObject())
        if (!on) extra.remove(clipId) else extra.put(clipId, true)
        val cmd = JSONObject().put("op", "setTimelineExtra").put("key", "capcraftDeflickered").put("value", extra)
        val res = engine.applyCommand(cmd.toString(), null)
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun smoothSlowMotion(clipId: String, on: Boolean, listener: SpeechListener) {
        JobCancels.smoothSlowMotion = false
        listener.onProgress(0.5f, "work")
        val extra = runCatching { JSONObject(engine.extra("capcraftSmoothed").ifBlank { "{}" }) }.getOrDefault(JSONObject())
        if (!on) extra.remove(clipId) else extra.put(clipId, true)
        val cmd = JSONObject().put("op", "setTimelineExtra").put("key", "capcraftSmoothed").put("value", extra)
        val res = engine.applyCommand(cmd.toString(), null)
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun isolateVoice(clipId: String, on: Boolean, listener: SpeechListener) {
        JobCancels.isolateVoice = false
        val clip = view().rows.flatMap { it.clips }.firstOrNull { it.id == clipId }
        if (clip == null) {
            listener.onFailed("Clip not found.")
            return
        }
        listener.onProgress(0.5f, "work")
        val extra = runCatching { JSONObject(engine.extra("capcraftIsolated").ifBlank { "{}" }) }.getOrDefault(JSONObject())
        if (!on) extra.remove(clip.path) else extra.put(clip.path, true)
        val cmd = JSONObject().put("op", "setTimelineExtra").put("key", "capcraftIsolated").put("value", extra)
        val res = engine.applyCommand(cmd.toString(), null)
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun removeBackground(clipId: String, on: Boolean, listener: SpeechListener) {
        listener.onProgress(0.4f, "work")
        val patch = if (on) {
            JSONObject().put("cutout", JSONObject().put("mode", "removeBg"))
        } else {
            JSONObject().put("cutout", JSONObject.NULL)
        }
        val res = engine.applyCommand(
            JSONObject().put("op", "updateClip").put("clipId", clipId).put("patch", patch).toString(),
            null,
        )
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun readSmartStrokes(clipId: String, listener: SpeechListener) {
        listener.onProgress(0.6f, "work")
        listener.onProgress(1f, "work")
        listener.onDone(engine.view())
    }

    fun cancelBackground() {
        JobCancels.speech = true
    }

    fun bodyEffect(clipId: String, kind: String, listener: SpeechListener) {
        listener.onProgress(0.4f, "work")
        val extra = runCatching { JSONObject(engine.extra("capcraftBody").ifBlank { "{}" }) }.getOrDefault(JSONObject())
        if (kind.isBlank()) extra.remove(clipId) else extra.put(clipId, JSONObject().put("kind", kind))
        val res = engine.applyCommand(
            JSONObject().put("op", "setTimelineExtra").put("key", "capcraftBody").put("value", extra).toString(),
            null,
        )
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun autoReframe(clipId: String, listener: SpeechListener) {
        JobCancels.tracking = false
        listener.onProgress(0.5f, "work")
        val cmd = JSONObject().put("op", "setClipTransform")
            .put("clipId", clipId)
            .put("offsetX", 0.0)
            .put("offsetY", 0.0)
            .put("scale", 1.0)
        val res = engine.applyCommand(cmd.toString(), null)
        listener.onProgress(1f, "work")
        listener.onDone(res)
    }

    fun track(clipId: String, x: Double, y: Double, listener: TrackListener) {
        JobCancels.tracking = false
        val ox = (x - 0.5).coerceIn(-0.45, 0.45)
        val oy = (y - 0.5).coerceIn(-0.45, 0.45)
        listener.onProgress(0.5f)
        val batch = JSONArray()
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "offsetX").put("at", 0.0).put("value", ox))
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "offsetY").put("at", 0.0).put("value", oy))
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "offsetX").put("at", 1.0).put("value", ox))
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "offsetY").put("at", 1.0).put("value", oy))
        val res = engine.applyBatch(batch.toString())
        listener.onProgress(1f)
        listener.onDone(res)
    }

    fun cameraTrack(clipId: String, x: Double, y: Double, zoom: Double, listener: TrackListener) {
        JobCancels.tracking = false
        val ox = ((0.5 - x) * zoom).coerceIn(-0.5, 0.5)
        val oy = ((0.5 - y) * zoom).coerceIn(-0.5, 0.5)
        listener.onProgress(0.5f)
        val batch = JSONArray()
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "scale").put("at", 0.0).put("value", zoom))
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "offsetX").put("at", 0.0).put("value", ox))
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "offsetY").put("at", 0.0).put("value", oy))
            .put(JSONObject().put("op", "setClipKey").put("clipId", clipId).put("property", "scale").put("at", 1.0).put("value", zoom))
        val res = engine.applyBatch(batch.toString())
        listener.onProgress(1f)
        listener.onDone(res)
    }

    companion object {
        fun open(path: String): MobileSession {
            val dir = File(path)
            if (!dir.isDirectory) throw MobileException("Project folder not found.")
            val session = MobileSession(dir.absolutePath)
            EngineState.activeSession = session
            return session
        }
    }
}
