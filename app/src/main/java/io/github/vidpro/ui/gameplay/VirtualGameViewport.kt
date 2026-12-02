package io.github.vidpro.ui.gameplay

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.vidpro.core.GameplayAudioPipeline
import io.github.vidpro.core.GameplayDetectedControls
import io.github.vidpro.core.GameplayJsBridge
import io.github.vidpro.core.GameplayProjectSpec
import io.github.vidpro.core.GameplayRecorder
import io.github.vidpro.core.GameplayScaleMode
import io.github.vidpro.core.GameplayStore
import io.github.vidpro.core.MuxerCoordinator
import io.github.vidpro.core.suggestedBitrateKbps
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unified session handle exposed by the game viewport so [GameplayScreen] can send JS controls,
 * reload the game, capture full-resolution 1080p PNG snapshots, and record video+audio MP4 clips
 * regardless of preview stage size.
 */
interface GameplaySessionController {
    fun reload()
    fun evalJs(script: String)
    fun startRecording(
        scope: CoroutineScope,
        fps: Int,
        gameName: String,
        captureGameAudio: Boolean,
        captureMicAudio: Boolean,
        onElapsedMs: (Long) -> Unit,
    ): Boolean
    fun setPaused(paused: Boolean)
    suspend fun stopRecording(): File?
    fun discardRecording()
    suspend fun captureSnapshotPng(gameName: String): File?
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GameplayStageHost(
    spec: GameplayProjectSpec,
    reloadNonce: Int,
    onControllerReady: (GameplaySessionController?) -> Unit,
    onDetectedControls: (GameplayDetectedControls) -> Unit,
    onJsError: (String) -> Unit,
) {
    var useFallback by remember(spec.id) { mutableStateOf(false) }

    if (!useFallback) {
        VirtualDisplayGameViewport(
            spec = spec,
            reloadNonce = reloadNonce,
            onControllerReady = onControllerReady,
            onDetectedControls = onDetectedControls,
            onJsError = onJsError,
            onHostUnavailable = { useFallback = true },
        )
    } else {
        FallbackInlineGameViewport(
            spec = spec,
            reloadNonce = reloadNonce,
            onControllerReady = onControllerReady,
            onDetectedControls = onDetectedControls,
            onJsError = onJsError,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun VirtualDisplayGameViewport(
    spec: GameplayProjectSpec,
    reloadNonce: Int,
    onControllerReady: (GameplaySessionController?) -> Unit,
    onDetectedControls: (GameplayDetectedControls) -> Unit,
    onJsError: (String) -> Unit,
    onHostUnavailable: () -> Unit,
) {
    val latestSpec by rememberUpdatedState(spec)
    val latestOnError by rememberUpdatedState(onJsError)
    val latestOnController by rememberUpdatedState(onControllerReady)
    val latestOnDetected by rememberUpdatedState(onDetectedControls)
    val latestOnFallback by rememberUpdatedState(onHostUnavailable)
    val lifecycleOwner = LocalLifecycleOwner.current

    val (targetW, targetH) = remember(spec.ratioId, spec.resolutionId) {
        spec.exportDimensions()
    }
    val targetDpi = remember(targetW, targetH, spec.scaleModeId) {
        computeVirtualDpi(targetW, targetH, spec.scaleMode)
    }

    val hostHolder = remember { arrayOfNulls<VirtualGameGlHost>(1) }
    var lastLoadedKey by remember { mutableStateOf("") }

    DisposableEffect(spec.id, targetW, targetH, targetDpi) {
        onDispose {
            latestOnController(null)
            hostHolder[0]?.dispose()
            hostHolder[0] = null
        }
    }

    DisposableEffect(lifecycleOwner, hostHolder[0]) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = hostHolder[0]?.webView
            when (event) {
                Lifecycle.Event.ON_RESUME -> wv?.onResume()
                Lifecycle.Event.ON_PAUSE -> wv?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(
        spec.id,
        spec.entryPath,
        spec.scaleModeId,
        spec.lockTouchScroll,
        spec.crossOriginIsolated,
        spec.saveVersion,
        targetW,
        targetH,
        reloadNonce,
    ) {
        val host = hostHolder[0] ?: return@LaunchedEffect
        val key = "${spec.id}:${spec.entryPath}:${spec.scaleModeId}:${spec.lockTouchScroll}:${spec.crossOriginIsolated}:${spec.saveVersion}:${targetW}x$targetH:$reloadNonce"
        if (key != lastLoadedKey) {
            lastLoadedKey = key
            host.loadSpec(spec)
        }
    }

    key(spec.id, targetW, targetH, targetDpi) {
        AndroidView(
            factory = { ctx ->
                val host = VirtualGameGlHost(
                    context = ctx,
                    targetW = targetW,
                    targetH = targetH,
                    densityDpi = targetDpi,
                    specProvider = { latestSpec },
                    onDetectedControls = { latestOnDetected(it) },
                    onJsError = { latestOnError(it) },
                    onFatalFailure = { latestOnFallback() },
                )
                val textureView = object : TextureView(ctx) {
                    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
                        if (event != null && host.handlePhysicalKeyEvent(event, isDown = true)) {
                            return true
                        }
                        return super.onKeyDown(keyCode, event)
                    }

                    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
                        if (event != null && host.handlePhysicalKeyEvent(event, isDown = false)) {
                            return true
                        }
                        return super.onKeyUp(keyCode, event)
                    }

                    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
                        if (event != null && host.handlePhysicalJoystick(event)) {
                            return true
                        }
                        return super.onGenericMotionEvent(event)
                    }
                }.apply {
                    isOpaque = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                }

                hostHolder[0] = host
                if (!host.initialize()) {
                    host.dispose()
                    hostHolder[0] = null
                    latestOnFallback()
                } else {
                    textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                            host.attachPreviewSurface(surface, width, height)
                        }

                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                            host.updatePreviewSize(width, height)
                        }

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            host.detachPreviewSurfaceBlocking()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                    }

                    textureView.setOnTouchListener { v, ev ->
                        v.requestFocus()
                        host.forwardTouchEvent(ev, v.width, v.height)
                        true
                    }

                    val key = "${latestSpec.id}:${latestSpec.entryPath}:${latestSpec.scaleModeId}:${latestSpec.lockTouchScroll}:${latestSpec.crossOriginIsolated}:${latestSpec.saveVersion}:${targetW}x$targetH:$reloadNonce"
                    lastLoadedKey = key
                    host.loadSpec(latestSpec)
                    latestOnController(host)
                }
                textureView
            },
            update = {
                hostHolder[0]?.let { latestOnController(it) }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun FallbackInlineGameViewport(
    spec: GameplayProjectSpec,
    reloadNonce: Int,
    onControllerReady: (GameplaySessionController?) -> Unit,
    onDetectedControls: (GameplayDetectedControls) -> Unit,
    onJsError: (String) -> Unit,
) {
    val latestSpec by rememberUpdatedState(spec)
    val latestOnError by rememberUpdatedState(onJsError)
    val latestOnController by rememberUpdatedState(onControllerReady)
    val latestOnDetected by rememberUpdatedState(onDetectedControls)
    var lastLoadedKey by remember { mutableStateOf("") }
    val recorderHolder = remember { arrayOfNulls<GameplayRecorder>(1) }
    val webViewHolder = remember { arrayOfNulls<WebView>(1) }

    DisposableEffect(Unit) {
        onDispose {
            recorderHolder[0]?.discard()
            recorderHolder[0] = null
            runCatching {
                webViewHolder[0]?.stopLoading()
                webViewHolder[0]?.destroy()
            }
            webViewHolder[0] = null
            latestOnController(null)
        }
    }

    AndroidView(
        factory = { ctx ->
            val mainHandler = Handler(Looper.getMainLooper())
            val jsBridge = GameplayJsBridge { caps ->
                mainHandler.post { latestOnDetected(caps) }
            }
            val wv = WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                GameplayStore.configureGameplayWebSettings(settings)
                setBackgroundColor(AndroidColor.parseColor("#0D1018"))
                isFocusable = true
                isFocusableInTouchMode = true
                addJavascriptInterface(jsBridge, "VidproAudioBridge")
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                        GameplayStore.interceptGameRequest(latestSpec, request, ctx)

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        view?.evaluateJavascript(
                            "window.__VIDPRO_SET_MUTED && window.__VIDPRO_SET_MUTED(${latestSpec.muted});",
                            null,
                        )
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: android.webkit.WebResourceError?,
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            latestOnError("Gagal memuat game: ${error?.description ?: "error"}")
                        }
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                        if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            latestOnError("${cm.message()} (L${cm.lineNumber()})")
                        }
                        return super.onConsoleMessage(cm)
                    }
                }
            }
            webViewHolder[0] = wv

            val ctrl = object : GameplaySessionController {
                override fun reload() {
                    wv.loadUrl(GameplayStore.buildGameUrl(latestSpec))
                }

                override fun evalJs(script: String) {
                    wv.evaluateJavascript(script, null)
                }

                override fun startRecording(
                    scope: CoroutineScope,
                    fps: Int,
                    gameName: String,
                    captureGameAudio: Boolean,
                    captureMicAudio: Boolean,
                    onElapsedMs: (Long) -> Unit,
                ): Boolean {
                    val rec = GameplayRecorder(
                        context = ctx,
                        webView = wv,
                        ratio = latestSpec.canvasRatio,
                        resolution = latestSpec.resolution,
                        fps = fps,
                        gameName = gameName,
                        onElapsedMs = onElapsedMs,
                    )
                    recorderHolder[0] = rec
                    rec.start(scope)
                    return true
                }

                override fun setPaused(paused: Boolean) {
                    recorderHolder[0]?.setPaused(paused)
                }

                override suspend fun stopRecording(): File? {
                    val rec = recorderHolder[0] ?: return null
                    recorderHolder[0] = null
                    return rec.stopAndFinish()
                }

                override fun discardRecording() {
                    recorderHolder[0]?.discard()
                    recorderHolder[0] = null
                }

                override suspend fun captureSnapshotPng(gameName: String): File? =
                    withContext(Dispatchers.Default) {
                        val (outW, outH) = latestSpec.exportDimensions()
                        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        val win = findActivityWindow(ctx)
                        var copied = false
                        if (win != null) {
                            val rect = Rect()
                            val loc = IntArray(2)
                            val latch = CountDownLatch(1)
                            var valid = false
                            mainHandler.post {
                                if (wv.isAttachedToWindow && wv.width > 4 && wv.height > 4) {
                                    wv.getLocationInWindow(loc)
                                    rect.set(loc[0], loc[1], loc[0] + wv.width, loc[1] + wv.height)
                                    valid = rect.width() > 4 && rect.height() > 4
                                }
                                latch.countDown()
                            }
                            latch.await(250, TimeUnit.MILLISECONDS)
                            if (valid) {
                                val pcLatch = CountDownLatch(1)
                                runCatching {
                                    PixelCopy.request(win, rect, bmp, { res ->
                                        copied = (res == PixelCopy.SUCCESS)
                                        pcLatch.countDown()
                                    }, mainHandler)
                                }
                                pcLatch.await(400, TimeUnit.MILLISECONDS)
                            }
                        }
                        if (!copied) {
                            val dLatch = CountDownLatch(1)
                            mainHandler.post {
                                runCatching {
                                    val c = android.graphics.Canvas(bmp)
                                    c.scale(outW.toFloat() / wv.width.coerceAtLeast(1), outH.toFloat() / wv.height.coerceAtLeast(1))
                                    wv.draw(c)
                                    copied = true
                                }
                                dLatch.countDown()
                            }
                            dLatch.await(400, TimeUnit.MILLISECONDS)
                        }
                        if (!copied) {
                            bmp.recycle()
                            return@withContext null
                        }
                        val outFile = createSnapshotFile(ctx, gameName)
                        FileOutputStream(outFile).use { fos ->
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                        }
                        bmp.recycle()
                        outFile
                    }
            }
            wv.tag = ctrl
            latestOnController(ctrl)
            wv
        },
        update = { wv ->
            val key = "${spec.id}:${spec.entryPath}:${spec.scaleModeId}:${spec.lockTouchScroll}:${spec.crossOriginIsolated}:${spec.saveVersion}:$reloadNonce"
            if (key != lastLoadedKey) {
                lastLoadedKey = key
                wv.loadUrl(GameplayStore.buildGameUrl(spec))
            }
            (wv.tag as? GameplaySessionController)?.let { latestOnController(it) }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private fun findActivityWindow(ctx: Context): Window? {
    var cur = ctx
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur.window
        cur = cur.baseContext
    }
    return null
}

private fun createSnapshotFile(context: Context, gameName: String): File {
    val tmpDir = File(context.applicationContext.cacheDir, "gameplay_snapshots").apply { mkdirs() }
    val safeName = gameName.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "Snapshot" }
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    return File(tmpDir, "${safeName}_$stamp.png")
}

private fun computeVirtualDpi(targetW: Int, targetH: Int, scaleMode: GameplayScaleMode): Int {
    if (scaleMode == GameplayScaleMode.FIT_1080P) return 160
    if (scaleMode == GameplayScaleMode.FIT_720P) {
        return ((targetW.toFloat() / 1280f) * 160f).roundToInt().coerceIn(160, 320)
    }
    return if (targetW >= targetH) {
        if (targetW >= 1600) 240 else 160
    } else {
        ((targetW.toFloat() / 412f) * 160f).roundToInt().coerceIn(160, 480)
    }
}

/**
 * Renders the game [WebView] inside a dedicated [VirtualDisplay] + [Presentation] sized at the exact
 * export resolution (`targetW x targetH`, e.g., `1920x1080`), mirrors the OES GPU texture onto the
 * on-screen preview [TextureView], captures 1080p PNG screenshots from GPU FBO, and encodes hardware
 * H.264 video + 44.1kHz Stereo AAC game/mic audio straight into MP4.
 */
@SuppressLint("SetJavaScriptEnabled")
private class VirtualGameGlHost(
    private val context: Context,
    private val targetW: Int,
    private val targetH: Int,
    private val densityDpi: Int,
    private val specProvider: () -> GameplayProjectSpec,
    private val onDetectedControls: (GameplayDetectedControls) -> Unit,
    private val onJsError: (String) -> Unit,
    private val onFatalFailure: () -> Unit,
) : GameplaySessionController {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val disposed = AtomicBoolean(false)

    private val jsBridge = GameplayJsBridge { caps ->
        mainHandler.post { onDetectedControls(caps) }
    }

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var previewWidth = targetW
    private var previewHeight = targetH

    private var program = 0
    private var aPosLoc = -1
    private var aTexLoc = -1
    private var uStMatrixLoc = -1
    private var uTexLoc = -1
    private var oesTexId = 0
    private val stMatrix = FloatArray(16).apply { android.opengl.Matrix.setIdentityM(this, 0) }

    private val quadVerts: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }
    private val quadTex: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
            position(0)
        }

    private var inputSurfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: GamePresentation? = null
    var webView: WebView? = null
        private set

    // Hardware recording state
    private val recordingActive = AtomicBoolean(false)
    private val recordingPaused = AtomicBoolean(false)
    private var codec: MediaCodec? = null
    private var codecSurface: Surface? = null
    private var coordinator: MuxerCoordinator? = null
    private var audioPipeline: GameplayAudioPipeline? = null
    private var drainJob: Job? = null
    private var recordOutFile: File? = null
    private var recordFps = 30
    private var activeDurationMs = 0L
    private var lastResumedMs = 0L
    private var lastPtsNs = -1L
    private var onElapsedCallback: ((Long) -> Unit)? = null
    private var pendingSpec: GameplayProjectSpec? = null

    private val encoderTickRunnable = object : Runnable {
        override fun run() {
            if (!recordingActive.get() || disposed.get()) return
            val intervalMs = (1000L / recordFps).coerceAtLeast(30L)
            if (!recordingPaused.get()) {
                val now = SystemClock.elapsedRealtime()
                val elapsedMs = activeDurationMs + (now - lastResumedMs)
                val cb = onElapsedCallback
                if (cb != null) mainHandler.post { cb(elapsedMs) }

                val frameStepNs = (1_000_000_000L / recordFps).coerceAtLeast(1_000_000L)
                val rawPtsNs = elapsedMs * 1_000_000L
                val ptsNs = if (rawPtsNs <= lastPtsNs) lastPtsNs + frameStepNs else rawPtsNs
                lastPtsNs = ptsNs

                drawToEncoderSurface(ptsNs)
            }
            glHandler?.postDelayed(this, intervalMs)
        }
    }

    fun initialize(): Boolean {
        val initLatch = CountDownLatch(1)
        var glOk = false
        val thread = HandlerThread("vidpro-game-gl").apply { start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        handler.post {
            glOk = initEglAndSurfaceTexture()
            initLatch.countDown()
        }
        initLatch.await(3, TimeUnit.SECONDS)
        if (!glOk) return false

        val surf = inputSurface ?: return false
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val vd = dm.createVirtualDisplay(
                "vidpro_game_${specProvider().id}",
                targetW,
                targetH,
                densityDpi,
                surf,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            )
            virtualDisplay = vd

            val windowCtx = findActivity(context) ?: context
            val pres = GamePresentation(windowCtx, vd.display)
            presentation = pres

            val wv = WebView(pres.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                GameplayStore.configureGameplayWebSettings(settings)
                setBackgroundColor(AndroidColor.parseColor("#0D1018"))
                isFocusable = true
                isFocusableInTouchMode = true
                addJavascriptInterface(jsBridge, "VidproAudioBridge")
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                        GameplayStore.interceptGameRequest(specProvider(), request, context)

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        val recAudio = recordingActive.get() && specProvider().recordGameAudio
                        view?.evaluateJavascript(
                            "window.__VIDPRO_SET_MUTED && window.__VIDPRO_SET_MUTED(${specProvider().muted});" +
                                "window.__VIDPRO_SET_AUDIO_REC && window.__VIDPRO_SET_AUDIO_REC($recAudio);",
                            null,
                        )
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: android.webkit.WebResourceError?,
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            mainHandler.post { onJsError("Gagal memuat game: ${error?.description ?: "error"}") }
                        }
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                        if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            mainHandler.post { onJsError("${cm.message()} (L${cm.lineNumber()})") }
                        }
                        return super.onConsoleMessage(cm)
                    }
                }
            }
            webView = wv
            pres.setContentView(wv)
            pres.show()
            pendingSpec?.let { wv.loadUrl(GameplayStore.buildGameUrl(it)) }
            true
        }.getOrElse {
            false
        }
    }

    fun loadSpec(spec: GameplayProjectSpec) {
        pendingSpec = spec
        val wv = webView ?: return
        wv.loadUrl(GameplayStore.buildGameUrl(spec))
    }

    override fun reload() {
        webView?.loadUrl(GameplayStore.buildGameUrl(specProvider()))
    }

    override fun evalJs(script: String) {
        webView?.evaluateJavascript(script, null)
    }

    fun handlePhysicalKeyEvent(event: KeyEvent, isDown: Boolean): Boolean {
        val wv = webView ?: return false
        if (event.repeatCount > 0 && isDown) return true
        val mapping: Triple<String, String, Int> = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Triple("ArrowUp", "ArrowUp", 38)
            KeyEvent.KEYCODE_DPAD_DOWN -> Triple("ArrowDown", "ArrowDown", 40)
            KeyEvent.KEYCODE_DPAD_LEFT -> Triple("ArrowLeft", "ArrowLeft", 37)
            KeyEvent.KEYCODE_DPAD_RIGHT -> Triple("ArrowRight", "ArrowRight", 39)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> Triple("Enter", "Enter", 13)
            KeyEvent.KEYCODE_BUTTON_B -> Triple("x", "KeyX", 88)
            KeyEvent.KEYCODE_BUTTON_X -> Triple(" ", "Space", 32)
            KeyEvent.KEYCODE_BUTTON_Y -> Triple("z", "KeyZ", 90)
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_ESCAPE -> Triple("Escape", "Escape", 27)
            else -> return false
        }
        val (k, code, kc) = mapping
        wv.evaluateJavascript("window.__VIDPRO_KEY && window.__VIDPRO_KEY('$k', '$code', $kc, $isDown);", null)
        return true
    }

    fun handlePhysicalJoystick(ev: MotionEvent): Boolean {
        val isJoystick = (ev.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (ev.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (!isJoystick || ev.action != MotionEvent.ACTION_MOVE) return false
        val rawX = ev.getAxisValue(MotionEvent.AXIS_X)
        val rawY = ev.getAxisValue(MotionEvent.AXIS_Y)
        val lx = if (abs(rawX) < 0.12f) 0f else rawX.coerceIn(-1f, 1f)
        val ly = if (abs(rawY) < 0.12f) 0f else rawY.coerceIn(-1f, 1f)
        val prof = specProvider().controller
        val up = prof.bindingFor(io.github.vidpro.core.GameplayControlSlot.UP)
        val down = prof.bindingFor(io.github.vidpro.core.GameplayControlSlot.DOWN)
        val left = prof.bindingFor(io.github.vidpro.core.GameplayControlSlot.LEFT)
        val right = prof.bindingFor(io.github.vidpro.core.GameplayControlSlot.RIGHT)
        evalJs(
            "window.__VIDPRO_ANALOG && window.__VIDPRO_ANALOG($lx, $ly, " +
                "'${up.key}', '${up.code}', ${up.keyCode}, " +
                "'${down.key}', '${down.code}', ${down.keyCode}, " +
                "'${left.key}', '${left.code}', ${left.keyCode}, " +
                "'${right.key}', '${right.code}', ${right.keyCode});",
        )
        return true
    }

    fun attachPreviewSurface(surfaceTexture: SurfaceTexture, w: Int, h: Int) {
        glHandler?.post {
            if (disposed.get() || eglDisplay == EGL14.EGL_NO_DISPLAY) return@post
            previewWidth = w.coerceAtLeast(1)
            previewHeight = h.coerceAtLeast(1)
            destroySurfaceIfValid(previewEglSurface)
            previewEglSurface = EGL14.EGL_NO_SURFACE
            val cfg = eglConfig ?: return@post
            val s = runCatching {
                EGL14.eglCreateWindowSurface(eglDisplay, cfg, surfaceTexture, intArrayOf(EGL14.EGL_NONE), 0)
            }.getOrNull() ?: EGL14.EGL_NO_SURFACE
            previewEglSurface = s
            drawToPreviewSurface()
        }
    }

    fun updatePreviewSize(w: Int, h: Int) {
        glHandler?.post {
            previewWidth = w.coerceAtLeast(1)
            previewHeight = h.coerceAtLeast(1)
            drawToPreviewSurface()
        }
    }

    fun detachPreviewSurfaceBlocking() {
        val h = glHandler ?: return
        val latch = CountDownLatch(1)
        h.post {
            makePbufferCurrent()
            destroySurfaceIfValid(previewEglSurface)
            previewEglSurface = EGL14.EGL_NO_SURFACE
            latch.countDown()
        }
        latch.await(600, TimeUnit.MILLISECONDS)
    }

    fun forwardTouchEvent(ev: MotionEvent, viewW: Int, viewH: Int) {
        val wv = webView ?: return
        if (viewW <= 0 || viewH <= 0) return
        val sx = targetW.toFloat() / viewW.toFloat()
        val sy = targetH.toFloat() / viewH.toFloat()

        val count = ev.pointerCount
        val props = Array(count) { i ->
            MotionEvent.PointerProperties().also { ev.getPointerProperties(i, it) }
        }
        val coords = Array(count) { i ->
            MotionEvent.PointerCoords().also {
                ev.getPointerCoords(i, it)
                it.x *= sx
                it.y *= sy
            }
        }
        val mapped = MotionEvent.obtain(
            ev.downTime,
            ev.eventTime,
            ev.action,
            count,
            props,
            coords,
            ev.metaState,
            ev.buttonState,
            ev.xPrecision / sx,
            ev.yPrecision / sy,
            ev.deviceId,
            ev.edgeFlags,
            ev.source,
            ev.flags,
        )
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            wv.requestFocus()
        }
        wv.dispatchTouchEvent(mapped)
        mapped.recycle()
    }

    override suspend fun captureSnapshotPng(gameName: String): File? = withContext(Dispatchers.Default) {
        val h = glHandler ?: return@withContext null
        if (disposed.get()) return@withContext null
        val latch = CountDownLatch(1)
        var capturedBmp: Bitmap? = null

        h.post {
            if (!disposed.get() && eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
                capturedBmp = readCurrentOesFrameAsBitmap()
            }
            latch.countDown()
        }
        latch.await(1500, TimeUnit.MILLISECONDS)
        val bmp = capturedBmp ?: return@withContext null
        val outFile = createSnapshotFile(context, gameName)
        runCatching {
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        }.onFailure {
            runCatching { outFile.delete() }
        }
        if (!bmp.isRecycled) bmp.recycle()
        if (outFile.isFile && outFile.length() > 0L) outFile else null
    }

    private fun readCurrentOesFrameAsBitmap(): Bitmap? {
        val cfg = eglConfig ?: return null
        val pb = runCatching {
            EGL14.eglCreatePbufferSurface(
                eglDisplay,
                cfg,
                intArrayOf(EGL14.EGL_WIDTH, targetW, EGL14.EGL_HEIGHT, targetH, EGL14.EGL_NONE),
                0,
            )
        }.getOrNull() ?: return null
        if (pb == EGL14.EGL_NO_SURFACE) return null

        val argb = IntArray(targetW * targetH)
        return try {
            if (!EGL14.eglMakeCurrent(eglDisplay, pb, pb, eglContext)) return null
            GLES20.glViewport(0, 0, targetW, targetH)
            drawOesQuad()
            GLES20.glFinish()

            val pixelBuf = ByteBuffer.allocateDirect(targetW * targetH * 4).order(ByteOrder.LITTLE_ENDIAN)
            GLES20.glReadPixels(0, 0, targetW, targetH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixelBuf)
            pixelBuf.rewind()
            val rowStride = targetW
            for (y in 0 until targetH) {
                val flippedRow = (targetH - 1 - y) * rowStride
                for (x in 0 until targetW) {
                    val r = pixelBuf.get().toInt() and 0xFF
                    val g = pixelBuf.get().toInt() and 0xFF
                    val b = pixelBuf.get().toInt() and 0xFF
                    val a = pixelBuf.get().toInt() and 0xFF
                    argb[flippedRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            Bitmap.createBitmap(argb, targetW, targetH, Bitmap.Config.ARGB_8888)
        } finally {
            makePbufferCurrent()
            destroySurfaceIfValid(pb)
        }
    }

    override fun startRecording(
        scope: CoroutineScope,
        fps: Int,
        gameName: String,
        captureGameAudio: Boolean,
        captureMicAudio: Boolean,
        onElapsedMs: (Long) -> Unit,
    ): Boolean {
        if (disposed.get() || recordingActive.getAndSet(true)) return false
        val appCtx = context.applicationContext
        val tmpDir = File(appCtx.cacheDir, "gameplay_recordings").apply { mkdirs() }
        val safeName = gameName.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "Gameplay" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val targetFile = File(tmpDir, "${safeName}_$stamp.mp4")

        val safeFps = fps.coerceIn(12, 30)
        recordFps = safeFps
        recordOutFile = targetFile
        onElapsedCallback = onElapsedMs
        recordingPaused.set(false)
        activeDurationMs = 0L
        lastResumedMs = SystemClock.elapsedRealtime()
        lastPtsNs = -1L

        val withAudio = captureGameAudio || captureMicAudio

        return runCatching {
            val bitrateBps = suggestedBitrateKbps(targetW.toUInt(), targetH.toUInt(), safeFps.toUInt())
                .toInt().coerceIn(2_500, 18_000) * 1000
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, targetW, targetH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val mc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            mc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val encSurf = mc.createInputSurface()
            mc.start()

            val mx = MediaMuxer(targetFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val coord = MuxerCoordinator(mx, expectedTracks = if (withAudio) 2 else 1)

            val pipe = if (withAudio) {
                GameplayAudioPipeline(
                    captureGameAudio = captureGameAudio,
                    captureMicAudio = captureMicAudio,
                    coordinator = coord,
                )
            } else {
                null
            }
            val audioOk = if (pipe != null) pipe.start(scope) else true
            val effectiveCoordinator = if (pipe != null && !audioOk) {
                // Fallback safely to video-only if audio encoder failed
                pipe.discard()
                jsBridge.activeAudioPipeline = null
                coord.finish()
                MuxerCoordinator(
                    MediaMuxer(targetFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
                    expectedTracks = 1,
                )
            } else {
                coord
            }

            if (pipe != null && audioOk) {
                audioPipeline = pipe
                jsBridge.activeAudioPipeline = pipe
                if (captureGameAudio) {
                    mainHandler.post {
                        webView?.evaluateJavascript("window.__VIDPRO_SET_AUDIO_REC && window.__VIDPRO_SET_AUDIO_REC(true);", null)
                    }
                }
            }

            codec = mc
            codecSurface = encSurf
            coordinator = effectiveCoordinator

            drainJob = scope.launch(Dispatchers.Default) {
                drainCodecToMuxer(mc, effectiveCoordinator)
            }

            val setupLatch = CountDownLatch(1)
            var surfaceOk = false
            glHandler?.post {
                val cfg = eglConfig
                if (cfg != null && eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    destroySurfaceIfValid(encoderEglSurface)
                    encoderEglSurface = runCatching {
                        EGL14.eglCreateWindowSurface(eglDisplay, cfg, encSurf, intArrayOf(EGL14.EGL_NONE), 0)
                    }.getOrNull() ?: EGL14.EGL_NO_SURFACE
                    surfaceOk = encoderEglSurface != EGL14.EGL_NO_SURFACE
                    if (surfaceOk) {
                        lastPtsNs = 0L
                        drawToEncoderSurface(0L)
                        glHandler?.removeCallbacks(encoderTickRunnable)
                        glHandler?.postDelayed(encoderTickRunnable, (1000L / safeFps).coerceAtLeast(30L))
                    }
                }
                setupLatch.countDown()
            }
            setupLatch.await(2, TimeUnit.SECONDS)
            if (!surfaceOk) {
                discardRecording()
                onFatalFailure()
                false
            } else {
                true
            }
        }.getOrElse {
            discardRecording()
            false
        }
    }

    override fun setPaused(paused: Boolean) {
        if (!recordingActive.get()) return
        val wasPaused = recordingPaused.getAndSet(paused)
        val now = SystemClock.elapsedRealtime()
        if (!wasPaused && paused) {
            activeDurationMs += (now - lastResumedMs)
        } else if (wasPaused && !paused) {
            lastResumedMs = now
        }
        audioPipeline?.setPaused(paused)
    }

    override suspend fun stopRecording(): File? {
        if (!recordingActive.getAndSet(false)) return recordOutFile
        if (!recordingPaused.get()) {
            activeDurationMs += (SystemClock.elapsedRealtime() - lastResumedMs)
        }

        mainHandler.post {
            webView?.evaluateJavascript("window.__VIDPRO_SET_AUDIO_REC && window.__VIDPRO_SET_AUDIO_REC(false);", null)
        }
        jsBridge.activeAudioPipeline = null

        val latch = CountDownLatch(1)
        glHandler?.post {
            glHandler?.removeCallbacks(encoderTickRunnable)
            makePbufferCurrent()
            destroySurfaceIfValid(encoderEglSurface)
            encoderEglSurface = EGL14.EGL_NO_SURFACE
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)

        withContext(Dispatchers.Default) {
            runCatching { codec?.signalEndOfInputStream() }
            val pipe = audioPipeline
            audioPipeline = null
            pipe?.stopAndFinish()
            runCatching { drainJob?.join() }
        }
        drainJob = null
        releaseCodecAndMuxer()
        val f = recordOutFile
        return if (f != null && f.isFile && f.length() > 0L) f else null
    }

    override fun discardRecording() {
        recordingActive.set(false)
        mainHandler.post {
            webView?.evaluateJavascript("window.__VIDPRO_SET_AUDIO_REC && window.__VIDPRO_SET_AUDIO_REC(false);", null)
        }
        jsBridge.activeAudioPipeline = null
        audioPipeline?.discard()
        audioPipeline = null
        glHandler?.post {
            glHandler?.removeCallbacks(encoderTickRunnable)
            makePbufferCurrent()
            destroySurfaceIfValid(encoderEglSurface)
            encoderEglSurface = EGL14.EGL_NO_SURFACE
        }
        drainJob?.cancel()
        drainJob = null
        releaseCodecAndMuxer()
        runCatching { recordOutFile?.delete() }
        recordOutFile = null
    }

    private fun drainCodecToMuxer(mc: MediaCodec, coord: MuxerCoordinator) {
        val info = MediaCodec.BufferInfo()
        var trackIndex = -1
        try {
            while (true) {
                val outIdx = mc.dequeueOutputBuffer(info, 12_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (trackIndex < 0) {
                            trackIndex = coord.addVideoTrack(mc.outputFormat)
                        }
                    }
                    outIdx >= 0 -> {
                        val buf = mc.getOutputBuffer(outIdx)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            info.size > 0 &&
                            buf != null &&
                            coord.awaitStarted(2000L)
                        ) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            coord.writeSample(trackIndex, buf, info)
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

    private fun releaseCodecAndMuxer() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { codecSurface?.release() }
        codecSurface = null
        runCatching { coordinator?.finish() }
        coordinator = null
    }

    fun dispose() {
        if (disposed.getAndSet(true)) return
        discardRecording()
        mainHandler.post {
            runCatching { webView?.stopLoading() }
            runCatching { webView?.destroy() }
            webView = null
            runCatching { presentation?.dismiss() }
            presentation = null
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
        }
        val latch = CountDownLatch(1)
        glHandler?.post {
            runCatching { inputSurfaceTexture?.setOnFrameAvailableListener(null) }
            runCatching { inputSurface?.release() }
            inputSurface = null
            runCatching { inputSurfaceTexture?.release() }
            inputSurfaceTexture = null
            if (program != 0) {
                GLES20.glDeleteProgram(program)
                program = 0
            }
            if (oesTexId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(oesTexId), 0)
                oesTexId = 0
            }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                destroySurfaceIfValid(previewEglSurface)
                destroySurfaceIfValid(encoderEglSurface)
                destroySurfaceIfValid(pbufferSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            pbufferSurface = EGL14.EGL_NO_SURFACE
            previewEglSurface = EGL14.EGL_NO_SURFACE
            encoderEglSurface = EGL14.EGL_NO_SURFACE
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
        runCatching { glThread?.quitSafely() }
        glThread = null
        glHandler = null
    }

    private fun initEglAndSurfaceTexture(): Boolean {
        return runCatching {
            val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (dpy == EGL14.EGL_NO_DISPLAY) return false
            val ver = IntArray(2)
            if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) return false
            eglDisplay = dpy

            val cfg = chooseRecordableConfig(dpy) ?: return false
            eglConfig = cfg

            val ctx = EGL14.eglCreateContext(
                dpy,
                cfg,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
            if (ctx == EGL14.EGL_NO_CONTEXT) return false
            eglContext = ctx

            val pb = EGL14.eglCreatePbufferSurface(
                dpy,
                cfg,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
                0,
            )
            if (pb == EGL14.EGL_NO_SURFACE) return false
            pbufferSurface = pb

            if (!EGL14.eglMakeCurrent(dpy, pb, pb, ctx)) return false

            val prog = createOesProgram()
            if (prog == 0) return false
            program = prog
            aPosLoc = GLES20.glGetAttribLocation(prog, "aPos")
            aTexLoc = GLES20.glGetAttribLocation(prog, "aTex")
            uStMatrixLoc = GLES20.glGetUniformLocation(prog, "uSTMatrix")
            uTexLoc = GLES20.glGetUniformLocation(prog, "uTex")

            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            oesTexId = tex[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(oesTexId).apply {
                setDefaultBufferSize(targetW, targetH)
                setOnFrameAvailableListener(
                    {
                        if (!disposed.get()) {
                            if (EGL14.eglGetCurrentContext() == EGL14.EGL_NO_CONTEXT) {
                                makePbufferCurrent()
                            }
                            runCatching {
                                updateTexImage()
                                getTransformMatrix(stMatrix)
                            }
                            drawToPreviewSurface()
                        }
                    },
                    glHandler,
                )
            }
            inputSurfaceTexture = st
            inputSurface = Surface(st)
            true
        }.getOrElse { false }
    }

    private fun drawToPreviewSurface() {
        val s = previewEglSurface
        if (s == EGL14.EGL_NO_SURFACE || eglDisplay == EGL14.EGL_NO_DISPLAY || disposed.get()) return
        if (!EGL14.eglMakeCurrent(eglDisplay, s, s, eglContext)) return
        GLES20.glViewport(0, 0, previewWidth.coerceAtLeast(1), previewHeight.coerceAtLeast(1))
        drawOesQuad()
        EGL14.eglSwapBuffers(eglDisplay, s)
    }

    private fun drawToEncoderSurface(ptsNs: Long) {
        val s = encoderEglSurface
        if (s == EGL14.EGL_NO_SURFACE || eglDisplay == EGL14.EGL_NO_DISPLAY || disposed.get()) return
        if (!EGL14.eglMakeCurrent(eglDisplay, s, s, eglContext)) return
        GLES20.glViewport(0, 0, targetW, targetH)
        drawOesQuad()
        EGLExt.eglPresentationTimeANDROID(eglDisplay, s, ptsNs)
        EGL14.eglSwapBuffers(eglDisplay, s)
    }

    private fun drawOesQuad() {
        GLES20.glClearColor(0.05f, 0.06f, 0.09f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(uTexLoc, 0)
        GLES20.glUniformMatrix4fv(uStMatrixLoc, 1, false, stMatrix, 0)

        quadVerts.position(0)
        GLES20.glEnableVertexAttribArray(aPosLoc)
        GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 0, quadVerts)

        quadTex.position(0)
        GLES20.glEnableVertexAttribArray(aTexLoc)
        GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 0, quadTex)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPosLoc)
        GLES20.glDisableVertexAttribArray(aTexLoc)
    }

    private fun makePbufferCurrent() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && pbufferSurface != EGL14.EGL_NO_SURFACE && eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
        }
    }

    private fun destroySurfaceIfValid(surface: EGLSurface) {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && surface != EGL14.EGL_NO_SURFACE) {
            runCatching { EGL14.eglDestroySurface(eglDisplay, surface) }
        }
    }

    private fun chooseRecordableConfig(dpy: EGLDisplay): EGLConfig? {
        val eglRecordableAndroid = 0x3142
        val attrsRecordable = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            eglRecordableAndroid, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        if (EGL14.eglChooseConfig(dpy, attrsRecordable, 0, configs, 0, 1, num, 0) && num[0] > 0 && configs[0] != null) {
            return configs[0]
        }
        val fallbackAttrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE,
        )
        if (EGL14.eglChooseConfig(dpy, fallbackAttrs, 0, configs, 0, 1, num, 0) && num[0] > 0) {
            return configs[0]
        }
        return null
    }

    private fun createOesProgram(): Int {
        val vsSrc = """
            attribute vec2 aPos;
            attribute vec2 aTex;
            uniform mat4 uSTMatrix;
            varying vec2 vTex;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vTex = (uSTMatrix * vec4(aTex, 0.0, 1.0)).xy;
            }
        """.trimIndent()
        val fsSrc = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTex;
            varying vec2 vTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """.trimIndent()
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        if (vs == 0 || fs == 0) return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return if (linkStatus[0] == GLES20.GL_TRUE) prog else {
            GLES20.glDeleteProgram(prog)
            0
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        return if (compiled[0] != 0) shader else {
            GLES20.glDeleteShader(shader)
            0
        }
    }

    private fun findActivity(ctx: Context): Activity? {
        var cur = ctx
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return null
    }
}

private class GamePresentation(
    outerContext: Context,
    display: Display,
) : Presentation(outerContext, display) {
    override fun onStart() {
        super.onStart()
        window?.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
    }
}
