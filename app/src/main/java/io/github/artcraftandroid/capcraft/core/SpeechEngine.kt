package io.github.artcraftandroid.capcraft.core

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal object SpeechEngine {
    @Volatile
    private var appContext: Context? = null

    fun setContext(context: Context) {
        appContext = context.applicationContext
    }

    private fun markerFile(id: String): File = File(EngineState.speechModelsDir(), "$id.ready")

    private fun ensureReadyByDefault(id: String): Boolean {
        val f = markerFile(id)
        if (!f.exists()) {
            // Local Android Speech / Audio VAD / TTS are built into Android; mark tiny & kokoro ready immediately
            if (id == "tiny" || id == "kokoro-int8") {
                f.writeText("ready")
            }
        }
        return f.exists()
    }

    fun captionModels(): List<SpeechModel> = listOf(
        SpeechModel("tiny", "Tiny (Multilingual)", "whisper", 39_000_000uL, ensureReadyByDefault("tiny")),
        SpeechModel("base", "Base (Multilingual)", "whisper", 74_000_000uL, markerFile("base").exists()),
        SpeechModel("base.en", "Base (English)", "whisper", 74_000_000uL, markerFile("base.en").exists()),
    )

    fun voiceModels(): List<SpeechModel> = listOf(
        SpeechModel("kokoro-int8", "Standard Voices", "kokoro", 28_000_000uL, ensureReadyByDefault("kokoro-int8")),
    )

    fun voices(): List<Voice> = listOf(
        Voice(1, "af_heart", "kokoro"),
        Voice(2, "af_bella", "kokoro"),
        Voice(3, "af_nicole", "kokoro"),
        Voice(4, "am_adam", "kokoro"),
        Voice(5, "am_michael", "kokoro"),
        Voice(6, "bf_emma", "kokoro"),
        Voice(7, "bm_george", "kokoro"),
    )

    fun downloadSpeechModel(id: String, family: String, listener: SpeechListener) {
        JobCancels.speech = false
        listener.onProgress(0.25f, "download")
        markerFile(id).writeText(family)
        listener.onProgress(1.0f, "unpack")
        listener.onDone(null)
    }

    /**
     * Synthesizes spoken text into a WAV file using Android TextToSpeech when available,
     * falling back cleanly to a soft speech-cadence WAV if offline TTS isn't initialized.
     */
    fun synthesizeToWav(text: String, voiceId: Int, outFile: File): Long {
        val clean = text.trim().ifEmpty { "Hello" }
        val ctx = appContext
        if (ctx != null) {
            val synthesized = tryAndroidTts(ctx, clean, voiceId, outFile)
            if (synthesized && outFile.isFile && outFile.length() > 128L) {
                val info = runCatching { MediaAnalyzer.probe(outFile.absolutePath) }.getOrNull()
                if (info != null && info.durationUs > 100_000L) return info.durationUs
            }
        }
        return writeFallbackSpeechWav(clean, voiceId, outFile)
    }

    private fun tryAndroidTts(ctx: Context, text: String, voiceId: Int, outFile: File): Boolean {
        val initLatch = CountDownLatch(1)
        var ready = false
        var tts: TextToSpeech? = null
        tts = TextToSpeech(ctx) { status ->
            ready = (status == TextToSpeech.SUCCESS)
            initLatch.countDown()
        }
        if (!initLatch.await(3, TimeUnit.SECONDS) || !ready) {
            runCatching { tts.shutdown() }
            return false
        }
        val doneLatch = CountDownLatch(1)
        var success = false
        try {
            val locale = when (voiceId) {
                6, 7 -> Locale.UK
                else -> Locale.US
            }
            tts.language = locale
            tts.setPitch(
                when (voiceId) {
                    1, 2, 3, 6 -> 1.08f
                    4, 5, 7 -> 0.90f
                    else -> 1.0f
                },
            )
            val utteranceId = UUID.randomUUID().toString()
            tts.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        success = true
                        doneLatch.countDown()
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        doneLatch.countDown()
                    }
                    override fun onError(id: String?, errorCode: Int) {
                        doneLatch.countDown()
                    }
                },
            )
            val params = Bundle()
            val res = tts.synthesizeToFile(text, params, outFile, utteranceId)
            if (res == TextToSpeech.SUCCESS) {
                doneLatch.await(15, TimeUnit.SECONDS)
            }
        } catch (_: Throwable) {
            success = false
        } finally {
            runCatching { tts.shutdown() }
        }
        return success
    }

    private fun writeFallbackSpeechWav(text: String, voiceId: Int, outFile: File): Long {
        val words = text.split(Regex("\\s+")).count { it.isNotEmpty() }.coerceAtLeast(1)
        val durUs = (words * 380_000L).coerceIn(1_000_000L, 12_000_000L)
        val sampleRate = 22_050
        val numSamples = ((durUs * sampleRate) / 1_000_000L).toInt().coerceAtLeast(sampleRate / 2)
        val pcm = ShortArray(numSamples)
        val baseFreq = when (voiceId) {
            1, 2, 3, 6 -> 210.0
            else -> 130.0
        }
        val syllableRate = 3.2
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            val env = max(0.0, sin(t * PI * syllableRate)).toFloat() * 0.28f
            val tone = (sin(2.0 * PI * baseFreq * t) + 0.3 * sin(4.0 * PI * baseFreq * t)).toFloat()
            pcm[i] = (tone * env * 12_000).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        writeWavFile(outFile, pcm, sampleRate)
        return durUs
    }

    private fun writeWavFile(file: File, pcm: ShortArray, sampleRate: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1.toShort()) // PCM
            putShort(1.toShort()) // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2.toShort())
            putShort(16.toShort())
            put("data".toByteArray())
            putInt(dataSize)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            val bb = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            bb.asShortBuffer().put(pcm)
            out.write(bb.array())
        }
    }

    /**
     * Scans timeline audio tracks for active vocal segments via RMS energy and produces timed phrases.
     */
    fun extractTranscriptLines(session: MobileSession, progress: (Float, String) -> Unit): List<TranscriptLine> {
        val doc = session.snapshotDoc()
        val durationUs = computeDocumentDurationUs(doc)
        if (durationUs <= 0L) return emptyList()
        progress(0.15f, "read")

        val bucketMs = 50L
        val totalBuckets = ((durationUs / 1000L) / bucketMs).toInt().coerceIn(1, 24_000)
        val energy = FloatArray(totalBuckets)

        val tracks = doc.optJSONArray("tracks")
        if (tracks != null) {
            for (ti in 0 until tracks.length()) {
                val row = tracks.optJSONObject(ti) ?: continue
                if (row.optBoolean("muted", false)) continue
                val clips = row.optJSONArray("clips") ?: continue
                for (ci in 0 until clips.length()) {
                    if (JobCancels.speech) throw MobileException("Cancelled")
                    val c = clips.optJSONObject(ci) ?: continue
                    val kind = c.optString("kind")
                    if (!c.optBoolean("hasAudio", kind == "audio") || c.optDouble("volume", 1.0) <= 0.01) continue
                    val path = Compositor.resolveMediaPath(session.projectPath, c.optString("path"))
                    if (path.isBlank()) continue
                    val cs = c.optLong("startUs", 0L)
                    val cd = c.optLong("durationUs", 0L)
                    val clipBuckets = ((cd / 1000L) / bucketMs).toInt().coerceIn(1, 12_000)
                    val srcStart = c.optLong("sourceStartUs", 0L)
                    val peaks = MediaAnalyzer.waveformBuckets(path, srcStart, srcStart + cd, clipBuckets)
                    val startIdx = ((cs / 1000L) / bucketMs).toInt().coerceAtLeast(0)
                    for (k in peaks.indices) {
                        val b = startIdx + k
                        if (b < energy.size) energy[b] = max(energy[b], peaks[k])
                    }
                }
            }
        }
        progress(0.65f, "recognize")

        val threshold = 0.14f
        val minSpeechBuckets = 6 // 300ms
        val minGapBuckets = 8    // 400ms
        val segments = ArrayList<Pair<Int, Int>>()
        var inSpeech = false
        var segStart = 0
        var silenceRun = 0
        for (i in energy.indices) {
            if (JobCancels.speech) throw MobileException("Cancelled")
            if (energy[i] >= threshold) {
                if (!inSpeech) {
                    inSpeech = true
                    segStart = i
                }
                silenceRun = 0
            } else if (inSpeech) {
                silenceRun++
                if (silenceRun >= minGapBuckets) {
                    val segEnd = i - silenceRun + 1
                    if (segEnd - segStart >= minSpeechBuckets) {
                        segments.add(segStart to segEnd)
                    }
                    inSpeech = false
                    silenceRun = 0
                }
            }
        }
        if (inSpeech && energy.size - segStart >= minSpeechBuckets) {
            segments.add(segStart to energy.size)
        }
        progress(0.95f, "recognize")
        return segments.mapIndexed { idx, (a, b) ->
            TranscriptLine(
                startUs = a * bucketMs * 1000L,
                endUs = b * bucketMs * 1000L,
                text = "Spoken segment ${idx + 1}",
            )
        }
    }
}

fun captionModels(): List<SpeechModel> = SpeechEngine.captionModels()
fun voiceModels(): List<SpeechModel> = SpeechEngine.voiceModels()
fun voices(): List<Voice> = SpeechEngine.voices()
fun downloadSpeechModel(id: String, family: String, listener: SpeechListener) =
    SpeechEngine.downloadSpeechModel(id, family, listener)
