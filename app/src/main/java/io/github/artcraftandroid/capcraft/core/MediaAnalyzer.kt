package io.github.artcraftandroid.capcraft.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.LruCache
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class ProbedMedia(
    val kind: String,
    val durationUs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
)

internal object MediaAnalyzer {
    private val frameCache by lazy {
        object : LruCache<String, Bitmap>(DeviceProfile.frameCacheBytes) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
        }
    }

    private val waveCache = LruCache<String, FloatArray>(128)

    private class MmrEntry(val mmr: MediaMetadataRetriever)
    private val mmrPool by lazy {
        object : LruCache<String, MmrEntry>(DeviceProfile.mmrPoolSize) {
            override fun entryRemoved(evicted: Boolean, key: String, oldValue: MmrEntry, newValue: MmrEntry?) {
                synchronized(oldValue) { runCatching { oldValue.mmr.release() } }
            }
        }
    }

    private val streamDecoderPool by lazy {
        object : LruCache<String, StreamingVideoDecoder>(if (DeviceProfile.isConstrainedDevice) 1 else 2) {
            override fun entryRemoved(evicted: Boolean, key: String, oldValue: StreamingVideoDecoder, newValue: StreamingVideoDecoder?) {
                oldValue.release()
            }
        }
    }

    fun trimMemory() {
        frameCache.evictAll()
        synchronized(streamDecoderPool) { streamDecoderPool.evictAll() }
        synchronized(mmrPool) { mmrPool.evictAll() }
    }

    fun probe(path: String): ProbedMedia {
        val file = File(path)
        if (!file.exists()) throw MobileException("Media file not found: ${file.name}")

        // Check image first using BitmapFactory bounds
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        if (opts.outWidth > 0 && opts.outHeight > 0 && opts.outMimeType?.startsWith("image/") == true) {
            val (w, h) = applyExifDimensions(path, opts.outWidth, opts.outHeight)
            return ProbedMedia(
                kind = "image",
                durationUs = 3_000_000L,
                width = w.coerceAtLeast(2),
                height = h.coerceAtLeast(2),
                hasAudio = false,
            )
        }

        // Video or Audio via MediaExtractor + MediaMetadataRetriever
        var hasVideo = false
        var hasAudio = false
        var width = 0
        var height = 0
        var durationUs = 0L
        var rotation = 0

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    hasVideo = true
                    width = fmt.getIntegerOrDefault(MediaFormat.KEY_WIDTH, width)
                    height = fmt.getIntegerOrDefault(MediaFormat.KEY_HEIGHT, height)
                    durationUs = max(durationUs, fmt.getLongOrDefault(MediaFormat.KEY_DURATION, 0L))
                    if (fmt.containsKey(MediaFormat.KEY_ROTATION)) {
                        rotation = fmt.getInteger(MediaFormat.KEY_ROTATION)
                    }
                } else if (mime.startsWith("audio/")) {
                    hasAudio = true
                    durationUs = max(durationUs, fmt.getLongOrDefault(MediaFormat.KEY_DURATION, 0L))
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { extractor.release() }
        }

        if (!hasVideo || width <= 0 || height <= 0 || durationUs <= 0L) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(path)
                if (durationUs <= 0L) {
                    durationUs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.times(1000L) ?: 0L
                }
                if (hasVideo || mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") {
                    hasVideo = true
                    if (width <= 0) width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
                    if (height <= 0) height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
                    if (rotation == 0) rotation = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                }
                if (!hasAudio && mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") {
                    hasAudio = true
                }
            } catch (_: Exception) {
            } finally {
                runCatching { mmr.release() }
            }
        }

        if (hasVideo) {
            val (rw, rh) = if (rotation == 90 || rotation == 270) height to width else width to height
            return ProbedMedia(
                kind = "video",
                durationUs = durationUs.coerceAtLeast(100_000L),
                width = rw.coerceAtLeast(2),
                height = rh.coerceAtLeast(2),
                hasAudio = hasAudio,
            )
        }
        if (hasAudio) {
            return ProbedMedia(
                kind = "audio",
                durationUs = durationUs.coerceAtLeast(100_000L),
                width = 0,
                height = 0,
                hasAudio = true,
            )
        }
        throw MobileException("Could not read media format from ${file.name}")
    }

    private fun applyExifDimensions(path: String, w: Int, h: Int): Pair<Int, Int> {
        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE -> h to w
            else -> w to h
        }
    }

    fun decodeSourceBitmap(
        path: String,
        atUs: Long,
        targetMaxSide: Int,
        exactSync: Boolean = false,
        sequentialPlay: Boolean = false,
    ): Bitmap? {
        val file = File(path)
        if (!file.isFile) return null
        val bucketUs = (atUs / 33_333L) * 33_333L
        val key = "$path|$bucketUs|$targetMaxSide|$exactSync"
        frameCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
        }

        // Try image first
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val decoded: Bitmap? = if (opts.outWidth > 0 && opts.outHeight > 0 && opts.outMimeType?.startsWith("image/") == true) {
            decodeSampledImage(path, opts.outWidth, opts.outHeight, targetMaxSide)
        } else {
            decodeVideoFrame(path, atUs, targetMaxSide, exactSync, sequentialPlay)
        }

        if (decoded != null) {
            frameCache.put(key, decoded)
        }
        return decoded
    }

    fun decodeFilmstripBitmap(path: String, atUs: Long, targetMaxSide: Int): Bitmap? {
        val effectivePath = VideoProxyManager.resolveKnownProxy(path)
        val file = File(effectivePath)
        if (!file.isFile) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(effectivePath, opts)
        return if (opts.outWidth > 0 && opts.outHeight > 0 && opts.outMimeType?.startsWith("image/") == true) {
            decodeSampledImage(effectivePath, opts.outWidth, opts.outHeight, targetMaxSide)
        } else {
            decodeVideoFrame(effectivePath, atUs, targetMaxSide, exactSync = false, sequentialPlay = false)
        }
    }

    private fun decodeSampledImage(path: String, srcW: Int, srcH: Int, targetMaxSide: Int): Bitmap? {
        var sample = 1
        val maxDim = max(srcW, srcH)
        while (maxDim / (sample * 2) >= targetMaxSide.coerceAtLeast(64)) {
            sample *= 2
        }
        val decOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(path, decOpts) ?: return null
        val oriented = rotateByExif(path, raw)
        val scale = min(1f, targetMaxSide.toFloat() / max(oriented.width, oriented.height).coerceAtLeast(1))
        if (scale < 0.99f) {
            val w = (oriented.width * scale).roundToInt().coerceAtLeast(2)
            val h = (oriented.height * scale).roundToInt().coerceAtLeast(2)
            val scaled = Bitmap.createScaledBitmap(oriented, w, h, true)
            if (scaled != oriented) oriented.recycle()
            return scaled
        }
        return oriented
    }

    private fun rotateByExif(path: String, bmp: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f); m.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f); m.preScale(-1f, 1f)
            }
            else -> return bmp
        }
        val transformed = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (transformed != bmp) bmp.recycle()
        return transformed
    }

    private fun decodeVideoFrame(
        path: String,
        atUs: Long,
        targetMaxSide: Int,
        exactSync: Boolean,
        sequentialPlay: Boolean,
    ): Bitmap? {
        if (sequentialPlay) {
            val decoder = synchronized(streamDecoderPool) {
                streamDecoderPool.get(path) ?: StreamingVideoDecoder.open(path)?.also { streamDecoderPool.put(path, it) }
            }
            if (decoder != null && decoder.isSupported) {
                val streamed = decoder.decodeAt(atUs.coerceAtLeast(0L), targetMaxSide)
                if (streamed != null) return streamed
            }
        }
        val entry = synchronized(mmrPool) {
            mmrPool.get(path) ?: runCatching {
                val m = MediaMetadataRetriever().apply { setDataSource(path) }
                MmrEntry(m).also { mmrPool.put(path, it) }
            }.getOrNull()
        } ?: return null

        return synchronized(entry) {
            try {
                val option = if (exactSync) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                val raw = if (targetMaxSide in 1..1079) {
                    entry.mmr.getScaledFrameAtTime(atUs.coerceAtLeast(0L), option, targetMaxSide, targetMaxSide)
                        ?: entry.mmr.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetMaxSide, targetMaxSide)
                } else {
                    entry.mmr.getFrameAtTime(atUs.coerceAtLeast(0L), option)
                        ?: entry.mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } ?: return@synchronized null

                val rgba = if (raw.config == Bitmap.Config.ARGB_8888) raw else raw.copy(Bitmap.Config.ARGB_8888, false).also { raw.recycle() }
                val maxDim = max(rgba.width, rgba.height).coerceAtLeast(1)
                if (maxDim > targetMaxSide && targetMaxSide > 0) {
                    val scale = targetMaxSide.toFloat() / maxDim
                    val w = (rgba.width * scale).roundToInt().coerceAtLeast(2)
                    val h = (rgba.height * scale).roundToInt().coerceAtLeast(2)
                    val scaled = Bitmap.createScaledBitmap(rgba, w, h, true)
                    if (scaled != rgba) rgba.recycle()
                    scaled
                } else {
                    rgba
                }
            } catch (_: Exception) {
                synchronized(mmrPool) { mmrPool.remove(path) }
                null
            }
        }
    }

    private class StreamingVideoDecoder private constructor(
        private val extractor: MediaExtractor,
        private val codec: MediaCodec,
        private val rotation: Int,
    ) {
        @Volatile
        var isSupported: Boolean = true
            private set

        private var lastPtsUs: Long = Long.MIN_VALUE
        private var lastTargetMaxSide: Int = 0
        private var lastBitmap: Bitmap? = null
        private var inputDone: Boolean = false
        private var eosReached: Boolean = false
        private var pixelScratch: IntArray = IntArray(0)
        private var yBytes: ByteArray = ByteArray(0)
        private var uBytes: ByteArray = ByteArray(0)
        private var vBytes: ByteArray = ByteArray(0)
        private val info = MediaCodec.BufferInfo()

        @Synchronized
        fun decodeAt(atUs: Long, targetMaxSide: Int): Bitmap? {
            if (!isSupported) return null
            val cached = lastBitmap
            if (cached != null && !cached.isRecycled && lastTargetMaxSide == targetMaxSide && abs(atUs - lastPtsUs) <= 18_000L) {
                return cached
            }
            val needSeek = lastPtsUs == Long.MIN_VALUE || atUs < lastPtsUs - 18_000L || (atUs - lastPtsUs) > 1_200_000L
            try {
                if (needSeek) {
                    codec.flush()
                    extractor.seekTo(atUs.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    inputDone = false
                    eosReached = false
                    lastPtsUs = Long.MIN_VALUE
                }
                var spins = 0
                while (!eosReached && spins < 480) {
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
                        val wantFrame = info.size > 0 && (pts >= atUs - 18_000L || isEos)
                        if (!wantFrame) {
                            codec.releaseOutputBuffer(outIdx, false)
                            if (isEos) break
                            continue
                        }
                        val img = runCatching { codec.getOutputImage(outIdx) }.getOrNull()
                        if (img == null || img.format != ImageFormat.YUV_420_888) {
                            img?.close()
                            codec.releaseOutputBuffer(outIdx, false)
                            isSupported = false
                            return null
                        }
                        val bmp = yuv420ImageToScaledBitmap(img, rotation, targetMaxSide)
                        img.close()
                        codec.releaseOutputBuffer(outIdx, false)
                        lastPtsUs = pts
                        lastTargetMaxSide = targetMaxSide
                        lastBitmap = bmp
                        return bmp
                    }
                }
            } catch (_: Exception) {
                isSupported = false
            }
            return lastBitmap?.takeIf { !it.isRecycled && lastTargetMaxSide == targetMaxSide }
        }

        private fun yuv420ImageToScaledBitmap(image: Image, rot: Int, targetMaxSide: Int): Bitmap {
            val rawW = image.width.coerceAtLeast(2)
            val rawH = image.height.coerceAtLeast(2)
            val dispW = if (rot == 90 || rot == 270) rawH else rawW
            val dispH = if (rot == 90 || rot == 270) rawW else rawH
            val maxDim = max(dispW, dispH).coerceAtLeast(1)
            val scale = if (targetMaxSide > 0 && maxDim > targetMaxSide) targetMaxSide.toFloat() / maxDim else 1f
            val outW = (dispW * scale).roundToInt().coerceAtLeast(2)
            val outH = (dispH * scale).roundToInt().coerceAtLeast(2)

            val needed = outW * outH
            if (pixelScratch.size < needed) pixelScratch = IntArray(needed)

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val yDup = yPlane.buffer.duplicate()
            val uDup = uPlane.buffer.duplicate()
            val vDup = vPlane.buffer.duplicate()
            val yLen = yDup.remaining()
            val uLen = uDup.remaining()
            val vLen = vDup.remaining()
            if (yBytes.size < yLen) yBytes = ByteArray(yLen)
            if (uBytes.size < uLen) uBytes = ByteArray(uLen)
            if (vBytes.size < vLen) vBytes = ByteArray(vLen)
            yDup.get(yBytes, 0, yLen)
            uDup.get(uBytes, 0, uLen)
            vDup.get(vBytes, 0, vLen)

            val yRowStride = yPlane.rowStride
            val yPixelStride = yPlane.pixelStride
            val uRowStride = uPlane.rowStride
            val uPixelStride = uPlane.pixelStride
            val vRowStride = vPlane.rowStride
            val vPixelStride = vPlane.pixelStride

            val colMap = IntArray(outW)
            val rowMap = IntArray(outH)
            when (rot) {
                90 -> {
                    for (dx in 0 until outW) colMap[dx] = ((1f - (dx + 0.5f) / outW) * rawH).toInt().coerceIn(0, rawH - 1)
                    for (dy in 0 until outH) rowMap[dy] = (((dy + 0.5f) / outH) * rawW).toInt().coerceIn(0, rawW - 1)
                }
                180 -> {
                    for (dx in 0 until outW) colMap[dx] = ((1f - (dx + 0.5f) / outW) * rawW).toInt().coerceIn(0, rawW - 1)
                    for (dy in 0 until outH) rowMap[dy] = ((1f - (dy + 0.5f) / outH) * rawH).toInt().coerceIn(0, rawH - 1)
                }
                270 -> {
                    for (dx in 0 until outW) colMap[dx] = (((dx + 0.5f) / outW) * rawH).toInt().coerceIn(0, rawH - 1)
                    for (dy in 0 until outH) rowMap[dy] = ((1f - (dy + 0.5f) / outH) * rawW).toInt().coerceIn(0, rawW - 1)
                }
                else -> {
                    for (dx in 0 until outW) colMap[dx] = (((dx + 0.5f) / outW) * rawW).toInt().coerceIn(0, rawW - 1)
                    for (dy in 0 until outH) rowMap[dy] = (((dy + 0.5f) / outH) * rawH).toInt().coerceIn(0, rawH - 1)
                }
            }

            val yMaxIdx = yLen - 1
            val uMaxIdx = uLen - 1
            val vMaxIdx = vLen - 1
            val yb = yBytes
            val ub = uBytes
            val vb = vBytes
            val out = pixelScratch
            var idx = 0

            if (rot == 90 || rot == 270) {
                for (dy in 0 until outH) {
                    val sx = rowMap[dy]
                    val uvX = sx shr 1
                    val yColOff = sx * yPixelStride
                    val uColOff = uvX * uPixelStride
                    val vColOff = uvX * vPixelStride
                    for (dx in 0 until outW) {
                        val sy = colMap[dx]
                        val uvY = sy shr 1
                        val yIdx = min(yMaxIdx, sy * yRowStride + yColOff)
                        val uIdx = min(uMaxIdx, uvY * uRowStride + uColOff)
                        val vIdx = min(vMaxIdx, uvY * vRowStride + vColOff)
                        val yVal = (yb[yIdx].toInt() and 0xFF) - 16
                        val uVal = (ub[uIdx].toInt() and 0xFF) - 128
                        val vVal = (vb[vIdx].toInt() and 0xFF) - 128
                        val y1192 = if (yVal < 0) 0 else 1192 * yVal
                        val r = ((y1192 + 1634 * vVal) shr 10).coerceIn(0, 255)
                        val g = ((y1192 - 833 * vVal - 400 * uVal) shr 10).coerceIn(0, 255)
                        val b = ((y1192 + 2066 * uVal) shr 10).coerceIn(0, 255)
                        out[idx++] = -0x1000000 or (r shl 16) or (g shl 8) or b
                    }
                }
            } else {
                for (dy in 0 until outH) {
                    val sy = rowMap[dy]
                    val uvY = sy shr 1
                    val yRowOff = sy * yRowStride
                    val uRowOff = uvY * uRowStride
                    val vRowOff = uvY * vRowStride
                    for (dx in 0 until outW) {
                        val sx = colMap[dx]
                        val uvX = sx shr 1
                        val yIdx = min(yMaxIdx, yRowOff + sx * yPixelStride)
                        val uIdx = min(uMaxIdx, uRowOff + uvX * uPixelStride)
                        val vIdx = min(vMaxIdx, vRowOff + uvX * vPixelStride)
                        val yVal = (yb[yIdx].toInt() and 0xFF) - 16
                        val uVal = (ub[uIdx].toInt() and 0xFF) - 128
                        val vVal = (vb[vIdx].toInt() and 0xFF) - 128
                        val y1192 = if (yVal < 0) 0 else 1192 * yVal
                        val r = ((y1192 + 1634 * vVal) shr 10).coerceIn(0, 255)
                        val g = ((y1192 - 833 * vVal - 400 * uVal) shr 10).coerceIn(0, 255)
                        val b = ((y1192 + 2066 * uVal) shr 10).coerceIn(0, 255)
                        out[idx++] = -0x1000000 or (r shl 16) or (g shl 8) or b
                    }
                }
            }
            return Bitmap.createBitmap(out, 0, outW, outW, outH, Bitmap.Config.ARGB_8888)
        }

        @Synchronized
        fun release() {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
            lastBitmap = null
        }

        companion object {
            fun open(path: String): StreamingVideoDecoder? {
                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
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
                    var rot = format.getIntegerOrDefault(MediaFormat.KEY_ROTATION, -1)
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
                    val mime = format.getString(MediaFormat.KEY_MIME)!!
                    codec = MediaCodec.createDecoderByType(mime).apply {
                        configure(format, null, null, 0)
                        start()
                    }
                    StreamingVideoDecoder(extractor, codec, ((rot % 360) + 360) % 360)
                } catch (_: Exception) {
                    runCatching { codec?.release() }
                    runCatching { extractor.release() }
                    null
                }
            }
        }
    }

    fun bitmapToPicture(bmp: Bitmap): Picture {
        val rgbaBmp = if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
        val buf = ByteBuffer.allocateDirect(rgbaBmp.width * rgbaBmp.height * 4)
        rgbaBmp.copyPixelsToBuffer(buf)
        val arr = ByteArray(buf.capacity())
        buf.rewind()
        buf.get(arr)
        if (rgbaBmp !== bmp) rgbaBmp.recycle()
        return Picture(bmp.width.toUInt(), bmp.height.toUInt(), arr)
    }

    /**
     * Decodes mono PCM floats for an audio/video file at ~16 kHz (or native rate downsampled)
     * inside [fromUs, toUs]. Used for waveform peaks, beat detection, and audio mixing.
     */
    fun decodeAudioMono(
        path: String,
        fromUs: Long = 0L,
        toUs: Long = Long.MAX_VALUE,
        targetSampleRate: Int = 16_000,
    ): Pair<FloatArray, Int> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = fmt
                    break
                }
            }
            if (audioTrack < 0 || format == null) return FloatArray(0) to targetSampleRate
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            extractor.selectTrack(audioTrack)
            if (fromUs > 0L) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
            var channels = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceAtLeast(1)
            var collected = FloatArray(16384)
            var collectedSize = 0
            var accum = 0.0
            var accumCount = 0
            var downsampleRatio = max(1, sampleRate / targetSampleRate)

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                            if (pts > toUs + 200_000L) {
                                inputDone = true
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    sampleRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                    channels = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels).coerceAtLeast(1)
                    downsampleRatio = max(1, sampleRate / targetSampleRate)
                } else if (outIdx >= 0) {
                    if (info.size > 0 && info.presentationTimeUs >= fromUs - 50_000L && info.presentationTimeUs <= toUs) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shorts = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val frameCount = shorts.remaining() / channels
                            for (f in 0 until frameCount) {
                                var sum = 0f
                                for (c in 0 until channels) {
                                    sum += shorts.get() / 32768f
                                }
                                val mono = sum / channels
                                accum += mono * mono
                                accumCount++
                                if (accumCount >= downsampleRatio) {
                                    val rms = sqrt(accum / accumCount).toFloat()
                                    if (collectedSize == collected.size) {
                                        collected = collected.copyOf(collected.size * 2)
                                    }
                                    collected[collectedSize++] = rms
                                    accum = 0.0
                                    accumCount = 0
                                }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || info.presentationTimeUs > toUs) {
                        outputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                    // Wait one more cycle, break if stuck
                    val retry = codec.dequeueOutputBuffer(info, 20_000)
                    if (retry < 0) break
                }
            }
            val effectiveRate = (sampleRate.toFloat() / downsampleRatio).roundToInt().coerceAtLeast(1)
            return collected.copyOf(collectedSize) to effectiveRate
        } catch (_: Exception) {
            return FloatArray(0) to targetSampleRate
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Decodes stereo interleaved 16-bit PCM at 44100 Hz for the given file slice.
     */
    fun decodeStereo44k(path: String, fromUs: Long, toUs: Long): ShortArray {
        val targetRate = 44_100
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = fmt
                    break
                }
            }
            if (audioTrack < 0 || format == null) return ShortArray(0)
            extractor.selectTrack(audioTrack)
            if (fromUs > 0L) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, targetRate)
            var channels = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceAtLeast(1)
            var srcSamples = ShortArray(65536)
            var srcSampleLen = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sz = extractor.readSampleData(inBuf, 0)
                        if (sz < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sz, pts, 0)
                            extractor.advance()
                            if (pts > toUs + 150_000L) inputDone = true
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    sampleRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                    channels = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels).coerceAtLeast(1)
                } else if (outIdx >= 0) {
                    if (info.size > 0 && info.presentationTimeUs <= toUs) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shorts = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val frames = shorts.remaining() / channels
                            val frameDurUs = (frames * 1_000_000L) / max(1, sampleRate)
                            val bufEndUs = info.presentationTimeUs + frameDurUs
                            if (bufEndUs > fromUs) {
                                val skipFrames = if (info.presentationTimeUs < fromUs) {
                                    (((fromUs - info.presentationTimeUs) * sampleRate) / 1_000_000L).toInt().coerceIn(0, frames)
                                } else 0
                                val keepFrames = frames - skipFrames
                                if (keepFrames > 0) {
                                    if (skipFrames > 0) {
                                        shorts.position(shorts.position() + skipFrames * channels)
                                    }
                                    val needed = srcSampleLen + keepFrames * 2
                                    if (needed > srcSamples.size) {
                                        srcSamples = srcSamples.copyOf(max(needed, srcSamples.size * 2))
                                    }
                                    for (f in 0 until keepFrames) {
                                        val l = shorts.get()
                                        val r = if (channels >= 2) {
                                            val rv = shorts.get()
                                            for (c in 2 until channels) shorts.get()
                                            rv
                                        } else l
                                        srcSamples[srcSampleLen++] = l
                                        srcSamples[srcSampleLen++] = r
                                    }
                                }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || info.presentationTimeUs > toUs) {
                        outputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                    break
                }
            }
            if (sampleRate == targetRate || srcSampleLen == 0) {
                return srcSamples.copyOf(srcSampleLen)
            }
            val srcFrames = srcSampleLen / 2
            val dstFrames = ((srcFrames.toDouble() * targetRate) / sampleRate).roundToInt().coerceAtLeast(1)
            val resampled = ShortArray(dstFrames * 2)
            for (i in 0 until dstFrames) {
                val srcPos = (i.toDouble() * (srcFrames - 1)) / max(1, dstFrames - 1)
                val i0 = srcPos.toInt().coerceIn(0, srcFrames - 1)
                val i1 = min(i0 + 1, srcFrames - 1)
                val frac = srcPos - i0
                val l = srcSamples[i0 * 2] * (1.0 - frac) + srcSamples[i1 * 2] * frac
                val r = srcSamples[i0 * 2 + 1] * (1.0 - frac) + srcSamples[i1 * 2 + 1] * frac
                resampled[i * 2] = l.roundToInt().coerceIn(-32768, 32767).toShort()
                resampled[i * 2 + 1] = r.roundToInt().coerceIn(-32768, 32767).toShort()
            }
            return resampled
        } catch (_: Exception) {
            return ShortArray(0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    fun waveformBuckets(path: String, fromUs: Long, toUs: Long, buckets: Int): List<Float> {
        val count = buckets.coerceIn(1, 4096)
        val cacheKey = "$path|$fromUs|$toUs|$count"
        waveCache.get(cacheKey)?.let { return it.toList() }

        val (envelope, _) = decodeAudioMono(path, fromUs, toUs, targetSampleRate = 200)
        if (envelope.isEmpty()) {
            return List(count) { 0f }
        }
        val out = FloatArray(count)
        var peakMax = 0.01f
        for (b in 0 until count) {
            val a = (b.toLong() * envelope.size / count).toInt().coerceIn(0, envelope.size - 1)
            val z = (((b + 1).toLong() * envelope.size) / count).toInt().coerceIn(a + 1, envelope.size)
            var m = 0f
            for (k in a until z) if (envelope[k] > m) m = envelope[k]
            out[b] = m
            if (m > peakMax) peakMax = m
        }
        for (b in 0 until count) {
            out[b] = (out[b] / peakMax).coerceIn(0f, 1f)
        }
        waveCache.put(cacheKey, out)
        return out.toList()
    }

    fun detectBeats(path: String, fromUs: Long, toUs: Long, dense: Boolean): List<Long> {
        val (rms, rate) = decodeAudioMono(path, fromUs, toUs, targetSampleRate = 100)
        if (rms.size < 8) return emptyList()
        // Compute onset flux: positive energy derivative
        val flux = FloatArray(rms.size)
        for (i in 1 until rms.size) {
            flux[i] = max(0f, rms[i] - rms[i - 1])
        }
        val window = max(6, rate / 2)
        val minSpacingFrames = if (dense) max(1, (rate * 0.22).toInt()) else max(1, (rate * 0.42).toInt())
        val sensitivity = if (dense) 1.35f else 1.85f
        val beats = ArrayList<Long>()
        var lastBeat = -minSpacingFrames
        for (i in 1 until flux.size - 1) {
            val w0 = max(0, i - window)
            val w1 = min(flux.size, i + window)
            var avg = 0f
            for (k in w0 until w1) avg += flux[k]
            avg /= (w1 - w0).coerceAtLeast(1)
            if (flux[i] > avg * sensitivity &&
                flux[i] > 0.02f &&
                flux[i] >= flux[i - 1] &&
                flux[i] >= flux[i + 1] &&
                (i - lastBeat) >= minSpacingFrames
            ) {
                lastBeat = i
                val timeUs = fromUs + (i.toLong() * 1_000_000L / rate)
                beats.add(timeUs)
            }
        }
        return beats
    }
}

private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int =
    if (containsKey(key)) getInteger(key) else default

private fun MediaFormat.getLongOrDefault(key: String, default: Long): Long =
    if (containsKey(key)) getLong(key) else default

fun still(path: String, atUs: Long, shortSide: UInt): Picture {
    val bmp = MediaAnalyzer.decodeFilmstripBitmap(path, atUs, shortSide.toInt().coerceAtLeast(64) * 2)
        ?: Bitmap.createBitmap(max(2, shortSide.toInt()), max(2, shortSide.toInt()), Bitmap.Config.ARGB_8888)
    val pic = MediaAnalyzer.bitmapToPicture(bmp)
    bmp.recycle()
    return pic
}

fun filmstrip(path: String, fromUs: Long, toUs: Long, count: UInt, height: UInt): Picture {
    val n = count.toInt().coerceIn(1, 32)
    val h = height.toInt().coerceIn(16, 256)
    val span = max(0L, toUs - fromUs)
    val frames = ArrayList<Bitmap>(n)
    var tileW = h
    for (i in 0 until n) {
        var waited = 0
        while (EngineState.prioritizePlayback && waited < 30) {
            runCatching { Thread.sleep(80L) }
            waited++
        }
        val at = if (n == 1) fromUs else fromUs + (span * i) / (n - 1)
        val raw = MediaAnalyzer.decodeFilmstripBitmap(path, at, h * 2)
        if (raw != null) {
            val w = (raw.width.toFloat() / raw.height.coerceAtLeast(1) * h).roundToInt().coerceAtLeast(8)
            tileW = w
            val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
            if (scaled !== raw) raw.recycle()
            frames.add(scaled)
        }
    }
    if (frames.isEmpty()) {
        val fallback = Bitmap.createBitmap(max(2, n * h), h, Bitmap.Config.ARGB_8888)
        val pic = MediaAnalyzer.bitmapToPicture(fallback)
        fallback.recycle()
        return pic
    }
    val strip = Bitmap.createBitmap(max(2, tileW * n), h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(strip)
    for (i in 0 until n) {
        val f = frames[min(i, frames.lastIndex)]
        canvas.drawBitmap(f, (i * tileW).toFloat(), 0f, null)
    }
    frames.forEach { it.recycle() }
    val pic = MediaAnalyzer.bitmapToPicture(strip)
    strip.recycle()
    return pic
}

fun waveform(path: String, project: String, fromUs: Long, toUs: Long, buckets: UInt): List<Float> =
    MediaAnalyzer.waveformBuckets(path, fromUs, toUs, buckets.toInt())

fun detectBeats(path: String, project: String, fromUs: Long, toUs: Long, dense: Boolean): List<Long> =
    MediaAnalyzer.detectBeats(path, fromUs, toUs, dense)

// Cancellation flags for asynchronous background jobs
internal object JobCancels {
    @Volatile var speech = false
    @Volatile var stabilize = false
    @Volatile var tracking = false
    @Volatile var isolateVoice = false
    @Volatile var motionBlur = false
    @Volatile var smoothSlowMotion = false
    @Volatile var deflicker = false
    @Volatile var enhance = false
}

fun cancelSpeech() { JobCancels.speech = true }
fun cancelStabilize() { JobCancels.stabilize = true }
fun cancelTracking() { JobCancels.tracking = true }
fun cancelIsolateVoice() { JobCancels.isolateVoice = true }
fun cancelMotionBlur() { JobCancels.motionBlur = true }
fun cancelSmoothSlowMotion() { JobCancels.smoothSlowMotion = true }
fun cancelDeflicker() { JobCancels.deflicker = true }
fun cancelEnhance() { JobCancels.enhance = true }
