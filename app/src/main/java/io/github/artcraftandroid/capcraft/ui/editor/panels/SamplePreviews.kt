package io.github.artcraftandroid.capcraft.ui.editor.panels

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.artcraftandroid.capcraft.R
import io.github.artcraftandroid.capcraft.core.VisualEffects
import org.json.JSONObject

/**
 * Curated built-in sample scene bitmaps for instant, decoder-free effect, filter, transition,
 * animation, body effect, and blur thumbnails.
 */
internal object SamplePreviews {
    @Volatile private var rawA: Bitmap? = null
    @Volatile private var rawB: Bitmap? = null
    @Volatile private var imgA: ImageBitmap? = null
    @Volatile private var imgB: ImageBitmap? = null
    private val scaledA = HashMap<Int, Bitmap>()

    private fun decode(context: Context, resId: Int): Bitmap {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        return BitmapFactory.decodeResource(context.resources, resId, opts)
            ?: Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
    }

    fun sceneABitmap(context: Context): Bitmap {
        rawA?.let { if (!it.isRecycled) return it }
        return synchronized(this) {
            rawA?.takeIf { !it.isRecycled } ?: decode(context.applicationContext, R.drawable.img_sample_scene_a).also { rawA = it }
        }
    }

    fun sceneBBitmap(context: Context): Bitmap {
        rawB?.let { if (!it.isRecycled) return it }
        return synchronized(this) {
            rawB?.takeIf { !it.isRecycled } ?: decode(context.applicationContext, R.drawable.img_sample_scene_b).also { rawB = it }
        }
    }

    fun sceneAImage(context: Context): ImageBitmap {
        imgA?.let { return it }
        return synchronized(this) {
            imgA ?: sceneABitmap(context).asImageBitmap().also { imgA = it }
        }
    }

    fun sceneBImage(context: Context): ImageBitmap {
        imgB?.let { return it }
        return synchronized(this) {
            imgB ?: sceneBBitmap(context).asImageBitmap().also { imgB = it }
        }
    }

    fun sceneABase(context: Context, side: Int): Bitmap {
        val target = side.coerceIn(72, 240)
        synchronized(scaledA) {
            scaledA[target]?.takeIf { !it.isRecycled }?.let { return it }
        }
        val base = sceneABitmap(context)
        val scaled = if (base.width == target && base.height == target) {
            base
        } else {
            Bitmap.createScaledBitmap(base, target, target, true)
        }
        synchronized(scaledA) {
            scaledA[target] = scaled
        }
        return scaled
    }

    /** Applies package [id] to a fresh copy of the sample scene for permanent tile caching. */
    fun renderSampleEffect(context: Context, id: String, side: Int): Bitmap? {
        val input = runCatching {
            sceneABase(context, side).copy(Bitmap.Config.ARGB_8888, true)
        }.getOrNull() ?: return null
        val output = runCatching {
            VisualEffects.applySingleEffect(input, id, JSONObject(), tSec = 0.9, durSec = 2.0, fastMode = false)
        }.getOrNull() ?: return input
        if (output !== input && !input.isRecycled) input.recycle()
        return output
    }
}
