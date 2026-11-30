package io.github.artcraftandroid.capcraft.core

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class AnimExportRes(val id: String, val label: String, val shortSide: Int) {
    HD_720("720p", "720p HD", 720),
    FHD_1080("1080p", "1080p Full", 1080),
}

interface FrameAnimExportListener {
    fun onProgress(progress: Float)
    fun onDone(uri: Uri)
    fun onFailed(message: String, cancelled: Boolean)
}

/**
 * Direct MP4 Hardware/MediaCodec Exporter for [FrameAnimSpec].
 * Supports 1:1, 9:16, and 16:9 aspect ratios, multi-loop export, synced AAC audio muxing,
 * and zero-permission MediaStore Gallery publishing (`Movies/CapCraft`).
 */
object FrameAnimExporter {
    @Volatile
    private var cancelledFlag = AtomicBoolean(false)
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    fun cancel() {
        cancelledFlag.set(true)
    }

    fun exportMp4(
        context: Context,
        title: String,
        spec: FrameAnimSpec,
        resolution: AnimExportRes = AnimExportRes.HD_720,
        loopCount: Int = 1,
        includeAudio: Boolean = true,
        listener: FrameAnimExportListener,
    ) {
        val uiListener = object : FrameAnimExportListener {
            override fun onProgress(progress: Float) {
                mainHandler.post { listener.onProgress(progress) }
            }
            override fun onDone(uri: Uri) {
                mainHandler.post { listener.onDone(uri) }
            }
            override fun onFailed(message: String, cancelled: Boolean) {
                mainHandler.post { listener.onFailed(message, cancelled) }
            }
        }
        val flag = AtomicBoolean(false)
        cancelledFlag = flag
        val appCtx = context.applicationContext

        thread(name = "FrameAnimMp4Export", isDaemon = true) {
            val safeName = title.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "CapCraft_Anim" }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val tmpDir = File(appCtx.cacheDir, "anim_exports").apply { mkdirs() }
            val outFile = File(tmpDir, "${safeName}_$stamp.mp4")

            var videoEncoder: MediaCodec? = null
            var audioEncoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false

            try {
                // Ensure every frame's composite PNG is fresh on disk
                FrameAnimEngine.rebuildAllComposites(appCtx, spec)

                val dims = exportSize(spec.canvasW.toUInt(), spec.canvasH.toUInt(), resolution.shortSide.toUInt())
                val outW = (dims[0].toInt() / 2 * 2).coerceAtLeast(16)
                val outH = (dims[1].toInt() / 2 * 2).coerceAtLeast(16)
                val animFps = spec.fps.coerceIn(2, 30)
                val exportFps = if (animFps < 12) 24 else animFps
                val loops = loopCount.coerceIn(1, 5)
                val singleDurSec = spec.totalDurationSec()
                val totalDurSec = (singleDurSec * loops).coerceAtLeast(0.4f)
                val durationUs = (totalDurSec * 1_000_000.0).roundToLong().coerceAtLeast(400_000L)
                val frameIntervalUs = 1_000_000L / exportFps
                val totalOutFrames = max(1, ((durationUs + frameIntervalUs - 1) / frameIntervalUs).toInt())

                // Bounded LRU cache (max 4 scaled frames) keeps 1080p export heap under ~32 MB on low-RAM devices
                val scaledFrameCache = android.util.LruCache<String, IntArray>(4)
                val fallbackBg = if (spec.paperColor != "transparent") {
                    runCatching { Color.parseColor(spec.paperColor) }.getOrDefault(Color.BLACK)
                } else {
                    Color.BLACK
                }
                val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val work = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val workCanvas = Canvas(work)

                val camPixels = IntArray(outW * outH)
                val hasCamera = spec.cameraPreset != AnimCameraPreset.NONE

                fun getScaledFramePixels(frameId: String, localSec: Double): IntArray {
                    if (!hasCamera) {
                        scaledFrameCache.get(frameId)?.let { return it }
                    }
                    workCanvas.drawColor(fallbackBg)
                    val compFile = FrameAnimEngine.compositeFile(appCtx, spec.animDirId, frameId)
                    val compBmp = FrameAnimEngine.getBitmap(compFile)
                    if (compBmp != null && !compBmp.isRecycled) {
                        if (hasCamera) {
                            val cam = spec.evaluateCamera(localSec)
                            workCanvas.save()
                            workCanvas.translate(cam.panXFrac * outW, cam.panYFrac * outH)
                            workCanvas.scale(cam.scale, cam.scale, outW * 0.5f, outH * 0.5f)
                            workCanvas.drawBitmap(compBmp, null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bmpPaint)
                            workCanvas.restore()
                        } else {
                            workCanvas.drawBitmap(compBmp, null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bmpPaint)
                        }
                    }
                    if (!hasCamera) {
                        val pixels = IntArray(outW * outH)
                        work.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                        scaledFrameCache.put(frameId, pixels)
                        return pixels
                    }
                    work.getPixels(camPixels, 0, outW, 0, 0, outW, outH)
                    return camPixels
                }

                val bitrateBps = suggestedBitrateKbps(outW.toUInt(), outH.toUInt(), exportFps.toUInt()).toInt().coerceIn(2_000, 18_000) * 1000
                val vFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, exportFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                    configure(vFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }

                // Optional audio track decode & AAC encoder setup
                val pcmStereo: ShortArray = if (includeAudio && spec.audioEnabled && !spec.audioMuted) {
                    val offUs = (spec.audioOffsetSec * 1_000_000.0).roundToLong().coerceAtLeast(0L)
                    MediaAnalyzer.decodeStereo44k(spec.audioPath, offUs, offUs + durationUs + 250_000L)
                } else {
                    ShortArray(0)
                }
                val hasAudio = pcmStereo.isNotEmpty()
                if (hasAudio) {
                    val aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44_100, 2).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
                    }
                    audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                        configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        start()
                    }
                }

                val m = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = m
                var videoTrack = -1
                var audioTrack = -1
                val vInfo = MediaCodec.BufferInfo()
                val aInfo = MediaCodec.BufferInfo()
                var fallbackYuv: ByteArray? = null

                var audioCursorSamples = 0
                var audioCursorUs = 0L
                val chunkFrames = 1024
                val chunkShorts = ShortArray(chunkFrames * 2)
                val chunkByteBuffer = ByteBuffer.allocate(chunkShorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                var audioInputDone = !hasAudio
                var audioOutputDone = !hasAudio
                val totalPcmFrames = pcmStereo.size / 2
                val vol = spec.audioVolume.coerceIn(0f, 1f)

                fun tryStartMuxer(): Boolean {
                    if (muxerStarted) return true
                    val vReady = videoTrack >= 0
                    val aReady = !hasAudio || audioTrack >= 0
                    if (vReady && aReady) {
                        m.start()
                        muxerStarted = true
                    }
                    return muxerStarted
                }

                fun drainVideo(endOfStream: Boolean) {
                    val ve = videoEncoder ?: return
                    while (true) {
                        val idx = ve.dequeueOutputBuffer(vInfo, if (endOfStream) 12_000 else 0)
                        if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (videoTrack < 0) {
                                videoTrack = m.addTrack(ve.outputFormat)
                                tryStartMuxer()
                            }
                        } else if (idx >= 0) {
                            val buf = ve.getOutputBuffer(idx)
                            if ((vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && vInfo.size > 0 && muxerStarted && buf != null) {
                                buf.position(vInfo.offset)
                                buf.limit(vInfo.offset + vInfo.size)
                                m.writeSampleData(videoTrack, buf, vInfo)
                            }
                            val eos = (vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            ve.releaseOutputBuffer(idx, false)
                            if (eos || !endOfStream) break
                        } else if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            if (!endOfStream) break
                            val retry = ve.dequeueOutputBuffer(vInfo, 20_000)
                            if (retry < 0) break
                            if ((vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && vInfo.size > 0 && muxerStarted) {
                                val rBuf = ve.getOutputBuffer(retry)
                                if (rBuf != null) {
                                    rBuf.position(vInfo.offset)
                                    rBuf.limit(vInfo.offset + vInfo.size)
                                    m.writeSampleData(videoTrack, rBuf, vInfo)
                                }
                            }
                            val eos = (vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            ve.releaseOutputBuffer(retry, false)
                            if (eos) break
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
                                for (i in 0 until chunkFrames) {
                                    val srcF = audioCursorSamples + i
                                    if (srcF < totalPcmFrames) {
                                        chunkShorts[i * 2] = (pcmStereo[srcF * 2] * vol).roundToInt().coerceIn(-32768, 32767).toShort()
                                        chunkShorts[i * 2 + 1] = (pcmStereo[srcF * 2 + 1] * vol).roundToInt().coerceIn(-32768, 32767).toShort()
                                    } else {
                                        chunkShorts[i * 2] = 0
                                        chunkShorts[i * 2 + 1] = 0
                                    }
                                }
                                chunkByteBuffer.clear()
                                chunkByteBuffer.asShortBuffer().put(chunkShorts)
                                inBuf.put(chunkByteBuffer.array())
                                ae.queueInputBuffer(inIdx, 0, chunkShorts.size * 2, audioCursorUs, 0)
                                audioCursorSamples += chunkFrames
                                audioCursorUs = (audioCursorSamples * 1_000_000L) / 44_100L
                            }
                        }
                    }
                    while (!audioOutputDone) {
                        val outIdx = ae.dequeueOutputBuffer(aInfo, 0)
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (audioTrack < 0) {
                                audioTrack = m.addTrack(ae.outputFormat)
                                tryStartMuxer()
                            }
                        } else if (outIdx >= 0) {
                            val buf = ae.getOutputBuffer(outIdx)
                            if ((aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && aInfo.size > 0 && muxerStarted && buf != null) {
                                buf.position(aInfo.offset)
                                buf.limit(aInfo.offset + aInfo.size)
                                m.writeSampleData(audioTrack, buf, aInfo)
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

                if (hasAudio) {
                    repeat(6) {
                        if (audioTrack < 0) feedAndDrainAudio()
                    }
                }

                for (outFrameIdx in 0 until totalOutFrames) {
                    if (flag.get()) {
                        outFile.delete()
                        uiListener.onFailed("Ekspor dibatalkan.", true)
                        return@thread
                    }
                    val ptsUs = outFrameIdx * frameIntervalUs
                    val localSec = ptsUs / 1_000_000.0
                    val srcFrameIdx = spec.frameIndexAtTime(localSec)
                    val srcFrameId = spec.frames[srcFrameIdx].id
                    val argb = getScaledFramePixels(srcFrameId, localSec)

                    val inIdx = videoEncoder.dequeueInputBuffer(25_000)
                    if (inIdx >= 0) {
                        val img = runCatching { videoEncoder.getInputImage(inIdx) }.getOrNull()
                        if (img != null) {
                            writeArgbToYuvImage(argb, outW, outH, img)
                            img.close()
                            val bufSize = outW * outH * 3 / 2
                            videoEncoder.queueInputBuffer(inIdx, 0, bufSize, ptsUs, 0)
                        } else {
                            val yuv = fallbackYuv ?: ByteArray(outW * outH * 3 / 2).also { fallbackYuv = it }
                            argbToYuv420SemiPlanar(argb, outW, outH, yuv)
                            val inBuf = videoEncoder.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            val n = min(inBuf.remaining(), yuv.size)
                            inBuf.put(yuv, 0, n)
                            videoEncoder.queueInputBuffer(inIdx, 0, n, ptsUs, 0)
                        }
                    }
                    drainVideo(false)
                    while (hasAudio && audioCursorUs <= ptsUs + frameIntervalUs && !audioInputDone) {
                        feedAndDrainAudio()
                    }
                    uiListener.onProgress(((outFrameIdx + 1).toFloat() / totalOutFrames) * 0.94f)
                }

                scaledFrameCache.evictAll()
                if (!work.isRecycled) work.recycle()

                val eosIdx = videoEncoder.dequeueInputBuffer(25_000)
                if (eosIdx >= 0) {
                    videoEncoder.queueInputBuffer(eosIdx, 0, 0, durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                }
                drainVideo(true)
                while (hasAudio && !audioOutputDone && !flag.get()) {
                    feedAndDrainAudio()
                }

                // Finish muxer before publishing to MediaStore
                runCatching { videoEncoder.stop(); videoEncoder.release() }
                videoEncoder = null
                runCatching { audioEncoder?.stop(); audioEncoder?.release() }
                audioEncoder = null
                if (muxerStarted) {
                    runCatching { m.stop() }
                    muxerStarted = false
                }
                runCatching { m.release() }
                muxer = null

                val galleryUri = publishMp4ToGallery(appCtx, outFile, title)
                if (galleryUri != null) {
                    uiListener.onProgress(1f)
                    uiListener.onDone(galleryUri)
                } else {
                    outFile.delete()
                    uiListener.onFailed("Gagal menyimpan MP4 ke Galeri.", false)
                }
            } catch (t: Throwable) {
                outFile.delete()
                uiListener.onFailed(t.message ?: "Ekspor MP4 gagal.", flag.get())
            } finally {
                runCatching { videoEncoder?.stop(); videoEncoder?.release() }
                runCatching { audioEncoder?.stop(); audioEncoder?.release() }
                if (muxerStarted) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
            }
        }
    }

    /**
     * Exports [spec] as a lightweight looping Animated GIF89a to `Pictures/CapCraft` via MediaStore.
     * Supports transparent stickers when paperColor == "transparent" and applies Camera effects when active.
     */
    fun exportGif(
        context: Context,
        title: String,
        spec: FrameAnimSpec,
        shortSidePx: Int = 480,
        listener: FrameAnimExportListener,
    ) {
        val uiListener = object : FrameAnimExportListener {
            override fun onProgress(progress: Float) {
                mainHandler.post { listener.onProgress(progress) }
            }
            override fun onDone(uri: Uri) {
                mainHandler.post { listener.onDone(uri) }
            }
            override fun onFailed(message: String, cancelled: Boolean) {
                mainHandler.post { listener.onFailed(message, cancelled) }
            }
        }
        val flag = AtomicBoolean(false)
        cancelledFlag = flag
        val appCtx = context.applicationContext

        thread(name = "FrameAnimGifExport", isDaemon = true) {
            val safeName = title.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "CapCraft_Sticker" }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val tmpDir = File(appCtx.cacheDir, "anim_exports").apply { mkdirs() }
            val outFile = File(tmpDir, "${safeName}_$stamp.gif")

            try {
                FrameAnimEngine.rebuildAllComposites(appCtx, spec)
                val dims = exportSize(spec.canvasW.toUInt(), spec.canvasH.toUInt(), shortSidePx.toUInt())
                val outW = dims[0].toInt().coerceIn(64, 720)
                val outH = dims[1].toInt().coerceIn(64, 720)
                val animFps = spec.fps.coerceIn(2, 30)
                val hasTransparency = spec.paperColor == "transparent" && !(spec.staticBgEnabled && spec.staticBgVisible)
                val bgColor = if (hasTransparency) {
                    Color.TRANSPARENT
                } else {
                    runCatching { Color.parseColor(spec.paperColor) }.getOrDefault(Color.BLACK)
                }

                val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val work = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val workCanvas = Canvas(work)
                val pixels = IntArray(outW * outH)
                val hasCamera = spec.cameraPreset != AnimCameraPreset.NONE

                outFile.outputStream().buffered(32_768).use { bos ->
                    val writer = AnimatedGifWriter(bos, outW, outH, hasTransparency = hasTransparency, loopCount = 0)
                    if (!hasCamera) {
                        val frames = spec.frames
                        frames.forEachIndexed { idx, frame ->
                            if (flag.get()) {
                                outFile.delete()
                                uiListener.onFailed("Ekspor GIF dibatalkan.", true)
                                return@thread
                            }
                            workCanvas.drawColor(bgColor, android.graphics.PorterDuff.Mode.SRC)
                            val compFile = FrameAnimEngine.compositeFile(appCtx, spec.animDirId, frame.id)
                            val compBmp = FrameAnimEngine.getBitmap(compFile)
                            if (compBmp != null && !compBmp.isRecycled) {
                                workCanvas.drawBitmap(compBmp, null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bmpPaint)
                            }
                            work.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                            val delayMs = ((frame.holdFrames.coerceIn(1, 12) * 1000f) / animFps).roundToInt().coerceAtLeast(30)
                            writer.writeFrame(pixels, delayMs)
                            uiListener.onProgress(((idx + 1).toFloat() / frames.size.coerceAtLeast(1)) * 0.92f)
                        }
                    } else {
                        val totalTicks = spec.totalTicks()
                        val tickMs = (1000f / animFps).roundToInt().coerceAtLeast(30)
                        for (tick in 0 until totalTicks) {
                            if (flag.get()) {
                                outFile.delete()
                                uiListener.onFailed("Ekspor GIF dibatalkan.", true)
                                return@thread
                            }
                            val localSec = tick.toDouble() / animFps.toDouble()
                            val srcIdx = spec.frameIndexAtTime(localSec)
                            val frame = spec.frames[srcIdx]
                            workCanvas.drawColor(bgColor, android.graphics.PorterDuff.Mode.SRC)
                            val compFile = FrameAnimEngine.compositeFile(appCtx, spec.animDirId, frame.id)
                            val compBmp = FrameAnimEngine.getBitmap(compFile)
                            if (compBmp != null && !compBmp.isRecycled) {
                                val cam = spec.evaluateCamera(localSec)
                                workCanvas.save()
                                workCanvas.translate(cam.panXFrac * outW, cam.panYFrac * outH)
                                workCanvas.scale(cam.scale, cam.scale, outW * 0.5f, outH * 0.5f)
                                workCanvas.drawBitmap(compBmp, null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bmpPaint)
                                workCanvas.restore()
                            }
                            work.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                            writer.writeFrame(pixels, tickMs)
                            uiListener.onProgress(((tick + 1).toFloat() / totalTicks.coerceAtLeast(1)) * 0.92f)
                        }
                    }
                    writer.finish()
                }
                if (!work.isRecycled) work.recycle()

                val galleryUri = publishGifToGallery(appCtx, outFile, title)
                if (galleryUri != null) {
                    uiListener.onProgress(1f)
                    uiListener.onDone(galleryUri)
                } else {
                    outFile.delete()
                    uiListener.onFailed("Gagal menyimpan GIF ke Galeri.", false)
                }
            } catch (t: Throwable) {
                outFile.delete()
                uiListener.onFailed(t.message ?: "Ekspor GIF gagal.", flag.get())
            }
        }
    }

    /**
     * Exports every frame as numbered high-res PNGs bundled into a ZIP archive in `Download/CapCraft`.
     * Preserves alpha transparency when paperColor == "transparent".
     */
    fun exportPngSequenceZip(
        context: Context,
        title: String,
        spec: FrameAnimSpec,
        resolution: AnimExportRes = AnimExportRes.HD_720,
        listener: FrameAnimExportListener,
    ) {
        val uiListener = object : FrameAnimExportListener {
            override fun onProgress(progress: Float) {
                mainHandler.post { listener.onProgress(progress) }
            }
            override fun onDone(uri: Uri) {
                mainHandler.post { listener.onDone(uri) }
            }
            override fun onFailed(message: String, cancelled: Boolean) {
                mainHandler.post { listener.onFailed(message, cancelled) }
            }
        }
        val flag = AtomicBoolean(false)
        cancelledFlag = flag
        val appCtx = context.applicationContext

        thread(name = "FrameAnimPngZipExport", isDaemon = true) {
            val safeName = title.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "CapCraft_Anim" }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val tmpDir = File(appCtx.cacheDir, "anim_exports").apply { mkdirs() }
            val outFile = File(tmpDir, "${safeName}_${stamp}_PNGs.zip")

            try {
                FrameAnimEngine.rebuildAllComposites(appCtx, spec)
                val dims = exportSize(spec.canvasW.toUInt(), spec.canvasH.toUInt(), resolution.shortSide.toUInt())
                val outW = dims[0].toInt().coerceIn(64, 1920)
                val outH = dims[1].toInt().coerceIn(64, 1920)
                val hasTransparency = spec.paperColor == "transparent" && !(spec.staticBgEnabled && spec.staticBgVisible)
                val bgColor = if (hasTransparency) {
                    Color.TRANSPARENT
                } else {
                    runCatching { Color.parseColor(spec.paperColor) }.getOrDefault(Color.BLACK)
                }

                val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val work = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val workCanvas = Canvas(work)
                val hasCamera = spec.cameraPreset != AnimCameraPreset.NONE
                val animFps = spec.fps.coerceIn(2, 30)

                ZipOutputStream(outFile.outputStream().buffered(32_768)).use { zos ->
                    val frames = spec.frames
                    var elapsedTicks = 0
                    frames.forEachIndexed { idx, frame ->
                        if (flag.get()) {
                            outFile.delete()
                            uiListener.onFailed("Ekspor PNG dibatalkan.", true)
                            return@thread
                        }
                        workCanvas.drawColor(bgColor, android.graphics.PorterDuff.Mode.SRC)
                        val compFile = FrameAnimEngine.compositeFile(appCtx, spec.animDirId, frame.id)
                        val compBmp = FrameAnimEngine.getBitmap(compFile)
                        if (compBmp != null && !compBmp.isRecycled) {
                            if (hasCamera) {
                                val localSec = elapsedTicks.toDouble() / animFps.toDouble()
                                val cam = spec.evaluateCamera(localSec)
                                workCanvas.save()
                                workCanvas.translate(cam.panXFrac * outW, cam.panYFrac * outH)
                                workCanvas.scale(cam.scale, cam.scale, outW * 0.5f, outH * 0.5f)
                                workCanvas.drawBitmap(compBmp, null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bmpPaint)
                                workCanvas.restore()
                            } else {
                                workCanvas.drawBitmap(compBmp, null, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), bmpPaint)
                            }
                        }
                        elapsedTicks += frame.holdFrames.coerceAtLeast(1)
                        val entryName = String.format(Locale.US, "frame_%03d.png", idx + 1)
                        zos.putNextEntry(ZipEntry(entryName))
                        work.compress(Bitmap.CompressFormat.PNG, 100, zos)
                        zos.closeEntry()
                        uiListener.onProgress(((idx + 1).toFloat() / frames.size.coerceAtLeast(1)) * 0.94f)
                    }
                }
                if (!work.isRecycled) work.recycle()

                val zipUri = publishZipToDownloads(appCtx, outFile)
                if (zipUri != null) {
                    uiListener.onProgress(1f)
                    uiListener.onDone(zipUri)
                } else {
                    outFile.delete()
                    uiListener.onFailed("Gagal menyimpan ZIP PNG ke Download.", false)
                }
            } catch (t: Throwable) {
                outFile.delete()
                uiListener.onFailed(t.message ?: "Ekspor PNG ZIP gagal.", flag.get())
            }
        }
    }

    private fun writeArgbToYuvImage(argb: IntArray, w: Int, h: Int, image: android.media.Image) {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        for (j in 0 until h) {
            val yRowBase = j * yRowStride
            val uvRow = j shr 1
            val uRowBase = uvRow * uRowStride
            val vRowBase = uvRow * vRowStride
            for (i in 0 until w) {
                val c = argb[j * w + i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val y = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255)
                yBuf.put(yRowBase + i * yPixStride, y.toByte())
                if ((j and 1) == 0 && (i and 1) == 0) {
                    val uvCol = i shr 1
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val uIdx = uRowBase + uvCol * uPixStride
                    val vIdx = vRowBase + uvCol * vPixStride
                    if (uIdx < uBuf.capacity()) uBuf.put(uIdx, u.toByte())
                    if (vIdx < vBuf.capacity()) vBuf.put(vIdx, v.toByte())
                }
            }
        }
    }

    private fun argbToYuv420SemiPlanar(argb: IntArray, w: Int, h: Int, yuv: ByteArray) {
        val frameSize = w * h
        var yIdx = 0
        var uvIdx = frameSize
        for (j in 0 until h) {
            for (i in 0 until w) {
                val c = argb[j * w + i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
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

    private fun publishMp4ToGallery(context: Context, file: File, title: String = file.nameWithoutExtension): Uri? = runCatching {
        runCatching {
            UserAssetStore.saveGeneratedFile(
                context = context,
                srcFile = file,
                kind = AssetKind.VIDEO_BG,
                title = title.ifBlank { "Animasi MP4" },
                folder = UserAssetStore.FOLDER_EXPORTS,
                sourceLabel = "Studio Animasi",
            )
        }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CapCraft")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: return@runCatching null
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        file.delete()
        uri
    }.getOrNull()

    private fun publishGifToGallery(context: Context, file: File, title: String = file.nameWithoutExtension): Uri? = runCatching {
        runCatching {
            UserAssetStore.saveGeneratedFile(
                context = context,
                srcFile = file,
                kind = AssetKind.IMAGE_STICKER,
                title = title.ifBlank { "Stiker GIF" },
                folder = UserAssetStore.FOLDER_EXPORTS,
                sourceLabel = "Studio GIF",
            )
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/gif")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CapCraft")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: return@runCatching null
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        file.delete()
        uri
    }.getOrNull()

    private fun publishZipToDownloads(context: Context, file: File): Uri? = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CapCraft")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: return@runCatching null
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        file.delete()
        uri
    }.getOrNull()
}
