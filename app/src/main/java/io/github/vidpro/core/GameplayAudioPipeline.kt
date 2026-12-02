package io.github.vidpro.core

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Base64
import android.webkit.JavascriptInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Thread-safe coordinator ensuring [MediaMuxer.start] runs only after all expected tracks
 * (video-only, or video + AAC audio) have been registered via `INFO_OUTPUT_FORMAT_CHANGED`.
 */
class MuxerCoordinator(
    private val muxer: MediaMuxer,
    private val expectedTracks: Int,
) {
    private val lock = Object()
    private var videoTrack = -1
    private var audioTrack = -1
    private var addedCount = 0
    private var started = false
    private var released = false

    fun addVideoTrack(format: MediaFormat): Int = synchronized(lock) {
        if (released) return -1
        if (videoTrack < 0) {
            videoTrack = muxer.addTrack(format)
            addedCount++
            tryStartLocked()
        }
        videoTrack
    }

    fun addAudioTrack(format: MediaFormat): Int = synchronized(lock) {
        if (released) return -1
        if (audioTrack < 0) {
            audioTrack = muxer.addTrack(format)
            addedCount++
            tryStartLocked()
        }
        audioTrack
    }

    private fun tryStartLocked() {
        if (!started && addedCount >= expectedTracks) {
            muxer.start()
            started = true
            lock.notifyAll()
        }
    }

    fun awaitStarted(timeoutMs: Long = 2000L): Boolean = synchronized(lock) {
        if (started) return true
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!started && !released) {
            val rem = deadline - SystemClock.uptimeMillis()
            if (rem <= 0L) break
            runCatching { lock.wait(rem) }
        }
        started
    }

    fun writeSample(trackIndex: Int, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (trackIndex < 0) return
        synchronized(lock) {
            if (started && !released) {
                muxer.writeSampleData(trackIndex, buffer, info)
            }
        }
    }

    fun finish() = synchronized(lock) {
        if (released) return
        if (started) {
            runCatching { muxer.stop() }
            started = false
        }
        runCatching { muxer.release() }
        released = true
        lock.notifyAll()
    }
}

/**
 * Exposed to the WebView as `window.VidproAudioBridge` so HTML games automatically stream
 * live WebAudio/DOM PCM audio chunks while recording and report detected input capabilities.
 */
class GameplayJsBridge(
    private val onCapabilities: (GameplayDetectedControls) -> Unit,
) {
    @Volatile
    var activeAudioPipeline: GameplayAudioPipeline? = null

    @JavascriptInterface
    fun onAudioPcm(base64Pcm: String?, sampleRate: Int, channels: Int) {
        val pipe = activeAudioPipeline ?: return
        if (base64Pcm.isNullOrEmpty()) return
        pipe.pushWebAudioBase64(base64Pcm, sampleRate, channels)
    }

    @JavascriptInterface
    fun onDetectedControls(json: String?) {
        if (json.isNullOrBlank()) return
        runCatching {
            val obj = JSONObject(json)
            onCapabilities(
                GameplayDetectedControls(
                    usesGamepadApi = obj.optBoolean("usesGamepadApi", false),
                    usesKeyboard = obj.optBoolean("usesKeyboard", false),
                    usesWasd = obj.optBoolean("usesWasd", false),
                    usesTouchControls = obj.optBoolean("usesTouchControls", false),
                ),
            )
        }
    }
}

/**
 * Real-time 44.1 kHz Stereo AAC audio mixer combining captured WebView WebAudio/MediaElement PCM
 * and optional microphone commentary, cleanly muxed into the recorded gameplay MP4.
 */
class GameplayAudioPipeline(
    private val captureGameAudio: Boolean,
    private val captureMicAudio: Boolean,
    private val coordinator: MuxerCoordinator,
) {
    private val active = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val pcmLock = Object()
    private val queuedWebShorts = ArrayDeque<Short>()

    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var feedJob: Job? = null
    private var drainJob: Job? = null

    fun pushWebAudioBase64(base64: String, srcSampleRate: Int, channels: Int) {
        if (!active.get() || paused.get() || !captureGameAudio) return
        val raw = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return
        if (raw.size < 2) return

        val sampleCountTotal = raw.size / 2
        val shorts = ShortArray(sampleCountTotal)
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)

        val ch = channels.coerceIn(1, 2)
        val resampled = resampleTo44100Stereo(shorts, srcSampleRate.coerceIn(8000, 96000), ch)
        synchronized(pcmLock) {
            // Keep max ~1.0 sec buffered so memory never grows unchecked
            val maxCap = SAMPLE_RATE * CHANNELS
            if (queuedWebShorts.size + resampled.size > maxCap) {
                val trim = (queuedWebShorts.size + resampled.size - maxCap).coerceAtMost(queuedWebShorts.size)
                repeat(trim) { queuedWebShorts.removeFirstOrNull() }
            }
            for (s in resampled) queuedWebShorts.addLast(s)
        }
    }

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): Boolean {
        if (active.getAndSet(true)) return false
        paused.set(false)

        return runCatching {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            val mc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            mc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            mc.start()
            audioCodec = mc

            if (captureMicAudio) {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                val rec = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2,
                    )
                }.getOrNull()
                if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                    runCatching { rec.startRecording() }
                    audioRecord = rec
                } else {
                    runCatching { rec?.release() }
                }
            }

            drainJob = scope.launch(Dispatchers.Default) {
                drainAudioCodec(mc)
            }

            feedJob = scope.launch(Dispatchers.Default) {
                val frameSamples = 1024 // 1024 stereo frames = 23.22 ms per AAC packet
                val packetShorts = ShortArray(frameSamples * CHANNELS)
                val micMono = ShortArray(frameSamples)
                val packetBytes = ByteArray(packetShorts.size * 2)
                var totalFramesEncoded = 0L
                val startElapsedMs = SystemClock.elapsedRealtime()
                var pausedCarryMs = 0L
                var pauseStartMs = 0L

                while (isActive && active.get()) {
                    if (paused.get()) {
                        if (pauseStartMs == 0L) pauseStartMs = SystemClock.elapsedRealtime()
                        // Discard mic samples while paused to avoid stale queue latency
                        audioRecord?.read(micMono, 0, micMono.size, AudioRecord.READ_NON_BLOCKING)
                        delay(20L)
                        continue
                    } else if (pauseStartMs != 0L) {
                        pausedCarryMs += (SystemClock.elapsedRealtime() - pauseStartMs)
                        pauseStartMs = 0L
                    }

                    val activeMs = (SystemClock.elapsedRealtime() - startElapsedMs - pausedCarryMs).coerceAtLeast(0L)
                    val targetFramesByClock = (activeMs * SAMPLE_RATE) / 1000L
                    if (totalFramesEncoded > targetFramesByClock + frameSamples) {
                        delay(10L)
                        continue
                    }

                    packetShorts.fill(0)
                    if (captureGameAudio) {
                        synchronized(pcmLock) {
                            val n = min(packetShorts.size, queuedWebShorts.size)
                            for (i in 0 until n) {
                                packetShorts[i] = queuedWebShorts.removeFirst()
                            }
                        }
                    }

                    val rec = audioRecord
                    if (captureMicAudio && rec != null) {
                        val readMic = runCatching {
                            rec.read(micMono, 0, micMono.size, AudioRecord.READ_NON_BLOCKING)
                        }.getOrDefault(0)
                        if (readMic > 0) {
                            for (i in 0 until min(readMic, frameSamples)) {
                                val m = micMono[i].toInt()
                                val l = (packetShorts[i * 2].toInt() + m).coerceIn(-32768, 32767)
                                val r = (packetShorts[i * 2 + 1].toInt() + m).coerceIn(-32768, 32767)
                                packetShorts[i * 2] = l.toShort()
                                packetShorts[i * 2 + 1] = r.toShort()
                            }
                        }
                    }

                    ByteBuffer.wrap(packetBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(packetShorts)
                    val inIdx = mc.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = mc.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        val putLen = min(inBuf.remaining(), packetBytes.size)
                        inBuf.put(packetBytes, 0, putLen)
                        val ptsUs = (totalFramesEncoded * 1_000_000L) / SAMPLE_RATE
                        mc.queueInputBuffer(inIdx, 0, putLen, ptsUs, 0)
                        totalFramesEncoded += frameSamples
                    } else {
                        delay(5L)
                    }
                }

                // Signal EOS to audio codec
                val eosIdx = runCatching { mc.dequeueInputBuffer(25_000L) }.getOrDefault(-1)
                if (eosIdx >= 0) {
                    val ptsUs = (totalFramesEncoded * 1_000_000L) / SAMPLE_RATE
                    runCatching {
                        mc.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                }
            }
            true
        }.getOrElse {
            discard()
            false
        }
    }

    fun setPaused(pause: Boolean) {
        paused.set(pause)
        if (pause) {
            synchronized(pcmLock) { queuedWebShorts.clear() }
        }
    }

    suspend fun stopAndFinish() {
        if (!active.getAndSet(false)) return
        runCatching { feedJob?.join() }
        feedJob = null
        runCatching { drainJob?.join() }
        drainJob = null
        releaseResources()
    }

    fun discard() {
        active.set(false)
        feedJob?.cancel()
        feedJob = null
        drainJob?.cancel()
        drainJob = null
        releaseResources()
    }

    private fun releaseResources() {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { audioCodec?.stop() }
        runCatching { audioCodec?.release() }
        audioCodec = null
        synchronized(pcmLock) { queuedWebShorts.clear() }
    }

    private fun drainAudioCodec(mc: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var trackIndex = -1
        try {
            while (true) {
                val outIdx = mc.dequeueOutputBuffer(info, 12_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (trackIndex < 0) {
                            trackIndex = coordinator.addAudioTrack(mc.outputFormat)
                        }
                    }
                    outIdx >= 0 -> {
                        val buf = mc.getOutputBuffer(outIdx)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            info.size > 0 &&
                            buf != null &&
                            coordinator.awaitStarted(2000L)
                        ) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            coordinator.writeSample(trackIndex, buf, info)
                        }
                        val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        mc.releaseOutputBuffer(outIdx, false)
                        if (eos) break
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        const val CHANNELS = 2
        const val BITRATE_BPS = 128_000

        internal fun resampleTo44100Stereo(
            src: ShortArray,
            srcRate: Int,
            srcChannels: Int,
        ): ShortArray {
            val ch = srcChannels.coerceIn(1, 2)
            val srcFrames = src.size / ch
            if (srcFrames <= 0) return ShortArray(0)
            if (srcRate == SAMPLE_RATE && ch == 2) return src

            val outFrames = ((srcFrames.toLong() * SAMPLE_RATE) / srcRate).toInt().coerceAtLeast(1)
            val out = ShortArray(outFrames * 2)
            val ratio = srcRate.toDouble() / SAMPLE_RATE.toDouble()
            for (i in 0 until outFrames) {
                val srcPos = (i * ratio).roundToInt().coerceIn(0, srcFrames - 1)
                if (ch == 1) {
                    val s = src[srcPos]
                    out[i * 2] = s
                    out[i * 2 + 1] = s
                } else {
                    out[i * 2] = src[srcPos * 2]
                    out[i * 2 + 1] = src[srcPos * 2 + 1]
                }
            }
            return out
        }
    }
}
