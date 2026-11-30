package io.github.artcraftandroid.capcraft.core

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * Generates and manages lightweight 420p/480p 30fps preview proxies for heavy videos (>=1080p or >=45fps)
 * silently in the background. Live preview and scrubbing switch seamlessly to the proxy as soon as it
 * is ready, while exports always render from the untouched original high-resolution source file.
 */
internal object VideoProxyManager {
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            r.run()
        }, "CapCraft-Proxy").apply { isDaemon = true }
    }

    private val proxyMap = ConcurrentHashMap<String, String>()
    private val inFlight = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val failedPaths = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val cancelledProjects = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val interactionLock = java.lang.Object()
    @Volatile private var userInteracting: Boolean = false
    @Volatile private var lastActivityMs: Long = SystemClock.uptimeMillis()

    fun setUserInteracting(active: Boolean) {
        userInteracting = active
        if (active) {
            lastActivityMs = SystemClock.uptimeMillis()
        } else {
            lastActivityMs = SystemClock.uptimeMillis()
            synchronized(interactionLock) {
                interactionLock.notifyAll()
            }
        }
    }

    fun noteUserActivity() {
        lastActivityMs = SystemClock.uptimeMillis()
    }

    private const val MAX_INACTIVE_PROXY_AGE_MS = 14L * 24L * 60L * 60L * 1000L
    private const val TMP_STALE_MS = 5L * 60L * 1000L
    private const val TOUCH_INTERVAL_MS = 60L * 60L * 1000L

    private fun globalBudgetBytes(): Long =
        if (DeviceProfile.isConstrainedDevice) 220L * 1024L * 1024L else 450L * 1024L * 1024L

    private fun touchProxyQuietly(file: File) {
        val now = System.currentTimeMillis()
        if (now - file.lastModified() > TOUCH_INTERVAL_MS) {
            runCatching { file.setLastModified(now) }
        }
    }

    fun resolveKnownProxy(resolvedPath: String): String {
        if (resolvedPath.isBlank()) return resolvedPath
        if (resolvedPath.contains("${File.separator}proxies${File.separator}")) return resolvedPath
        proxyMap[resolvedPath]?.let { px ->
            val f = File(px)
            if (f.isFile && f.length() > 1024L) {
                touchProxyQuietly(f)
                return px
            }
            proxyMap.remove(resolvedPath)
        }
        return resolvedPath
    }

    fun resolveForPreview(projectPath: String, resolvedPath: String): String {
        if (resolvedPath.isBlank() || projectPath.isBlank()) return resolvedPath
        if (resolvedPath.contains("${File.separator}proxies${File.separator}")) return resolvedPath
        proxyMap[resolvedPath]?.let { px ->
            val f = File(px)
            if (f.isFile && f.length() > 1024L) {
                touchProxyQuietly(f)
                return px
            }
            proxyMap.remove(resolvedPath)
        }
        val candidate = proxyFileFor(projectPath, resolvedPath)
        if (candidate.isFile && candidate.length() > 1024L) {
            proxyMap[resolvedPath] = candidate.absolutePath
            touchProxyQuietly(candidate)
            return candidate.absolutePath
        }
        return resolvedPath
    }

    fun ensureProjectProxies(projectPath: String, doc: JSONObject) {
        if (projectPath.isBlank()) return
        cancelledProjects.remove(projectPath)
        val media = doc.optJSONObject("media") ?: return
        val expectedHashes = HashSet<String>()
        val keys = media.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val entry = media.optJSONObject(id) ?: continue
            if (entry.optString("kind") != "video") continue
            val raw = entry.optString("path")
            if (raw.isBlank()) continue
            val resolved = Compositor.resolveMediaPath(projectPath, raw, allowProxy = false)
            if (resolved.isBlank()) continue
            val f = File(resolved)
            if (!f.isFile) continue
            expectedHashes.add(proxyFileFor(projectPath, resolved).name)
            val w = entry.optInt("width", 0)
            val h = entry.optInt("height", 0)
            ensureProxyQueued(projectPath, resolved, w, h)
        }
        // Prune orphaned proxy files left behind by permanently removed media, and enforce global budget
        worker.execute {
            runCatching {
                val dir = File(projectPath, "proxies")
                if (dir.isDirectory) {
                    dir.listFiles()?.forEach { f ->
                        if (f.isFile && (f.name.endsWith(".tmp") || f.name !in expectedHashes)) {
                            f.delete()
                        }
                    }
                }
                pruneGlobalProxyCache(File(projectPath).parentFile, projectPath)
            }
        }
    }

    fun scheduleGlobalPrune(projectsRoot: File, activeProjectPath: String? = null) {
        worker.execute {
            runCatching { pruneGlobalProxyCache(projectsRoot, activeProjectPath) }
        }
    }

    private fun pruneGlobalProxyCache(projectsRoot: File?, activeProjectPath: String?) {
        if (projectsRoot == null || !projectsRoot.isDirectory) return
        val now = System.currentTimeMillis()
        val activeAbs = activeProjectPath?.let { File(it).absolutePath }
        val entries = ArrayList<Pair<File, Boolean>>() // (file, isActiveProject)
        var totalBytes = 0L

        projectsRoot.listFiles().orEmpty().filter { it.isDirectory }.forEach { projDir ->
            val pxDir = File(projDir, "proxies")
            if (!pxDir.isDirectory) return@forEach
            val isActive = activeAbs != null && projDir.absolutePath == activeAbs
            pxDir.listFiles().orEmpty().forEach { f ->
                if (!f.isFile) return@forEach
                if (f.name.endsWith(".tmp")) {
                    if (!isActive || (now - f.lastModified() > TMP_STALE_MS && inFlight.isEmpty())) {
                        f.delete()
                    }
                    return@forEach
                }
                if (!isActive && now - f.lastModified() > MAX_INACTIVE_PROXY_AGE_MS) {
                    val abs = f.absolutePath
                    if (f.delete()) {
                        proxyMap.entries.removeIf { it.value == abs }
                    }
                    return@forEach
                }
                totalBytes += f.length()
                entries.add(f to isActive)
            }
        }

        val budget = globalBudgetBytes()
        if (totalBytes <= budget) return

        // Evict oldest inactive proxies first to respect device storage budget
        val evictCandidates = entries
            .filter { !it.second }
            .map { it.first }
            .sortedBy { it.lastModified() }
        for (f in evictCandidates) {
            if (totalBytes <= budget) break
            val len = f.length()
            val abs = f.absolutePath
            if (f.delete()) {
                totalBytes -= len
                proxyMap.entries.removeIf { it.value == abs }
            }
        }
    }

    fun ensureProxyQueued(projectPath: String, resolvedPath: String, hintW: Int = 0, hintH: Int = 0) {
        if (projectPath.isBlank() || resolvedPath.isBlank()) return
        if (resolvedPath.contains("${File.separator}proxies${File.separator}")) return
        if (resolvedPath in failedPaths) return
        val outFile = proxyFileFor(projectPath, resolvedPath)
        if (outFile.isFile && outFile.length() > 1024L) {
            proxyMap[resolvedPath] = outFile.absolutePath
            touchProxyQuietly(outFile)
            return
        }
        if (!inFlight.add(resolvedPath)) return
        noteUserActivity()
        worker.execute {
            try {
                val initialSettleMs = if (DeviceProfile.isConstrainedDevice) 1800L else 600L
                while (projectPath !in cancelledProjects) {
                    val waitMs = initialSettleMs - (SystemClock.uptimeMillis() - lastActivityMs)
                    if (waitMs <= 0L && !userInteracting && !EngineState.prioritizePlayback) break
                    synchronized(interactionLock) {
                        runCatching { interactionLock.wait(waitMs.coerceIn(80L, 250L)) }
                    }
                }
                if (projectPath in cancelledProjects) return@execute
                val srcFile = File(resolvedPath)
                if (!srcFile.isFile) return@execute
                val check = inspectVideoForProxy(resolvedPath, hintW, hintH) ?: return@execute
                if (!check.shouldProxy) return@execute

                val dir = outFile.parentFile ?: return@execute
                dir.mkdirs()
                val tmp = File(dir, "${outFile.name}.tmp")
                tmp.delete()
                val ok = transcodeProxy(
                    projectPath = projectPath,
                    srcPath = resolvedPath,
                    tmpOut = tmp,
                    outW = check.outW,
                    outH = check.outH,
                    normRot = check.normRot,
                )
                if (ok && projectPath !in cancelledProjects && tmp.isFile && tmp.length() > 1024L) {
                    outFile.delete()
                    if (tmp.renameTo(outFile)) {
                        proxyMap[resolvedPath] = outFile.absolutePath
                        pruneGlobalProxyCache(File(projectPath).parentFile, projectPath)
                    } else {
                        tmp.delete()
                    }
                } else {
                    tmp.delete()
                    if (!ok) failedPaths.add(resolvedPath)
                }
            } catch (_: Throwable) {
                failedPaths.add(resolvedPath)
            } finally {
                inFlight.remove(resolvedPath)
            }
        }
    }

    fun cancelProject(projectPath: String) {
        if (projectPath.isBlank()) return
        cancelledProjects.add(projectPath)
        val prefix = File(projectPath).absolutePath
        proxyMap.entries.removeIf { it.value.startsWith(prefix) }
    }

    private fun proxyFileFor(projectPath: String, resolvedPath: String): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(resolvedPath.toByteArray())
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return File(File(projectPath, "proxies"), "px-$hex.mp4")
    }

    private data class ProxyPlan(
        val shouldProxy: Boolean,
        val outW: Int,
        val outH: Int,
        val normRot: Int,
    )

    private fun inspectVideoForProxy(path: String, hintW: Int, hintH: Int): ProxyPlan? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            var fmt: MediaFormat? = null
            var trackIdx = -1
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    trackIdx = i
                    fmt = f
                    break
                }
            }
            if (trackIdx < 0 || fmt == null) return null
            extractor.selectTrack(trackIdx)

            var rot = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) fmt.getInteger(MediaFormat.KEY_ROTATION) else -1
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
            val codedW = if (fmt.containsKey(MediaFormat.KEY_WIDTH)) fmt.getInteger(MediaFormat.KEY_WIDTH) else hintW
            val codedH = if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) fmt.getInteger(MediaFormat.KEY_HEIGHT) else hintH
            if (codedW <= 0 || codedH <= 0) return null

            val dispW = if (normRot == 90 || normRot == 270) codedH else codedW
            val dispH = if (normRot == 90 || normRot == 270) codedW else codedH
            val minSide = min(dispW, dispH)
            val maxSide = max(dispW, dispH)

            var fps = if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrDefault(0f)
            } else 0f
            if (fps <= 0f) {
                var samples = 0
                var firstTs = -1L
                var lastTs = -1L
                while (samples < 24) {
                    val ts = extractor.sampleTime
                    if (ts < 0L) break
                    if (firstTs < 0L) firstTs = ts
                    lastTs = ts
                    samples++
                    if (!extractor.advance()) break
                }
                if (samples >= 6 && lastTs > firstTs) {
                    fps = ((samples - 1) * 1_000_000f) / (lastTs - firstTs).toFloat()
                }
            }

            // Trigger proxy for >=1080p clips or high-fps (>=45fps) clips
            val shouldProxy = minSide >= 900 || maxSide >= 1600 || fps >= 45f
            if (!shouldProxy) return ProxyPlan(false, dispW, dispH, normRot)

            val targetShort = if (DeviceProfile.isConstrainedDevice) 360 else 420
            val scale = min(1f, targetShort.toFloat() / minSide.coerceAtLeast(1))
            val outW = ((dispW * scale).roundToInt() / 8 * 8).coerceAtLeast(128)
            val outH = ((dispH * scale).roundToInt() / 8 * 8).coerceAtLeast(128)
            return ProxyPlan(true, outW, outH, normRot)
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun transcodeProxy(
        projectPath: String,
        srcPath: String,
        tmpOut: File,
        outW: Int,
        outH: Int,
        normRot: Int,
    ): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var muxTrack = -1
        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var encoderSurface: Surface? = null
        var decoderSurface: Surface? = null
        var surfaceTexture: SurfaceTexture? = null
        val syncThread = HandlerThread("CapCraft-ProxySync").apply { start() }
        val syncHandler = Handler(syncThread.looper)
        val frameSync = java.lang.Object()
        var frameReady = false

        try {
            extractor.setDataSource(srcPath)
            var videoTrack = -1
            var srcFmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    srcFmt = fmt
                    break
                }
            }
            if (videoTrack < 0 || srcFmt == null) return false
            extractor.selectTrack(videoTrack)

            val targetFps = DeviceProfile.proxyTargetFps
            val targetBitrate = DeviceProfile.proxyBitrate
            val encFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                runCatching { setInteger(MediaFormat.KEY_PRIORITY, 1) }
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoderSurface = createInputSurface()
                start()
            }

            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(eglDisplay, vers, 0, vers, 1)) return false
            val cfgAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numCfg = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, cfgAttribs, 0, configs, 0, 1, numCfg, 0) || configs[0] == null) return false
            val cfg = configs[0]!!
            eglContext = EGL14.eglCreateContext(eglDisplay, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) return false
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
            if (eglSurface == EGL14.EGL_NO_SURFACE) return false
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return false

            val program = buildOesCopyProgram()
            if (program == 0) return false
            val aPos = GLES20.glGetAttribLocation(program, "aPosition")
            val aTex = GLES20.glGetAttribLocation(program, "aTexCoord")
            val uTex = GLES20.glGetUniformLocation(program, "sTexture")

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            val oesTex = texIds[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            surfaceTexture = SurfaceTexture(oesTex).apply {
                setOnFrameAvailableListener({
                    synchronized(frameSync) {
                        frameReady = true
                        frameSync.notifyAll()
                    }
                }, syncHandler)
            }
            decoderSurface = Surface(surfaceTexture)

            if (srcFmt.containsKey(MediaFormat.KEY_ROTATION)) {
                srcFmt.setInteger(MediaFormat.KEY_ROTATION, 0)
            }
            runCatching { srcFmt.setInteger(MediaFormat.KEY_PRIORITY, 1) }
            val srcMime = srcFmt.getString(MediaFormat.KEY_MIME) ?: return false
            decoder = MediaCodec.createDecoderByType(srcMime).apply {
                configure(srcFmt, decoderSurface, null, 0)
                start()
            }

            muxer = MediaMuxer(tmpOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val stMatrix = FloatArray(16)
            val vertBuf: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var decInDone = false
            var decOutDone = false
            var encDone = false
            var signaledEos = false
            var lastEncodedPtsUs = -100_000L
            val minFrameIntervalUs = (1_000_000L / targetFps) - 2_000L
            val activityCooldownMs = if (DeviceProfile.isConstrainedDevice) 1400L else 500L

            while (!encDone && projectPath !in cancelledProjects) {
                while (projectPath !in cancelledProjects &&
                    (userInteracting || EngineState.prioritizePlayback || (SystemClock.uptimeMillis() - lastActivityMs) < activityCooldownMs)
                ) {
                    synchronized(interactionLock) {
                        runCatching { interactionLock.wait(150L) }
                    }
                }
                if (projectPath in cancelledProjects) break
                if (!decInDone) {
                    val inIdx = decoder.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        val sz = if (buf != null) extractor.readSampleData(buf, 0) else -1
                        if (sz < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            decInDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                if (!decOutDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000)
                    if (outIdx >= 0) {
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val ptsUs = decInfo.presentationTimeUs
                        val keepFrame = decInfo.size > 0 && (ptsUs - lastEncodedPtsUs >= minFrameIntervalUs || eos)
                        if (keepFrame) {
                            synchronized(frameSync) { frameReady = false }
                            decoder.releaseOutputBuffer(outIdx, true)
                            val got = awaitFrame(frameSync, { frameReady }, { frameReady = false })
                            if (got) {
                                surfaceTexture.updateTexImage()
                                surfaceTexture.getTransformMatrix(stMatrix)
                                val hasFoldedRot = abs(stMatrix[1]) > 0.5f || abs(stMatrix[4]) > 0.5f
                                val effRot = if (hasFoldedRot) 0 else normRot
                                fillVerts(vertBuf, effRot, stMatrix)

                                GLES20.glViewport(0, 0, outW, outH)
                                GLES20.glUseProgram(program)
                                vertBuf.position(0)
                                GLES20.glEnableVertexAttribArray(aPos)
                                GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 4 * 4, vertBuf)
                                vertBuf.position(2)
                                GLES20.glEnableVertexAttribArray(aTex)
                                GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 4 * 4, vertBuf)
                                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
                                GLES20.glUniform1i(uTex, 0)
                                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                                GLES20.glDisableVertexAttribArray(aPos)
                                GLES20.glDisableVertexAttribArray(aTex)

                                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsUs.coerceAtLeast(0L) * 1000L)
                                EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                                lastEncodedPtsUs = ptsUs
                                if (DeviceProfile.isConstrainedDevice) {
                                    runCatching { Thread.sleep(3L) }
                                }
                            }
                        } else {
                            decoder.releaseOutputBuffer(outIdx, false)
                        }
                        if (eos) decOutDone = true
                    }
                }

                if (decOutDone && !signaledEos) {
                    encoder.signalEndOfInputStream()
                    signaledEos = true
                }

                while (true) {
                    val encIdx = encoder.dequeueOutputBuffer(encInfo, if (signaledEos) 10_000 else 0)
                    when {
                        encIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        encIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                muxTrack = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        encIdx >= 0 -> {
                            val outBuf = encoder.getOutputBuffer(encIdx)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                encInfo.size = 0
                            }
                            if (encInfo.size > 0 && muxerStarted && outBuf != null) {
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                muxer.writeSampleData(muxTrack, outBuf, encInfo)
                            }
                            encoder.releaseOutputBuffer(encIdx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encDone = true
                                break
                            }
                        }
                    }
                }
            }
            return encDone && muxerStarted
        } catch (_: Throwable) {
            return false
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { decoderSurface?.release() }
            runCatching { surfaceTexture?.release() }
            runCatching { encoderSurface?.release() }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                runCatching { EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
                if (eglSurface != EGL14.EGL_NO_SURFACE) runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                if (eglContext != EGL14.EGL_NO_CONTEXT) runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                runCatching { EGL14.eglTerminate(eglDisplay) }
            }
            runCatching { syncThread.quitSafely() }
        }
    }

    private fun awaitFrame(sync: java.lang.Object, isReady: () -> Boolean, clear: () -> Unit): Boolean {
        synchronized(sync) {
            val deadline = System.nanoTime() + 80_000_000L
            while (!isReady()) {
                val remMs = (deadline - System.nanoTime()) / 1_000_000L
                if (remMs <= 0L) break
                runCatching { sync.wait(remMs) }
            }
            val got = isReady()
            clear()
            return got
        }
    }

    private fun fillVerts(buf: FloatBuffer, rotDeg: Int, stMatrix: FloatArray) {
        buf.clear()
        val corners = arrayOf(
            -1f to -1f,
            -1f to 1f,
            1f to -1f,
            1f to 1f,
        )
        val inVec = FloatArray(4)
        val outVec = FloatArray(4)
        for ((px, py) in corners) {
            val nx = (px + 1f) * 0.5f
            val ny = 1f - (py + 1f) * 0.5f
            val (rx, ry) = when (((rotDeg % 360) + 360) % 360) {
                90 -> ny to (1f - nx)
                180 -> (1f - nx) to (1f - ny)
                270 -> (1f - ny) to nx
                else -> nx to ny
            }
            inVec[0] = rx
            inVec[1] = 1f - ry
            inVec[2] = 0f
            inVec[3] = 1f
            Matrix.multiplyMV(outVec, 0, stMatrix, 0, inVec, 0)
            buf.put(px).put(py).put(outVec[0]).put(outVec[1])
        }
        buf.position(0)
    }

    private fun buildOesCopyProgram(): Int {
        val vs = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """.trimIndent()
        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """.trimIndent()
        fun compile(type: Int, src: String): Int {
            val sh = GLES20.glCreateShader(type)
            GLES20.glShaderSource(sh, src)
            GLES20.glCompileShader(sh)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) {
                GLES20.glDeleteShader(sh)
                return 0
            }
            return sh
        }
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        if (v == 0 || f == 0) return 0
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            GLES20.glDeleteProgram(p)
            return 0
        }
        return p
    }

    private const val EGL_RECORDABLE_ANDROID = 0x3142
}
