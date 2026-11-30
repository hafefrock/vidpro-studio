package io.github.artcraftandroid.capcraft.ai

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Procedural 16-bit mono PCM WAV sound-effect synthesizer for Storyboard cut transitions & beats.
 */
object StoryboardSfxGenerator {
    const val SAMPLE_RATE = 22_050

    val SUPPORTED_SFX = listOf("whoosh", "pop", "thunder", "sparkle", "none")

    val TRANSITION_ALIASES = mapOf(
        "dissolve" to "concat.dissolve",
        "zoom" to "concat.zoom-transition",
        "fade_white" to "capcraft.fade-white",
        "fade" to "capcraft.fade-white",
        "fade_black" to "capcraft.fade-black",
        "slide" to "concat.slide",
        "blur" to "concat.blur-dissolve",
        "push" to "concat.push",
        "none" to "",
    )

    fun normalizeSfxId(raw: String): String {
        val clean = raw.trim().lowercase()
        return when {
            clean in SUPPORTED_SFX -> clean
            clean.contains("whoosh") || clean.contains("swoosh") || clean.contains("swipe") -> "whoosh"
            clean.contains("pop") || clean.contains("bloop") -> "pop"
            clean.contains("thunder") || clean.contains("petir") || clean.contains("boom") -> "thunder"
            clean.contains("sparkle") || clean.contains("magic") || clean.contains("chime") -> "sparkle"
            else -> "none"
        }
    }

    fun mapTransitionId(raw: String): String {
        val clean = raw.trim().lowercase()
        if (clean.isEmpty() || clean == "none") return ""
        TRANSITION_ALIASES[clean]?.let { return it }
        if (clean.startsWith("concat.") || clean.startsWith("capcraft.")) return clean
        return when {
            "zoom" in clean -> "concat.zoom-transition"
            "blur" in clean -> "concat.blur-dissolve"
            "white" in clean || "flash" in clean -> "capcraft.fade-white"
            "black" in clean || "dark" in clean -> "capcraft.fade-black"
            "slide" in clean -> "concat.slide"
            "push" in clean -> "concat.push"
            "dissolve" in clean || "fade" in clean -> "concat.dissolve"
            else -> ""
        }
    }

    /**
     * Synthesizes a mono 16-bit WAV file for [sfxId] and returns its duration in microseconds.
     */
    fun synthesizeSfxWav(sfxId: String, outFile: File): Long {
        val id = normalizeSfxId(sfxId)
        val pcm = generatePcm(id)
        outFile.parentFile?.mkdirs()
        writeWavFile(outFile, pcm, SAMPLE_RATE)
        return (pcm.size.toLong() * 1_000_000L) / SAMPLE_RATE.toLong()
    }

    internal fun generatePcm(sfxId: String): ShortArray {
        val id = normalizeSfxId(sfxId)
        return when (id) {
            "whoosh" -> synthesizeWhoosh()
            "pop" -> synthesizePop()
            "thunder" -> synthesizeThunder()
            "sparkle" -> synthesizeSparkle()
            else -> ShortArray(SAMPLE_RATE / 4)
        }
    }

    private fun synthesizeWhoosh(): ShortArray {
        val durSec = 0.48
        val count = (durSec * SAMPLE_RATE).roundToInt()
        val out = ShortArray(count)
        val rng = Random(42)
        var lp = 0.0
        for (i in 0 until count) {
            val u = i.toDouble() / count
            val env = sin(u * PI).pow(1.4)
            val noise = rng.nextDouble(-1.0, 1.0)
            // Sweeping low-pass cutoff creates an airy whoosh curve
            val alpha = 0.05 + 0.32 * sin(u * PI)
            lp += alpha * (noise - lp)
            val sub = sin(2.0 * PI * (120.0 + 240.0 * sin(u * PI)) * (i.toDouble() / SAMPLE_RATE)) * 0.25
            val sample = (lp * 0.85 + sub) * env
            out[i] = (sample * 24_000.0).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun synthesizePop(): ShortArray {
        val durSec = 0.22
        val count = (durSec * SAMPLE_RATE).roundToInt()
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val u = i.toDouble() / count
            val freq = 220.0 + 620.0 * (1.0 - u).pow(2.2)
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val env = (1.0 - exp(-t * 140.0)) * exp(-t * 22.0)
            val sample = sin(phase) * env
            out[i] = (sample * 26_000.0).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun synthesizeThunder(): ShortArray {
        val durSec = 0.95
        val count = (durSec * SAMPLE_RATE).roundToInt()
        val out = ShortArray(count)
        val rng = Random(99)
        var lp = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val crackEnv = exp(-t * 14.0)
            val rumbleEnv = (1.0 - exp(-t * 20.0)) * exp(-t * 2.8)
            val noise = rng.nextDouble(-1.0, 1.0)
            lp += 0.14 * (noise - lp)
            val lowSub = sin(2.0 * PI * 54.0 * t) * 0.55 + sin(2.0 * PI * 82.0 * t) * 0.35
            val crack = noise * crackEnv * 0.55
            val rumble = (lp * 0.75 + lowSub * 0.45) * rumbleEnv
            val sample = (crack + rumble).coerceIn(-1.0, 1.0)
            out[i] = (sample * 27_000.0).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun synthesizeSparkle(): ShortArray {
        val durSec = 0.65
        val count = (durSec * SAMPLE_RATE).roundToInt()
        val out = ShortArray(count)
        val notes = doubleArrayOf(1046.5, 1318.5, 1567.98, 1975.53, 2349.32)
        val noteStep = 0.085
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            var acc = 0.0
            for (n in notes.indices) {
                val nt = t - n * noteStep
                if (nt >= 0.0) {
                    val env = (1.0 - exp(-nt * 90.0)) * exp(-nt * 7.5)
                    acc += (sin(2.0 * PI * notes[n] * nt) + 0.35 * sin(2.0 * PI * notes[n] * 2.0 * nt)) * env * 0.28
                }
            }
            out[i] = (acc.coerceIn(-1.0, 1.0) * 24_000.0).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun writeWavFile(file: File, pcm: ShortArray, sampleRate: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1.toShort()) // PCM
            putShort(1.toShort()) // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2.toShort())
            putShort(16.toShort())
            put("data".toByteArray())
            putInt(dataSize)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            val bb = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            bb.asShortBuffer().put(pcm)
            out.write(bb.array())
        }
    }
}
