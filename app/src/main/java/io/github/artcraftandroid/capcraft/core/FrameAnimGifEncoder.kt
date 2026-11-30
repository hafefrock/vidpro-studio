package io.github.artcraftandroid.capcraft.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * Pure-Kotlin Animated GIF89a + LZW Encoder optimized for 2D animation frames.
 * Features:
 * - Global 256-color palette (6x6x6 cube + grayscale ramp + skin/cartoon accents + optional transparency slot 255)
 * - O(1) 15-bit RGB LUT color quantization (~2ms init once per GIF)
 * - Fast hash-indexed LZW compressor
 * - NETSCAPE2.0 infinite/counted looping & per-frame centisecond hold delays
 */
class AnimatedGifWriter(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
    private val hasTransparency: Boolean = false,
    private val loopCount: Int = 0, // 0 = infinite loop
) {
    private val palette = IntArray(256)
    private val rgbLut = ByteArray(32_768)
    private var headerWritten = false
    private var closed = false

    init {
        buildPaletteAndLut()
    }

    private fun buildPaletteAndLut() {
        var idx = 0
        // 0..215: 6x6x6 RGB cube
        for (r in 0..5) {
            for (g in 0..5) {
                for (b in 0..5) {
                    palette[idx++] = ((r * 51) shl 16) or ((g * 51) shl 8) or (b * 51)
                }
            }
        }
        // 216..231: 16 fine grays
        for (i in 0 until 16) {
            val v = (10 + i * 16).coerceIn(0, 255)
            palette[idx++] = (v shl 16) or (v shl 8) or v
        }
        // 232..254: 23 skin, warm pastel, & cartoon accent colors
        val accents = intArrayOf(
            0xFFDBAC, 0xF1C27D, 0xE0AC69, 0xC68642, 0x8D5524,
            0xFFE5D9, 0xFFB5A7, 0x00CAE0, 0x2EE6A8, 0xFFD60A,
            0xFF3B5C, 0xFF7A2F, 0x5E60CE, 0x7400B8, 0x14161D,
            0x141824, 0x232533, 0x28324A, 0x00D048, 0x8C92A4,
            0xFF9EBB, 0x72EFDD, 0xB8F2E6,
        )
        for (col in accents) {
            if (idx < 255) palette[idx++] = col and 0xFFFFFF
        }
        palette[255] = if (hasTransparency) 0x000000 else 0xFFFFFF

        val searchableCount = if (hasTransparency) 255 else 256
        val pr = IntArray(searchableCount) { (palette[it] ushr 16) and 0xFF }
        val pg = IntArray(searchableCount) { (palette[it] ushr 8) and 0xFF }
        val pb = IntArray(searchableCount) { palette[it] and 0xFF }

        for (r5 in 0..31) {
            val r = (r5 shl 3) or (r5 ushr 2)
            for (g5 in 0..31) {
                val g = (g5 shl 3) or (g5 ushr 2)
                for (b5 in 0..31) {
                    val b = (b5 shl 3) or (b5 ushr 2)
                    var bestIdx = 0
                    var bestDist = Int.MAX_VALUE
                    for (p in 0 until searchableCount) {
                        val dr = r - pr[p]
                        val dg = g - pg[p]
                        val db = b - pb[p]
                        val dist = dr * dr * 3 + dg * dg * 4 + db * db * 2
                        if (dist < bestDist) {
                            bestDist = dist
                            bestIdx = p
                            if (dist == 0) break
                        }
                    }
                    rgbLut[(r5 shl 10) or (g5 shl 5) or b5] = bestIdx.toByte()
                }
            }
        }
    }

    private fun writeHeaderIfNeeded() {
        if (headerWritten) return
        headerWritten = true
        // Header: GIF89a
        out.write(byteArrayOf('G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte()))
        // Logical Screen Descriptor
        writeShortLE(width)
        writeShortLE(height)
        out.write(0xF7) // Global Color Table flag=1, color res=7 (8-bit), sort=0, size=7 (2^(7+1)=256)
        out.write(if (hasTransparency) 255 else 0) // Background color index
        out.write(0) // Pixel aspect ratio
        // Global Color Table (256 * 3 bytes)
        val gct = ByteArray(256 * 3)
        for (i in 0 until 256) {
            val rgb = palette[i]
            gct[i * 3] = ((rgb ushr 16) and 0xFF).toByte()
            gct[i * 3 + 1] = ((rgb ushr 8) and 0xFF).toByte()
            gct[i * 3 + 2] = (rgb and 0xFF).toByte()
        }
        out.write(gct)
        // NETSCAPE2.0 Application Extension for looping
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        writeShortLE(loopCount.coerceIn(0, 65535))
        out.write(0)
    }

    fun writeFrame(argbPixels: IntArray, delayMs: Int) {
        require(!closed) { "GIF writer already closed" }
        writeHeaderIfNeeded()
        val pixelCount = width * height
        val indexed = ByteArray(pixelCount)
        val limit = minOf(pixelCount, argbPixels.size)
        for (i in 0 until limit) {
            val c = argbPixels[i]
            if (hasTransparency && ((c ushr 24) and 0xFF) < 128) {
                indexed[i] = 255.toByte()
            } else {
                val r5 = (c ushr 19) and 0x1F
                val g5 = (c ushr 11) and 0x1F
                val b5 = (c ushr 3) and 0x1F
                indexed[i] = rgbLut[(r5 shl 10) or (g5 shl 5) or b5]
            }
        }

        // Graphic Control Extension
        val delayCs = (delayMs / 10.0).roundToInt().coerceIn(2, 65535)
        out.write(0x21)
        out.write(0xF9)
        out.write(4)
        val disposal = if (hasTransparency) 2 else 1
        val flags = (disposal shl 2) or (if (hasTransparency) 1 else 0)
        out.write(flags)
        writeShortLE(delayCs)
        out.write(if (hasTransparency) 255 else 0)
        out.write(0)

        // Image Descriptor
        out.write(0x2C)
        writeShortLE(0)
        writeShortLE(0)
        writeShortLE(width)
        writeShortLE(height)
        out.write(0) // No local color table, not interlaced

        // LZW Minimum Code Size = 8 + compressed image data sub-blocks
        out.write(8)
        encodeLzw(indexed, out)
        out.write(0) // Block Terminator
    }

    fun finish() {
        if (closed) return
        writeHeaderIfNeeded()
        out.write(0x3B) // GIF Trailer
        out.flush()
        closed = true
    }

    private fun writeShortLE(value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun encodeLzw(pixels: ByteArray, out: OutputStream) {
        val clearCode = 256
        val eoiCode = 257
        val maxCodeLimit = 4096
        val hashSize = 5003

        val hashTab = IntArray(hashSize)
        val codeTab = IntArray(hashSize)

        var nBits = 9
        var maxCode = (1 shl nBits) - 1
        var freeEnt = 258

        val chunk = ByteArray(256)
        var chunkLen = 0
        var bitBuf = 0
        var bitCount = 0

        fun flushChunk() {
            if (chunkLen > 0) {
                out.write(chunkLen)
                out.write(chunk, 0, chunkLen)
                chunkLen = 0
            }
        }

        fun emitByte(b: Int) {
            chunk[chunkLen++] = b.toByte()
            if (chunkLen >= 254) flushChunk()
        }

        fun outputCode(code: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += nBits
            while (bitCount >= 8) {
                emitByte(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
            if (freeEnt > maxCode && nBits < 12) {
                nBits++
                maxCode = (1 shl nBits) - 1
            }
        }

        fun resetHash() {
            hashTab.fill(-1)
            freeEnt = 258
            nBits = 9
            maxCode = (1 shl nBits) - 1
        }

        resetHash()
        outputCode(clearCode)

        if (pixels.isNotEmpty()) {
            var ent = pixels[0].toInt() and 0xFF
            for (idx in 1 until pixels.size) {
                val c = pixels[idx].toInt() and 0xFF
                val fCode = (c shl 12) + ent
                var i = (c shl 4) xor ent
                var matched = false
                if (hashTab[i] == fCode) {
                    ent = codeTab[i]
                    matched = true
                } else if (hashTab[i] >= 0) {
                    var disp = hashSize - i
                    if (i == 0) disp = 1
                    while (true) {
                        i -= disp
                        if (i < 0) i += hashSize
                        if (hashTab[i] == fCode) {
                            ent = codeTab[i]
                            matched = true
                            break
                        }
                        if (hashTab[i] < 0) break
                    }
                }
                if (!matched) {
                    outputCode(ent)
                    ent = c
                    if (freeEnt < maxCodeLimit) {
                        codeTab[i] = freeEnt++
                        hashTab[i] = fCode
                    } else {
                        outputCode(clearCode)
                        resetHash()
                    }
                }
            }
            outputCode(ent)
        }

        outputCode(eoiCode)
        if (bitCount > 0) emitByte(bitBuf and 0xFF)
        flushChunk()
    }

    companion object {
        /** Convenience helper mostly for small test verification or in-memory GIF generation. */
        fun encodeToByteArray(
            width: Int,
            height: Int,
            framesArgb: List<Pair<IntArray, Int>>,
            hasTransparency: Boolean = false,
        ): ByteArray {
            val baos = ByteArrayOutputStream()
            val writer = AnimatedGifWriter(baos, width, height, hasTransparency = hasTransparency, loopCount = 0)
            framesArgb.forEach { (px, delayMs) -> writer.writeFrame(px, delayMs) }
            writer.finish()
            return baos.toByteArray()
        }
    }
}
