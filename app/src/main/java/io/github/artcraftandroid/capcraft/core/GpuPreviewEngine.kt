@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.artcraftandroid.capcraft.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.asCoroutineDispatcher
import org.json.JSONArray
import org.json.JSONObject

/**
 * Hardware GPU preview pipeline using EGL14 + OpenGL ES 2.0 + MediaCodec SurfaceTexture.
 *
 * Video frames are decoded directly into an OES GPU texture (zero CPU YUV copy), scaled, cropped,
 * rotated, transformed, and color-adjusted in GLSL shaders on the GPU. Static text/shape/image
 * overlays are cached per active clip state and blended on GPU. Complex CPU-only effects or active
 * transitions seamlessly fall back to Compositor.renderFrameToBitmap drawn on the same GL surface.
 */
class GpuPreviewController(context: Context) {
    enum class RenderStatus { DRAWN, PENDING, CPU_FALLBACK }

    private val appContext = context.applicationContext
    private val glExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CapCraftGL").apply { priority = Thread.MAX_PRIORITY - 1 }
    }
    val dispatcher = glExecutor.asCoroutineDispatcher()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val syncThread = HandlerThread("CapCraftGlSync").apply { start() }
    private val syncHandler = Handler(syncThread.looper)

    @Volatile
    var isSurfaceReady: Boolean = false
        private set

    @Volatile
    var isFailed: Boolean = false
        private set

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0

    private var oesProgram: Int = 0
    private var oesAPos: Int = -1
    private var oesATex: Int = -1
    private var oesALocal: Int = -1
    private var oesUMvp: Int = -1
    private var oesUAlpha: Int = -1
    private var oesUBrightness: Int = -1
    private var oesUContrast: Int = -1
    private var oesUSaturation: Int = -1
    private var oesUTempTintScale: Int = -1
    private var oesUFade: Int = -1
    private var oesUVignette: Int = -1
    private var oesSTexture: Int = -1

    private var oesFastProgram: Int = 0
    private var oesFastAPos: Int = -1
    private var oesFastATex: Int = -1
    private var oesFastUMvp: Int = -1
    private var oesFastSTexture: Int = -1

    private var tex2dProgram: Int = 0
    private var t2dAPos: Int = -1
    private var t2dATex: Int = -1
    private var t2dSTexture: Int = -1

    private var tex2dColorProgram: Int = 0
    private var tcAPos: Int = -1
    private var tcATex: Int = -1
    private var tcALocal: Int = -1
    private var tcUMvp: Int = -1
    private var tcUAlpha: Int = -1
    private var tcUBrightness: Int = -1
    private var tcUContrast: Int = -1
    private var tcUSaturation: Int = -1
    private var tcUTempTintScale: Int = -1
    private var tcUFade: Int = -1
    private var tcUVignette: Int = -1
    private var tcSTexture: Int = -1

    private var tex2dMvpProgram: Int = 0
    private var tmAPos: Int = -1
    private var tmATex: Int = -1
    private var tmUMvp: Int = -1
    private var tmUAlpha: Int = -1
    private var tmSTexture: Int = -1

    private var oesTexId: Int = 0
    private var oesNextTexId: Int = 0
    private var oesExoTexId: Int = 0
    private var activeOesTexId: Int = 0
    private var prewarmedOesTexId: Int = 0
    private var mainImageTexId: Int = 0
    private var overlayTexId: Int = 0
    private var bgTexId: Int = 0
    private var fallbackTexId: Int = 0

    private class OverlayTexSlot {
        var texId: Int = 0
        var key: String = ""
        var width: Int = 0
        var height: Int = 0
        var lastUsedFrame: Long = 0L
    }

    private val overlaySlots = Array(8) { OverlayTexSlot() }
    private var overlayFrameSeq: Long = 0L

    private val vertexBuf: FloatBuffer = ByteBuffer.allocateDirect(4 * 6 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val tex2dVertexBuf: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private val projMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val stMatrix = FloatArray(16)

    private var activeVideoDecoder: GpuSurfaceVideoDecoder? = null
    private var activeVideoPath: String = ""
    private var prewarmedVideoDecoder: GpuSurfaceVideoDecoder? = null
    private var prewarmedVideoPath: String = ""

    private var exoPlayer: ExoPlayer? = null
    private var exoSurfaceTexture: SurfaceTexture? = null
    private var exoSurface: Surface? = null
    private val exoFramePending = AtomicBoolean(false)
    private val exoFrameSync = java.lang.Object()
    private val exoFailedPaths = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    @Volatile private var exoClipKey: String = ""
    @Volatile private var exoActivePath: String = ""
    @Volatile private var exoReady: Boolean = false
    @Volatile private var exoBuffering: Boolean = false
    @Volatile private var exoIsPlaying: Boolean = false
    @Volatile private var exoEnded: Boolean = false
    @Volatile private var exoFailed: Boolean = false
    @Volatile private var exoHasFirstFrame: Boolean = false
    @Volatile private var exoPreparingSinceMs: Long = 0L
    @Volatile private var exoLastSeekCmdMs: Long = 0L
    @Volatile private var exoAnchorSrcUs: Long = 0L
    @Volatile private var exoAnchorUptimeMs: Long = 0L
    @Volatile private var exoSpeed: Float = 1f
    @Volatile private var exoNudgeRatio: Float = 1f
    @Volatile private var exoVideoW: Int = 0
    @Volatile private var exoVideoH: Int = 0
    @Volatile private var exoUnappliedRot: Int = 0
    private var lastExoDrawnKey: String = ""

    private var cachedRevision: ULong? = null
    private var cachedDoc: JSONObject? = null

    private var cachedMainImageKey: String = ""
    private var cachedMainImageW: Int = 0
    private var cachedMainImageH: Int = 0

    private var cachedOverlayKey: String = ""
    private var cachedOverlayBitmap: Bitmap? = null
    private var overlayHasContent: Boolean = false

    private var cachedBgKey: String = ""
    private var cachedBgBitmap: Bitmap? = null
    private var fallbackBitmap: Bitmap? = null

    fun attachSurface(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (isFailed) return
        glExecutor.execute {
            runCatching {
                ensureEglContext()
                destroyWindowSurface()
                surfaceWidth = width.coerceAtLeast(2)
                surfaceHeight = height.coerceAtLeast(2)
                val attrs = intArrayOf(EGL14.EGL_NONE)
                val surf = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surfaceTexture, attrs, 0)
                if (surf == null || surf == EGL14.EGL_NO_SURFACE) {
                    throw IllegalStateException("eglCreateWindowSurface failed")
                }
                eglSurface = surf
                if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                    throw IllegalStateException("eglMakeCurrent failed")
                }
                ensureProgramsAndTextures()
                isSurfaceReady = true
            }.onFailure {
                isFailed = true
                isSurfaceReady = false
            }
        }
    }

    fun resizeSurface(width: Int, height: Int) {
        if (isFailed) return
        glExecutor.execute {
            surfaceWidth = width.coerceAtLeast(2)
            surfaceHeight = height.coerceAtLeast(2)
            lastExoDrawnKey = ""
        }
    }

    fun detachSurface() {
        isSurfaceReady = false
        pauseExoIfNeeded()
        glExecutor.execute {
            runCatching {
                lastExoDrawnKey = ""
                activeVideoDecoder?.release()
                activeVideoDecoder = null
                activeVideoPath = ""
                prewarmedVideoDecoder?.release()
                prewarmedVideoDecoder = null
                prewarmedVideoPath = ""
                destroyWindowSurface()
            }
        }
    }

    fun release() {
        isSurfaceReady = false
        glExecutor.execute {
            runCatching {
                activeVideoDecoder?.release()
                activeVideoDecoder = null
                activeVideoPath = ""
                prewarmedVideoDecoder?.release()
                prewarmedVideoDecoder = null
                prewarmedVideoPath = ""
                val surfToRelease = exoSurface
                val stToRelease = exoSurfaceTexture
                exoSurface = null
                exoSurfaceTexture = null
                mainHandler.post {
                    runCatching {
                        exoPlayer?.setVideoSurface(null)
                        exoPlayer?.release()
                        exoPlayer = null
                    }
                    runCatching { surfToRelease?.release() }
                    runCatching { stToRelease?.release() }
                }
                cachedOverlayBitmap?.recycle()
                cachedOverlayBitmap = null
                cachedBgBitmap?.recycle()
                cachedBgBitmap = null
                fallbackBitmap?.recycle()
                fallbackBitmap = null
                destroyTexturesAndPrograms()
                destroyEglContext()
            }
        }
        runCatching { glExecutor.shutdown() }
        runCatching { syncThread.quitSafely() }
    }

    /**
     * Renders one preview frame at [atUs] directly on the GL thread.
     * Combines Media3 ExoPlayer native hardware streaming during playback with fast hardware OES
     * decoding during scrubbing/pause, while falling back cleanly to Compositor for transitions/complex FX.
     */
    fun renderFrameOnGlThread(
        session: MobileSession,
        revision: ULong,
        atUs: Long,
        fallbackW: Int,
        fallbackH: Int,
        motion: Motion = Motion.PLAYING,
    ): RenderStatus {
        if (isFailed || !isSurfaceReady || eglSurface == EGL14.EGL_NO_SURFACE) return RenderStatus.CPU_FALLBACK
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return RenderStatus.CPU_FALLBACK

        val doc = if (cachedRevision == revision && cachedDoc != null) {
            cachedDoc!!
        } else {
            cachedOverlayKey = ""
            cachedBgKey = ""
            session.snapshotDoc().also {
                cachedDoc = it
                cachedRevision = revision
            }
        }

        val sw = surfaceWidth.coerceAtLeast(2)
        val sh = surfaceHeight.coerceAtLeast(2)
        GLES20.glViewport(0, 0, sw, sh)

        val projectPath = session.projectPath
        val tracks = doc.optJSONArray("tracks") ?: JSONArray()
        val mainRow = Compositor.findTrackByKind(tracks, "main")
        val mainClips = mainRow?.optJSONArray("clips") ?: JSONArray()
        val mainVisible = mainRow?.optBoolean("visible", true) != false
        val activeMainIdx = Compositor.findActiveMainIndex(mainClips, atUs)
        val activeMain = if (mainVisible && activeMainIdx >= 0) mainClips.optJSONObject(activeMainIdx) else null
        val globalEffects = Compositor.collectActiveLayers(tracks, atUs)

        val gpuColor = if (activeMain != null) {
            evaluateGpuFastPath(doc, tracks, mainClips, activeMainIdx, activeMain, atUs, globalEffects)
        } else null

        if (activeMain != null && gpuColor != null) {
            val mainKind = activeMain.optString("kind")
            val mediaPath = Compositor.resolveMediaPath(projectPath, activeMain.optString("path"), allowProxy = true)
            if (mainKind == "image") {
                pauseExoIfNeeded()
                if (ensureMainImageTexture(mediaPath, revision, sw, sh)) {
                    drawGpuFastImageFrame(
                        doc = doc,
                        projectPath = projectPath,
                        revision = revision,
                        tracks = tracks,
                        mainClip = activeMain,
                        colorSpec = gpuColor,
                        globalEffects = globalEffects,
                        atUs = atUs,
                        sw = sw,
                        sh = sh,
                        fallbackW = fallbackW,
                        fallbackH = fallbackH,
                    )
                    val swapped = EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                    if (motion == Motion.PLAYING) prewarmNextVideo(projectPath, mainClips, activeMainIdx, activeMain, atUs)
                    return if (swapped) RenderStatus.DRAWN else RenderStatus.CPU_FALLBACK
                }
            } else {
                val srcUs = Compositor.mapClipSourceUs(activeMain, atUs)
                val hasSpeedCurve = (activeMain.optJSONArray("speedCurve")?.length() ?: 0) >= 2
                val speed = activeMain.optDouble("speed", 1.0)
                val useExo = motion == Motion.PLAYING &&
                    !hasSpeedCurve &&
                    speed in 0.25..4.0 &&
                    mediaPath.isNotBlank() &&
                    mediaPath !in exoFailedPaths &&
                    File(mediaPath).isFile &&
                    exoSurface != null &&
                    oesExoTexId != 0

                if (useExo) {
                    // Release manual MediaCodec decoders so ExoPlayer holds exclusive hardware codec slots
                    if (activeVideoDecoder != null || prewarmedVideoDecoder != null) {
                        activeVideoDecoder?.release()
                        activeVideoDecoder = null
                        activeVideoPath = ""
                        prewarmedVideoDecoder?.release()
                        prewarmedVideoDecoder = null
                        prewarmedVideoPath = ""
                    }
                    syncExoPlayback(
                        clipId = activeMain.optString("id"),
                        path = mediaPath,
                        srcUs = srcUs,
                        speed = speed.toFloat(),
                    )
                    if (!exoHasFirstFrame && !exoFailed) {
                        awaitExoFrame(32L)
                    }
                    val hasNewExoFrame = exoFramePending.compareAndSet(true, false)
                    if (hasNewExoFrame) {
                        runCatching {
                            exoSurfaceTexture?.updateTexImage()
                            exoHasFirstFrame = true
                        }
                    }
                    if (exoHasFirstFrame && exoSurfaceTexture != null) {
                        val drawKey = "$revision|${activeMain.optString("id")}|$sw|$sh"
                        if (!hasNewExoFrame && lastExoDrawnKey == drawKey && !isSceneTimeAnimated(doc, tracks, activeMain, atUs)) {
                            return RenderStatus.DRAWN
                        }
                        val (dispW, dispH) = resolveVideoDisplaySize(doc, activeMain)
                        exoSurfaceTexture!!.getTransformMatrix(stMatrix)
                        val matrixHasRot = abs(stMatrix[1]) > 0.5f || abs(stMatrix[4]) > 0.5f || (stMatrix[0] < -0.5f && stMatrix[5] > 0.5f)
                        val effRot = if (matrixHasRot) 0 else exoUnappliedRot
                        drawGpuFastOesTex(
                            doc = doc,
                            projectPath = projectPath,
                            revision = revision,
                            tracks = tracks,
                            mainClip = activeMain,
                            texId = oesExoTexId,
                            rawDispW = dispW,
                            rawDispH = dispH,
                            effectiveRot = effRot,
                            stMat = stMatrix,
                            colorSpec = gpuColor,
                            globalEffects = globalEffects,
                            atUs = atUs,
                            sw = sw,
                            sh = sh,
                            fallbackW = fallbackW,
                            fallbackH = fallbackH,
                        )
                        val swapped = EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                        if (swapped) lastExoDrawnKey = drawKey
                        return if (swapped) RenderStatus.DRAWN else RenderStatus.CPU_FALLBACK
                    }
                    if (!exoFailed && (SystemClock.uptimeMillis() - exoPreparingSinceMs) < 900L) {
                        return RenderStatus.PENDING
                    }
                } else {
                    lastExoDrawnKey = ""
                    pauseExoIfNeeded()
                }

                val decoder = getOrOpenVideoDecoder(mediaPath)
                if (decoder != null && decoder.decodeToOes(srcUs, fastScrub = (motion == Motion.SCRUBBING))) {
                    lastExoDrawnKey = ""
                    drawGpuFastFrame(
                        doc = doc,
                        projectPath = projectPath,
                        revision = revision,
                        tracks = tracks,
                        mainClip = activeMain,
                        decoder = decoder,
                        colorSpec = gpuColor,
                        globalEffects = globalEffects,
                        atUs = atUs,
                        sw = sw,
                        sh = sh,
                        fallbackW = fallbackW,
                        fallbackH = fallbackH,
                    )
                    val swapped = EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                    if (motion == Motion.PLAYING) prewarmNextVideo(projectPath, mainClips, activeMainIdx, activeMain, atUs)
                    return if (swapped) RenderStatus.DRAWN else RenderStatus.CPU_FALLBACK
                }
            }
        } else {
            lastExoDrawnKey = ""
            pauseExoIfNeeded()
        }

        // Seamless GL fallback for transitions, complex pixel effects, image-only timelines, or unsupported streams
        lastExoDrawnKey = ""
        val bmp = Compositor.renderFrameToBitmap(
            doc = doc,
            projectPath = projectPath,
            atUs = atUs,
            outW = fallbackW,
            outH = fallbackH,
            motion = motion,
            overridePkgId = null,
            reusable = fallbackBitmap,
        )
        fallbackBitmap = bmp
        drawBitmapFullscreen(bmp, fallbackTexId, sw, sh)
        val swapped = EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        return if (swapped) RenderStatus.DRAWN else RenderStatus.CPU_FALLBACK
    }

    private fun isSceneTimeAnimated(
        doc: JSONObject,
        tracks: JSONArray,
        mainClip: JSONObject,
        atUs: Long,
    ): Boolean {
        if ((mainClip.optJSONArray("keys")?.length() ?: 0) > 0) return true
        if (mainClip.optJSONObject("animation") != null) return true
        val bgSpec = mainClip.optJSONObject("background") ?: doc.optJSONObject("background")
        if (bgSpec?.optString("kind") == "blur") return true
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            val kind = row.optString("kind")
            if (kind != "overlay" && kind != "text") continue
            if (!row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.optJSONObject(ci) ?: continue
                val s = c.optLong("startUs", 0L)
                val d = c.optLong("durationUs", 0L)
                if (atUs >= s && atUs < s + d) return true
            }
        }
        return false
    }

    private fun ensureExoPlayerOnMain(): ExoPlayer? {
        if (exoPlayer != null) return exoPlayer
        return runCatching {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(1_500, 4_000, 120, 250)
                .build()
            ExoPlayer.Builder(appContext)
                .setLoadControl(loadControl)
                .build()
                .apply {
                    volume = 0f
                    trackSelectionParameters = trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .build()
                    repeatMode = Player.REPEAT_MODE_OFF
                    exoSurface?.let { setVideoSurface(it) }
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            exoReady = playbackState == Player.STATE_READY
                            exoBuffering = playbackState == Player.STATE_BUFFERING
                            exoEnded = playbackState == Player.STATE_ENDED
                            if (playbackState == Player.STATE_READY) {
                                exoAnchorSrcUs = currentPosition.coerceAtLeast(0L) * 1000L
                                exoAnchorUptimeMs = SystemClock.uptimeMillis()
                            }
                        }

                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            exoIsPlaying = isPlaying
                            exoAnchorSrcUs = currentPosition.coerceAtLeast(0L) * 1000L
                            exoAnchorUptimeMs = SystemClock.uptimeMillis()
                        }

                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            if (videoSize.width > 0 && videoSize.height > 0) {
                                exoVideoW = videoSize.width
                                exoVideoH = videoSize.height
                            }
                            exoUnappliedRot = ((videoSize.unappliedRotationDegrees % 360) + 360) % 360
                        }

                        override fun onRenderedFirstFrame() {
                            exoHasFirstFrame = true
                            synchronized(exoFrameSync) {
                                exoFramePending.set(true)
                                exoFrameSync.notifyAll()
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            exoFailed = true
                            val badPath = exoActivePath
                            if (badPath.isNotEmpty()) exoFailedPaths.add(badPath)
                            synchronized(exoFrameSync) { exoFrameSync.notifyAll() }
                        }
                    })
                    exoPlayer = this
                }
        }.getOrNull()
    }

    private fun syncExoPlayback(clipId: String, path: String, srcUs: Long, speed: Float) {
        val now = SystemClock.uptimeMillis()
        val desiredKey = "$clipId|$path"
        if (exoClipKey != desiredKey) {
            exoClipKey = desiredKey
            exoActivePath = path
            exoSpeed = speed
            exoNudgeRatio = 1f
            exoReady = false
            exoBuffering = true
            exoEnded = false
            exoFailed = false
            exoHasFirstFrame = false
            exoFramePending.set(false)
            exoPreparingSinceMs = now
            exoLastSeekCmdMs = now
            exoAnchorSrcUs = srcUs
            exoAnchorUptimeMs = now
            val surf = exoSurface
            mainHandler.post {
                val p = ensureExoPlayerOnMain() ?: return@post
                if (surf != null) p.setVideoSurface(surf)
                p.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
                p.setPlaybackParameters(PlaybackParameters(speed))
                p.seekTo((srcUs / 1000L).coerceAtLeast(0L))
                p.prepare()
                p.play()
            }
            return
        }

        if (abs(exoSpeed - speed) > 0.01f) {
            exoSpeed = speed
            exoNudgeRatio = 1f
            mainHandler.post { exoPlayer?.setPlaybackParameters(PlaybackParameters(speed)) }
        }

        if (exoReady || exoEnded) {
            val estSrcUs = if (exoIsPlaying) {
                exoAnchorSrcUs + ((now - exoAnchorUptimeMs) * 1000L * (exoSpeed * exoNudgeRatio)).toLong()
            } else {
                exoAnchorSrcUs
            }
            val driftUs = srcUs - estSrcUs
            val needReseekFromEnd = exoEnded && srcUs < (exoAnchorSrcUs - 250_000L).coerceAtLeast(100_000L)
            val settledAfterSeekOrPrep = (now - exoPreparingSinceMs) > 1_100L && (now - exoLastSeekCmdMs) > 1_200L
            if ((needReseekFromEnd || (!exoEnded && !exoBuffering && settledAfterSeekOrPrep && abs(driftUs) > 900_000L))) {
                exoLastSeekCmdMs = now
                exoAnchorSrcUs = srcUs
                exoAnchorUptimeMs = now
                exoEnded = false
                exoNudgeRatio = 1f
                mainHandler.post {
                    exoPlayer?.let { p ->
                        p.setPlaybackParameters(PlaybackParameters(speed))
                        p.seekTo((srcUs / 1000L).coerceAtLeast(0L))
                        if (!p.isPlaying) p.play()
                    }
                }
            } else if (!exoIsPlaying && !exoEnded && !exoBuffering && (now - exoLastSeekCmdMs) > 160L) {
                exoLastSeekCmdMs = now
                mainHandler.post { exoPlayer?.play() }
            } else if (exoIsPlaying && !exoEnded && !exoBuffering) {
                val targetRatio = when {
                    driftUs > 150_000L -> 1.08f
                    driftUs < -150_000L -> 0.92f
                    abs(driftUs) < 70_000L -> 1f
                    else -> exoNudgeRatio
                }
                if (abs(targetRatio - exoNudgeRatio) > 0.01f) {
                    exoNudgeRatio = targetRatio
                    val effSpeed = (speed * targetRatio).coerceIn(0.25f, 4.0f)
                    exoAnchorSrcUs = estSrcUs
                    exoAnchorUptimeMs = now
                    mainHandler.post { exoPlayer?.setPlaybackParameters(PlaybackParameters(effSpeed)) }
                }
            }
        }
    }

    private fun pauseExoIfNeeded() {
        if (exoClipKey.isEmpty() && !exoIsPlaying) return
        exoIsPlaying = false
        mainHandler.post {
            exoPlayer?.let { p ->
                if (p.isPlaying || p.playWhenReady) p.pause()
            }
        }
    }

    private fun awaitExoFrame(timeoutMs: Long) {
        synchronized(exoFrameSync) {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            while (!exoFramePending.get() && !exoFailed) {
                val remMs = (deadline - System.nanoTime()) / 1_000_000L
                if (remMs <= 0L) break
                runCatching { exoFrameSync.wait(remMs) }
            }
        }
    }

    private fun resolveVideoDisplaySize(doc: JSONObject, mainClip: JSONObject): Pair<Int, Int> {
        val mediaId = mainClip.optString("mediaId")
        val entry = if (mediaId.isNotEmpty()) doc.optJSONObject("media")?.optJSONObject(mediaId) else null
        val mw = entry?.optInt("width", 0) ?: 0
        val mh = entry?.optInt("height", 0) ?: 0
        if (mw > 0 && mh > 0) return mw to mh
        val vw = exoVideoW.takeIf { it > 0 } ?: 1080
        val vh = exoVideoH.takeIf { it > 0 } ?: 1920
        return if (exoUnappliedRot == 90 || exoUnappliedRot == 270) vh to vw else vw to vh
    }

    private fun getOrOpenVideoDecoder(path: String): GpuSurfaceVideoDecoder? {
        if (path.isBlank() || !File(path).isFile) return null
        val cur = activeVideoDecoder
        if (cur != null && activeVideoPath == path && cur.isSupported) return cur

        val pre = prewarmedVideoDecoder
        if (pre != null && prewarmedVideoPath == path && pre.isSupported) {
            cur?.release()
            val newActiveTex = if (prewarmedOesTexId != 0) prewarmedOesTexId else oesTexId
            val oldActiveTex = if (activeOesTexId != 0 && activeOesTexId != newActiveTex) {
                activeOesTexId
            } else if (newActiveTex == oesTexId) {
                oesNextTexId
            } else {
                oesTexId
            }
            activeVideoDecoder = pre
            activeVideoPath = path
            activeOesTexId = newActiveTex
            prewarmedVideoDecoder = null
            prewarmedVideoPath = ""
            prewarmedOesTexId = oldActiveTex
            return pre
        }

        cur?.release()
        activeVideoDecoder = null
        activeVideoPath = ""
        val targetTex = if (activeOesTexId != 0 && activeOesTexId != prewarmedOesTexId) {
            activeOesTexId
        } else if (prewarmedOesTexId == oesTexId) {
            oesNextTexId
        } else {
            oesTexId
        }
        val opened = GpuSurfaceVideoDecoder.open(path, targetTex, syncHandler) ?: return null
        activeVideoDecoder = opened
        activeVideoPath = path
        activeOesTexId = targetTex
        return opened
    }

    private fun prewarmNextVideo(
        projectPath: String,
        mainClips: JSONArray,
        activeMainIdx: Int,
        activeMain: JSONObject,
        atUs: Long,
    ) {
        if (activeMainIdx + 1 >= mainClips.length()) return
        val mainEnd = activeMain.optLong("startUs", 0L) + activeMain.optLong("durationUs", 0L)
        if (atUs < mainEnd - 1_800_000L) return
        val nextClip = mainClips.optJSONObject(activeMainIdx + 1) ?: return
        if (nextClip.optString("kind") != "video") return
        val nextStart = nextClip.optLong("startUs", mainEnd)
        if (nextStart - atUs > 1_800_000L) return
        val nextPath = Compositor.resolveMediaPath(projectPath, nextClip.optString("path"), allowProxy = true)
        if (nextPath.isBlank() || nextPath == activeVideoPath || nextPath == prewarmedVideoPath || !File(nextPath).isFile) return

        val nextTex = if (activeOesTexId == oesTexId) oesNextTexId else oesTexId
        if (nextTex == 0) return
        prewarmedVideoDecoder?.release()
        prewarmedVideoDecoder = null
        prewarmedVideoPath = ""
        prewarmedOesTexId = nextTex
        val opened = GpuSurfaceVideoDecoder.open(nextPath, nextTex, syncHandler) ?: return
        opened.decodeToOes(Compositor.mapClipSourceUs(nextClip, nextStart))
        prewarmedVideoDecoder = opened
        prewarmedVideoPath = nextPath
    }

    private fun drawGpuFastFrame(
        doc: JSONObject,
        projectPath: String,
        revision: ULong,
        tracks: JSONArray,
        mainClip: JSONObject,
        decoder: GpuSurfaceVideoDecoder,
        colorSpec: GpuColorSpec,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
        atUs: Long,
        sw: Int,
        sh: Int,
        fallbackW: Int,
        fallbackH: Int,
    ) {
        decoder.getTransformMatrix(stMatrix)
        val matrixHasRot = abs(stMatrix[1]) > 0.5f || abs(stMatrix[4]) > 0.5f || (stMatrix[0] < -0.5f && stMatrix[5] > 0.5f)
        val effectiveRot = if (matrixHasRot) 0 else decoder.rotation
        drawGpuFastOesTex(
            doc = doc,
            projectPath = projectPath,
            revision = revision,
            tracks = tracks,
            mainClip = mainClip,
            texId = if (activeOesTexId != 0) activeOesTexId else oesTexId,
            rawDispW = decoder.dispW,
            rawDispH = decoder.dispH,
            effectiveRot = effectiveRot,
            stMat = stMatrix,
            colorSpec = colorSpec,
            globalEffects = globalEffects,
            atUs = atUs,
            sw = sw,
            sh = sh,
            fallbackW = fallbackW,
            fallbackH = fallbackH,
        )
    }

    private fun drawGpuFastOesTex(
        doc: JSONObject,
        projectPath: String,
        revision: ULong,
        tracks: JSONArray,
        mainClip: JSONObject,
        texId: Int,
        rawDispW: Int,
        rawDispH: Int,
        effectiveRot: Int,
        stMat: FloatArray,
        colorSpec: GpuColorSpec,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
        atUs: Long,
        sw: Int,
        sh: Int,
        fallbackW: Int,
        fallbackH: Int,
    ) {
        // Compute cropped displayed size matching Compositor.evaluateClipGeometry
        val crop = mainClip.optJSONObject("crop")
        val cL = (crop?.optDouble("left", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val cR = (crop?.optDouble("right", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val cT = (crop?.optDouble("top", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val cB = (crop?.optDouble("bottom", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val dispW = rawDispW.coerceAtLeast(2) * (1f - cL - cR).coerceAtLeast(0.05f)
        val dispH = rawDispH.coerceAtLeast(2) * (1f - cT - cB).coerceAtLeast(0.05f)

        val tNorm = Compositor.normalizedClipTime(mainClip, atUs)
        val geom = Compositor.evaluateClipGeometry(
            mainClip,
            dispW.toDouble(),
            dispH.toDouble(),
            sw.toDouble(),
            sh.toDouble(),
            tNorm,
        )

        val alpha = geom.opacity.toFloat().coerceIn(0f, 1f)
        val fullCoverOpaque = alpha >= 0.999f &&
            abs(geom.rotation) < 0.01 &&
            geom.drawnW >= sw - 1.0 &&
            geom.drawnH >= sh - 1.0 &&
            abs(geom.cx - sw * 0.5) < 1.5 &&
            abs(geom.cy - sh * 0.5) < 1.5

        if (!fullCoverOpaque) {
            drawGpuBackground(doc, projectPath, revision, mainClip, atUs, sw, sh)
        }

        val flipH = mainClip.optBoolean("flipH", false)
        val flipV = mainClip.optBoolean("flipV", false)

        Matrix.orthoM(projMatrix, 0, 0f, sw.toFloat(), sh.toFloat(), 0f, -1f, 1f)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, geom.cx.toFloat(), geom.cy.toFloat(), 0f)
        Matrix.rotateM(modelMatrix, 0, geom.rotation.toFloat(), 0f, 0f, 1f)
        Matrix.scaleM(
            modelMatrix,
            0,
            geom.drawnW.toFloat() * if (flipH) -1f else 1f,
            geom.drawnH.toFloat() * if (flipV) -1f else 1f,
            1f,
        )
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, modelMatrix, 0)

        fillOesVertices(cL, cT, 1f - cR, 1f - cB, effectiveRot, stMat)

        if (fullCoverOpaque) {
            GLES20.glDisable(GLES20.GL_BLEND)
        } else {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }

        val isIdentityColor = abs(colorSpec.brightness) < 0.001f &&
            abs(colorSpec.contrast - 1f) < 0.001f &&
            abs(colorSpec.saturation - 1f) < 0.001f &&
            abs(colorSpec.rScale - 1f) < 0.001f &&
            abs(colorSpec.gScale - 1f) < 0.001f &&
            abs(colorSpec.bScale - 1f) < 0.001f &&
            colorSpec.fade < 0.001f &&
            colorSpec.vignette < 0.001f

        if (isIdentityColor && alpha >= 0.999f && oesFastProgram != 0) {
            GLES20.glUseProgram(oesFastProgram)
            vertexBuf.position(0)
            GLES20.glEnableVertexAttribArray(oesFastAPos)
            GLES20.glVertexAttribPointer(oesFastAPos, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)
            vertexBuf.position(2)
            GLES20.glEnableVertexAttribArray(oesFastATex)
            GLES20.glVertexAttribPointer(oesFastATex, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)
            GLES20.glUniformMatrix4fv(oesFastUMvp, 1, false, mvpMatrix, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES20.glUniform1i(oesFastSTexture, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(oesFastAPos)
            GLES20.glDisableVertexAttribArray(oesFastATex)
        } else {
            GLES20.glUseProgram(oesProgram)

            vertexBuf.position(0)
            GLES20.glEnableVertexAttribArray(oesAPos)
            GLES20.glVertexAttribPointer(oesAPos, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)

            vertexBuf.position(2)
            GLES20.glEnableVertexAttribArray(oesATex)
            GLES20.glVertexAttribPointer(oesATex, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)

            vertexBuf.position(4)
            GLES20.glEnableVertexAttribArray(oesALocal)
            GLES20.glVertexAttribPointer(oesALocal, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)

            GLES20.glUniformMatrix4fv(oesUMvp, 1, false, mvpMatrix, 0)
            GLES20.glUniform1f(oesUAlpha, alpha)
            GLES20.glUniform1f(oesUBrightness, colorSpec.brightness)
            GLES20.glUniform1f(oesUContrast, colorSpec.contrast)
            GLES20.glUniform1f(oesUSaturation, colorSpec.saturation)
            GLES20.glUniform3f(oesUTempTintScale, colorSpec.rScale, colorSpec.gScale, colorSpec.bScale)
            GLES20.glUniform1f(oesUFade, colorSpec.fade)
            GLES20.glUniform1f(oesUVignette, colorSpec.vignette)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES20.glUniform1i(oesSTexture, 0)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(oesAPos)
            GLES20.glDisableVertexAttribArray(oesATex)
            GLES20.glDisableVertexAttribArray(oesALocal)
        }

        drawGpuOverlays(doc, projectPath, revision, tracks, globalEffects, atUs, sw, sh, fallbackW, fallbackH)
    }

    private fun ensureMainImageTexture(path: String, revision: ULong, sw: Int, sh: Int): Boolean {
        if (path.isBlank() || !File(path).isFile) return false
        val key = "$revision|$path|$sw|$sh"
        if (cachedMainImageKey == key && cachedMainImageW > 0 && cachedMainImageH > 0) return true
        val maxSide = max(sw, sh).coerceIn(256, 1080)
        val bmp = MediaAnalyzer.decodeSourceBitmap(path, 0L, maxSide, exactSync = true, sequentialPlay = false)
            ?: return false
        cachedMainImageW = bmp.width
        cachedMainImageH = bmp.height
        cachedMainImageKey = key
        uploadBitmapToTex2d(bmp, mainImageTexId)
        return true
    }

    private fun drawGpuFastImageFrame(
        doc: JSONObject,
        projectPath: String,
        revision: ULong,
        tracks: JSONArray,
        mainClip: JSONObject,
        colorSpec: GpuColorSpec,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
        atUs: Long,
        sw: Int,
        sh: Int,
        fallbackW: Int,
        fallbackH: Int,
    ) {
        drawGpuBackground(doc, projectPath, revision, mainClip, atUs, sw, sh)

        val crop = mainClip.optJSONObject("crop")
        val cL = (crop?.optDouble("left", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val cR = (crop?.optDouble("right", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val cT = (crop?.optDouble("top", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val cB = (crop?.optDouble("bottom", 0.0) ?: 0.0).coerceIn(0.0, 0.9).toFloat()
        val dispW = cachedMainImageW.coerceAtLeast(2) * (1f - cL - cR).coerceAtLeast(0.05f)
        val dispH = cachedMainImageH.coerceAtLeast(2) * (1f - cT - cB).coerceAtLeast(0.05f)

        val tNorm = Compositor.normalizedClipTime(mainClip, atUs)
        val geom = Compositor.evaluateClipGeometry(
            mainClip,
            dispW.toDouble(),
            dispH.toDouble(),
            sw.toDouble(),
            sh.toDouble(),
            tNorm,
        )

        val flipH = mainClip.optBoolean("flipH", false)
        val flipV = mainClip.optBoolean("flipV", false)

        Matrix.orthoM(projMatrix, 0, 0f, sw.toFloat(), sh.toFloat(), 0f, -1f, 1f)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, geom.cx.toFloat(), geom.cy.toFloat(), 0f)
        Matrix.rotateM(modelMatrix, 0, geom.rotation.toFloat(), 0f, 0f, 1f)
        Matrix.scaleM(
            modelMatrix,
            0,
            geom.drawnW.toFloat() * if (flipH) -1f else 1f,
            geom.drawnH.toFloat() * if (flipV) -1f else 1f,
            1f,
        )
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, modelMatrix, 0)

        fillTex2dCropVertices(cL, cT, 1f - cR, 1f - cB)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(tex2dColorProgram)

        vertexBuf.position(0)
        GLES20.glEnableVertexAttribArray(tcAPos)
        GLES20.glVertexAttribPointer(tcAPos, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)

        vertexBuf.position(2)
        GLES20.glEnableVertexAttribArray(tcATex)
        GLES20.glVertexAttribPointer(tcATex, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)

        vertexBuf.position(4)
        GLES20.glEnableVertexAttribArray(tcALocal)
        GLES20.glVertexAttribPointer(tcALocal, 2, GLES20.GL_FLOAT, false, 6 * 4, vertexBuf)

        GLES20.glUniformMatrix4fv(tcUMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform1f(tcUAlpha, geom.opacity.toFloat().coerceIn(0f, 1f))
        GLES20.glUniform1f(tcUBrightness, colorSpec.brightness)
        GLES20.glUniform1f(tcUContrast, colorSpec.contrast)
        GLES20.glUniform1f(tcUSaturation, colorSpec.saturation)
        GLES20.glUniform3f(tcUTempTintScale, colorSpec.rScale, colorSpec.gScale, colorSpec.bScale)
        GLES20.glUniform1f(tcUFade, colorSpec.fade)
        GLES20.glUniform1f(tcUVignette, colorSpec.vignette)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mainImageTexId)
        GLES20.glUniform1i(tcSTexture, 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(tcAPos)
        GLES20.glDisableVertexAttribArray(tcATex)
        GLES20.glDisableVertexAttribArray(tcALocal)

        drawGpuOverlays(doc, projectPath, revision, tracks, globalEffects, atUs, sw, sh, fallbackW, fallbackH)
    }

    private fun drawGpuBackground(
        doc: JSONObject,
        projectPath: String,
        revision: ULong,
        mainClip: JSONObject,
        atUs: Long,
        sw: Int,
        sh: Int,
    ) {
        val bgSpec = mainClip.optJSONObject("background") ?: doc.optJSONObject("background")
        val bgKind = bgSpec?.optString("kind").orEmpty()
        if (bgKind == "image" || bgKind == "blur") {
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            val bgKey = if (bgKind == "image") {
                "img|$revision|${bgSpec?.optString("path")}"
            } else {
                "blur|$revision|${atUs / 120_000L}"
            }
            if (cachedBgKey != bgKey || cachedBgBitmap == null || cachedBgBitmap?.isRecycled == true) {
                val bw = min(sw, 240).coerceAtLeast(64)
                val bh = (bw.toFloat() * sh / sw).roundToInt().coerceAtLeast(64)
                val bgBmp = if (cachedBgBitmap != null && !cachedBgBitmap!!.isRecycled && cachedBgBitmap!!.width == bw && cachedBgBitmap!!.height == bh) {
                    cachedBgBitmap!!
                } else {
                    cachedBgBitmap?.recycle()
                    Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                }
                Compositor.drawBackground(android.graphics.Canvas(bgBmp), bw, bh, bgSpec, mainClip, projectPath, atUs)
                cachedBgBitmap = bgBmp
                cachedBgKey = bgKey
                uploadBitmapToTex2d(bgBmp, bgTexId)
            }
            drawTex2dFullscreen(bgTexId, sw, sh)
        } else {
            val hex = if (bgKind == "color") bgSpec?.optString("color", "#000000") ?: "#000000" else "#000000"
            val col = runCatching { Color.parseColor(hex) }.getOrDefault(Color.BLACK)
            GLES20.glClearColor(Color.red(col) / 255f, Color.green(col) / 255f, Color.blue(col) / 255f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }
    }

    private fun fillTex2dCropVertices(u0: Float, v0: Float, u1: Float, v1: Float) {
        vertexBuf.clear()
        val pts = floatArrayOf(
            -0.5f, -0.5f, u0, v0, 0f, 0f,
            -0.5f, 0.5f, u0, v1, 0f, 1f,
            0.5f, -0.5f, u1, v0, 1f, 0f,
            0.5f, 0.5f, u1, v1, 1f, 1f,
        )
        vertexBuf.put(pts)
        vertexBuf.position(0)
    }

    private fun canRenderOverlayOnGpu(clip: JSONObject): Boolean {
        val kind = clip.optString("kind")
        if (kind != "text" && kind != "shape" && kind != "image" && kind != "character") return false
        val blend = clip.optString("blend")
        if (blend.isNotEmpty() && blend != "normal") return false
        if (clip.optJSONObject("cutout") != null) return false
        val chain = clip.optJSONArray("videoEffects")
        if (chain != null) {
            for (i in 0 until chain.length()) {
                val id = chain.optJSONObject(i)?.optString("id").orEmpty()
                if (kind == "text") {
                    if (id !in TEXT_NATIVE_EFFECTS) return false
                } else if (id.isNotEmpty()) {
                    return false
                }
            }
        }
        return true
    }

    private fun overlayWordRevealStepKey(clip: JSONObject, atUs: Long): String {
        val chain = clip.optJSONArray("videoEffects") ?: return ""
        var wp: JSONObject? = null
        for (i in 0 until chain.length()) {
            val link = chain.optJSONObject(i) ?: continue
            if (link.optString("id") == "capcraft.word-reveal") {
                wp = link.optJSONObject("params")
                break
            }
        }
        wp ?: return ""
        val tNorm = Compositor.normalizedClipTime(clip, atUs)
        val durSec = clip.optLong("durationUs", 1L).coerceAtLeast(1L) / 1e6
        val localSec = tNorm * durSec
        val spanSec = wp.optDouble("span", 0.0).takeIf { it > 0.0 } ?: durSec
        val progress = (localSec / spanSec.coerceAtLeast(0.1)).coerceIn(0.0, 1.0)
        val style = clip.optJSONObject("text") ?: clip.optJSONObject("style")
        val rawText = style?.optString("content").orEmpty().ifEmpty { style?.optString("text", "Text").orEmpty() }.ifEmpty { "Text" }
        val karaoke = wp.optInt("karaoke", 1) != 0
        return if (karaoke) {
            val wc = rawText.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
            val step = (progress * (wc + 0.5)).toInt().coerceIn(0, wc)
            "|wk$step"
        } else {
            val cc = rawText.count { it != '\n' }.coerceAtLeast(1)
            val step = (progress * cc + 0.35).roundToInt().coerceIn(0, cc)
            "|wt$step"
        }
    }

    private fun drawGpuOverlays(
        doc: JSONObject,
        projectPath: String,
        revision: ULong,
        tracks: JSONArray,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
        atUs: Long,
        sw: Int,
        sh: Int,
        fallbackW: Int,
        fallbackH: Int,
    ) {
        val ovW = if (DeviceProfile.isConstrainedDevice) min(sw, fallbackW.coerceAtLeast(2)) else sw
        val ovH = if (DeviceProfile.isConstrainedDevice) min(sh, fallbackH.coerceAtLeast(2)) else sh
        val activeClips = ArrayList<JSONObject>(6)
        var allGpuSupported = true
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            val kind = row.optString("kind")
            if (kind != "overlay" && kind != "text") continue
            if (!row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.optJSONObject(ci) ?: continue
                val s = c.optLong("startUs", 0L)
                val d = c.optLong("durationUs", 0L)
                if (atUs < s || atUs >= s + d) continue
                activeClips.add(c)
                if (!canRenderOverlayOnGpu(c)) allGpuSupported = false
            }
        }
        if (activeClips.isEmpty()) {
            overlayHasContent = false
            return
        }
        if (allGpuSupported && activeClips.size <= overlaySlots.size) {
            overlayFrameSeq++
            Matrix.orthoM(projMatrix, 0, 0f, sw.toFloat(), sh.toFloat(), 0f, -1f, 1f)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(tex2dMvpProgram)

            for (clip in activeClips) {
                val clipId = clip.optString("id")
                val kind = clip.optString("kind")
                val tNorm = Compositor.normalizedClipTime(clip, atUs)
                val stepKey = when (kind) {
                    "text" -> overlayWordRevealStepKey(clip, atUs)
                    "character" -> "|ch${((atUs - clip.optLong("startUs", 0L)).coerceAtLeast(0L) / 33_333L)}"
                    else -> ""
                }
                val key = "$revision|$clipId|$sw|$sh$stepKey"
                var slot = overlaySlots.firstOrNull { it.key == key && it.width > 0 && it.height > 0 }
                if (slot == null) {
                    slot = overlaySlots.minByOrNull { it.lastUsedFrame }!!
                    val bmp: Bitmap? = when (kind) {
                        "text" -> Compositor.renderTextBitmap(clip, tNorm, sw, sh)
                        "shape" -> Compositor.renderShapeBitmap(clip, sw, sh)
                        "character" -> {
                            val durSec = clip.optLong("durationUs", 1L).coerceAtLeast(1L) / 1e6
                            CharacterRig.renderClipBitmap(clip, sw, sh, tNorm * durSec)
                        }
                        "image" -> {
                            val path = Compositor.resolveMediaPath(projectPath, clip.optString("path"), allowProxy = true)
                            val raw = if (path.isNotBlank()) {
                                MediaAnalyzer.decodeSourceBitmap(path, 0L, max(ovW, ovH), exactSync = true, sequentialPlay = false)
                            } else null
                            if (raw != null) applyCropIfNeededGpu(raw, clip.optJSONObject("crop")) else null
                        }
                        else -> null
                    }
                    if (bmp == null) continue
                    slot.width = bmp.width
                    slot.height = bmp.height
                    slot.key = key
                    uploadBitmapToTex2d(bmp, slot.texId)
                    if (kind != "image") bmp.recycle()
                }
                slot.lastUsedFrame = overlayFrameSeq

                val isTextOrShape = (kind == "text" || kind == "shape" || kind == "character")
                val textExtraOpacity = if (kind == "text") {
                    (clip.optJSONObject("text")?.optDouble("opacity", 1.0) ?: 1.0).coerceIn(0.0, 1.0)
                } else 1.0
                val (pivotX, pivotY) = if (kind == "text" && clip.optJSONObject("animation") != null) {
                    Compositor.textTailPivotRel(clip, sw, sh)
                } else {
                    0.0 to 0.35
                }
                val geom = Compositor.evaluateClipGeometry(
                    clip,
                    slot.width.toDouble(),
                    slot.height.toDouble(),
                    sw.toDouble(),
                    sh.toDouble(),
                    tNorm,
                    isText = isTextOrShape,
                    pivotRelX = pivotX,
                    pivotRelY = pivotY,
                )
                val flipH = !isTextOrShape && clip.optBoolean("flipH", false)
                val flipV = !isTextOrShape && clip.optBoolean("flipV", false)

                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, geom.cx.toFloat(), geom.cy.toFloat(), 0f)
                Matrix.rotateM(modelMatrix, 0, geom.rotation.toFloat(), 0f, 0f, 1f)
                Matrix.scaleM(
                    modelMatrix,
                    0,
                    geom.drawnW.toFloat() * if (flipH) -1f else 1f,
                    geom.drawnH.toFloat() * if (flipV) -1f else 1f,
                    1f,
                )
                Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, modelMatrix, 0)

                drawTex2dMvpQuad(slot.texId, mvpMatrix, (geom.opacity * textExtraOpacity).toFloat().coerceIn(0f, 1f))
            }
            return
        }

        // Fullscreen CPU-composited overlay fallback for video overlays, blend modes, curve text, or > 8 simultaneous overlays
        val overlaySig = buildOverlaySignature(tracks, atUs, ovW, ovH, revision)
        if (overlaySig != null) {
            if (overlaySig != cachedOverlayKey || cachedOverlayBitmap == null || cachedOverlayBitmap?.isRecycled == true) {
                val ovBmp = Compositor.renderNonMainOverlaysBitmap(
                    doc = doc,
                    projectPath = projectPath,
                    atUs = atUs,
                    outW = ovW,
                    outH = ovH,
                    globalEffects = globalEffects,
                    reusable = cachedOverlayBitmap,
                )
                cachedOverlayBitmap = ovBmp
                cachedOverlayKey = overlaySig
                overlayHasContent = true
                uploadBitmapToTex2d(ovBmp, overlayTexId)
            }
            if (overlayHasContent) {
                drawTex2dFullscreen(overlayTexId, sw, sh, premultiplied = true)
            }
        } else {
            overlayHasContent = false
        }
    }

    private fun applyCropIfNeededGpu(bmp: Bitmap, crop: JSONObject?): Bitmap {
        crop ?: return bmp
        val l = crop.optDouble("left", 0.0).coerceIn(0.0, 0.9)
        val r = crop.optDouble("right", 0.0).coerceIn(0.0, 0.9)
        val t = crop.optDouble("top", 0.0).coerceIn(0.0, 0.9)
        val b = crop.optDouble("bottom", 0.0).coerceIn(0.0, 0.9)
        if (l + r < 0.002 && t + b < 0.002) return bmp
        val x = (l * bmp.width).roundToInt().coerceIn(0, bmp.width - 2)
        val y = (t * bmp.height).roundToInt().coerceIn(0, bmp.height - 2)
        val cw = ((1.0 - l - r) * bmp.width).roundToInt().coerceIn(2, bmp.width - x)
        val ch = ((1.0 - t - b) * bmp.height).roundToInt().coerceIn(2, bmp.height - y)
        return Bitmap.createBitmap(bmp, x, y, cw, ch)
    }

    private fun drawTex2dMvpQuad(texId: Int, mvp: FloatArray, alpha: Float) {
        tex2dVertexBuf.clear()
        tex2dVertexBuf.put(
            floatArrayOf(
                -0.5f, -0.5f, 0f, 0f,
                -0.5f, 0.5f, 0f, 1f,
                0.5f, -0.5f, 1f, 0f,
                0.5f, 0.5f, 1f, 1f,
            ),
        )
        tex2dVertexBuf.position(0)

        GLES20.glEnableVertexAttribArray(tmAPos)
        GLES20.glVertexAttribPointer(tmAPos, 2, GLES20.GL_FLOAT, false, 4 * 4, tex2dVertexBuf)
        tex2dVertexBuf.position(2)
        GLES20.glEnableVertexAttribArray(tmATex)
        GLES20.glVertexAttribPointer(tmATex, 2, GLES20.GL_FLOAT, false, 4 * 4, tex2dVertexBuf)

        GLES20.glUniformMatrix4fv(tmUMvp, 1, false, mvp, 0)
        GLES20.glUniform1f(tmUAlpha, alpha)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(tmSTexture, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(tmAPos)
        GLES20.glDisableVertexAttribArray(tmATex)
    }

    private fun buildOverlaySignature(
        tracks: JSONArray,
        atUs: Long,
        sw: Int,
        sh: Int,
        revision: ULong,
    ): String? {
        val ids = StringBuilder()
        var dynamicTick = ""
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            val kind = row.optString("kind")
            if (kind != "overlay" && kind != "text") continue
            if (!row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.optJSONObject(ci) ?: continue
                val s = c.optLong("startUs", 0L)
                val d = c.optLong("durationUs", 0L)
                if (atUs < s || atUs >= s + d) continue
                ids.append(c.optString("id")).append(',')
                val fx = c.optJSONArray("videoEffects")
                val hasWordReveal = fx != null && (0 until fx.length()).any {
                    fx.optJSONObject(it)?.optString("id") == "capcraft.word-reveal"
                }
                val hasFadeOrAnim = hasWordReveal ||
                    c.optString("kind") == "character" ||
                    c.optDouble("fadeIn", 0.0) > 0.01 ||
                    c.optDouble("fadeOut", 0.0) > 0.01 ||
                    c.optJSONObject("animation") != null ||
                    (c.optJSONArray("keys")?.length() ?: 0) > 0
                if (hasFadeOrAnim && dynamicTick.isEmpty()) {
                    // Track animated fallback overlays cleanly at 30 fps
                    dynamicTick = "|t${atUs / 33_333L}"
                }
            }
        }
        return if (ids.isEmpty()) null else "$revision|$sw|$sh|$ids$dynamicTick"
    }

    private fun fillOesVertices(
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        rot: Int,
        stMat: FloatArray,
    ) {
        // Quad corners in screen ortho coords: Top-Left, Bottom-Left, Top-Right, Bottom-Right
        val corners = arrayOf(
            floatArrayOf(-0.5f, -0.5f, u0, v0),
            floatArrayOf(-0.5f, 0.5f, u0, v1),
            floatArrayOf(0.5f, -0.5f, u1, v0),
            floatArrayOf(0.5f, 0.5f, u1, v1),
        )
        val inVec = FloatArray(4)
        val outVec = FloatArray(4)
        vertexBuf.clear()
        for (pt in corners) {
            val px = pt[0]
            val py = pt[1]
            val x = pt[2]
            val y = pt[3]
            val (cx, cy) = when (rot) {
                90 -> y to (1f - x)
                180 -> (1f - x) to (1f - y)
                270 -> (1f - y) to x
                else -> x to y
            }
            inVec[0] = cx
            inVec[1] = 1f - cy
            inVec[2] = 0f
            inVec[3] = 1f
            Matrix.multiplyMV(outVec, 0, stMat, 0, inVec, 0)
            vertexBuf.put(px)
            vertexBuf.put(py)
            vertexBuf.put(outVec[0])
            vertexBuf.put(outVec[1])
            vertexBuf.put(x)
            vertexBuf.put(y)
        }
        vertexBuf.position(0)
    }

    private fun drawBitmapFullscreen(bmp: Bitmap, texId: Int, sw: Int, sh: Int) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        uploadBitmapToTex2d(bmp, texId)
        drawTex2dFullscreen(texId, sw, sh, premultiplied = false)
    }

    private fun uploadBitmapToTex2d(bmp: Bitmap, texId: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    }

    private fun drawTex2dFullscreen(texId: Int, sw: Int, sh: Int, premultiplied: Boolean = true) {
        tex2dVertexBuf.clear()
        tex2dVertexBuf.put(
            floatArrayOf(
                -1f, 1f, 0f, 0f,
                -1f, -1f, 0f, 1f,
                1f, 1f, 1f, 0f,
                1f, -1f, 1f, 1f,
            ),
        )
        tex2dVertexBuf.position(0)

        if (premultiplied) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        } else {
            GLES20.glDisable(GLES20.GL_BLEND)
        }

        GLES20.glUseProgram(tex2dProgram)
        tex2dVertexBuf.position(0)
        GLES20.glEnableVertexAttribArray(t2dAPos)
        GLES20.glVertexAttribPointer(t2dAPos, 2, GLES20.GL_FLOAT, false, 4 * 4, tex2dVertexBuf)
        tex2dVertexBuf.position(2)
        GLES20.glEnableVertexAttribArray(t2dATex)
        GLES20.glVertexAttribPointer(t2dATex, 2, GLES20.GL_FLOAT, false, 4 * 4, tex2dVertexBuf)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(t2dSTexture, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(t2dAPos)
        GLES20.glDisableVertexAttribArray(t2dATex)
    }

    private fun ensureEglContext() {
        if (eglContext != EGL14.EGL_NO_CONTEXT) return
        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (dpy == EGL14.EGL_NO_DISPLAY) throw IllegalStateException("No EGL display")
        val ver = IntArray(2)
        if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) throw IllegalStateException("eglInitialize failed")
        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(dpy, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            throw IllegalStateException("eglChooseConfig failed")
        }
        val cfg = configs[0]!!
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) throw IllegalStateException("eglCreateContext failed")
        eglDisplay = dpy
        eglConfig = cfg
        eglContext = ctx
    }

    private fun ensureProgramsAndTextures() {
        if (oesProgram != 0) return
        oesProgram = buildProgram(OES_VERTEX_SHADER, OES_FRAGMENT_SHADER)
        oesAPos = GLES20.glGetAttribLocation(oesProgram, "aPosition")
        oesATex = GLES20.glGetAttribLocation(oesProgram, "aTexCoord")
        oesALocal = GLES20.glGetAttribLocation(oesProgram, "aLocalUv")
        oesUMvp = GLES20.glGetUniformLocation(oesProgram, "uMvp")
        oesUAlpha = GLES20.glGetUniformLocation(oesProgram, "uAlpha")
        oesUBrightness = GLES20.glGetUniformLocation(oesProgram, "uBrightness")
        oesUContrast = GLES20.glGetUniformLocation(oesProgram, "uContrast")
        oesUSaturation = GLES20.glGetUniformLocation(oesProgram, "uSaturation")
        oesUTempTintScale = GLES20.glGetUniformLocation(oesProgram, "uTempTintScale")
        oesUFade = GLES20.glGetUniformLocation(oesProgram, "uFade")
        oesUVignette = GLES20.glGetUniformLocation(oesProgram, "uVignette")
        oesSTexture = GLES20.glGetUniformLocation(oesProgram, "sTexture")

        oesFastProgram = buildProgram(OES_FAST_VERTEX_SHADER, OES_FAST_FRAGMENT_SHADER)
        oesFastAPos = GLES20.glGetAttribLocation(oesFastProgram, "aPosition")
        oesFastATex = GLES20.glGetAttribLocation(oesFastProgram, "aTexCoord")
        oesFastUMvp = GLES20.glGetUniformLocation(oesFastProgram, "uMvp")
        oesFastSTexture = GLES20.glGetUniformLocation(oesFastProgram, "sTexture")

        tex2dProgram = buildProgram(TEX2D_VERTEX_SHADER, TEX2D_FRAGMENT_SHADER)
        t2dAPos = GLES20.glGetAttribLocation(tex2dProgram, "aPosition")
        t2dATex = GLES20.glGetAttribLocation(tex2dProgram, "aTexCoord")
        t2dSTexture = GLES20.glGetUniformLocation(tex2dProgram, "sTexture")

        tex2dColorProgram = buildProgram(OES_VERTEX_SHADER, TEX2D_COLOR_FRAGMENT_SHADER)
        tcAPos = GLES20.glGetAttribLocation(tex2dColorProgram, "aPosition")
        tcATex = GLES20.glGetAttribLocation(tex2dColorProgram, "aTexCoord")
        tcALocal = GLES20.glGetAttribLocation(tex2dColorProgram, "aLocalUv")
        tcUMvp = GLES20.glGetUniformLocation(tex2dColorProgram, "uMvp")
        tcUAlpha = GLES20.glGetUniformLocation(tex2dColorProgram, "uAlpha")
        tcUBrightness = GLES20.glGetUniformLocation(tex2dColorProgram, "uBrightness")
        tcUContrast = GLES20.glGetUniformLocation(tex2dColorProgram, "uContrast")
        tcUSaturation = GLES20.glGetUniformLocation(tex2dColorProgram, "uSaturation")
        tcUTempTintScale = GLES20.glGetUniformLocation(tex2dColorProgram, "uTempTintScale")
        tcUFade = GLES20.glGetUniformLocation(tex2dColorProgram, "uFade")
        tcUVignette = GLES20.glGetUniformLocation(tex2dColorProgram, "uVignette")
        tcSTexture = GLES20.glGetUniformLocation(tex2dColorProgram, "sTexture")

        tex2dMvpProgram = buildProgram(TEX2D_MVP_VERTEX_SHADER, TEX2D_MVP_FRAGMENT_SHADER)
        tmAPos = GLES20.glGetAttribLocation(tex2dMvpProgram, "aPosition")
        tmATex = GLES20.glGetAttribLocation(tex2dMvpProgram, "aTexCoord")
        tmUMvp = GLES20.glGetUniformLocation(tex2dMvpProgram, "uMvp")
        tmUAlpha = GLES20.glGetUniformLocation(tex2dMvpProgram, "uAlpha")
        tmSTexture = GLES20.glGetUniformLocation(tex2dMvpProgram, "sTexture")

        val ids = IntArray(7 + overlaySlots.size)
        GLES20.glGenTextures(ids.size, ids, 0)
        oesTexId = ids[0]
        oesNextTexId = ids[1]
        oesExoTexId = ids[2]
        for (extTex in intArrayOf(oesTexId, oesNextTexId, oesExoTexId)) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, extTex)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        activeOesTexId = oesTexId
        prewarmedOesTexId = oesNextTexId
        mainImageTexId = ids[3]
        overlayTexId = ids[4]
        bgTexId = ids[5]
        fallbackTexId = ids[6]
        for (i in overlaySlots.indices) {
            overlaySlots[i].texId = ids[7 + i]
            overlaySlots[i].key = ""
        }
        cachedMainImageKey = ""
        if (exoSurfaceTexture == null && oesExoTexId != 0) {
            exoSurfaceTexture = SurfaceTexture(oesExoTexId).apply {
                setOnFrameAvailableListener({
                    synchronized(exoFrameSync) {
                        exoFramePending.set(true)
                        exoFrameSync.notifyAll()
                    }
                }, syncHandler)
            }
            val surf = Surface(exoSurfaceTexture)
            exoSurface = surf
            mainHandler.post { exoPlayer?.setVideoSurface(surf) }
        }
    }

    private fun destroyWindowSurface() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun destroyTexturesAndPrograms() {
        val ids = IntArray(7 + overlaySlots.size)
        ids[0] = oesTexId
        ids[1] = oesNextTexId
        ids[2] = oesExoTexId
        ids[3] = mainImageTexId
        ids[4] = overlayTexId
        ids[5] = bgTexId
        ids[6] = fallbackTexId
        for (i in overlaySlots.indices) {
            ids[7 + i] = overlaySlots[i].texId
            overlaySlots[i].texId = 0
            overlaySlots[i].key = ""
        }
        if (ids.any { it != 0 }) {
            GLES20.glDeleteTextures(ids.size, ids, 0)
        }
        oesTexId = 0; oesNextTexId = 0; oesExoTexId = 0; activeOesTexId = 0; prewarmedOesTexId = 0
        mainImageTexId = 0; overlayTexId = 0; bgTexId = 0; fallbackTexId = 0
        if (oesProgram != 0) { GLES20.glDeleteProgram(oesProgram); oesProgram = 0 }
        if (oesFastProgram != 0) { GLES20.glDeleteProgram(oesFastProgram); oesFastProgram = 0 }
        if (tex2dProgram != 0) { GLES20.glDeleteProgram(tex2dProgram); tex2dProgram = 0 }
        if (tex2dColorProgram != 0) { GLES20.glDeleteProgram(tex2dColorProgram); tex2dColorProgram = 0 }
        if (tex2dMvpProgram != 0) { GLES20.glDeleteProgram(tex2dMvpProgram); tex2dMvpProgram = 0 }
    }

    private fun destroyEglContext() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglConfig = null
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw IllegalStateException("GL link error: $log")
        }
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val status = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw IllegalStateException("GL compile error: $log")
        }
        return s
    }

    private data class GpuColorSpec(
        val brightness: Float = 0f,
        val contrast: Float = 1f,
        val saturation: Float = 1f,
        val rScale: Float = 1f,
        val gScale: Float = 1f,
        val bScale: Float = 1f,
        val fade: Float = 0f,
        val vignette: Float = 0f,
    )

    private fun evaluateGpuFastPath(
        doc: JSONObject,
        tracks: JSONArray,
        mainClips: JSONArray,
        activeMainIdx: Int,
        mainClip: JSONObject,
        atUs: Long,
        globalEffects: List<Pair<JSONObject, JSONObject>>,
    ): GpuColorSpec? {
        val mainKind = mainClip.optString("kind")
        if (mainKind != "video" && mainKind != "image") return null
        if (mainClip.optBoolean("reversed", false) || mainClip.optBoolean("freeze", false)) return null
        if (mainClip.optJSONObject("cutout") != null) return null
        val bodyKind = doc.optJSONObject("extra")?.optJSONObject("capcraftBody")?.optJSONObject(mainClip.optString("id"))?.optString("kind").orEmpty()
        if (bodyKind.isNotEmpty()) return null

        // If transitioning from previous clip, use Compositor transition renderer
        val startUs = mainClip.optLong("startUs", 0L)
        val trans = mainClip.optJSONObject("transitionIn")
        val transId = trans?.optString("id").orEmpty()
        val transUs = ((trans?.optDouble("duration", 0.0) ?: 0.0) * 1_000_000.0).roundToLong()
        if (activeMainIdx > 0 && transId.isNotEmpty() && transUs > 0L && atUs < startUs + transUs) {
            return null
        }

        // Animated video overlay or allVideos post-effect layer -> use Compositor
        if (globalEffects.any { it.first.optBoolean("allVideos", false) }) return null
        for (ti in 0 until tracks.length()) {
            val row = tracks.optJSONObject(ti) ?: continue
            if (row.optString("kind") != "overlay" || !row.optBoolean("visible", true)) continue
            val clips = row.optJSONArray("clips") ?: continue
            for (ci in 0 until clips.length()) {
                val c = clips.optJSONObject(ci) ?: continue
                val cs = c.optLong("startUs", 0L)
                val cd = c.optLong("durationUs", 0L)
                if (atUs >= cs && atUs < cs + cd && c.optString("kind") == "video") {
                    return null
                }
            }
        }

        // Fold main videoEffects + non-allVideos adjustment layers into GPU shader uniforms if supported
        var brightness = 0f
        var contrast = 1f
        var saturation = 1f
        var rScale = 1f
        var gScale = 1f
        var bScale = 1f
        var fade = 0f
        var vignette = 0f

        val chains = ArrayList<JSONArray>()
        mainClip.optJSONArray("videoEffects")?.let { chains.add(it) }
        for ((row, lClip) in globalEffects) {
            if (!row.optBoolean("allVideos", false)) {
                lClip.optJSONArray("videoEffects")?.let { chains.add(it) }
            }
        }

        for (arr in chains) {
            for (i in 0 until arr.length()) {
                val link = arr.optJSONObject(i) ?: continue
                val id = link.optString("id")
                val p = link.optJSONObject("params") ?: JSONObject()
                if (id.isEmpty()) continue
                if (id.startsWith("user.")) return null
                when (id) {
                    "concat.adjust" -> {
                        if (p.optDouble("sharpen", 0.0) > 5.0 || p.optDouble("grain", 0.0) > 3.0) return null
                        val b = p.optDouble("brightness", 0.0).toFloat() * 1.1f +
                            p.optDouble("exposure", 0.0).toFloat() * 0.9f +
                            (p.optDouble("whites", 0.0).toFloat() - p.optDouble("blacks", 0.0).toFloat()) * 0.25f +
                            (p.optDouble("shadows", 0.0).toFloat() - p.optDouble("highlights", 0.0).toFloat()) * 0.2f
                        val liftR = p.optDouble("liftR", 0.0).toFloat()
                        val liftG = p.optDouble("liftG", 0.0).toFloat()
                        val liftB = p.optDouble("liftB", 0.0).toFloat()
                        val gainR = p.optDouble("gainR", 0.0).toFloat()
                        val gainG = p.optDouble("gainG", 0.0).toFloat()
                        val gainB = p.optDouble("gainB", 0.0).toFloat()
                        brightness += (b + (liftR + liftG + liftB) * 18f) / 255f
                        contrast *= (1f + p.optDouble("contrast", 0.0).toFloat() / 100f).coerceIn(0.2f, 2.5f)
                        saturation *= (1f + p.optDouble("saturation", 0.0).toFloat() / 100f).coerceIn(0f, 2.5f)
                        val (tr, tg, tb) = tempTintScales(p.optDouble("temperature", 6500.0).toFloat(), p.optDouble("tint", 0.0).toFloat())
                        rScale *= tr * (1f + gainR * 0.35f + liftR * 0.2f)
                        gScale *= tg * (1f + gainG * 0.35f + liftG * 0.2f)
                        bScale *= tb * (1f + gainB * 0.35f + liftB * 0.2f)
                        fade = max(fade, (p.optDouble("fade", 0.0).toFloat() / 100f).coerceIn(0f, 0.7f))
                        vignette = max(vignette, (p.optDouble("vignette", 0.0).toFloat() / 100f).coerceIn(0f, 1f))
                    }
                    "concat.contrast" -> contrast *= (1f + p.optDouble("amount", 0.0).toFloat() / 100f).coerceIn(0.2f, 2.5f)
                    "concat.exposure" -> brightness += (p.optDouble("stops", 0.0).toFloat() * 45f) / 255f
                    "concat.saturation" -> saturation *= (1f + p.optDouble("amount", 0.0).toFloat() / 100f).coerceAtLeast(0f)
                    "concat.vignette" -> vignette = max(vignette, (p.optDouble("strength", 50.0).toFloat() / 100f).coerceIn(0f, 1f))
                    "concat.natural" -> { brightness += 4f / 255f; contrast *= 1.05f; saturation *= 1.08f }
                    "concat.vivid" -> {
                        val s = (p.optDouble("colour", 60.0) / 100.0).toFloat().coerceIn(0f, 1.5f)
                        contrast *= 1f + 0.18f * s; saturation *= 1f + 0.42f * s
                    }
                    "concat.clean" -> {
                        val s = (p.optDouble("amount", 50.0) / 100.0).toFloat().coerceIn(0f, 1.5f)
                        brightness += (8f * s) / 255f; contrast *= 1f + 0.08f * s; saturation *= 1f + 0.06f * s
                    }
                    "concat.noir" -> { brightness -= 6f / 255f; contrast *= 1.38f; saturation = 0f; vignette = max(vignette, 0.35f) }
                    "concat.mono" -> { saturation = 0f; contrast *= 1.25f + (p.optDouble("contrast", 40.0).toFloat() / 200f) }
                    else -> return null
                }
            }
        }

        return GpuColorSpec(
            brightness = brightness.coerceIn(-0.8f, 0.8f),
            contrast = contrast.coerceIn(0.2f, 2.5f),
            saturation = saturation.coerceIn(0f, 2.5f),
            rScale = rScale.coerceIn(0.3f, 2.2f),
            gScale = gScale.coerceIn(0.3f, 2.2f),
            bScale = bScale.coerceIn(0.3f, 2.2f),
            fade = fade.coerceIn(0f, 0.7f),
            vignette = vignette.coerceIn(0f, 1f),
        )
    }

    private fun tempTintScales(tempK: Float, tint: Float): Triple<Float, Float, Float> {
        val warm = ((6500f - tempK) / 3000f).coerceIn(-1f, 1f)
        val tintN = (tint / 100f).coerceIn(-1f, 1f)
        val r = 1f + warm * 0.24f + tintN * 0.06f
        val g = 1f - abs(warm) * 0.02f - tintN * 0.16f
        val b = 1f - warm * 0.24f + tintN * 0.06f
        return Triple(r, g, b)
    }

    private class GpuSurfaceVideoDecoder private constructor(
        private val extractor: MediaExtractor,
        private val codec: MediaCodec,
        private val surfaceTexture: SurfaceTexture,
        private val surface: Surface,
        syncHandler: Handler,
        val rotation: Int,
        val dispW: Int,
        val dispH: Int,
    ) {
        @Volatile
        var isSupported: Boolean = true
            private set

        private var lastPtsUs: Long = Long.MIN_VALUE
        private var lastSyncKeyframePtsUs: Long = Long.MIN_VALUE
        private var lastDecodeUsedSyncOnly: Boolean = false
        private var inputDone: Boolean = false
        private var eosReached: Boolean = false
        private val info = MediaCodec.BufferInfo()
        private val frameSync = Object()
        @Volatile
        private var frameAvailable: Boolean = false

        init {
            surfaceTexture.setOnFrameAvailableListener({
                synchronized(frameSync) {
                    frameAvailable = true
                    frameSync.notifyAll()
                }
            }, syncHandler)
        }

        fun getTransformMatrix(out: FloatArray) = surfaceTexture.getTransformMatrix(out)

        fun decodeToOes(atUs: Long, fastScrub: Boolean = false): Boolean {
            if (!isSupported) return false
            if (lastPtsUs != Long.MIN_VALUE && abs(atUs - lastPtsUs) <= 18_000L) {
                return true
            }
            val heavyStream = min(dispW, dispH) >= 900
            val needSeek = lastPtsUs == Long.MIN_VALUE ||
                atUs < lastPtsUs - 35_000L ||
                (atUs - lastPtsUs) > (if (fastScrub && heavyStream) 250_000L else 1_200_000L)
            val syncOnlyScrub = fastScrub && needSeek && heavyStream
            try {
                if (needSeek) {
                    val seekMode = if (syncOnlyScrub) MediaExtractor.SEEK_TO_CLOSEST_SYNC else MediaExtractor.SEEK_TO_PREVIOUS_SYNC
                    extractor.seekTo(atUs.coerceAtLeast(0L), seekMode)
                    val targetSyncPts = extractor.sampleTime
                    if (syncOnlyScrub && lastPtsUs != Long.MIN_VALUE && lastDecodeUsedSyncOnly && targetSyncPts >= 0L && targetSyncPts == lastSyncKeyframePtsUs) {
                        return true
                    }
                    codec.flush()
                    inputDone = false
                    eosReached = false
                    lastPtsUs = Long.MIN_VALUE
                    synchronized(frameSync) { frameAvailable = false }
                }
                var spins = 0
                while (!eosReached && spins < 720) {
                    spins++
                    var fed = 0
                    while (!inputDone && fed < 4) {
                        val inIdx = codec.dequeueInputBuffer(0)
                        if (inIdx < 0) break
                        fed++
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 2_000)
                    if (outIdx >= 0) {
                        val pts = info.presentationTimeUs
                        val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (isEos) eosReached = true
                        val wantFrame = info.size > 0 && (syncOnlyScrub || pts >= atUs - 18_000L || isEos)
                        if (!wantFrame) {
                            codec.releaseOutputBuffer(outIdx, false)
                            if (isEos) break
                            continue
                        }
                        synchronized(frameSync) { frameAvailable = false }
                        codec.releaseOutputBuffer(outIdx, true)
                        if (awaitNewFrame()) {
                            surfaceTexture.updateTexImage()
                            lastPtsUs = pts
                            if (syncOnlyScrub) {
                                lastDecodeUsedSyncOnly = true
                                lastSyncKeyframePtsUs = pts
                            } else {
                                lastDecodeUsedSyncOnly = false
                                lastSyncKeyframePtsUs = Long.MIN_VALUE
                            }
                            return true
                        }
                        return lastPtsUs != Long.MIN_VALUE
                    }
                }
            } catch (_: Exception) {
                isSupported = false
                return false
            }
            return lastPtsUs != Long.MIN_VALUE
        }

        private fun awaitNewFrame(): Boolean {
            synchronized(frameSync) {
                val deadline = System.nanoTime() + 50_000_000L
                while (!frameAvailable) {
                    val remMs = (deadline - System.nanoTime()) / 1_000_000L
                    if (remMs <= 0L) break
                    runCatching { (frameSync as java.lang.Object).wait(remMs) }
                }
                val got = frameAvailable
                frameAvailable = false
                return got
            }
        }

        fun release() {
            runCatching { surfaceTexture.setOnFrameAvailableListener(null) }
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
            runCatching { surface.release() }
            runCatching { surfaceTexture.release() }
        }

        companion object {
            fun open(path: String, oesTexId: Int, syncHandler: Handler): GpuSurfaceVideoDecoder? {
                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                var st: SurfaceTexture? = null
                var surf: Surface? = null
                return try {
                    extractor.setDataSource(path)
                    var videoTrack = -1
                    var format: MediaFormat? = null
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                        if (mime.startsWith("video/")) {
                            videoTrack = i
                            format = fmt
                            break
                        }
                    }
                    if (videoTrack < 0 || format == null) {
                        extractor.release()
                        return null
                    }
                    extractor.selectTrack(videoTrack)
                    var rot = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else -1
                    if (rot < 0) {
                        val mmr = MediaMetadataRetriever()
                        rot = try {
                            mmr.setDataSource(path)
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        } catch (_: Exception) {
                            0
                        } finally {
                            runCatching { mmr.release() }
                        }
                    }
                    val normRot = ((rot % 360) + 360) % 360
                    val codedW = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 1080
                    val codedH = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 1920
                    val dispW = if (normRot == 90 || normRot == 270) codedH else codedW
                    val dispH = if (normRot == 90 || normRot == 270) codedW else codedH

                    // Force KEY_ROTATION=0 before surface configure so BufferQueue does not double-rotate
                    if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                        format.setInteger(MediaFormat.KEY_ROTATION, 0)
                    }
                    runCatching { format.setInteger(MediaFormat.KEY_PRIORITY, 0) }
                    runCatching { format.setInteger(MediaFormat.KEY_OPERATING_RATE, if (DeviceProfile.isConstrainedDevice) 30 else 60) }

                    st = SurfaceTexture(oesTexId)
                    surf = Surface(st)
                    val mime = format.getString(MediaFormat.KEY_MIME)!!
                    codec = MediaCodec.createDecoderByType(mime).apply {
                        configure(format, surf, null, 0)
                        start()
                    }
                    GpuSurfaceVideoDecoder(extractor, codec, st, surf, syncHandler, normRot, dispW, dispH)
                } catch (_: Exception) {
                    runCatching { codec?.release() }
                    runCatching { surf?.release() }
                    runCatching { st?.release() }
                    runCatching { extractor.release() }
                    null
                }
            }
        }
    }

    private companion object {
        const val OES_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            attribute vec2 aLocalUv;
            varying vec2 vTexCoord;
            varying vec2 vLocalUv;
            uniform mat4 uMvp;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
                vLocalUv = aLocalUv;
            }
        """

        const val OES_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec2 vLocalUv;
            uniform samplerExternalOES sTexture;
            uniform float uAlpha;
            uniform float uBrightness;
            uniform float uContrast;
            uniform float uSaturation;
            uniform vec3 uTempTintScale;
            uniform float uFade;
            uniform float uVignette;
            void main() {
                vec4 c = texture2D(sTexture, vTexCoord);
                vec3 rgb = c.rgb * uTempTintScale;
                rgb = (rgb - 0.5) * uContrast + 0.5 + uBrightness;
                float lum = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
                rgb = mix(vec3(lum), rgb, uSaturation);
                rgb = mix(rgb, vec3(0.08, 0.075, 0.09), uFade);
                if (uVignette > 0.001) {
                    vec2 d = vLocalUv - vec2(0.5);
                    float dist = length(d) * 1.4142;
                    float vig = clamp(1.0 - pow(clamp(dist, 0.0, 1.0), 1.8) * uVignette * 0.85, 0.0, 1.0);
                    rgb *= vig;
                }
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), c.a * uAlpha);
            }
        """

        const val OES_FAST_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            uniform mat4 uMvp;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        const val OES_FAST_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """

        const val TEX2D_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        const val TEX2D_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """

        const val TEX2D_COLOR_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec2 vLocalUv;
            uniform sampler2D sTexture;
            uniform float uAlpha;
            uniform float uBrightness;
            uniform float uContrast;
            uniform float uSaturation;
            uniform vec3 uTempTintScale;
            uniform float uFade;
            uniform float uVignette;
            void main() {
                vec4 c = texture2D(sTexture, vTexCoord);
                vec3 rgb = c.rgb * uTempTintScale;
                rgb = (rgb - 0.5) * uContrast + 0.5 + uBrightness;
                float lum = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
                rgb = mix(vec3(lum), rgb, uSaturation);
                rgb = mix(rgb, vec3(0.08, 0.075, 0.09), uFade);
                if (uVignette > 0.001) {
                    vec2 d = vLocalUv - vec2(0.5);
                    float dist = length(d) * 1.4142;
                    float vig = clamp(1.0 - pow(clamp(dist, 0.0, 1.0), 1.8) * uVignette * 0.85, 0.0, 1.0);
                    rgb *= vig;
                }
                gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), c.a * uAlpha);
            }
        """

        const val TEX2D_MVP_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            uniform mat4 uMvp;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        const val TEX2D_MVP_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D sTexture;
            uniform float uAlpha;
            void main() {
                vec4 c = texture2D(sTexture, vTexCoord);
                gl_FragColor = vec4(c.rgb * uAlpha, c.a * uAlpha);
            }
        """

        val TEXT_NATIVE_EFFECTS = setOf(
            "capcraft.word-reveal",
            "capcraft.text-glow",
            "capcraft.text-shadow",
            "capcraft.text-outline",
        )
    }
}
