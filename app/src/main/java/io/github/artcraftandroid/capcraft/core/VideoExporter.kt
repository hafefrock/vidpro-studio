package io.github.artcraftandroid.capcraft.core

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object VideoExporter {
    @Volatile
    private var cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    fun startMp4(session: MobileSession, settings: ExportSettings, listener: ExportListener) {
        val flag = AtomicBoolean(false)
        cancelled = flag
        thread(name = "CapCraftExport", isDaemon = true) {
            val outFile = File(settings.output).apply { parentFile?.mkdirs() }
            var videoEncoder: MediaCodec? = null
            var audioEncoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false

            try {
                val doc = session.snapshotDoc()
                val srcW = doc.optInt("width", 1080).coerceAtLeast(2)
                val srcH = doc.optInt("height", 1920).coerceAtLeast(2)
                val dims = exportSize(srcW.toUInt(), srcH.toUInt(), settings.resolution)
                val outW = (dims[0].toInt() / 2) * 2
                val outH = (dims[1].toInt() / 2) * 2
                val fps = settings.fps.toInt().coerceIn(1, 60)
                val durationUs = computeDocumentDurationUs(doc).coerceAtLeast(100_000L)
                val frameIntervalUs = 1_000_000L / fps
                val totalFrames = max(1, ((durationUs + frameIntervalUs - 1) / frameIntervalUs).toInt())

                val mime = if (settings.hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
                val vFmt = MediaFormat.createVideoFormat(mime, outW, outH).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE, settings.bitrateKbps.toInt().coerceAtLeast(500) * 1000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                videoEncoder = MediaCodec.createEncoderByType(mime).apply {
                    configure(vFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }

                val audibleClips = AudioEngine.collectAudibleClips(doc, session.projectPath)
                val hasAudio = audibleClips.isNotEmpty()
                if (hasAudio) {
                    val aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44_100, 2).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                    }
                    audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                        configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        start()
                    }
                }

                muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var videoTrack = -1
                var audioTrack = -1
                val vInfo = MediaCodec.BufferInfo()
                val aInfo = MediaCodec.BufferInfo()
                val yuvBuf = ByteArray(outW * outH * 3 / 2)

                var audioCursorUs = 0L
                val audioChunkFrames = 1024
                val audioPcm = ShortArray(audioChunkFrames * 2)
                var audioInputDone = !hasAudio
                var audioOutputDone = !hasAudio

                fun tryStartMuxer(): Boolean {
                    if (muxerStarted) return true
                    val vReady = videoTrack >= 0
                    val aReady = !hasAudio || audioTrack >= 0
                    if (vReady && aReady) {
                        muxer.start()
                        muxerStarted = true
                    }
                    return muxerStarted
                }

                fun drainVideo(endOfStream: Boolean) {
                    while (true) {
                        val idx = videoEncoder.dequeueOutputBuffer(vInfo, if (endOfStream) 10_000 else 0)
                        if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (videoTrack < 0) {
                                videoTrack = muxer.addTrack(videoEncoder.outputFormat)
                                tryStartMuxer()
                            }
                        } else if (idx >= 0) {
                            val buf = videoEncoder.getOutputBuffer(idx)
                            if ((vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && vInfo.size > 0 && muxerStarted) {
                                buf?.position(vInfo.offset)
                                buf?.limit(vInfo.offset + vInfo.size)
                                muxer.writeSampleData(videoTrack, buf!!, vInfo)
                            }
                            val eos = (vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            videoEncoder.releaseOutputBuffer(idx, false)
                            if (eos || !endOfStream) break
                        } else if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            if (!endOfStream) break
                            // Give encoder a moment when flushing EOS
                            val retry = videoEncoder.dequeueOutputBuffer(vInfo, 20_000)
                            if (retry < 0) break
                            videoEncoder.releaseOutputBuffer(retry, false)
                        } else {
                            break
                        }
                    }
                }

                fun feedAndDrainAudio() {
                    val ae = audioEncoder ?: return
                    if (!audioInputDone) {
                        val inIdx = ae.dequeueInputBuffer(5_000)
                        if (inIdx >= 0) {
                            val inBuf = ae.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            if (audioCursorUs >= durationUs) {
                                ae.queueInputBuffer(inIdx, 0, 0, audioCursorUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                audioInputDone = true
                            } else {
                                AudioEngine.mixChunkInto(audibleClips, audioCursorUs, audioChunkFrames, audioPcm, muted = false)
                                val bb = ByteBuffer.allocate(audioPcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                                bb.asShortBuffer().put(audioPcm)
                                inBuf.put(bb.array())
                                ae.queueInputBuffer(inIdx, 0, audioPcm.size * 2, audioCursorUs, 0)
                                audioCursorUs += (audioChunkFrames * 1_000_000L) / 44_100L
                            }
                        }
                    }
                    while (!audioOutputDone) {
                        val outIdx = ae.dequeueOutputBuffer(aInfo, 0)
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (audioTrack < 0) {
                                audioTrack = muxer.addTrack(ae.outputFormat)
                                tryStartMuxer()
                            }
                        } else if (outIdx >= 0) {
                            val buf = ae.getOutputBuffer(outIdx)
                            if ((aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && aInfo.size > 0 && muxerStarted) {
                                buf?.position(aInfo.offset)
                                buf?.limit(aInfo.offset + aInfo.size)
                                muxer.writeSampleData(audioTrack, buf!!, aInfo)
                            }
                            if ((aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                audioOutputDone = true
                            }
                            ae.releaseOutputBuffer(outIdx, false)
                        } else {
                            break
                        }
                    }
                }

                // Warm up audio encoder format if needed so muxer can start immediately
                if (hasAudio) {
                    repeat(6) {
                        if (audioTrack < 0) feedAndDrainAudio()
                    }
                }

                for (frameIdx in 0 until totalFrames) {
                    if (flag.get()) {
                        outFile.delete()
                        listener.onFailed("Export cancelled.", true)
                        return@thread
                    }
                    val ptsUs = frameIdx * frameIntervalUs
                    val pic = Compositor.renderFrame(doc, session.projectPath, ptsUs, outW, outH, Motion.STILL)
                    rgbaToYuv420SemiPlanar(pic.rgba, outW, outH, yuvBuf)

                    val inIdx = videoEncoder.dequeueInputBuffer(25_000)
                    if (inIdx >= 0) {
                        val inBuf = videoEncoder.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        inBuf.put(yuvBuf, 0, min(inBuf.remaining(), yuvBuf.size))
                        videoEncoder.queueInputBuffer(inIdx, 0, yuvBuf.size, ptsUs, 0)
                    }
                    drainVideo(false)
                    while (hasAudio && audioCursorUs <= ptsUs + frameIntervalUs && !audioInputDone) {
                        feedAndDrainAudio()
                    }
                    listener.onProgress(((frameIdx + 1).toFloat() / totalFrames).coerceIn(0f, 0.99f))
                }

                // Signal video EOS
                val eosIdx = videoEncoder.dequeueInputBuffer(25_000)
                if (eosIdx >= 0) {
                    videoEncoder.queueInputBuffer(eosIdx, 0, 0, durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                }
                drainVideo(true)
                while (hasAudio && !audioOutputDone && !flag.get()) {
                    feedAndDrainAudio()
                }
                listener.onProgress(1f)
                listener.onDone(outFile.absolutePath)
            } catch (t: Throwable) {
                outFile.delete()
                listener.onFailed(t.message ?: "Export failed.", flag.get())
            } finally {
                runCatching { videoEncoder?.stop(); videoEncoder?.release() }
                runCatching { audioEncoder?.stop(); audioEncoder?.release() }
                if (muxerStarted) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
            }
        }
    }

    fun startGif(session: MobileSession, settings: GifSettings, listener: ExportListener) {
        val flag = AtomicBoolean(false)
        cancelled = flag
        thread(name = "CapCraftGifExport", isDaemon = true) {
            val outFile = File(settings.output).apply { parentFile?.mkdirs() }
            try {
                val doc = session.snapshotDoc()
                val srcW = doc.optInt("width", 1080).coerceAtLeast(2)
                val srcH = doc.optInt("height", 1920).coerceAtLeast(2)
                val dims = exportSize(srcW.toUInt(), srcH.toUInt(), settings.shortSide)
                val w = (dims[0].toInt() / 2 * 2).coerceIn(64, 720)
                val h = (dims[1].toInt() / 2 * 2).coerceIn(64, 720)
                val fps = settings.fps.toInt().coerceIn(2, 24)
                val durationUs = computeDocumentDurationUs(doc).coerceIn(100_000L, 20_000_000L)
                val stepUs = 1_000_000L / fps
                val frames = max(1, (durationUs / stepUs).toInt())
                val delayCs = (100 / fps).coerceAtLeast(2)

                FileOutputStream(outFile).use { fos ->
                    writeGifHeader(fos, w, h)
                    for (i in 0 until frames) {
                        if (flag.get()) {
                            outFile.delete()
                            listener.onFailed("Export cancelled.", true)
                            return@thread
                        }
                        val pic = Compositor.renderFrame(doc, session.projectPath, i * stepUs, w, h, Motion.STILL)
                        writeGifFrame(fos, pic.rgba, w, h, delayCs)
                        listener.onProgress(((i + 1).toFloat() / frames).coerceIn(0f, 0.99f))
                    }
                    fos.write(0x3B) // GIF Trailer
                }
                listener.onProgress(1f)
                listener.onDone(outFile.absolutePath)
            } catch (t: Throwable) {
                outFile.delete()
                listener.onFailed(t.message ?: "GIF export failed.", flag.get())
            }
        }
    }

    private fun rgbaToYuv420SemiPlanar(rgba: ByteArray, w: Int, h: Int, yuv: ByteArray) {
        val frameSize = w * h
        var yIdx = 0
        var uvIdx = frameSize
        for (j in 0 until h) {
            for (i in 0 until w) {
                val p = (j * w + i) * 4
                val r = rgba[p].toInt() and 0xFF
                val g = rgba[p + 1].toInt() and 0xFF
                val b = rgba[p + 2].toInt() and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIdx++] = y.coerceIn(0, 255).toByte()
                if ((j and 1) == 0 && (i and 1) == 0 && uvIdx + 1 < yuv.size) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    yuv[uvIdx++] = u.coerceIn(0, 255).toByte()
                    yuv[uvIdx++] = v.coerceIn(0, 255).toByte()
                }
            }
        }
    }

    private fun writeGifHeader(out: FileOutputStream, w: Int, h: Int) {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShortLE(out, w)
        writeShortLE(out, h)
        // Global Color Table: 1 byte = 0 (we use Local Color Table per frame or 6-6-6 + 16 grays = 256 table)
        out.write(0xF7) // GCT flag=1, color res=7, sort=0, size=7 (256 colors)
        out.write(0) // background index
        out.write(0) // pixel aspect ratio
        // Write 256-color RGB 6x6x6 + grayscale global palette
        var count = 0
        for (r in 0..5) for (g in 0..5) for (b in 0..5) {
            out.write((r * 51))
            out.write((g * 51))
            out.write((b * 51))
            count++
        }
        while (count < 256) {
            val v = ((count - 216) * 255 / 39).coerceIn(0, 255)
            out.write(v); out.write(v); out.write(v)
            count++
        }
        // Netscape 2.0 Looping Application Extension
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
    }

    private fun writeGifFrame(out: FileOutputStream, rgba: ByteArray, w: Int, h: Int, delayCs: Int) {
        // Graphic Control Extension
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x00))
        writeShortLE(out, delayCs)
        out.write(byteArrayOf(0x00, 0x00))
        // Image Descriptor
        out.write(0x2C)
        writeShortLE(out, 0); writeShortLE(out, 0)
        writeShortLE(out, w); writeShortLE(out, h)
        out.write(0x00) // no local color table

        val indices = ByteArray(w * h)
        for (i in 0 until w * h) {
            val p = i * 4
            val r = rgba[p].toInt() and 0xFF
            val g = rgba[p + 1].toInt() and 0xFF
            val b = rgba[p + 2].toInt() and 0xFF
            val rq = (r * 5 + 127) / 255
            val gq = (g * 5 + 127) / 255
            val bq = (b * 5 + 127) / 255
            indices[i] = (rq * 36 + gq * 6 + bq).toByte()
        }
        // Uncompressed LZW stream with clear codes to keep encoder tiny and fast
        out.write(8) // LZW min code size = 8 (9-bit codes; clear = 256, eoi = 257)
        val stream = BitLzwWriter(out)
        stream.writeCode(256, 9)
        var writtenSinceClear = 0
        for (b in indices) {
            stream.writeCode(b.toInt() and 0xFF, 9)
            writtenSinceClear++
            if (writtenSinceClear >= 120) {
                stream.writeCode(256, 9)
                writtenSinceClear = 0
            }
        }
        stream.writeCode(257, 9)
        stream.finish()
        out.write(0x00) // block terminator
    }

    private class BitLzwWriter(private val out: FileOutputStream) {
        private val block = ByteArrayOutputStream(255)
        private var curByte = 0
        private var curBits = 0

        fun writeCode(code: Int, bits: Int) {
            curByte = curByte or (code shl curBits)
            curBits += bits
            while (curBits >= 8) {
                emitByte(curByte and 0xFF)
                curByte = curByte ushr 8
                curBits -= 8
            }
        }

        private fun emitByte(b: Int) {
            block.write(b)
            if (block.size() >= 254) flushBlock()
        }

        private fun flushBlock() {
            val bytes = block.toByteArray()
            if (bytes.isNotEmpty()) {
                out.write(bytes.size)
                out.write(bytes)
                block.reset()
            }
        }

        fun finish() {
            if (curBits > 0) emitByte(curByte and 0xFF)
            flushBlock()
        }
    }

    private fun writeShortLE(out: FileOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
}

fun exportSize(w: UInt, h: UInt, resolution: UInt): List<UInt> {
    val fw = w.toDouble().coerceAtLeast(2.0)
    val fh = h.toDouble().coerceAtLeast(2.0)
    val targetShort = resolution.toDouble().coerceAtLeast(16.0)
    val scale = targetShort / min(fw, fh)
    val outW = ((fw * scale).roundToInt() / 2 * 2).coerceAtLeast(2).toUInt()
    val outH = ((fh * scale).roundToInt() / 2 * 2).coerceAtLeast(2).toUInt()
    return listOf(outW, outH)
}

fun suggestedBitrateKbps(w: UInt, h: UInt, fps: UInt): UInt {
    val pixels = w.toLong() * h.toLong()
    val f = fps.toLong().coerceAtLeast(1L)
    val kbps = ((pixels * f) / 6000L).coerceIn(1_500L, 45_000L)
    return kbps.toUInt()
}

fun startExport(session: MobileSession, settings: ExportSettings, listener: ExportListener) =
    VideoExporter.startMp4(session, settings, listener)

fun startGifExport(session: MobileSession, settings: GifSettings, listener: ExportListener) =
    VideoExporter.startGif(session, settings, listener)

fun cancelExport() = VideoExporter.cancel()
