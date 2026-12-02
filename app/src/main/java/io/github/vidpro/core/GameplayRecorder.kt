package io.github.vidpro.core

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.Window
import android.webkit.WebView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Live **Gameplay Screen-Region Recorder** capturing the interactive game [WebView] via [PixelCopy]
 * (preserving WebGL, Three.js, Canvas 2D, Video, and DOM animations cleanly without HUD overlays)
 * and encoding frames in real time to an MP4 video.
 */
class GameplayRecorder(
    private val context: Context,
    private val webView: WebView,
    private val ratio: AnimCanvasRatio,
    private val resolution: GameplayResolution = GameplayResolution.P1080,
    private val fps: Int,
    private val gameName: String,
    private val onElapsedMs: (Long) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val active = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)

    private var outFile: File? = null
    private var captureJob: Job? = null
    private var encoderJob: Job? = null
    private var frameChannel: Channel<Pair<Bitmap, Long>>? = null
    private var activeDurationMs = 0L
    private var lastResumedMs = 0L

    private fun resolveDims(): Pair<Int, Int> {
        val dims = exportSize(ratio.widthPx.toUInt(), ratio.heightPx.toUInt(), resolution.shortSidePx.toUInt())
        val w = (dims[0].toInt() / 2 * 2).coerceAtLeast(16)
        val h = (dims[1].toInt() / 2 * 2).coerceAtLeast(16)
        return w to h
    }

    fun start(scope: CoroutineScope) {
        if (active.getAndSet(true)) return
        paused.set(false)
        activeDurationMs = 0L
        lastResumedMs = SystemClock.elapsedRealtime()

        val appCtx = context.applicationContext
        val tmpDir = File(appCtx.cacheDir, "gameplay_recordings").apply { mkdirs() }
        val safeName = gameName.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "Gameplay" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val targetFile = File(tmpDir, "${safeName}_$stamp.mp4")
        outFile = targetFile

        val (outW, outH) = resolveDims()
        val targetFps = fps.coerceIn(12, 30)
        val channel = Channel<Pair<Bitmap, Long>>(capacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        frameChannel = channel

        encoderJob = scope.launch(Dispatchers.Default) {
            encodeStreamToMp4(
                outFile = targetFile,
                outW = outW,
                outH = outH,
                fps = targetFps,
                channel = channel,
            )
        }

        val intervalMs = (1000L / targetFps).coerceAtLeast(30L)
        captureJob = scope.launch(Dispatchers.Default) {
            val window = findWindow(webView.context)
            var lastPtsUs = -1L
            while (isActive && active.get()) {
                val loopStart = SystemClock.elapsedRealtime()
                if (!paused.get()) {
                    val elapsedMs = activeDurationMs + (loopStart - lastResumedMs)
                    withContext(Dispatchers.Main) { onElapsedMs(elapsedMs) }

                    val ptsUs = (elapsedMs * 1000L).let { raw ->
                        if (raw <= lastPtsUs) lastPtsUs + (1_000_000L / targetFps) else raw
                    }
                    lastPtsUs = ptsUs

                    val captured = captureWebViewBitmap(webView, window, outW, outH)
                    if (captured != null) {
                        val offered = channel.trySend(captured to ptsUs).isSuccess
                        if (!offered && !captured.isRecycled) {
                            captured.recycle()
                        }
                    }
                }
                val spent = SystemClock.elapsedRealtime() - loopStart
                val wait = (intervalMs - spent).coerceAtLeast(8L)
                delay(wait)
            }
        }
    }

    fun setPaused(pause: Boolean) {
        if (!active.get()) return
        val wasPaused = paused.getAndSet(pause)
        val now = SystemClock.elapsedRealtime()
        if (!wasPaused && pause) {
            activeDurationMs += (now - lastResumedMs)
        } else if (wasPaused && !pause) {
            lastResumedMs = now
        }
    }

    suspend fun stopAndFinish(): File? {
        if (!active.getAndSet(false)) return outFile
        if (!paused.get()) {
            activeDurationMs += (SystemClock.elapsedRealtime() - lastResumedMs)
        }
        captureJob?.cancel()
        runCatching { captureJob?.join() }
        frameChannel?.close()
        encoderJob?.join()
        val f = outFile
        return if (f != null && f.isFile && f.length() > 0L) f else null
    }

    fun discard() {
        active.set(false)
        captureJob?.cancel()
        frameChannel?.close()
        encoderJob?.cancel()
        runCatching { outFile?.delete() }
        outFile = null
    }

    private fun captureWebViewBitmap(
        wv: WebView,
        window: Window?,
        outW: Int,
        outH: Int,
    ): Bitmap? {
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        if (window != null) {
            val loc = IntArray(2)
            val rectLatch = CountDownLatch(1)
            var validRect = false
            val rect = Rect()
            mainHandler.post {
                if (wv.isAttachedToWindow && wv.width > 4 && wv.height > 4) {
                    wv.getLocationInWindow(loc)
                    rect.set(loc[0], loc[1], loc[0] + wv.width, loc[1] + wv.height)
                    validRect = rect.width() > 4 && rect.height() > 4
                }
                rectLatch.countDown()
            }
            rectLatch.await(200, TimeUnit.MILLISECONDS)

            if (validRect) {
                val copyLatch = CountDownLatch(1)
                var success = false
                try {
                    PixelCopy.request(
                        window,
                        rect,
                        bmp,
                        { result ->
                            success = (result == PixelCopy.SUCCESS)
                            copyLatch.countDown()
                        },
                        mainHandler,
                    )
                    copyLatch.await(350, TimeUnit.MILLISECONDS)
                    if (success) return bmp
                } catch (_: Throwable) {
                }
            }
        }

        // Software draw fallback
        val drawLatch = CountDownLatch(1)
        mainHandler.post {
            runCatching {
                val vw = wv.width.coerceAtLeast(1)
                val vh = wv.height.coerceAtLeast(1)
                val canvas = Canvas(bmp)
                canvas.scale(outW.toFloat() / vw.toFloat(), outH.toFloat() / vh.toFloat())
                wv.draw(canvas)
            }
            drawLatch.countDown()
        }
        drawLatch.await(350, TimeUnit.MILLISECONDS)
        return bmp
    }

    private suspend fun encodeStreamToMp4(
        outFile: File,
        outW: Int,
        outH: Int,
        fps: Int,
        channel: Channel<Pair<Bitmap, Long>>,
    ) = withContext(Dispatchers.Default) {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var lastPtsUs = 0L

        try {
            val bitrateBps = suggestedBitrateKbps(outW.toUInt(), outH.toUInt(), fps.toUInt())
                .toInt().coerceIn(2_000, 18_000) * 1000
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            val m = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            var videoTrack = -1
            val vInfo = MediaCodec.BufferInfo()
            val argb = IntArray(outW * outH)
            val yuv = ByteArray(outW * outH * 3 / 2)

            fun drain(endOfStream: Boolean) {
                val ve = encoder ?: return
                while (true) {
                    val idx = ve.dequeueOutputBuffer(vInfo, if (endOfStream) 12_000 else 0)
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (videoTrack < 0) {
                            videoTrack = m.addTrack(ve.outputFormat)
                            m.start()
                            muxerStarted = true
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
                        val rBuf = ve.getOutputBuffer(retry)
                        if ((vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && vInfo.size > 0 && muxerStarted && rBuf != null) {
                            rBuf.position(vInfo.offset)
                            rBuf.limit(vInfo.offset + vInfo.size)
                            m.writeSampleData(videoTrack, rBuf, vInfo)
                        }
                        val eos = (vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        ve.releaseOutputBuffer(retry, false)
                        if (eos) break
                    } else {
                        break
                    }
                }
            }

            for ((bmp, ptsUs) in channel) {
                try {
                    bmp.getPixels(argb, 0, outW, 0, 0, outW, outH)
                    argbToYuv420SemiPlanar(argb, outW, outH, yuv)
                    val inIdx = encoder!!.dequeueInputBuffer(25_000)
                    if (inIdx >= 0) {
                        val inBuf = encoder!!.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        val n = min(inBuf.remaining(), yuv.size)
                        inBuf.put(yuv, 0, n)
                        lastPtsUs = ptsUs
                        encoder!!.queueInputBuffer(inIdx, 0, n, ptsUs, 0)
                    }
                    drain(false)
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }

            val eosIdx = encoder!!.dequeueInputBuffer(25_000)
            if (eosIdx >= 0) {
                encoder!!.queueInputBuffer(
                    eosIdx,
                    0,
                    0,
                    lastPtsUs + (1_000_000L / fps),
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
            }
            drain(true)

            runCatching { encoder?.stop(); encoder?.release() }
            encoder = null
            if (muxerStarted) {
                runCatching { m.stop() }
                muxerStarted = false
            }
            runCatching { m.release() }
            muxer = null
        } finally {
            for ((leftover, _) in channel) {
                if (!leftover.isRecycled) leftover.recycle()
            }
            runCatching { encoder?.stop(); encoder?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun findWindow(ctx: Context): Window? {
        var cur = ctx
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur.window
            cur = cur.baseContext
        }
        return null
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

    companion object {
        fun saveClipToAssets(context: Context, mp4File: File, title: String): UserAssetItem? =
            UserAssetStore.saveGeneratedFile(
                context = context,
                srcFile = mp4File,
                kind = AssetKind.VIDEO_BG,
                title = title.ifBlank { "Rekaman Gameplay" },
                folder = UserAssetStore.FOLDER_GAMEPLAY,
                sourceLabel = "Gameplay",
            )

        fun saveSnapshotToAssets(context: Context, pngFile: File, title: String): UserAssetItem? =
            UserAssetStore.saveGeneratedFile(
                context = context,
                srcFile = pngFile,
                kind = AssetKind.IMAGE_STICKER,
                title = title.ifBlank { "Snapshot Gameplay" },
                folder = UserAssetStore.FOLDER_GAMEPLAY,
                sourceLabel = "Gameplay",
            )

        fun publishPngToGallery(context: Context, file: File): Uri? = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Vidpro studio")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: return@runCatching null
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()

        fun publishMp4ToGallery(context: Context, file: File): Uri? = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Vidpro studio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: return@runCatching null
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }
}
