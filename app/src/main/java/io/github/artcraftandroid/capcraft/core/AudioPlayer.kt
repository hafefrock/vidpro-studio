package io.github.artcraftandroid.capcraft.core

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin real-time stereo timeline audio mixer using Android AudioTrack.
 */
internal object AudioEngine {
    private const val SAMPLE_RATE = 44_100
    private val pcmCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, ShortArray>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ShortArray>?): Boolean = size > 28
        },
    )
    private val prefetchExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CapCraftAudioPrefetch").apply { isDaemon = true }
    }

    @Volatile
    private var clockRunning = false

    @Volatile
    private var playingFlag = false

    @Volatile
    private var clockUs = 0L

    @Volatile
    private var playStartNano = 0L

    @Volatile
    private var playBaseUs = 0L

    @Volatile
    private var stopSignal = AtomicBoolean(false)

    @Volatile
    private var playThread: Thread? = null

    @Synchronized
    fun play(fromUs: Long) {
        pause()
        val session = EngineState.activeSession ?: return
        val doc = session.snapshotDoc()
        val durationUs = computeDocumentDurationUs(doc)
        if (durationUs <= 0L) return

        val startAt = fromUs.coerceIn(0L, durationUs)
        clockUs = startAt
        playBaseUs = startAt
        clockRunning = false
        playingFlag = true
        val signal = AtomicBoolean(false)
        stopSignal = signal
        val steadyWindowUs = DeviceProfile.audioWindowUs
        val initialWindowUs = minOf(steadyWindowUs, 2_000_000L)

        playThread = thread(name = "CapCraftAudio", isDaemon = true) {
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(8192)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                var windowStart = startAt
                var windowEnd = (startAt + initialWindowUs).coerceAtMost(durationUs)
                var sources = collectAudibleWindow(doc, session.projectPath, windowStart, windowEnd)
                fun schedulePrefetch(from: Long): Pair<Long, Future<List<AudibleClip>>>? {
                    if (from >= durationUs) return null
                    val to = (from + steadyWindowUs).coerceAtMost(durationUs)
                    return to to prefetchExecutor.submit<List<AudibleClip>> {
                        collectAudibleWindow(doc, session.projectPath, from, to)
                    }
                }
                var nextPrefetch = schedulePrefetch(windowEnd)
                val chunkFrames = 2048 // ~46 ms per chunk
                val chunkUs = (chunkFrames * 1_000_000L) / SAMPLE_RATE
                val pcm = ShortArray(chunkFrames * 2)
                var curUs = startAt

                playStartNano = System.nanoTime()
                clockRunning = true
                track.play()

                while (!signal.get() && curUs < durationUs) {
                    if (curUs >= windowEnd) {
                        windowStart = curUs
                        val pf = nextPrefetch
                        if (pf != null && windowStart < pf.first) {
                            windowEnd = pf.first
                            sources = runCatching { pf.second.get() }.getOrElse {
                                collectAudibleWindow(doc, session.projectPath, windowStart, (windowStart + steadyWindowUs).coerceAtMost(durationUs))
                            }
                        } else {
                            windowEnd = (windowStart + steadyWindowUs).coerceAtMost(durationUs)
                            sources = collectAudibleWindow(doc, session.projectPath, windowStart, windowEnd)
                        }
                        nextPrefetch = schedulePrefetch(windowEnd)
                    }
                    mixChunkInto(sources, curUs, chunkFrames, pcm, EngineState.playbackMuted)
                    val written = track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) break
                    curUs += chunkUs
                    clockUs = min(durationUs, playBaseUs + (System.nanoTime() - playStartNano) / 1000L)
                }
                nextPrefetch?.second?.cancel(true)
                if (!signal.get() && curUs >= durationUs) {
                    clockUs = durationUs
                }
            } catch (_: Throwable) {
            } finally {
                clockRunning = false
                playingFlag = false
                runCatching {
                    track?.pause()
                    track?.flush()
                    track?.release()
                }
            }
        }
    }

    @Synchronized
    fun pause() {
        clockRunning = false
        playingFlag = false
        stopSignal.set(true)
        playThread?.interrupt()
        playThread = null
    }

    fun seek(toUs: Long) {
        if (!playingFlag) {
            clockUs = toUs.coerceAtLeast(0L)
            return
        }
        synchronized(this) {
            if (playingFlag) {
                pause()
                play(toUs)
            } else {
                clockUs = toUs.coerceAtLeast(0L)
            }
        }
    }

    fun positionUs(): Long =
        if (playingFlag && clockRunning) {
            (playBaseUs + (System.nanoTime() - playStartNano) / 1000L).coerceAtLeast(0L)
        } else {
            clockUs
        }

    fun isPlaying(): Boolean = playingFlag

    fun setMuted(muted: Boolean) {
        EngineState.playbackMuted = muted
    }

    fun clear() {
        pause()
        pcmCache.clear()
        clockUs = 0L
    }

    internal data class AudibleClip(
        val path: String,
        val startUs: Long,
        val durationUs: Long,
        val sourceStartUs: Long,
        val speed: Double,
        val volume: Double,
        val fadeInUs: Long,
        val fadeOutUs: Long,
        val stereo44k: ShortArray,
        val pcmBaseLocalUs: Long = 0L,
    )

    private fun collectAudibleWindow(
        doc: JSONObject,
        projectPath: String,
        winStartUs: Long,
        winEndUs: Long,
    ): List<AudibleClip> {
        val out = ArrayList<AudibleClip>()
        val tracks = doc.optJSONArray("tracks") ?: return out
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            if (row.optBoolean("muted", false)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.optJSONObject(ci) ?: continue
                val kind = c.optString("kind")
                val hasAudio = c.optBoolean("hasAudio", kind == "audio")
                val vol = c.optDouble("volume", 1.0)
                if (!hasAudio || vol <= 0.001) continue
                val clipStart = c.optLong("startUs", 0L)
                val dur = c.optLong("durationUs", 0L)
                val clipEnd = clipStart + dur
                if (clipEnd <= winStartUs || clipStart >= winEndUs) continue
                val path = Compositor.resolveMediaPath(projectPath, c.optString("path"))
                if (path.isBlank()) continue
                val srcStart = c.optLong("sourceStartUs", 0L)
                val spd = c.optDouble("speed", 1.0).coerceIn(0.1, 16.0)
                val localFrom = (winStartUs - clipStart).coerceIn(0L, dur)
                val localTo = (winEndUs - clipStart).coerceIn(localFrom, dur)
                val srcFrom = srcStart + (localFrom * spd).roundToInt().toLong()
                val srcTo = srcStart + maxOf((localFrom * spd).roundToInt().toLong() + 50_000L, (localTo * spd).roundToInt().toLong())
                val filters = c.optJSONArray("filters")
                val pcm = loadClipPcm(path, srcFrom, srcTo, filters)
                if (pcm.isEmpty()) continue
                out.add(
                    AudibleClip(
                        path = path,
                        startUs = clipStart,
                        durationUs = dur,
                        sourceStartUs = srcStart,
                        speed = spd,
                        volume = vol,
                        fadeInUs = (c.optDouble("fadeIn", 0.0) * 1_000_000.0).roundToInt().toLong(),
                        fadeOutUs = (c.optDouble("fadeOut", 0.0) * 1_000_000.0).roundToInt().toLong(),
                        stereo44k = pcm,
                        pcmBaseLocalUs = localFrom,
                    ),
                )
            }
        }
        return out
    }

    internal fun collectAudibleClips(doc: JSONObject, projectPath: String): List<AudibleClip> {
        val out = ArrayList<AudibleClip>()
        val tracks = doc.optJSONArray("tracks") ?: return out
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            if (row.optBoolean("muted", false)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.optJSONObject(ci) ?: continue
                val kind = c.optString("kind")
                val hasAudio = c.optBoolean("hasAudio", kind == "audio")
                val vol = c.optDouble("volume", 1.0)
                if (!hasAudio || vol <= 0.001) continue
                val path = Compositor.resolveMediaPath(projectPath, c.optString("path"))
                if (path.isBlank()) continue
                val srcStart = c.optLong("sourceStartUs", 0L)
                val dur = c.optLong("durationUs", 0L)
                val spd = c.optDouble("speed", 1.0).coerceIn(0.1, 16.0)
                val srcSpan = (dur * spd).roundToInt().toLong().coerceAtLeast(50_000L)
                val pcm = loadClipPcm(path, srcStart, srcStart + srcSpan, c.optJSONArray("filters"))
                if (pcm.isEmpty()) continue
                out.add(
                    AudibleClip(
                        path = path,
                        startUs = c.optLong("startUs", 0L),
                        durationUs = dur,
                        sourceStartUs = srcStart,
                        speed = spd,
                        volume = vol,
                        fadeInUs = (c.optDouble("fadeIn", 0.0) * 1_000_000.0).roundToInt().toLong(),
                        fadeOutUs = (c.optDouble("fadeOut", 0.0) * 1_000_000.0).roundToInt().toLong(),
                        stereo44k = pcm,
                        pcmBaseLocalUs = 0L,
                    ),
                )
            }
        }
        return out
    }

    private fun loadClipPcm(path: String, fromUs: Long, toUs: Long, filters: JSONArray?): ShortArray {
        val fKey = AudioDsp.signature(filters)
        val key = "$path|$fromUs|$toUs|$fKey"
        pcmCache[key]?.let { return it }
        val raw = MediaAnalyzer.decodeStereo44k(path, fromUs, toUs)
        val pcm = if (raw.isNotEmpty() && fKey.isNotEmpty()) AudioDsp.applyChain(raw, filters) else raw
        pcmCache[key] = pcm
        return pcm
    }

    internal fun mixChunkInto(
        sources: List<AudibleClip>,
        chunkStartUs: Long,
        frames: Int,
        outPcm: ShortArray,
        muted: Boolean,
    ) {
        outPcm.fill(0)
        if (muted || sources.isEmpty()) return
        val accL = FloatArray(frames)
        val accR = FloatArray(frames)
        val usPerFrame = 1_000_000.0 / SAMPLE_RATE

        for (clip in sources) {
            val clipEnd = clip.startUs + clip.durationUs
            val chunkEnd = chunkStartUs + (frames * usPerFrame).toLong()
            if (clipEnd <= chunkStartUs || clip.startUs >= chunkEnd) continue
            val totalPcmFrames = clip.stereo44k.size / 2
            if (totalPcmFrames == 0) continue

            for (f in 0 until frames) {
                val tUs = chunkStartUs + (f * usPerFrame).toLong()
                val localUs = tUs - clip.startUs
                if (localUs < clip.pcmBaseLocalUs || localUs >= clip.durationUs) continue

                var gain = clip.volume.toFloat()
                if (clip.fadeInUs > 0 && localUs < clip.fadeInUs) {
                    gain *= (localUs.toFloat() / clip.fadeInUs.toFloat()).coerceIn(0f, 1f)
                }
                val remUs = clip.durationUs - localUs
                if (clip.fadeOutUs > 0 && remUs < clip.fadeOutUs) {
                    gain *= (remUs.toFloat() / clip.fadeOutUs.toFloat()).coerceIn(0f, 1f)
                }

                val srcFrame = ((((localUs - clip.pcmBaseLocalUs) * clip.speed) / 1_000_000.0) * SAMPLE_RATE).toInt()
                if (srcFrame in 0 until totalPcmFrames) {
                    accL[f] += clip.stereo44k[srcFrame * 2] * gain
                    accR[f] += clip.stereo44k[srcFrame * 2 + 1] * gain
                }
            }
        }

        for (f in 0 until frames) {
            val l = accL[f].roundToInt().coerceIn(-32768, 32767).toShort()
            val r = accR[f].roundToInt().coerceIn(-32768, 32767).toShort()
            outPcm[f * 2] = l
            outPcm[f * 2 + 1] = r
        }
    }
}

private object AudioDsp {
    private const val SR = 44_100f

    fun signature(filters: JSONArray?): String {
        if (filters == null || filters.length() == 0) return ""
        val sb = StringBuilder()
        for (i in 0 until filters.length()) {
            val f = filters.optJSONObject(i) ?: continue
            val id = f.optString("id")
            if (id.isEmpty()) continue
            sb.append(id).append(':').append(f.optJSONObject("params")?.toString().orEmpty()).append(';')
        }
        return sb.toString()
    }

    fun applyChain(raw: ShortArray, filters: JSONArray?): ShortArray {
        if (filters == null || filters.length() == 0) return raw
        val frames = raw.size / 2
        if (frames <= 0) return raw
        val l = FloatArray(frames) { raw[it * 2] / 32768f }
        val r = FloatArray(frames) { raw[it * 2 + 1] / 32768f }

        for (i in 0 until filters.length()) {
            val link = filters.optJSONObject(i) ?: continue
            val id = link.optString("id")
            val p = link.optJSONObject("params") ?: JSONObject()
            applySingle(l, r, id, p)
        }

        val out = ShortArray(frames * 2)
        for (f in 0 until frames) {
            out[f * 2] = (tanh(l[f].toDouble()) * 32000.0).roundToInt().coerceIn(-32768, 32767).toShort()
            out[f * 2 + 1] = (tanh(r[f].toDouble()) * 32000.0).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun applySingle(l: FloatArray, r: FloatArray, id: String, p: JSONObject) {
        when (id) {
            "concat.denoise" -> {
                val str = (p.optDouble("strength", 50.0) / 100.0).toFloat().coerceIn(0.1f, 1f)
                noiseGate(l, r, threshold = 0.015f * str)
                lowPass(l, r, cutoff = 9500f - str * 2500f, mix = 0.35f)
            }
            "concat.enhance-voice" -> {
                highPass(l, r, cutoff = 110f, mix = 0.9f)
                presenceBoost(l, r, boost = 0.45f)
                normalizeSoft(l, r, targetPeak = 0.85f)
            }
            "concat.loudness" -> normalizeSoft(l, r, targetPeak = 0.88f)
            "concat.bass" -> lowShelfBoost(l, r, cutoff = 220f, boost = (p.optDouble("gain", 5.0) / 5.0).toFloat().coerceIn(0.2f, 2.2f))
            "concat.treble", "concat.bright" -> presenceBoost(l, r, boost = (p.optDouble("gain", 4.5) / 5.0).toFloat().coerceIn(0.2f, 1.8f))
            "capcraft.warm" -> {
                lowShelfBoost(l, r, cutoff = 260f, boost = 0.65f)
                lowPass(l, r, cutoff = 5200f, mix = 0.55f)
            }
            "concat.vinyl" -> {
                bandPass(l, r, lowCut = 260f, highCut = 4200f)
                addVinylCrackle(l, r, level = 0.03f)
            }
            "concat.radio" -> {
                bandPass(l, r, lowCut = 480f, highCut = 2900f)
                saturate(l, r, drive = 2.2f)
            }
            "concat.telephone" -> {
                bandPass(l, r, lowCut = 520f, highCut = 2500f)
                saturate(l, r, drive = 2.6f)
            }
            "concat.distorted" -> {
                val drv = (1f + p.optDouble("drive", 50.0).toFloat() / 16f).coerceIn(1.5f, 8f)
                saturate(l, r, drive = drv)
            }
            "concat.lofi" -> {
                lowPass(l, r, cutoff = 3200f, mix = 0.9f)
                bitCrush(l, r, step = 6, levels = 14f)
            }
            "concat.echo" -> {
                val delayS = p.optDouble("delay", 0.25).toFloat().coerceIn(0.05f, 0.9f)
                val decay = p.optDouble("decay", 0.4).toFloat().coerceIn(0.1f, 0.85f)
                echo(l, r, (delayS * SR).toInt(), decay, taps = 4)
            }
            "concat.room" -> reverb(l, r, delaysMs = intArrayOf(23, 37, 53), decay = 0.28f, wet = 0.35f)
            "concat.hall" -> reverb(l, r, delaysMs = intArrayOf(41, 67, 103, 149), decay = 0.45f, wet = 0.45f)
            "concat.plate" -> reverb(l, r, delaysMs = intArrayOf(19, 31, 47, 79), decay = 0.52f, wet = 0.48f)
            "concat.cathedral" -> reverb(l, r, delaysMs = intArrayOf(59, 97, 149, 211, 281), decay = 0.65f, wet = 0.6f)
            "concat.stadium" -> echo(l, r, (0.21f * SR).toInt(), 0.48f, taps = 5)
            "concat.underwater" -> {
                lowPass(l, r, cutoff = 420f, mix = 0.96f)
                vibrato(l, r, rateHz = 2.2f, depthSamples = 18f)
            }
            "concat.pitch" -> {
                val semi = p.optDouble("semitones", 0.0).toFloat()
                if (abs(semi) > 0.1f) pitchShift(l, r, 2f.pow(semi / 12f))
            }
            "concat.deep" -> {
                val semi = p.optDouble("pitch", -3.5).toFloat()
                pitchShift(l, r, 2f.pow(semi / 12f))
                lowShelfBoost(l, r, cutoff = 240f, boost = 0.6f)
            }
            "concat.chipmunk" -> {
                val semi = p.optDouble("pitch", 7.0).toFloat()
                pitchShift(l, r, 2f.pow(semi / 12f))
            }
            "concat.megaphone" -> {
                bandPass(l, r, lowCut = 620f, highCut = 3400f)
                saturate(l, r, drive = 3.2f)
                echo(l, r, (0.045f * SR).toInt(), 0.25f, taps = 2)
            }
            "concat.robot" -> {
                ringMod(l, r, freqHz = 62f, mix = 0.72f)
                reverb(l, r, delaysMs = intArrayOf(11, 17), decay = 0.45f, wet = 0.35f)
            }
            "concat.sweet" -> {
                pitchShift(l, r, 2f.pow(2.5f / 12f))
                presenceBoost(l, r, boost = 0.35f)
                reverb(l, r, delaysMs = intArrayOf(19, 31), decay = 0.3f, wet = 0.25f)
            }
            "capcraft.vibrato" -> vibrato(l, r, rateHz = p.optDouble("rate", 5.5).toFloat().coerceIn(1f, 12f), depthSamples = 28f)
            "capcraft.walkie-talkie" -> {
                bandPass(l, r, lowCut = 700f, highCut = 2300f)
                bitCrush(l, r, step = 4, levels = 18f)
                saturate(l, r, drive = 2.8f)
            }
            // New Voice Filters
            "capcraft.podcast" -> {
                highPass(l, r, cutoff = 95f, mix = 0.9f)
                lowShelfBoost(l, r, cutoff = 180f, boost = 0.45f)
                presenceBoost(l, r, boost = 0.4f)
                normalizeSoft(l, r, targetPeak = 0.9f)
            }
            "capcraft.studio" -> {
                highPass(l, r, cutoff = 85f, mix = 0.85f)
                presenceBoost(l, r, boost = 0.55f)
                reverb(l, r, delaysMs = intArrayOf(13, 21), decay = 0.22f, wet = 0.18f)
            }
            "capcraft.vintage-mic" -> {
                bandPass(l, r, lowCut = 340f, highCut = 3600f)
                saturate(l, r, drive = 1.9f)
            }
            "capcraft.old-tv" -> {
                bandPass(l, r, lowCut = 420f, highCut = 3100f)
                addVinylCrackle(l, r, level = 0.025f)
            }
            "capcraft.muffled" -> lowPass(l, r, cutoff = 580f, mix = 0.95f)
            "capcraft.boombox" -> {
                lowShelfBoost(l, r, cutoff = 180f, boost = 1.4f)
                presenceBoost(l, r, boost = 0.6f)
                saturate(l, r, drive = 1.6f)
            }
            "capcraft.bathroom" -> reverb(l, r, delaysMs = intArrayOf(13, 19, 29, 41), decay = 0.55f, wet = 0.52f)
            "capcraft.subway" -> {
                highPass(l, r, cutoff = 180f, mix = 0.7f)
                reverb(l, r, delaysMs = intArrayOf(47, 79, 127, 179), decay = 0.58f, wet = 0.55f)
            }
            "capcraft.cave" -> {
                lowPass(l, r, cutoff = 2800f, mix = 0.4f)
                echo(l, r, (0.28f * SR).toInt(), 0.52f, taps = 5)
            }
            "capcraft.dream-reverb" -> {
                reverb(l, r, delaysMs = intArrayOf(37, 61, 97, 149), decay = 0.62f, wet = 0.55f)
                chorus(l, r, mix = 0.45f)
            }
            "capcraft.tremolo" -> tremolo(l, r, rateHz = 7.5f, depth = 0.68f)
            "capcraft.slapback" -> echo(l, r, (0.095f * SR).toInt(), 0.42f, taps = 2)
            // New Voice Characters
            "capcraft.helium" -> pitchShift(l, r, 2f.pow(10f / 12f))
            "capcraft.giant" -> {
                pitchShift(l, r, 2f.pow(-6f / 12f))
                lowShelfBoost(l, r, cutoff = 210f, boost = 1.1f)
                reverb(l, r, delaysMs = intArrayOf(31, 53), decay = 0.38f, wet = 0.3f)
            }
            "capcraft.monster" -> {
                pitchShift(l, r, 2f.pow(-5.5f / 12f))
                saturate(l, r, drive = 2.4f)
                ringMod(l, r, freqHz = 28f, mix = 0.35f)
            }
            "capcraft.demon" -> {
                pitchShift(l, r, 2f.pow(-7.5f / 12f))
                saturate(l, r, drive = 2.6f)
                echo(l, r, (0.065f * SR).toInt(), 0.42f, taps = 3)
            }
            "capcraft.alien" -> {
                vibrato(l, r, rateHz = 11f, depthSamples = 34f)
                ringMod(l, r, freqHz = 135f, mix = 0.5f)
            }
            "capcraft.fairy" -> {
                pitchShift(l, r, 2f.pow(5.5f / 12f))
                reverb(l, r, delaysMs = intArrayOf(29, 47, 73), decay = 0.48f, wet = 0.42f)
            }
            "capcraft.cyber-voice" -> {
                ringMod(l, r, freqHz = 95f, mix = 0.48f)
                bitCrush(l, r, step = 3, levels = 24f)
                chorus(l, r, mix = 0.45f)
            }
            "capcraft.synth-voice" -> {
                ringMod(l, r, freqHz = 140f, mix = 0.65f)
                echo(l, r, (0.03f * SR).toInt(), 0.4f, taps = 3)
            }
            "capcraft.kid" -> {
                pitchShift(l, r, 2f.pow(4.2f / 12f))
                presenceBoost(l, r, boost = 0.25f)
            }
            "capcraft.whisper-fx" -> {
                highPass(l, r, cutoff = 950f, mix = 0.95f)
                lowPass(l, r, cutoff = 5200f, mix = 0.6f)
                reverb(l, r, delaysMs = intArrayOf(17, 29), decay = 0.35f, wet = 0.38f)
            }
            "capcraft.chorus-voice" -> {
                chorus(l, r, mix = 0.72f)
                reverb(l, r, delaysMs = intArrayOf(29, 43, 67), decay = 0.42f, wet = 0.35f)
            }
            "capcraft.intercom" -> {
                bandPass(l, r, lowCut = 550f, highCut = 2700f)
                saturate(l, r, drive = 2.4f)
                reverb(l, r, delaysMs = intArrayOf(31, 53), decay = 0.35f, wet = 0.3f)
            }
        }
    }

    private fun lowPass(l: FloatArray, r: FloatArray, cutoff: Float, mix: Float) {
        val rc = 1f / (2f * PI.toFloat() * cutoff.coerceIn(80f, 18000f))
        val dt = 1f / SR
        val a = (dt / (rc + dt)).coerceIn(0.005f, 0.98f)
        var yl = l[0]
        var yr = r[0]
        for (i in l.indices) {
            yl += a * (l[i] - yl)
            yr += a * (r[i] - yr)
            l[i] = l[i] * (1f - mix) + yl * mix
            r[i] = r[i] * (1f - mix) + yr * mix
        }
    }

    private fun highPass(l: FloatArray, r: FloatArray, cutoff: Float, mix: Float) {
        val rc = 1f / (2f * PI.toFloat() * cutoff.coerceIn(40f, 8000f))
        val dt = 1f / SR
        val a = (rc / (rc + dt)).coerceIn(0.05f, 0.995f)
        var yl = 0f; var yr = 0f
        var prevL = l[0]; var prevR = r[0]
        for (i in l.indices) {
            yl = a * (yl + l[i] - prevL)
            yr = a * (yr + r[i] - prevR)
            prevL = l[i]; prevR = r[i]
            l[i] = l[i] * (1f - mix) + yl * mix
            r[i] = r[i] * (1f - mix) + yr * mix
        }
    }

    private fun bandPass(l: FloatArray, r: FloatArray, lowCut: Float, highCut: Float) {
        highPass(l, r, lowCut, 0.95f)
        lowPass(l, r, highCut, 0.95f)
    }

    private fun lowShelfBoost(l: FloatArray, r: FloatArray, cutoff: Float, boost: Float) {
        val lowL = l.copyOf(); val lowR = r.copyOf()
        lowPass(lowL, lowR, cutoff, 1f)
        for (i in l.indices) {
            l[i] += lowL[i] * boost
            r[i] += lowR[i] * boost
        }
    }

    private fun presenceBoost(l: FloatArray, r: FloatArray, boost: Float) {
        val hiL = l.copyOf(); val hiR = r.copyOf()
        highPass(hiL, hiR, 1800f, 1f)
        for (i in l.indices) {
            l[i] += hiL[i] * boost
            r[i] += hiR[i] * boost
        }
    }

    private fun saturate(l: FloatArray, r: FloatArray, drive: Float) {
        for (i in l.indices) {
            l[i] = tanh((l[i] * drive).toDouble()).toFloat()
            r[i] = tanh((r[i] * drive).toDouble()).toFloat()
        }
    }

    private fun bitCrush(l: FloatArray, r: FloatArray, step: Int, levels: Float) {
        val s = step.coerceAtLeast(1)
        var holdL = 0f; var holdR = 0f
        for (i in l.indices) {
            if (i % s == 0) {
                holdL = (l[i] * levels).roundToInt() / levels
                holdR = (r[i] * levels).roundToInt() / levels
            }
            l[i] = holdL
            r[i] = holdR
        }
    }

    private fun noiseGate(l: FloatArray, r: FloatArray, threshold: Float) {
        var env = 0f
        for (i in l.indices) {
            val amp = maxOf(abs(l[i]), abs(r[i]))
            env = env * 0.992f + amp * 0.008f
            val g = if (env < threshold) (env / threshold.coerceAtLeast(0.001f)).pow(2f) else 1f
            l[i] *= g
            r[i] *= g
        }
    }

    private fun normalizeSoft(l: FloatArray, r: FloatArray, targetPeak: Float) {
        var peak = 0.01f
        for (i in l.indices) {
            val a = maxOf(abs(l[i]), abs(r[i]))
            if (a > peak) peak = a
        }
        val gain = (targetPeak / peak).coerceIn(0.4f, 3.2f)
        for (i in l.indices) {
            l[i] *= gain
            r[i] *= gain
        }
    }

    private fun addVinylCrackle(l: FloatArray, r: FloatArray, level: Float) {
        val rand = java.util.Random(42)
        for (i in l.indices) {
            var n = (rand.nextFloat() * 2f - 1f) * level * 0.35f
            if (rand.nextInt(1800) == 0) n += (rand.nextFloat() * 2f - 1f) * level * 3.5f
            l[i] += n
            r[i] += n * 0.9f
        }
    }

    private fun echo(l: FloatArray, r: FloatArray, delaySamples: Int, decay: Float, taps: Int) {
        val srcL = l.copyOf(); val srcR = r.copyOf()
        val d = delaySamples.coerceAtLeast(1)
        for (tap in 1..taps) {
            val off = tap * d
            val g = decay.pow(tap.toFloat())
            for (i in off until l.size) {
                l[i] += srcL[i - off] * g
                r[i] += srcR[i - off] * g
            }
        }
    }

    private fun reverb(l: FloatArray, r: FloatArray, delaysMs: IntArray, decay: Float, wet: Float) {
        val srcL = l.copyOf(); val srcR = r.copyOf()
        for ((idx, ms) in delaysMs.withIndex()) {
            val d = ((ms / 1000f) * SR).toInt().coerceAtLeast(1)
            val g = wet * decay.pow((idx * 0.45f) + 0.5f)
            for (i in d until l.size) {
                // Slight stereo crossfeed for natural room width
                l[i] += (srcL[i - d] * 0.75f + srcR[i - d] * 0.25f) * g
                r[i] += (srcR[i - d] * 0.75f + srcL[i - d] * 0.25f) * g
            }
        }
    }

    private fun vibrato(l: FloatArray, r: FloatArray, rateHz: Float, depthSamples: Float) {
        val srcL = l.copyOf(); val srcR = r.copyOf()
        val n = l.size
        for (i in 0 until n) {
            val mod = depthSamples * (0.5f + 0.5f * sin(2.0 * PI * rateHz * i / SR).toFloat())
            val idx = (i - mod).coerceIn(0f, (n - 2).toFloat())
            val i0 = idx.toInt()
            val frac = idx - i0
            l[i] = srcL[i0] * (1f - frac) + srcL[i0 + 1] * frac
            r[i] = srcR[i0] * (1f - frac) + srcR[i0 + 1] * frac
        }
    }

    private fun tremolo(l: FloatArray, r: FloatArray, rateHz: Float, depth: Float) {
        for (i in l.indices) {
            val g = 1f - depth * (0.5f + 0.5f * sin(2.0 * PI * rateHz * i / SR).toFloat())
            l[i] *= g
            r[i] *= g
        }
    }

    private fun ringMod(l: FloatArray, r: FloatArray, freqHz: Float, mix: Float) {
        for (i in l.indices) {
            val car = sin(2.0 * PI * freqHz * i / SR).toFloat()
            l[i] = l[i] * (1f - mix) + (l[i] * car) * mix
            r[i] = r[i] * (1f - mix) + (r[i] * car) * mix
        }
    }

    private fun chorus(l: FloatArray, r: FloatArray, mix: Float) {
        val srcL = l.copyOf(); val srcR = r.copyOf()
        val n = l.size
        for (i in 0 until n) {
            val d1 = 420f + 160f * sin(2.0 * PI * 1.4 * i / SR).toFloat()
            val d2 = 590f + 190f * sin(2.0 * PI * 1.9 * i / SR + 1.2).toFloat()
            val i1 = (i - d1).toInt().coerceIn(0, n - 1)
            val i2 = (i - d2).toInt().coerceIn(0, n - 1)
            l[i] = l[i] * (1f - mix * 0.4f) + (srcL[i1] + srcR[i2]) * 0.5f * mix
            r[i] = r[i] * (1f - mix * 0.4f) + (srcR[i1] + srcL[i2]) * 0.5f * mix
        }
    }

    /** Clean dual-grain Hann-window overlap-add pitch shifter preserving duration. */
    private fun pitchShift(l: FloatArray, r: FloatArray, ratio: Float) {
        val n = l.size
        if (n < 256 || abs(ratio - 1f) < 0.01f) return
        val srcL = l.copyOf()
        val srcR = r.copyOf()
        l.fill(0f)
        r.fill(0f)
        val win = 2048
        val hopOut = win / 2
        val hopIn = (hopOut / ratio).roundToInt().coerceIn(64, win * 2)
        // Wait: preserve timeline alignment cleanly with OLA phase-locked grains
        val hanning = FloatArray(win) { (0.5 * (1.0 - kotlin.math.cos(2.0 * PI * it / win))).toFloat() }
        var outPos = 0
        while (outPos < n) {
            val grainBase = outPos.toFloat()
            for (k in 0 until win) {
                val dst = outPos + k
                if (dst >= n) break
                val srcIdx = grainBase + (k - win / 2f) * ratio + win / 2f
                val i0 = srcIdx.toInt().coerceIn(0, n - 2)
                val f = (srcIdx - i0).coerceIn(0f, 1f)
                val sl = srcL[i0] * (1f - f) + srcL[i0 + 1] * f
                val sr = srcR[i0] * (1f - f) + srcR[i0 + 1] * f
                val w = hanning[k]
                l[dst] += sl * w
                r[dst] += sr * w
            }
            outPos += hopOut
        }
        // Normalize overlap weight (~1.0 for 50% Hann overlap, slight smoothing at edges)
        val norm = 1.0f
        if (hopIn > 0) {
            for (i in 0 until n) {
                l[i] *= norm
                r[i] *= norm
            }
        }
    }
}

fun play(fromUs: Long) = AudioEngine.play(fromUs)
fun pause() = AudioEngine.pause()
fun seek(toUs: Long) = AudioEngine.seek(toUs)
fun positionUs(): Long = AudioEngine.positionUs()
fun isPlaying(): Boolean = AudioEngine.isPlaying()
fun setMuted(muted: Boolean) = AudioEngine.setMuted(muted)
fun clearPlayback() = AudioEngine.clear()
