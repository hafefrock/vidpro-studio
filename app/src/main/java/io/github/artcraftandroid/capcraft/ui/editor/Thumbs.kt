package io.github.artcraftandroid.capcraft.ui.editor

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.artcraftandroid.capcraft.core.filmstrip
import io.github.artcraftandroid.capcraft.core.isPlaybackPrioritized
import io.github.artcraftandroid.capcraft.core.previewStripCacheBytes
import io.github.artcraftandroid.capcraft.core.still
import io.github.artcraftandroid.capcraft.core.waveform
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.toBitmap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object Thumbs {
    private class CachedThumb(val bitmap: Bitmap, val image: ImageBitmap)

    val version = mutableIntStateOf(0)
    private val scope = CoroutineScope(SupervisorJob() + Threads.thumbnails)
    private val strips by lazy {
        object : LruCache<String, CachedThumb>(previewStripCacheBytes()) {
            override fun sizeOf(key: String, value: CachedThumb) = value.bitmap.byteCount
        }
    }
    private val waves = LruCache<String, FloatArray>(256)
    private val pending = ConcurrentHashMap.newKeySet<String>()

    private suspend fun awaitDecoderIdle() {
        delay(180)
        var spins = 0
        while (isPlaybackPrioritized() && spins < 50) {
            delay(120)
            spins++
        }
    }

    private fun stripEntry(path: String, fromUs: Long, toUs: Long, count: Int, height: Int): CachedThumb? {
        val key = "s|$path|$fromUs|$toUs|$count|$height"
        strips.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                awaitDecoderIdle()
                runCatching { filmstrip(path, fromUs, toUs, count.toUInt(), height.toUInt()).toBitmap() }
                    .getOrNull()?.let { strips.put(key, CachedThumb(it, it.asImageBitmap())) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }

    private fun stillEntry(path: String, atUs: Long, width: Int): CachedThumb? {
        val key = "p|$path|$atUs|$width"
        strips.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                awaitDecoderIdle()
                runCatching { still(path, atUs, width.toUInt()).toBitmap() }
                    .getOrNull()?.let { strips.put(key, CachedThumb(it, it.asImageBitmap())) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }

    fun strip(path: String, fromUs: Long, toUs: Long, count: Int, height: Int): Bitmap? =
        stripEntry(path, fromUs, toUs, count, height)?.bitmap

    fun stripImage(path: String, fromUs: Long, toUs: Long, count: Int, height: Int): ImageBitmap? =
        stripEntry(path, fromUs, toUs, count, height)?.image

    fun still(path: String, atUs: Long, width: Int): Bitmap? =
        stillEntry(path, atUs, width)?.bitmap

    fun stillImage(path: String, atUs: Long, width: Int): ImageBitmap? =
        stillEntry(path, atUs, width)?.image

    fun wave(path: String, project: String, fromUs: Long, toUs: Long, buckets: Int): FloatArray? {
        val key = "w|$path|$fromUs|$toUs|$buckets"
        waves.get(key)?.let { return it }
        if (pending.add(key)) {
            scope.launch {
                awaitDecoderIdle()
                runCatching { waveform(path, project, fromUs, toUs, buckets.toUInt()).toFloatArray() }
                    .getOrNull()?.let { waves.put(key, it) }
                pending.remove(key)
                version.intValue++
            }
        }
        return null
    }
}
