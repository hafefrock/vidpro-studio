package io.github.vidpro.core

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Deterministic offscreen HTML/CSS/JS -> Frame Bitmap / FrameAnimSpec / MP4 / GIF renderer for **Code Studio**.
 */
object CodeStudioRenderer {
    private const val ASSET_HOST = "assets.capcraft.local"
    private val mainHandler = Handler(Looper.getMainLooper())

    fun configureStudioWebSettings(settings: WebSettings) {
        @Suppress("SetJavaScriptEnabled")
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setGeolocationEnabled(false)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }

    /**
     * Safely resolves `https://assets.capcraft.local/<fileName>` to files inside [UserAssetStore.filesDir].
     */
    fun interceptLocalAssetRequest(context: Context, request: WebResourceRequest?): WebResourceResponse? {
        val url = request?.url ?: return null
        if (!url.scheme.equals("https", ignoreCase = true) || !url.host.equals(ASSET_HOST, ignoreCase = true)) {
            return null
        }
        val rel = url.path?.trimStart('/') ?: return notFoundResponse()
        if (rel.isBlank() || rel.contains("..")) return notFoundResponse()

        val rootDir = UserAssetStore.filesDir(context).canonicalFile
        val target = File(rootDir, rel).canonicalFile
        if (!target.path.startsWith(rootDir.path + File.separator) || !target.isFile) {
            return notFoundResponse()
        }
        val mime = guessMime(target.extension)
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cross-Origin-Resource-Policy" to "cross-origin",
        )
        return runCatching {
            WebResourceResponse(mime, "UTF-8", 200, "OK", headers, FileInputStream(target))
        }.getOrElse { notFoundResponse() }
    }

    private fun notFoundResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun guessMime(ext: String): String = when (ext.lowercase(Locale.US)) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "mp4" -> "video/mp4"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        else -> "application/octet-stream"
    }

    suspend fun bakeToFrameAnimSpec(
        context: Context,
        project: CodeProjectSpec,
        onProgress: (Float) -> Unit,
        cancelled: AtomicBoolean,
    ): CharacterSpec = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val ratio = project.canvasRatio
        val outW = ratio.widthPx
        val outH = ratio.heightPx
        val fps = project.fps.coerceIn(10, 30)
        val totalFrames = max(2, (project.durationSec * fps).toInt().coerceIn(2, 180))

        val faId = "fa-code-${UUID.randomUUID().toString().take(8)}"
        val dir = FrameAnimEngine.animDir(appCtx, faId)
        val layerId = "l1"
        val frameSpecs = mutableListOf<AnimFrameSpec>()

        renderFramesSequential(
            context = appCtx,
            project = project,
            outW = outW,
            outH = outH,
            fps = fps,
            totalFrames = totalFrames,
            cancelled = cancelled,
        ) { idx, bmp ->
            val fId = "f_${idx + 1}"
            frameSpecs.add(AnimFrameSpec(id = fId, holdFrames = 1))
            val layerFile = FrameAnimEngine.layerFile(appCtx, faId, fId, layerId)
            FrameAnimEngine.saveBitmap(bmp, layerFile)
            val compFile = FrameAnimEngine.compositeFile(appCtx, faId, fId)
            FrameAnimEngine.saveBitmap(bmp, compFile)
            onProgress(((idx + 1).toFloat() / totalFrames.toFloat()).coerceIn(0f, 0.96f))
        }

        val faSpec = FrameAnimSpec(
            animDirId = faId,
            animDirPath = dir.absolutePath,
            ratioId = ratio.id,
            fps = fps,
            paperColor = if (project.transparentBg) "transparent" else "#0D1018",
            layers = listOf(AnimLayerSpec(id = layerId, name = "Code Output")),
            frames = frameSpecs,
        )
        val charSpec = CharacterSpec(
            id = "char-code-${UUID.randomUUID().toString().take(8)}",
            name = project.name.ifBlank { "Code Studio" },
            mode = "frame_anim",
            frameAnim = faSpec,
            appearance = CharacterAppearance(archetype = "custom", faceOverlayMode = "none"),
        )
        val saved = CharacterStore.save(appCtx, charSpec)
        UserAssetStore.registerCharacterAsset(
            context = appCtx,
            spec = saved,
            folder = UserAssetStore.FOLDER_CODE_STUDIO,
            sourceLabel = "Code Studio",
        )
        onProgress(1f)
        saved
    }

    suspend fun exportToMp4(
        context: Context,
        project: CodeProjectSpec,
        shortSidePx: Int = 720,
        onProgress: (Float) -> Unit,
        cancelled: AtomicBoolean,
    ): Uri = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val ratio = project.canvasRatio
        val dims = exportSize(ratio.widthPx.toUInt(), ratio.heightPx.toUInt(), shortSidePx.toUInt())
        val outW = (dims[0].toInt() / 2 * 2).coerceAtLeast(16)
        val outH = (dims[1].toInt() / 2 * 2).coerceAtLeast(16)
        val fps = project.fps.coerceIn(10, 30)
        val totalFrames = max(2, (project.durationSec * fps).toInt().coerceIn(2, 360))

        val safeName = project.name.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "CodeStudio" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tmpDir = File(appCtx.cacheDir, "code_exports").apply { mkdirs() }
        val outFile = File(tmpDir, "${safeName}_$stamp.mp4")

        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            val bitrateBps = suggestedBitrateKbps(outW.toUInt(), outH.toUInt(), fps.toUInt()).toInt().coerceIn(2_000, 14_000) * 1000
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
            val frameIntervalUs = 1_000_000L / fps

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

            renderFramesSequential(
                context = appCtx,
                project = project,
                outW = outW,
                outH = outH,
                fps = fps,
                totalFrames = totalFrames,
                cancelled = cancelled,
            ) { idx, bmp ->
                bmp.getPixels(argb, 0, outW, 0, 0, outW, outH)
                argbToYuv420SemiPlanar(argb, outW, outH, yuv)
                val inIdx = encoder!!.dequeueInputBuffer(25_000)
                if (inIdx >= 0) {
                    val inBuf = encoder!!.getInputBuffer(inIdx)!!
                    inBuf.clear()
                    val n = min(inBuf.remaining(), yuv.size)
                    inBuf.put(yuv, 0, n)
                    encoder!!.queueInputBuffer(inIdx, 0, n, idx * frameIntervalUs, 0)
                }
                drain(false)
                onProgress(((idx + 1).toFloat() / totalFrames.toFloat()) * 0.94f)
            }

            val eosIdx = encoder.dequeueInputBuffer(25_000)
            if (eosIdx >= 0) {
                encoder.queueInputBuffer(eosIdx, 0, 0, totalFrames * frameIntervalUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drain(true)

            runCatching { encoder.stop(); encoder.release() }
            encoder = null
            if (muxerStarted) {
                runCatching { m.stop() }
                muxerStarted = false
            }
            runCatching { m.release() }
            muxer = null

            runCatching {
                UserAssetStore.saveGeneratedFile(
                    context = appCtx,
                    srcFile = outFile,
                    kind = AssetKind.VIDEO_BG,
                    title = project.name.ifBlank { "Code Studio Video" },
                    folder = UserAssetStore.FOLDER_CODE_STUDIO,
                    sourceLabel = "Code Studio",
                )
            }
            val uri = publishMp4(appCtx, outFile) ?: throw IllegalStateException("Gagal menyimpan MP4 ke Galeri.")
            onProgress(1f)
            uri
        } finally {
            runCatching { encoder?.stop(); encoder?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { outFile.delete() }
        }
    }

    suspend fun exportToGif(
        context: Context,
        project: CodeProjectSpec,
        shortSidePx: Int = 480,
        onProgress: (Float) -> Unit,
        cancelled: AtomicBoolean,
    ): Uri = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val ratio = project.canvasRatio
        val dims = exportSize(ratio.widthPx.toUInt(), ratio.heightPx.toUInt(), shortSidePx.toUInt())
        val outW = dims[0].toInt().coerceIn(64, 640)
        val outH = dims[1].toInt().coerceIn(64, 640)
        val fps = project.fps.coerceIn(8, 24)
        val totalFrames = max(2, (project.durationSec * fps).toInt().coerceIn(2, 120))

        val safeName = project.name.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "CodeStudio" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tmpDir = File(appCtx.cacheDir, "code_exports").apply { mkdirs() }
        val outFile = File(tmpDir, "${safeName}_$stamp.gif")
        val pixels = IntArray(outW * outH)
        val delayMs = (1000f / fps).toInt().coerceAtLeast(35)

        try {
            outFile.outputStream().buffered(32_768).use { bos ->
                val writer = AnimatedGifWriter(bos, outW, outH, hasTransparency = project.transparentBg, loopCount = 0)
                renderFramesSequential(
                    context = appCtx,
                    project = project,
                    outW = outW,
                    outH = outH,
                    fps = fps,
                    totalFrames = totalFrames,
                    cancelled = cancelled,
                ) { idx, bmp ->
                    bmp.getPixels(pixels, 0, outW, 0, 0, outW, outH)
                    writer.writeFrame(pixels, delayMs)
                    onProgress(((idx + 1).toFloat() / totalFrames.toFloat()) * 0.94f)
                }
                writer.finish()
            }

            runCatching {
                UserAssetStore.saveGeneratedFile(
                    context = appCtx,
                    srcFile = outFile,
                    kind = AssetKind.IMAGE_STICKER,
                    title = "${project.name.ifBlank { "Code Studio" }} GIF",
                    folder = UserAssetStore.FOLDER_CODE_STUDIO,
                    sourceLabel = "Code Studio",
                )
            }
            val uri = publishGif(appCtx, outFile) ?: throw IllegalStateException("Gagal menyimpan GIF ke Galeri.")
            onProgress(1f)
            uri
        } finally {
            runCatching { outFile.delete() }
        }
    }

    /**
     * Creates a single offscreen software-backed [WebView], loads [project.htmlCode] with the
     * deterministic timing harness, and steps `capcraftSeek(t, dur)` for each frame `0 until totalFrames`.
     */
    private fun renderFramesSequential(
        context: Context,
        project: CodeProjectSpec,
        outW: Int,
        outH: Int,
        fps: Int,
        totalFrames: Int,
        cancelled: AtomicBoolean,
        onFrame: (index: Int, bitmap: Bitmap) -> Unit,
    ) {
        val wrappedHtml = CodeStudioStore.injectRuntimeHarness(project.htmlCode, project.durationSec, project.rig)
        val webViewHolder = arrayOfNulls<WebView>(1)
        val readyLatch = CountDownLatch(1)

        mainHandler.post {
            runCatching { WebView.enableSlowWholeDocumentDraw() }
            val wv = WebView(context).apply {
                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                setBackgroundColor(if (project.transparentBg) Color.TRANSPARENT else Color.parseColor("#0D1018"))
                configureStudioWebSettings(settings)
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                        interceptLocalAssetRequest(context, request)

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        mainHandler.postDelayed({ readyLatch.countDown() }, 120L)
                    }
                }
                measure(
                    View.MeasureSpec.makeMeasureSpec(outW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(outH, View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, outW, outH)
                loadDataWithBaseURL("https://$ASSET_HOST/", wrappedHtml, "text/html", "UTF-8", null)
            }
            webViewHolder[0] = wv
        }

        readyLatch.await(15, TimeUnit.SECONDS)
        val frameBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frameBmp)

        try {
            for (idx in 0 until totalFrames) {
                if (cancelled.get()) throw IllegalStateException("Render dibatalkan.")
                val tSec = idx.toDouble() / fps.toDouble()
                val stepLatch = CountDownLatch(1)
                mainHandler.post {
                    val wv = webViewHolder[0]
                    if (wv == null) {
                        stepLatch.countDown()
                        return@post
                    }
                    wv.evaluateJavascript("window.capcraftSeek && window.capcraftSeek($tSec, ${project.durationSec});") {
                        mainHandler.postDelayed({
                            if (project.transparentBg) {
                                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                            } else {
                                canvas.drawColor(Color.parseColor("#0D1018"))
                            }
                            wv.draw(canvas)
                            stepLatch.countDown()
                        }, 18L)
                    }
                }
                stepLatch.await(4, TimeUnit.SECONDS)
                onFrame(idx, frameBmp)
            }
        } finally {
            if (!frameBmp.isRecycled) frameBmp.recycle()
            mainHandler.post {
                webViewHolder[0]?.let { wv ->
                    runCatching { wv.stopLoading() }
                    runCatching { wv.destroy() }
                }
                webViewHolder[0] = null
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

    private fun publishMp4(context: Context, file: File): Uri? = runCatching {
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

    private fun publishGif(context: Context, file: File): Uri? = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/gif")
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
}
