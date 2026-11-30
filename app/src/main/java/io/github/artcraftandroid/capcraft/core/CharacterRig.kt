package io.github.artcraftandroid.capcraft.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

/**
 * Articulated 2D Puppet Rig, Custom Draw/PNG Cutout Renderer, IK/FK Solver,
 * and Keyframe/Procedural Animation Evaluator for CapCraft Character Studio Pro.
 */
enum class BonePartId(val id: String, val label: String, val defaultZ: Int) {
    UPPER_ARM_L("upper_arm_l", "L Upper Arm", 10),
    FOREARM_L("forearm_l", "L Forearm", 15),
    THIGH_L("thigh_l", "L Thigh", 20),
    SHIN_L("shin_l", "L Shin", 25),
    THIGH_R("thigh_r", "R Thigh", 30),
    SHIN_R("shin_r", "R Shin", 35),
    TORSO("torso", "Torso", 40),
    HEAD("head", "Head", 50),
    UPPER_ARM_R("upper_arm_r", "R Upper Arm", 60),
    FOREARM_R("forearm_r", "R Forearm", 65),
    PROP("prop", "Prop / Acc", 70);

    companion object {
        fun fromId(id: String): BonePartId? = entries.firstOrNull { it.id == id }
    }
}

data class PartArtSpec(
    val imagePath: String = "",
    val scale: Float = 1.0f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotationDeg: Float = 0f,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
    val zIndex: Int = 40,
    val visible: Boolean = true,
    val attach: String = "hand_r", // used by PROP: hand_r, hand_l, head, torso
) {
    val hasImage: Boolean get() = imagePath.isNotBlank() && File(imagePath).exists()

    fun toJson(): JSONObject = JSONObject()
        .put("imagePath", imagePath)
        .put("scale", scale.toDouble())
        .put("offsetX", offsetX.toDouble())
        .put("offsetY", offsetY.toDouble())
        .put("rotationDeg", rotationDeg.toDouble())
        .put("pivotX", pivotX.toDouble())
        .put("pivotY", pivotY.toDouble())
        .put("zIndex", zIndex)
        .put("visible", visible)
        .put("attach", attach)

    companion object {
        fun defaultFor(part: BonePartId): PartArtSpec = PartArtSpec(zIndex = part.defaultZ)

        fun fromJson(o: JSONObject?, part: BonePartId): PartArtSpec {
            if (o == null) return defaultFor(part)
            return PartArtSpec(
                imagePath = o.optString("imagePath", ""),
                scale = o.optDouble("scale", 1.0).toFloat().coerceIn(0.3f, 2.8f),
                offsetX = o.optDouble("offsetX", 0.0).toFloat().coerceIn(-1.5f, 1.5f),
                offsetY = o.optDouble("offsetY", 0.0).toFloat().coerceIn(-1.5f, 1.5f),
                rotationDeg = o.optDouble("rotationDeg", 0.0).toFloat().coerceIn(-180f, 180f),
                pivotX = o.optDouble("pivotX", 0.0).toFloat().coerceIn(-0.5f, 0.5f),
                pivotY = o.optDouble("pivotY", 0.0).toFloat().coerceIn(-0.5f, 0.5f),
                zIndex = o.optInt("zIndex", part.defaultZ),
                visible = o.optBoolean("visible", true),
                attach = o.optString("attach", "hand_r").ifBlank { "hand_r" },
            )
        }
    }
}

data class RigPose(
    val hipDx: Float = 0f,
    val hipDy: Float = 0f,
    val torsoAngle: Float = 0f,
    val headAngle: Float = 0f,
    val upperArmL: Float = -18f,
    val forearmL: Float = -10f,
    val upperArmR: Float = 18f,
    val forearmR: Float = 10f,
    val thighL: Float = -8f,
    val shinL: Float = 5f,
    val thighR: Float = 8f,
    val shinR: Float = -5f,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("hipDx", hipDx.toDouble())
        .put("hipDy", hipDy.toDouble())
        .put("torsoAngle", torsoAngle.toDouble())
        .put("headAngle", headAngle.toDouble())
        .put("upperArmL", upperArmL.toDouble())
        .put("forearmL", forearmL.toDouble())
        .put("upperArmR", upperArmR.toDouble())
        .put("forearmR", forearmR.toDouble())
        .put("thighL", thighL.toDouble())
        .put("shinL", shinL.toDouble())
        .put("thighR", thighR.toDouble())
        .put("shinR", shinR.toDouble())

    companion object {
        fun fromJson(o: JSONObject?): RigPose {
            if (o == null) return RigPose()
            return RigPose(
                hipDx = o.optDouble("hipDx", 0.0).toFloat(),
                hipDy = o.optDouble("hipDy", 0.0).toFloat(),
                torsoAngle = o.optDouble("torsoAngle", 0.0).toFloat(),
                headAngle = o.optDouble("headAngle", 0.0).toFloat(),
                upperArmL = o.optDouble("upperArmL", -18.0).toFloat(),
                forearmL = o.optDouble("forearmL", -10.0).toFloat(),
                upperArmR = o.optDouble("upperArmR", 18.0).toFloat(),
                forearmR = o.optDouble("forearmR", 10.0).toFloat(),
                thighL = o.optDouble("thighL", -8.0).toFloat(),
                shinL = o.optDouble("shinL", 5.0).toFloat(),
                thighR = o.optDouble("thighR", 8.0).toFloat(),
                shinR = o.optDouble("shinR", -5.0).toFloat(),
            )
        }
    }
}

data class RigKeyframe(
    val t: Float,
    val pose: RigPose,
    val expression: String? = null,
    val easing: String = "ease", // ease, linear, bounce, snap
) {
    fun toJson(): JSONObject = JSONObject()
        .put("t", t.toDouble())
        .put("pose", pose.toJson())
        .put("easing", easing)
        .apply { if (!expression.isNullOrBlank()) put("expression", expression) }

    companion object {
        fun fromJson(o: JSONObject): RigKeyframe = RigKeyframe(
            t = o.optDouble("t", 0.0).toFloat().coerceIn(0f, 1f),
            pose = RigPose.fromJson(o.optJSONObject("pose")),
            expression = o.optString("expression").ifBlank { null },
            easing = o.optString("easing", "ease").ifBlank { "ease" },
        )
    }
}

data class CharacterAppearance(
    val archetype: String = "custom", // custom, hero, chibi, stickman
    val skinColor: String = "#ffdbac",
    val hairStyle: String = "spiky", // short, spiky, bob, ponytail, cap, bald
    val hairColor: String = "#232533",
    val shirtColor: String = "#00cae0",
    val pantsColor: String = "#28324a",
    val shoeColor: String = "#ffffff",
    val expression: String = "happy", // happy, talk, cool, surprised, wink, angry
    val faceOverlayMode: String = "none", // none (use custom drawn head art), auto (draw eyes/mouth over head)
    val autoBlink: Boolean = true,
    val flipX: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("archetype", archetype)
        .put("skinColor", skinColor)
        .put("hairStyle", hairStyle)
        .put("hairColor", hairColor)
        .put("shirtColor", shirtColor)
        .put("pantsColor", pantsColor)
        .put("shoeColor", shoeColor)
        .put("expression", expression)
        .put("faceOverlayMode", faceOverlayMode)
        .put("autoBlink", autoBlink)
        .put("flipX", flipX)

    companion object {
        fun fromJson(o: JSONObject?): CharacterAppearance {
            if (o == null) return CharacterAppearance()
            val arch = o.optString("archetype", "custom")
            val defaultFaceMode = if (arch == "custom") "none" else "auto"
            return CharacterAppearance(
                archetype = arch,
                skinColor = o.optString("skinColor", "#ffdbac"),
                hairStyle = o.optString("hairStyle", "spiky"),
                hairColor = o.optString("hairColor", "#232533"),
                shirtColor = o.optString("shirtColor", "#00cae0"),
                pantsColor = o.optString("pantsColor", "#28324a"),
                shoeColor = o.optString("shoeColor", "#ffffff"),
                expression = o.optString("expression", "happy"),
                faceOverlayMode = o.optString("faceOverlayMode", defaultFaceMode),
                autoBlink = o.optBoolean("autoBlink", true),
                flipX = o.optBoolean("flipX", false),
            )
        }
    }
}

data class CharacterSpec(
    val id: String = "char-${UUID.randomUUID().toString().take(8)}",
    val name: String = "Character",
    val mode: String = "frame_anim", // "frame_anim" | "rig"
    val frameAnim: FrameAnimSpec? = null,
    val appearance: CharacterAppearance = CharacterAppearance(),
    val motionPreset: String = "custom", // custom, idle, walk, run, wave, talk, jump, dance
    val speed: Float = 1.0f,
    val loopDurationSec: Float = 2.4f,
    val basePose: RigPose = RigPose(),
    val keyframes: List<RigKeyframe> = defaultKeyframes(),
    val parts: Map<String, PartArtSpec> = emptyMap(),
    val rigAudioPath: String = "",
    val rigAudioTitle: String = "",
    val lipSyncEnabled: Boolean = false,
    val lipSyncPeaks: List<Float> = emptyList(),
) {
    val hasRigAudio: Boolean get() = rigAudioPath.isNotBlank() && File(rigAudioPath).exists()

    fun partSpec(part: BonePartId): PartArtSpec =
        parts[part.id] ?: PartArtSpec.defaultFor(part)

    fun withPart(part: BonePartId, spec: PartArtSpec): CharacterSpec {
        val next = parts.toMutableMap()
        next[part.id] = spec
        return copy(parts = next)
    }

    fun hasCustomPartArt(): Boolean = parts.values.any { it.hasImage }

    fun toJson(): JSONObject {
        val partsObj = JSONObject()
        parts.forEach { (k, v) -> partsObj.put(k, v.toJson()) }
        return JSONObject()
            .put("id", id)
            .put("name", name)
            .put("mode", mode)
            .apply { frameAnim?.let { put("frameAnim", it.toJson()) } }
            .put("appearance", appearance.toJson())
            .put("motionPreset", motionPreset)
            .put("speed", speed.toDouble())
            .put("loopDurationSec", loopDurationSec.toDouble())
            .put("basePose", basePose.toJson())
            .put("keyframes", JSONArray().apply { keyframes.forEach { put(it.toJson()) } })
            .put("parts", partsObj)
            .put("rigAudioPath", rigAudioPath)
            .put("rigAudioTitle", rigAudioTitle)
            .put("lipSyncEnabled", lipSyncEnabled)
            .put("lipSyncPeaks", JSONArray().apply { lipSyncPeaks.forEach { put(it.toDouble()) } })
    }

    companion object {
        fun defaultKeyframes(): List<RigKeyframe> = listOf(
            RigKeyframe(0.0f, RigPose(), easing = "ease"),
            RigKeyframe(0.5f, POSE_PRESETS["Wave"] ?: RigPose(upperArmR = 132f, forearmR = 26f), easing = "ease"),
        )

        fun fromJson(o: JSONObject?): CharacterSpec {
            if (o == null) return CharacterSpec()
            val kfArr = o.optJSONArray("keyframes")
            val kfs = if (kfArr != null && kfArr.length() > 0) {
                (0 until kfArr.length()).mapNotNull { kfArr.optJSONObject(it)?.let(RigKeyframe::fromJson) }
                    .sortedBy { it.t }
            } else {
                defaultKeyframes()
            }
            val partsObj = o.optJSONObject("parts")
            val partsMap = LinkedHashMap<String, PartArtSpec>()
            if (partsObj != null) {
                BonePartId.entries.forEach { part ->
                    val po = partsObj.optJSONObject(part.id)
                    if (po != null) partsMap[part.id] = PartArtSpec.fromJson(po, part)
                }
            }
            val peaksArr = o.optJSONArray("lipSyncPeaks")
            val peaks = if (peaksArr != null && peaksArr.length() > 0) {
                (0 until peaksArr.length()).map { peaksArr.optDouble(it, 0.0).toFloat().coerceIn(0f, 1f) }
            } else {
                emptyList()
            }
            val fa = FrameAnimSpec.fromJson(o.optJSONObject("frameAnim"))
            val mode = if (o.has("mode")) {
                o.optString("mode", if (fa != null) "frame_anim" else "rig").ifBlank { "rig" }
            } else if (fa != null) {
                "frame_anim"
            } else {
                "rig"
            }
            return CharacterSpec(
                id = o.optString("id").ifBlank { "char-${UUID.randomUUID().toString().take(8)}" },
                name = o.optString("name").ifBlank { "Character" },
                mode = mode,
                frameAnim = fa,
                appearance = CharacterAppearance.fromJson(o.optJSONObject("appearance")),
                motionPreset = o.optString("motionPreset", "custom"),
                speed = o.optDouble("speed", 1.0).toFloat().coerceIn(0.3f, 2.5f),
                loopDurationSec = o.optDouble("loopDurationSec", 2.4).toFloat().coerceIn(0.8f, 12.0f),
                basePose = RigPose.fromJson(o.optJSONObject("basePose")),
                keyframes = kfs,
                parts = partsMap,
                rigAudioPath = o.optString("rigAudioPath", ""),
                rigAudioTitle = o.optString("rigAudioTitle", ""),
                lipSyncEnabled = o.optBoolean("lipSyncEnabled", false),
                lipSyncPeaks = peaks,
            )
        }
    }
}

enum class JointId(val label: String) {
    HIP("Hip"),
    HEAD("Head"),
    ELBOW_L("L Elbow"),
    HAND_L("L Hand"),
    ELBOW_R("R Elbow"),
    HAND_R("R Hand"),
    KNEE_L("L Knee"),
    FOOT_L("L Foot"),
    KNEE_R("R Knee"),
    FOOT_R("R Foot"),
}

data class SkeletonJoints(
    val scaleUnit: Float,
    val hip: Offset,
    val shoulderCenter: Offset,
    val neck: Offset,
    val headCenter: Offset,
    val headTop: Offset,
    val shoulderL: Offset,
    val elbowL: Offset,
    val handL: Offset,
    val shoulderR: Offset,
    val elbowR: Offset,
    val handR: Offset,
    val hipL: Offset,
    val kneeL: Offset,
    val footL: Offset,
    val hipR: Offset,
    val kneeR: Offset,
    val footR: Offset,
    val upperArmLen: Float,
    val forearmLen: Float,
    val thighLen: Float,
    val shinLen: Float,
    val torsoLen: Float,
    val headRadius: Float,
) {
    fun handlePoints(): List<Pair<JointId, Offset>> = listOf(
        JointId.HIP to hip,
        JointId.HEAD to headTop,
        JointId.ELBOW_L to elbowL,
        JointId.HAND_L to handL,
        JointId.ELBOW_R to elbowR,
        JointId.HAND_R to handR,
        JointId.KNEE_L to kneeL,
        JointId.FOOT_L to footL,
        JointId.KNEE_R to kneeR,
        JointId.FOOT_R to footR,
    )
}

val POSE_PRESETS: Map<String, RigPose> = linkedMapOf(
    "Neutral" to RigPose(),
    "Wave" to RigPose(torsoAngle = -4f, headAngle = 6f, upperArmL = -16f, forearmL = -10f, upperArmR = 132f, forearmR = 26f, thighL = -6f, shinL = 3f, thighR = 8f, shinR = -4f),
    "Walk" to RigPose(hipDy = -0.015f, torsoAngle = 6f, headAngle = -4f, upperArmL = 28f, forearmL = 26f, upperArmR = -32f, forearmR = 18f, thighL = -26f, shinL = 16f, thighR = 26f, shinR = -12f),
    "Run" to RigPose(hipDy = -0.04f, torsoAngle = 14f, headAngle = -10f, upperArmL = 55f, forearmL = 75f, upperArmR = -52f, forearmR = 72f, thighL = -48f, shinL = 58f, thighR = 44f, shinR = -14f),
    "Jump" to RigPose(hipDy = -0.14f, torsoAngle = -5f, headAngle = 5f, upperArmL = -142f, forearmL = 18f, upperArmR = 142f, forearmR = -18f, thighL = -46f, shinL = 62f, thighR = 32f, shinR = 54f),
    "Point" to RigPose(torsoAngle = 4f, headAngle = -4f, upperArmL = -22f, forearmL = -12f, upperArmR = 88f, forearmR = 4f, thighL = -10f, shinL = 4f, thighR = 12f, shinR = -5f),
    "Think" to RigPose(torsoAngle = -3f, headAngle = -10f, upperArmL = -20f, forearmL = 85f, upperArmR = 48f, forearmR = 112f, thighL = -5f, shinL = 2f, thighR = 9f, shinR = -4f),
    "Kick" to RigPose(hipDy = -0.02f, torsoAngle = -18f, headAngle = 12f, upperArmL = -62f, forearmL = -28f, upperArmR = 52f, forearmR = 35f, thighL = -8f, shinL = 6f, thighR = 96f, shinR = -8f),
)

val MOTION_PRESETS: List<Pair<String, String>> = listOf(
    "custom" to "Keyframes",
    "idle" to "Idle",
    "walk" to "Walk",
    "run" to "Run",
    "wave" to "Wave",
    "talk" to "Talk",
    "jump" to "Jump",
    "dance" to "Dance",
)

val KEYFRAME_EASINGS: List<Pair<String, String>> = listOf(
    "ease" to "Smooth",
    "linear" to "Linear",
    "bounce" to "Bounce",
    "snap" to "Snap",
)

val CHARACTER_SKIN_SWATCHES = listOf("#ffdbac", "#f1c27d", "#e0ac69", "#c68642", "#8d5524", "#b8e8fc")
val CHARACTER_HAIR_SWATCHES = listOf("#1e1f29", "#4a2c18", "#9c5a25", "#f3c14b", "#d93b56", "#00cae0", "#8e62ff", "#e8ecf2")
val CHARACTER_OUTFIT_SWATCHES = listOf("#00cae0", "#ff3b5c", "#ffd60a", "#26c485", "#5e60ce", "#ff7a2f", "#28324a", "#f4f6fb", "#191b22")
val CHARACTER_HAIR_STYLES = listOf("spiky" to "Spiky", "short" to "Short", "bob" to "Bob", "ponytail" to "Ponytail", "cap" to "Cap", "bald" to "Bald")
val CHARACTER_EXPRESSIONS = listOf("happy" to "Happy", "talk" to "Talk", "cool" to "Cool", "surprised" to "Wow", "wink" to "Wink", "angry" to "Fierce")
val CHARACTER_ARCHETYPES = listOf("custom" to "Custom", "hero" to "Hero", "chibi" to "Chibi", "stickman" to "Stick")
val PROP_ATTACH_POINTS = listOf("hand_r" to "R Hand", "hand_l" to "L Hand", "head" to "Head", "torso" to "Torso")

/** Lightweight cached loader & importer for 512x512 transparent part PNG bitmaps. */
object CharacterArtCache {
    const val PART_CANVAS_PX = 512
    val cacheVersion = mutableIntStateOf(0)

    private val lru = object : LruCache<String, Bitmap>(36) {}

    fun partDir(context: Context, charId: String): File =
        File(File(context.filesDir, "character_parts"), charId).apply { mkdirs() }

    fun partFile(context: Context, charId: String, partId: String): File =
        File(partDir(context, charId), "$partId.png")

    fun deleteCharacterDir(context: Context, charId: String) {
        val dir = File(File(context.filesDir, "character_parts"), charId)
        if (dir.exists()) runCatching { dir.deleteRecursively() }
    }

    fun copyCharacterParts(context: Context, fromSpec: CharacterSpec, toCharId: String): Map<String, PartArtSpec> {
        val out = LinkedHashMap<String, PartArtSpec>()
        fromSpec.parts.forEach { (partId, partSpec) ->
            if (partSpec.hasImage) {
                val src = File(partSpec.imagePath)
                val dst = partFile(context, toCharId, partId)
                runCatching { src.copyTo(dst, overwrite = true) }
                out[partId] = partSpec.copy(imagePath = dst.absolutePath)
            } else {
                out[partId] = partSpec
            }
        }
        return out
    }

    fun getBitmap(path: String): Bitmap? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        val key = "$path|${file.lastModified()}"
        lru.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
        lru.put(key, bmp)
        return bmp
    }

    fun saveBitmap(bmp: Bitmap, destFile: File): Boolean {
        destFile.parentFile?.mkdirs()
        return runCatching {
            FileOutputStream(destFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            invalidate(destFile.absolutePath)
            true
        }.getOrDefault(false)
    }

    fun invalidate(path: String) {
        val prefix = "$path|"
        val snapshot = lru.snapshot().keys.filter { it.startsWith(prefix) }
        snapshot.forEach { lru.remove(it) }
        cacheVersion.intValue++
    }

    /** Imports an image [uri], fits it cleanly inside a 512x512 transparent PNG, and optionally knocks out solid paper backgrounds. */
    fun importUriToPartPng(context: Context, uri: Uri, destFile: File, removeSolidBg: Boolean): Boolean {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1024) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return false

            val cleaned = if (removeSolidBg) removeEdgeSolidBg(decoded) else decoded
            val out = Bitmap.createBitmap(PART_CANVAS_PX, PART_CANVAS_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val cw = cleaned.width.toFloat().coerceAtLeast(1f)
            val ch = cleaned.height.toFloat().coerceAtLeast(1f)
            val pad = PART_CANVAS_PX * 0.08f
            val avail = PART_CANVAS_PX - pad * 2f
            val scale = min(avail / cw, avail / ch)
            val dw = cw * scale
            val dh = ch * scale
            val left = (PART_CANVAS_PX - dw) * 0.5f
            val top = (PART_CANVAS_PX - dh) * 0.5f
            canvas.drawBitmap(cleaned, null, RectF(left, top, left + dw, top + dh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

            if (cleaned !== decoded) cleaned.recycle()
            decoded.recycle()
            val ok = saveBitmap(out, destFile)
            out.recycle()
            ok
        }.getOrDefault(false)
    }

    private fun removeEdgeSolidBg(src: Bitmap, tol: Int = 42): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        // Sample 4 corners; only knock out if edge pixel is opaque
        val corners = intArrayOf(pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[w * h - 1])
        val ref = corners.firstOrNull { Color.alpha(it) > 220 } ?: return src
        val refR = Color.red(ref)
        val refG = Color.green(ref)
        val refB = Color.blue(ref)

        fun matches(c: Int): Boolean {
            if (Color.alpha(c) < 20) return true
            return abs(Color.red(c) - refR) <= tol &&
                abs(Color.green(c) - refG) <= tol &&
                abs(Color.blue(c) - refB) <= tol
        }

        val visited = BooleanArray(w * h)
        val q = ArrayDeque<Int>(w * 2)
        for (x in 0 until w) {
            val topIdx = x
            val botIdx = (h - 1) * w + x
            if (matches(pixels[topIdx])) { visited[topIdx] = true; q.add(topIdx) }
            if (!visited[botIdx] && matches(pixels[botIdx])) { visited[botIdx] = true; q.add(botIdx) }
        }
        for (y in 0 until h) {
            val leftIdx = y * w
            val rightIdx = y * w + (w - 1)
            if (!visited[leftIdx] && matches(pixels[leftIdx])) { visited[leftIdx] = true; q.add(leftIdx) }
            if (!visited[rightIdx] && matches(pixels[rightIdx])) { visited[rightIdx] = true; q.add(rightIdx) }
        }
        while (q.isNotEmpty()) {
            val idx = q.removeFirst()
            pixels[idx] = Color.TRANSPARENT
            val x = idx % w
            val y = idx / w
            if (x > 0 && !visited[idx - 1] && matches(pixels[idx - 1])) { visited[idx - 1] = true; q.add(idx - 1) }
            if (x < w - 1 && !visited[idx + 1] && matches(pixels[idx + 1])) { visited[idx + 1] = true; q.add(idx + 1) }
            if (y > 0 && !visited[idx - w] && matches(pixels[idx - w])) { visited[idx - w] = true; q.add(idx - w) }
            if (y < h - 1 && !visited[idx + w] && matches(pixels[idx + w])) { visited[idx + w] = true; q.add(idx + w) }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    fun importRigAudio(context: Context, uri: Uri, charId: String): Pair<String, String>? {
        return runCatching {
            val mime = context.contentResolver.getType(uri).orEmpty()
            val ext = when {
                mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "m4a"
                mime.contains("wav") -> "wav"
                mime.contains("ogg") -> "ogg"
                else -> "mp3"
            }
            val title = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Voice Track"

            val dir = File(context.applicationContext.filesDir, "character_parts/$charId").apply { mkdirs() }
            dir.listFiles()?.filter { it.name.startsWith("rig_audio") }?.forEach { runCatching { it.delete() } }
            val dest = File(dir, "rig_audio_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output, 16_384) }
            } ?: return null
            if (!dest.exists() || dest.length() < 64L) return null
            dest.absolutePath to title
        }.getOrNull()
    }

    fun removeRigAudio(context: Context, charId: String) {
        val dir = File(context.applicationContext.filesDir, "character_parts/$charId")
        dir.listFiles()?.filter { it.name.startsWith("rig_audio") }?.forEach { runCatching { it.delete() } }
    }
}

object CharacterRig {

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun lerpAngle(a: Float, b: Float, t: Float): Float {
        var diff = (b - a) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return a + diff * t
    }

    private fun applyEasing(t: Float, easing: String): Float {
        val x = t.coerceIn(0f, 1f)
        return when (easing) {
            "linear" -> x
            "snap" -> if (x < 0.999f) 0f else 1f
            "bounce" -> {
                // Smooth overshoot bounce curve
                val inv = 1f - x
                1f - inv.pow(3f) * cos(x * PI.toFloat() * 2.5f).let { abs(it) }
            }
            else -> 0.5f - 0.5f * cos(x * PI.toFloat()) // "ease"
        }
    }

    fun lerpPose(a: RigPose, b: RigPose, t: Float, easing: String = "ease"): RigPose {
        val k = applyEasing(t, easing)
        return RigPose(
            hipDx = lerp(a.hipDx, b.hipDx, k),
            hipDy = lerp(a.hipDy, b.hipDy, k),
            torsoAngle = lerpAngle(a.torsoAngle, b.torsoAngle, k),
            headAngle = lerpAngle(a.headAngle, b.headAngle, k),
            upperArmL = lerpAngle(a.upperArmL, b.upperArmL, k),
            forearmL = lerpAngle(a.forearmL, b.forearmL, k),
            upperArmR = lerpAngle(a.upperArmR, b.upperArmR, k),
            forearmR = lerpAngle(a.forearmR, b.forearmR, k),
            thighL = lerpAngle(a.thighL, b.thighL, k),
            shinL = lerpAngle(a.shinL, b.shinL, k),
            thighR = lerpAngle(a.thighR, b.thighR, k),
            shinR = lerpAngle(a.shinR, b.shinR, k),
        )
    }

    fun mirrorPose(p: RigPose): RigPose = RigPose(
        hipDx = -p.hipDx,
        hipDy = p.hipDy,
        torsoAngle = -p.torsoAngle,
        headAngle = -p.headAngle,
        upperArmL = -p.upperArmR,
        forearmL = -p.forearmR,
        upperArmR = -p.upperArmL,
        forearmR = -p.forearmL,
        thighL = -p.thighR,
        shinL = -p.shinR,
        thighR = -p.thighL,
        shinR = -p.shinL,
    )

    /** Evaluates pose & expression override at [timeSec] for [spec]. */
    fun evaluatePose(spec: CharacterSpec, timeSec: Double): Pair<RigPose, String?> {
        val t = max(0.0, timeSec) * spec.speed.coerceIn(0.3f, 2.5f)
        val p = (t * 2.0 * PI).toFloat()
        return when (spec.motionPreset) {
            "idle" -> {
                val breath = sin(p * 0.55f)
                val sway = sin(p * 0.28f)
                spec.basePose.copy(
                    hipDy = spec.basePose.hipDy + breath * 0.012f,
                    torsoAngle = spec.basePose.torsoAngle + sway * 2.2f,
                    headAngle = spec.basePose.headAngle + sin(p * 0.4f + 0.5f) * 3.5f,
                    upperArmL = spec.basePose.upperArmL - breath * 3.5f,
                    upperArmR = spec.basePose.upperArmR + breath * 3.5f,
                ) to null
            }
            "walk" -> {
                val ph = p * 0.85f
                val step = sin(ph)
                val bounce = abs(cos(ph))
                RigPose(
                    hipDy = -bounce * 0.032f,
                    torsoAngle = 6f + cos(ph * 2f) * 2f,
                    headAngle = -4f + sin(ph) * 2.5f,
                    upperArmL = step * 34f - 4f,
                    forearmL = 16f + max(0f, step) * 22f,
                    upperArmR = -step * 34f + 4f,
                    forearmR = 16f + max(0f, -step) * 22f,
                    thighL = -step * 34f,
                    shinL = max(0f, step) * 36f + 6f,
                    thighR = step * 34f,
                    shinR = max(0f, -step) * 36f + 6f,
                ) to null
            }
            "run" -> {
                val ph = p * 1.35f
                val step = sin(ph)
                val bounce = abs(cos(ph))
                RigPose(
                    hipDy = -bounce * 0.065f - 0.01f,
                    torsoAngle = 15f + sin(ph * 2f) * 3f,
                    headAngle = -11f + sin(ph) * 3f,
                    upperArmL = step * 58f,
                    forearmL = 82f + step * 18f,
                    upperArmR = -step * 58f,
                    forearmR = 82f - step * 18f,
                    thighL = -step * 52f,
                    shinL = max(0f, step) * 68f + 16f,
                    thighR = step * 52f,
                    shinR = max(0f, -step) * 68f + 16f,
                ) to null
            }
            "wave" -> {
                val w = sin(p * 1.15f)
                val body = sin(p * 0.57f)
                RigPose(
                    hipDy = -abs(body) * 0.018f,
                    torsoAngle = -5f + body * 4f,
                    headAngle = 7f + w * 4f,
                    upperArmL = -16f - body * 5f,
                    forearmL = -10f,
                    upperArmR = 132f + w * 14f,
                    forearmR = 26f + w * 30f,
                    thighL = -6f,
                    shinL = 3f,
                    thighR = 8f,
                    shinR = -4f,
                ) to null
            }
            "talk" -> {
                val g1 = sin(p * 0.9f)
                val g2 = sin(p * 1.35f + 0.9f)
                RigPose(
                    hipDy = -abs(g1) * 0.014f,
                    torsoAngle = g1 * 4.5f,
                    headAngle = g2 * 6f,
                    upperArmL = -26f + g1 * 18f,
                    forearmL = -52f - g2 * 24f,
                    upperArmR = 32f + g2 * 24f,
                    forearmR = 54f + g1 * 28f,
                    thighL = -7f,
                    shinL = 4f,
                    thighR = 8f,
                    shinR = -4f,
                ) to "talk"
            }
            "jump" -> {
                val cycle = (t * 0.9f).toFloat() % 1f
                val air = max(0f, sin(cycle * PI.toFloat()))
                val crouch = if (cycle > 0.78f) sin(((cycle - 0.78f) / 0.22f) * PI.toFloat()) else 0f
                val dy = -air * 0.19f + crouch * 0.055f
                RigPose(
                    hipDy = dy,
                    torsoAngle = -air * 6f + crouch * 12f,
                    headAngle = air * 5f - crouch * 6f,
                    upperArmL = -20f - air * 125f + crouch * 25f,
                    forearmL = -10f + air * 26f,
                    upperArmR = 20f + air * 125f - crouch * 25f,
                    forearmR = 10f - air * 26f,
                    thighL = -10f - air * 36f - crouch * 28f,
                    shinL = 8f + air * 58f + crouch * 46f,
                    thighR = 10f + air * 24f + crouch * 28f,
                    shinR = -8f + air * 52f - crouch * 46f,
                ) to null
            }
            "dance" -> {
                val b = sin(p * 1.2f)
                val b2 = cos(p * 2.4f)
                RigPose(
                    hipDx = b * 0.04f,
                    hipDy = -abs(b2) * 0.045f,
                    torsoAngle = b * 10f,
                    headAngle = -b * 8f + b2 * 4f,
                    upperArmL = -58f + b2 * 38f,
                    forearmL = -68f - b * 24f,
                    upperArmR = 58f - b2 * 38f,
                    forearmR = 68f - b * 24f,
                    thighL = -18f - max(0f, b) * 20f,
                    shinL = 22f + max(0f, b) * 32f,
                    thighR = 18f + max(0f, -b) * 20f,
                    shinR = -22f - max(0f, -b) * 32f,
                ) to null
            }
            "custom" -> evaluateCustomKeyframes(spec.keyframes, (t / spec.loopDurationSec.coerceIn(0.8f, 12f)).toFloat(), spec.basePose)
            else -> spec.basePose to null
        }
    }

    private fun evaluateCustomKeyframes(
        keyframes: List<RigKeyframe>,
        loopCycles: Float,
        fallback: RigPose,
    ): Pair<RigPose, String?> {
        if (keyframes.isEmpty()) return fallback to null
        if (keyframes.size == 1) return keyframes[0].pose to keyframes[0].expression
        val sorted = keyframes.sortedBy { it.t }
        val u = ((loopCycles % 1f) + 1f) % 1f
        for (i in sorted.indices) {
            val cur = sorted[i]
            val next = sorted[(i + 1) % sorted.size]
            val startT = cur.t
            val endT = if (i == sorted.lastIndex) sorted[0].t + 1f else next.t
            val checkU = if (i == sorted.lastIndex && u < sorted[0].t) u + 1f else u
            if (checkU >= startT && checkU <= endT) {
                val span = (endT - startT).coerceAtLeast(0.001f)
                val local = ((checkU - startT) / span).coerceIn(0f, 1f)
                return lerpPose(cur.pose, next.pose, local, cur.easing) to cur.expression
            }
        }
        return sorted.first().pose to sorted.first().expression
    }

    /** Direction unit vector for our convention: 0° = down (0, +1), +90° = right (+1, 0), -90° = left (-1, 0). */
    private fun boneVec(angleDeg: Float, length: Float): Offset {
        val r = Math.toRadians(angleDeg.toDouble())
        return Offset((sin(r) * length).toFloat(), (cos(r) * length).toFloat())
    }

    fun computeJoints(spec: CharacterSpec, pose: RigPose, w: Float, h: Float): SkeletonJoints {
        val unit = min(w, h)
        val isChibi = spec.appearance.archetype == "chibi"
        val isStick = spec.appearance.archetype == "stickman"

        val headR = unit * when {
            isChibi -> 0.145f
            isStick -> 0.095f
            else -> 0.108f
        }
        val torsoLen = unit * if (isChibi) 0.175f else 0.225f
        val shoulderHalf = unit * when {
            isChibi -> 0.072f
            isStick -> 0.032f
            else -> 0.088f
        }
        val hipHalf = unit * when {
            isChibi -> 0.044f
            isStick -> 0.022f
            else -> 0.050f
        }
        val upperArmLen = unit * if (isChibi) 0.105f else 0.132f
        val forearmLen = unit * if (isChibi) 0.098f else 0.125f
        val thighLen = unit * if (isChibi) 0.115f else 0.155f
        val shinLen = unit * if (isChibi) 0.110f else 0.152f

        val flip = if (spec.appearance.flipX) -1f else 1f
        val hip = Offset(
            w * 0.5f + pose.hipDx * unit * flip,
            h * (if (isChibi) 0.58f else 0.55f) + pose.hipDy * unit,
        )

        val torsoAngle = pose.torsoAngle * flip
        val torsoUp = boneVec(180f + torsoAngle, torsoLen)
        val shoulderCenter = hip + torsoUp
        val neck = shoulderCenter + boneVec(180f + torsoAngle, unit * 0.024f)

        val headTotalAngle = torsoAngle + pose.headAngle * flip
        val headUpDir = boneVec(180f + headTotalAngle, 1f)
        val headCenter = neck + headUpDir * (headR * 0.96f)
        val headTop = headCenter + headUpDir * headR

        val torsoRight = boneVec(90f + torsoAngle, 1f)
        val shoulderL = shoulderCenter - torsoRight * shoulderHalf
        val shoulderR = shoulderCenter + torsoRight * shoulderHalf
        val hipL = hip - torsoRight * hipHalf
        val hipR = hip + torsoRight * hipHalf

        val uaLAng = torsoAngle + pose.upperArmL * flip
        val faLAng = uaLAng + pose.forearmL * flip
        val elbowL = shoulderL + boneVec(uaLAng, upperArmLen)
        val handL = elbowL + boneVec(faLAng, forearmLen)

        val uaRAng = torsoAngle + pose.upperArmR * flip
        val faRAng = uaRAng + pose.forearmR * flip
        val elbowR = shoulderR + boneVec(uaRAng, upperArmLen)
        val handR = elbowR + boneVec(faRAng, forearmLen)

        val thLAng = pose.thighL * flip
        val shLAng = thLAng + pose.shinL * flip
        val kneeL = hipL + boneVec(thLAng, thighLen)
        val footL = kneeL + boneVec(shLAng, shinLen)

        val thRAng = pose.thighR * flip
        val shRAng = thRAng + pose.shinR * flip
        val kneeR = hipR + boneVec(thRAng, thighLen)
        val footR = kneeR + boneVec(shRAng, shinLen)

        return SkeletonJoints(
            scaleUnit = unit,
            hip = hip,
            shoulderCenter = shoulderCenter,
            neck = neck,
            headCenter = headCenter,
            headTop = headTop,
            shoulderL = shoulderL,
            elbowL = elbowL,
            handL = handL,
            shoulderR = shoulderR,
            elbowR = elbowR,
            handR = handR,
            hipL = hipL,
            kneeL = kneeL,
            footL = footL,
            hipR = hipR,
            kneeR = kneeR,
            footR = footR,
            upperArmLen = upperArmLen,
            forearmLen = forearmLen,
            thighLen = thighLen,
            shinLen = shinLen,
            torsoLen = torsoLen,
            headRadius = headR,
        )
    }

    private fun solveTwoBoneIk(
        root: Offset,
        target: Offset,
        len1: Float,
        len2: Float,
        bendSign: Float,
    ): Pair<Float, Float> {
        val dx = target.x - root.x
        val dy = target.y - root.y
        val maxReach = (len1 + len2) * 0.995f
        val minReach = abs(len1 - len2).coerceAtLeast(4f) * 1.05f
        val dist = hypot(dx, dy).coerceIn(minReach, maxReach)

        val targetAngle = Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()
        val cosA = ((len1 * len1 + dist * dist - len2 * len2) / (2f * len1 * dist)).coerceIn(-1f, 1f)
        val angleA = Math.toDegrees(acos(cosA.toDouble())).toFloat()

        val cosB = ((len1 * len1 + len2 * len2 - dist * dist) / (2f * len1 * len2)).coerceIn(-1f, 1f)
        val interiorB = Math.toDegrees(acos(cosB.toDouble())).toFloat()

        val worldA1 = targetAngle - bendSign * angleA
        val localA2 = bendSign * (180f - interiorB)
        return worldA1 to localA2
    }

    /** Updates [pose] smoothly when dragging [joint] in IK or FK mode. */
    fun dragJoint(
        spec: CharacterSpec,
        pose: RigPose,
        joint: JointId,
        targetX: Float,
        targetY: Float,
        w: Float,
        h: Float,
        ikEnabled: Boolean = true,
    ): RigPose {
        val joints = computeJoints(spec, pose, w, h)
        val flip = if (spec.appearance.flipX) -1f else 1f
        val unit = joints.scaleUnit.coerceAtLeast(1f)
        val target = Offset(targetX, targetY)

        return when (joint) {
            JointId.HIP -> {
                val baseY = h * (if (spec.appearance.archetype == "chibi") 0.58f else 0.55f)
                val dx = ((targetX - w * 0.5f) / unit * flip).coerceIn(-0.34f, 0.34f)
                val dy = ((targetY - baseY) / unit).coerceIn(-0.34f, 0.34f)
                pose.copy(hipDx = dx, hipDy = dy)
            }
            JointId.HEAD -> {
                val v = target - joints.hip
                val upDeg = Math.toDegrees(atan2(v.x.toDouble(), (-v.y).toDouble())).toFloat()
                val clampedTorso = (upDeg * flip).coerceIn(-48f, 48f)
                val hv = target - joints.neck
                val hDeg = Math.toDegrees(atan2(hv.x.toDouble(), (-hv.y).toDouble())).toFloat()
                val relHead = ((hDeg * flip) - clampedTorso).coerceIn(-45f, 45f)
                pose.copy(torsoAngle = clampedTorso, headAngle = relHead)
            }
            JointId.ELBOW_L -> {
                val v = target - joints.shoulderL
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                val local = (worldDeg - pose.torsoAngle * flip) * flip
                pose.copy(upperArmL = local)
            }
            JointId.ELBOW_R -> {
                val v = target - joints.shoulderR
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                val local = (worldDeg - pose.torsoAngle * flip) * flip
                pose.copy(upperArmR = local)
            }
            JointId.HAND_L -> if (ikEnabled) {
                val bend = if (pose.forearmL >= 0f) 1f else -1f
                val (w1, l2) = solveTwoBoneIk(joints.shoulderL, target, joints.upperArmLen, joints.forearmLen, bend * flip)
                val local1 = (w1 - pose.torsoAngle * flip) * flip
                pose.copy(upperArmL = local1, forearmL = l2 * flip)
            } else {
                val v = target - joints.elbowL
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                val parentWorld = (pose.torsoAngle + pose.upperArmL) * flip
                pose.copy(forearmL = (worldDeg - parentWorld) * flip)
            }
            JointId.HAND_R -> if (ikEnabled) {
                val bend = if (pose.forearmR >= 0f) 1f else -1f
                val (w1, l2) = solveTwoBoneIk(joints.shoulderR, target, joints.upperArmLen, joints.forearmLen, bend * flip)
                val local1 = (w1 - pose.torsoAngle * flip) * flip
                pose.copy(upperArmR = local1, forearmR = l2 * flip)
            } else {
                val v = target - joints.elbowR
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                val parentWorld = (pose.torsoAngle + pose.upperArmR) * flip
                pose.copy(forearmR = (worldDeg - parentWorld) * flip)
            }
            JointId.KNEE_L -> {
                val v = target - joints.hipL
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                pose.copy(thighL = worldDeg * flip)
            }
            JointId.KNEE_R -> {
                val v = target - joints.hipR
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                pose.copy(thighR = worldDeg * flip)
            }
            JointId.FOOT_L -> if (ikEnabled) {
                val bend = if (pose.shinL >= 0f) 1f else -1f
                val (w1, l2) = solveTwoBoneIk(joints.hipL, target, joints.thighLen, joints.shinLen, bend * flip)
                pose.copy(thighL = w1 * flip, shinL = l2 * flip)
            } else {
                val v = target - joints.kneeL
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                pose.copy(shinL = (worldDeg - pose.thighL * flip) * flip)
            }
            JointId.FOOT_R -> if (ikEnabled) {
                val bend = if (pose.shinR >= 0f) 1f else -1f
                val (w1, l2) = solveTwoBoneIk(joints.hipR, target, joints.thighLen, joints.shinLen, bend * flip)
                pose.copy(thighR = w1 * flip, shinR = l2 * flip)
            } else {
                val v = target - joints.kneeR
                val worldDeg = Math.toDegrees(atan2(v.x.toDouble(), v.y.toDouble())).toFloat()
                pose.copy(shinR = (worldDeg - pose.thighR * flip) * flip)
            }
        }
    }

    private fun parseColor(hex: String, fallback: Int): Int =
        runCatching { Color.parseColor(hex) }.getOrDefault(fallback)

    private fun darken(argb: Int, factor: Float = 0.82f): Int {
        val r = ((Color.red(argb)) * factor).roundToInt().coerceIn(0, 255)
        val g = ((Color.green(argb)) * factor).roundToInt().coerceIn(0, 255)
        val b = ((Color.blue(argb)) * factor).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(argb), r, g, b)
    }

    private fun withAlpha(argb: Int, alphaScale: Float): Int =
        Color.argb((Color.alpha(argb) * alphaScale).roundToInt().coerceIn(0, 255), Color.red(argb), Color.green(argb), Color.blue(argb))

    private fun tintFilter(tintColor: Int?): ColorMatrixColorFilter? {
        tintColor ?: return null
        val r = Color.red(tintColor) / 255f
        val g = Color.green(tintColor) / 255f
        val b = Color.blue(tintColor) / 255f
        val m = ColorMatrix(
            floatArrayOf(
                0f, 0f, 0f, 0f, r * 255f,
                0f, 0f, 0f, 0f, g * 255f,
                0f, 0f, 0f, 0f, b * 255f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        return ColorMatrixColorFilter(m)
    }

    /** Renders the character onto [canvas] inside `[0..w] x [0..h]` sorted by part `zIndex`, with custom PNG/drawn parts or base rig. */
    fun drawCharacter(
        canvas: Canvas,
        spec: CharacterSpec,
        w: Float,
        h: Float,
        timeSec: Double,
        poseOverride: RigPose? = null,
        showRig: Boolean = false,
        activeJoint: JointId? = null,
        highlightPart: BonePartId? = null,
        alphaScale: Float = 1f,
        onionTintColor: Int? = null,
    ) {
        spec.frameAnim?.let { fa ->
            FrameAnimEngine.drawFrameAnimation(
                canvas = canvas,
                spec = fa,
                w = w,
                h = h,
                localSec = timeSec * spec.speed.coerceIn(0.3f, 2.5f),
                flipX = spec.appearance.flipX,
                alphaScale = alphaScale,
                tintColor = onionTintColor,
            )
            return
        }
        val (evaluatedPose, exprOverride) = if (poseOverride != null) {
            poseOverride to null
        } else {
            evaluatePose(spec, timeSec)
        }
        val joints = computeJoints(spec, evaluatedPose, w, h)
        val app = spec.appearance
        val unit = joints.scaleUnit
        val isCustom = app.archetype == "custom"
        val isStick = app.archetype == "stickman"
        val isChibi = app.archetype == "chibi"
        val flip = if (app.flipX) -1f else 1f

        val outlineCol = Color.argb((255 * alphaScale).roundToInt().coerceIn(0, 255), 20, 22, 30)
        val skin = withAlpha(parseColor(app.skinColor, 0xFFFFDBAC.toInt()), alphaScale)
        val hair = withAlpha(parseColor(app.hairColor, 0xFF232533.toInt()), alphaScale)
        val shirt = withAlpha(parseColor(app.shirtColor, 0xFF00CAE0.toInt()), alphaScale)
        val pants = withAlpha(parseColor(app.pantsColor, 0xFF28324A.toInt()), alphaScale)
        val shoe = withAlpha(parseColor(app.shoeColor, 0xFFFFFFFF.toInt()), alphaScale)
        val mannequinFill = Color.argb((210 * alphaScale).roundToInt().coerceIn(0, 255), 72, 82, 102)
        val mannequinStroke = Color.argb((220 * alphaScale).roundToInt().coerceIn(0, 255), 148, 166, 198)

        val outlineW = max(2f, unit * 0.013f)
        val limbOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = outlineCol
        }
        val limbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = outlineCol
            strokeWidth = outlineW
        }
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (255f * alphaScale).roundToInt().coerceIn(0, 255)
            colorFilter = tintFilter(onionTintColor)
        }

        val armThick = unit * when {
            isStick -> 0.028f
            isChibi -> 0.044f
            else -> 0.046f
        }
        val legThick = unit * when {
            isStick -> 0.030f
            isChibi -> 0.048f
            else -> 0.054f
        }

        // Ground shadow (skip for onion skin ghosts)
        if (onionTintColor == null) {
            val groundY = max(joints.footL.y, joints.footR.y) + legThick * 0.55f
            fillPaint.color = Color.argb((65 * alphaScale).roundToInt(), 0, 0, 0)
            canvas.drawOval(RectF(joints.hip.x - unit * 0.16f, groundY - unit * 0.02f, joints.hip.x + unit * 0.16f, groundY + unit * 0.025f), fillPaint)
        }

        fun drawLimb(a: Offset, b: Offset, thickness: Float, col: Int, strokeCol: Int = outlineCol) {
            if (!isStick) {
                limbOutline.color = strokeCol
                limbOutline.strokeWidth = thickness + outlineW * 2f
                canvas.drawLine(a.x, a.y, b.x, b.y, limbOutline)
            }
            limbFill.strokeWidth = thickness
            limbFill.color = col
            canvas.drawLine(a.x, a.y, b.x, b.y, limbFill)
        }

        fun drawMannequinBone(a: Offset, b: Offset, thickness: Float, highlighted: Boolean) {
            val stroke = if (highlighted) 0xFF00CAE0.toInt() else mannequinStroke
            limbOutline.color = stroke
            limbOutline.strokeWidth = thickness + outlineW * 2f
            canvas.drawLine(a.x, a.y, b.x, b.y, limbOutline)
            limbFill.strokeWidth = thickness
            limbFill.color = mannequinFill
            canvas.drawLine(a.x, a.y, b.x, b.y, limbFill)
        }

        fun drawFootShoe(knee: Offset, foot: Offset, legThick: Float, sideSign: Float) {
            val v = foot - knee
            val dirAngle = Math.toDegrees(atan2(v.y.toDouble(), v.x.toDouble())).toFloat()
            canvas.save()
            canvas.translate(foot.x, foot.y)
            val tilt = ((dirAngle - 90f) * 0.25f).coerceIn(-25f, 25f)
            canvas.rotate(tilt)
            val sw = legThick * 1.45f
            val sh = legThick * 0.72f
            val left = if (sideSign > 0f) -sw * 0.35f else -sw * 0.65f
            val rect = RectF(left, -sh * 0.45f, left + sw, sh * 0.55f)
            fillPaint.color = shoe
            canvas.drawRoundRect(rect, sh * 0.45f, sh * 0.45f, fillPaint)
            if (!isStick) canvas.drawRoundRect(rect, sh * 0.45f, sh * 0.45f, strokePaint)
            canvas.restore()
        }

        /** Renders a 512x512 custom PNG [bmp] mapped onto a downward-referenced limb bone from [start] to [end]. */
        fun drawCustomLimbBitmap(bmp: Bitmap, start: Offset, end: Offset, boneLen: Float, ps: PartArtSpec, highlighted: Boolean) {
            val v = end - start
            val deg = Math.toDegrees(atan2(-v.x.toDouble(), v.y.toDouble())).toFloat()
            val scaleFactor = (boneLen / 300f) * ps.scale
            val pxShift = -ps.pivotX * 512f
            val pyShift = -ps.pivotY * 512f
            canvas.save()
            canvas.translate(start.x, start.y)
            canvas.rotate(deg + ps.rotationDeg * flip)
            canvas.scale(flip, 1f)
            canvas.translate(ps.offsetX * boneLen, ps.offsetY * boneLen)
            canvas.scale(scaleFactor, scaleFactor)
            canvas.drawBitmap(bmp, -256f + pxShift, -110f + pyShift, bmpPaint)
            if (highlighted) {
                val hl = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 6f / scaleFactor.coerceAtLeast(0.1f)
                    color = 0xAA00CAE0.toInt()
                }
                canvas.drawRect(-230f + pxShift, -90f + pyShift, 230f + pxShift, 360f + pyShift, hl)
            }
            canvas.restore()
        }

        val sortedParts = BonePartId.entries.sortedBy { spec.partSpec(it).zIndex }
        for (part in sortedParts) {
            val ps = spec.partSpec(part)
            if (!ps.visible) continue
            val isHighlighted = (highlightPart == part) && onionTintColor == null
            val customBmp = CharacterArtCache.getBitmap(ps.imagePath)

            when (part) {
                BonePartId.UPPER_ARM_L -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.shoulderL, joints.elbowL, joints.upperArmLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.shoulderL, joints.elbowL, armThick, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.shoulderL, joints.elbowL, armThick, outlineCol)
                    } else {
                        drawLimb(joints.shoulderL, joints.elbowL, armThick, darken(shirt, 0.88f))
                    }
                }
                BonePartId.FOREARM_L -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.elbowL, joints.handL, joints.forearmLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.elbowL, joints.handL, armThick * 0.88f, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.elbowL, joints.handL, armThick, outlineCol)
                    } else {
                        drawLimb(joints.elbowL, joints.handL, armThick * 0.88f, darken(skin, 0.93f))
                        fillPaint.color = darken(skin, 0.93f)
                        canvas.drawCircle(joints.handL.x, joints.handL.y, armThick * 0.56f, fillPaint)
                        canvas.drawCircle(joints.handL.x, joints.handL.y, armThick * 0.56f, strokePaint)
                    }
                }
                BonePartId.UPPER_ARM_R -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.shoulderR, joints.elbowR, joints.upperArmLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.shoulderR, joints.elbowR, armThick, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.shoulderR, joints.elbowR, armThick, outlineCol)
                    } else {
                        drawLimb(joints.shoulderR, joints.elbowR, armThick, shirt)
                    }
                }
                BonePartId.FOREARM_R -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.elbowR, joints.handR, joints.forearmLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.elbowR, joints.handR, armThick * 0.88f, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.elbowR, joints.handR, armThick, outlineCol)
                    } else {
                        drawLimb(joints.elbowR, joints.handR, armThick * 0.88f, skin)
                        fillPaint.color = skin
                        canvas.drawCircle(joints.handR.x, joints.handR.y, armThick * 0.56f, fillPaint)
                        canvas.drawCircle(joints.handR.x, joints.handR.y, armThick * 0.56f, strokePaint)
                    }
                }
                BonePartId.THIGH_L -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.hipL, joints.kneeL, joints.thighLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.hipL, joints.kneeL, legThick, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.hipL, joints.kneeL, legThick, outlineCol)
                    } else {
                        drawLimb(joints.hipL, joints.kneeL, legThick, darken(pants, 0.88f))
                    }
                }
                BonePartId.SHIN_L -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.kneeL, joints.footL, joints.shinLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.kneeL, joints.footL, legThick * 0.90f, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.kneeL, joints.footL, legThick, outlineCol)
                        drawFootShoe(joints.kneeL, joints.footL, legThick, -1f * flip)
                    } else {
                        drawLimb(joints.kneeL, joints.footL, legThick * 0.92f, darken(pants, 0.85f))
                        drawFootShoe(joints.kneeL, joints.footL, legThick, -1f * flip)
                    }
                }
                BonePartId.THIGH_R -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.hipR, joints.kneeR, joints.thighLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.hipR, joints.kneeR, legThick, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.hipR, joints.kneeR, legThick, outlineCol)
                    } else {
                        drawLimb(joints.hipR, joints.kneeR, legThick, pants)
                    }
                }
                BonePartId.SHIN_R -> {
                    if (customBmp != null) {
                        drawCustomLimbBitmap(customBmp, joints.kneeR, joints.footR, joints.shinLen, ps, isHighlighted)
                    } else if (isCustom) {
                        drawMannequinBone(joints.kneeR, joints.footR, legThick * 0.90f, isHighlighted)
                    } else if (isStick) {
                        drawLimb(joints.kneeR, joints.footR, legThick, outlineCol)
                        drawFootShoe(joints.kneeR, joints.footR, legThick, 1f * flip)
                    } else {
                        drawLimb(joints.kneeR, joints.footR, legThick * 0.92f, pants)
                        drawFootShoe(joints.kneeR, joints.footR, legThick, 1f * flip)
                    }
                }
                BonePartId.TORSO -> {
                    val torsoV = joints.shoulderCenter - joints.hip
                    val torsoDeg = Math.toDegrees(atan2(torsoV.x.toDouble(), (-torsoV.y).toDouble())).toFloat()
                    if (customBmp != null) {
                        val scaleFactor = (joints.torsoLen / 310f) * ps.scale
                        val pxShift = -ps.pivotX * 512f
                        val pyShift = -ps.pivotY * 512f
                        canvas.save()
                        canvas.translate(joints.hip.x, joints.hip.y)
                        canvas.rotate(torsoDeg + ps.rotationDeg * flip)
                        canvas.scale(flip, 1f)
                        canvas.translate(ps.offsetX * joints.torsoLen, ps.offsetY * joints.torsoLen)
                        canvas.scale(scaleFactor, scaleFactor)
                        canvas.drawBitmap(customBmp, -256f + pxShift, -420f + pyShift, bmpPaint)
                        if (isHighlighted) {
                            val hl = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                style = Paint.Style.STROKE
                                strokeWidth = 6f / scaleFactor.coerceAtLeast(0.1f)
                                color = 0xAA00CAE0.toInt()
                            }
                            canvas.drawRect(-220f + pxShift, -400f + pyShift, 220f + pxShift, 60f + pyShift, hl)
                        }
                        canvas.restore()
                    } else if (isCustom) {
                        val topHalf = unit * 0.092f
                        val botHalf = unit * 0.068f
                        canvas.save()
                        canvas.translate(joints.hip.x, joints.hip.y)
                        canvas.rotate(torsoDeg)
                        val bodyPath = Path().apply {
                            moveTo(-botHalf, 0f)
                            lineTo(-topHalf, -joints.torsoLen)
                            quadTo(0f, -joints.torsoLen - unit * 0.02f, topHalf, -joints.torsoLen)
                            lineTo(botHalf, 0f)
                            quadTo(0f, unit * 0.024f, -botHalf, 0f)
                            close()
                        }
                        fillPaint.color = mannequinFill
                        canvas.drawPath(bodyPath, fillPaint)
                        val st = Paint(strokePaint).apply { color = if (isHighlighted) 0xFF00CAE0.toInt() else mannequinStroke }
                        canvas.drawPath(bodyPath, st)
                        canvas.restore()
                    } else if (isStick) {
                        drawLimb(joints.hip, joints.shoulderCenter, armThick * 1.15f, outlineCol)
                        drawLimb(joints.shoulderL, joints.shoulderR, armThick * 0.95f, outlineCol)
                    } else {
                        val topHalf = unit * if (isChibi) 0.086f else 0.102f
                        val botHalf = unit * if (isChibi) 0.068f else 0.078f
                        canvas.save()
                        canvas.translate(joints.hip.x, joints.hip.y)
                        canvas.rotate(torsoDeg)
                        val bodyPath = Path().apply {
                            moveTo(-botHalf, 0f)
                            lineTo(-topHalf, -joints.torsoLen)
                            quadTo(0f, -joints.torsoLen - unit * 0.025f, topHalf, -joints.torsoLen)
                            lineTo(botHalf, 0f)
                            quadTo(0f, unit * 0.028f, -botHalf, 0f)
                            close()
                        }
                        fillPaint.color = shirt
                        canvas.drawPath(bodyPath, fillPaint)
                        fillPaint.color = darken(shirt, 0.84f)
                        canvas.drawOval(RectF(-topHalf * 0.42f, -joints.torsoLen - unit * 0.01f, topHalf * 0.42f, -joints.torsoLen + unit * 0.028f), fillPaint)
                        canvas.drawPath(bodyPath, strokePaint)
                        canvas.restore()
                        drawLimb(joints.shoulderCenter, joints.neck, unit * 0.042f, darken(skin, 0.92f))
                    }
                }
                BonePartId.HEAD -> {
                    val headV = joints.headTop - joints.headCenter
                    val headDeg = Math.toDegrees(atan2(headV.x.toDouble(), (-headV.y).toDouble())).toFloat()
                    val r = joints.headRadius
                    canvas.save()
                    canvas.translate(joints.headCenter.x, joints.headCenter.y)
                    canvas.rotate(headDeg)
                    if (customBmp != null) {
                        val scaleFactor = (r / 154f) * ps.scale
                        val pxShift = -ps.pivotX * 512f
                        val pyShift = -ps.pivotY * 512f
                        canvas.save()
                        canvas.rotate(ps.rotationDeg * flip)
                        canvas.scale(flip, 1f)
                        canvas.translate(ps.offsetX * r * 2f, ps.offsetY * r * 2f)
                        canvas.scale(scaleFactor, scaleFactor)
                        canvas.drawBitmap(customBmp, -256f + pxShift, -256f + pyShift, bmpPaint)
                        if (isHighlighted) {
                            val hl = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                style = Paint.Style.STROKE
                                strokeWidth = 6f / scaleFactor.coerceAtLeast(0.1f)
                                color = 0xAA00CAE0.toInt()
                            }
                            canvas.drawCircle(pxShift, pyShift, 200f, hl)
                        }
                        canvas.restore()
                    } else if (isCustom) {
                        fillPaint.color = mannequinFill
                        canvas.drawCircle(0f, 0f, r, fillPaint)
                        val st = Paint(strokePaint).apply { color = if (isHighlighted) 0xFF00CAE0.toInt() else mannequinStroke }
                        canvas.drawCircle(0f, 0f, r, st)
                    } else {
                        if (app.hairStyle == "ponytail" && !isStick) {
                            fillPaint.color = darken(hair, 0.88f)
                            val tail = Path().apply {
                                moveTo(-r * 0.72f * flip, -r * 0.35f)
                                cubicTo(-r * 1.45f * flip, -r * 0.25f, -r * 1.5f * flip, r * 0.6f, -r * 0.9f * flip, r * 0.88f)
                                cubicTo(-r * 0.95f * flip, r * 0.35f, -r * 0.78f * flip, -r * 0.05f, -r * 0.65f * flip, -r * 0.1f)
                                close()
                            }
                            canvas.drawPath(tail, fillPaint)
                            canvas.drawPath(tail, strokePaint)
                        }
                        fillPaint.color = if (isStick) withAlpha(Color.WHITE, alphaScale) else skin
                        canvas.drawCircle(0f, 0f, r, fillPaint)
                        if (isChibi) {
                            fillPaint.color = Color.argb((75 * alphaScale).roundToInt(), 255, 110, 130)
                            canvas.drawOval(RectF(-r * 0.62f, r * 0.12f, -r * 0.30f, r * 0.30f), fillPaint)
                            canvas.drawOval(RectF(r * 0.30f, r * 0.12f, r * 0.62f, r * 0.30f), fillPaint)
                        }
                        canvas.drawCircle(0f, 0f, r, strokePaint)
                        drawHair(canvas, r, app.hairStyle, hair, shirt, flip, fillPaint, strokePaint, isStick)
                    }

                    // Optional animated face overlay
                    val drawFaceOverlay = when {
                        app.faceOverlayMode == "none" -> false
                        app.faceOverlayMode == "auto" -> true
                        else -> customBmp == null && !isCustom
                    }
                    if (drawFaceOverlay) {
                        val activeExpr = exprOverride ?: app.expression
                        val blinkClosed = app.autoBlink && ((timeSec % 3.2) > 3.07)
                        val lipSyncOpen = evaluateLipSyncOpenness(spec, timeSec)
                        drawFace(canvas, r, activeExpr, blinkClosed, timeSec, flip, alphaScale, outlineCol, fillPaint, strokePaint, lipSyncOpen)
                    }
                    canvas.restore()
                }
                BonePartId.PROP -> {
                    if (customBmp != null) {
                        val (anchor, attachDeg) = when (ps.attach) {
                            "hand_l" -> {
                                val v = joints.handL - joints.elbowL
                                joints.handL to Math.toDegrees(atan2(-v.x.toDouble(), v.y.toDouble())).toFloat()
                            }
                            "head" -> {
                                val v = joints.headTop - joints.headCenter
                                joints.headCenter to Math.toDegrees(atan2(v.x.toDouble(), (-v.y).toDouble())).toFloat()
                            }
                            "torso" -> {
                                val v = joints.shoulderCenter - joints.hip
                                (joints.hip + v * 0.55f) to Math.toDegrees(atan2(v.x.toDouble(), (-v.y).toDouble())).toFloat()
                            }
                            else -> {
                                val v = joints.handR - joints.elbowR
                                joints.handR to Math.toDegrees(atan2(-v.x.toDouble(), v.y.toDouble())).toFloat()
                            }
                        }
                        val propSize = unit * 0.28f
                        val scaleFactor = (propSize / 300f) * ps.scale
                        val pxShift = -ps.pivotX * 512f
                        val pyShift = -ps.pivotY * 512f
                        canvas.save()
                        canvas.translate(anchor.x, anchor.y)
                        canvas.rotate(attachDeg + ps.rotationDeg * flip)
                        canvas.scale(flip, 1f)
                        canvas.translate(ps.offsetX * propSize, ps.offsetY * propSize)
                        canvas.scale(scaleFactor, scaleFactor)
                        canvas.drawBitmap(customBmp, -256f + pxShift, -256f + pyShift, bmpPaint)
                        if (isHighlighted) {
                            val hl = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                style = Paint.Style.STROKE
                                strokeWidth = 6f / scaleFactor.coerceAtLeast(0.1f)
                                color = 0xAA00CAE0.toInt()
                            }
                            canvas.drawRect(-220f + pxShift, -220f + pyShift, 220f + pxShift, 220f + pyShift, hl)
                        }
                        canvas.restore()
                    }
                }
            }
        }

        // Optional interactive rig skeleton & draggable joint dots
        if (showRig) {
            val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, unit * 0.009f)
                color = 0xCC00CAE0.toInt()
                pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
            }
            val links = listOf(
                joints.hip to joints.shoulderCenter,
                joints.shoulderCenter to joints.headTop,
                joints.shoulderL to joints.elbowL,
                joints.elbowL to joints.handL,
                joints.shoulderR to joints.elbowR,
                joints.elbowR to joints.handR,
                joints.hipL to joints.kneeL,
                joints.kneeL to joints.footL,
                joints.hipR to joints.kneeR,
                joints.kneeR to joints.footR,
            )
            links.forEach { (a, b) -> canvas.drawLine(a.x, a.y, b.x, b.y, bonePaint) }

            val handleOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
            val handleInner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val baseR = max(8f, unit * 0.030f)
            joints.handlePoints().forEach { (jid, pt) ->
                val selected = jid == activeJoint
                val hr = if (selected) baseR * 1.35f else baseR
                handleInner.color = if (selected) 0xFFFFD60A.toInt() else 0xFF00CAE0.toInt()
                canvas.drawCircle(pt.x, pt.y, hr + 3f, handleOuter)
                canvas.drawCircle(pt.x, pt.y, hr, handleInner)
            }
        }
    }

    /** Returns the world canvas anchor point around which [part] rotates. */
    fun partPivotAnchor(spec: CharacterSpec, pose: RigPose, part: BonePartId, w: Float, h: Float): Offset {
        val j = computeJoints(spec, pose, w, h)
        return when (part) {
            BonePartId.HEAD -> j.headCenter
            BonePartId.TORSO -> j.hip
            BonePartId.UPPER_ARM_L -> j.shoulderL
            BonePartId.FOREARM_L -> j.elbowL
            BonePartId.UPPER_ARM_R -> j.shoulderR
            BonePartId.FOREARM_R -> j.elbowR
            BonePartId.THIGH_L -> j.hipL
            BonePartId.SHIN_L -> j.kneeL
            BonePartId.THIGH_R -> j.hipR
            BonePartId.SHIN_R -> j.kneeR
            BonePartId.PROP -> when (spec.partSpec(BonePartId.PROP).attach) {
                "hand_l" -> j.handL
                "head" -> j.headCenter
                "torso" -> j.hip + (j.shoulderCenter - j.hip) * 0.55f
                else -> j.handR
            }
        }
    }

    private fun drawHair(
        canvas: Canvas,
        r: Float,
        style: String,
        hairColor: Int,
        accentColor: Int,
        flip: Float,
        fill: Paint,
        stroke: Paint,
        isStick: Boolean,
    ) {
        if (style == "bald") return
        fill.color = hairColor
        when (style) {
            "short" -> {
                val p = Path().apply {
                    moveTo(-r * 0.96f, -r * 0.12f)
                    cubicTo(-r * 1.02f, -r * 1.15f, r * 1.02f, -r * 1.15f, r * 0.96f, -r * 0.12f)
                    quadTo(r * 0.35f, -r * 0.45f, 0f, -r * 0.32f)
                    quadTo(-r * 0.45f, -r * 0.45f, -r * 0.96f, -r * 0.12f)
                    close()
                }
                canvas.drawPath(p, fill)
                if (!isStick) canvas.drawPath(p, stroke)
            }
            "spiky" -> {
                val p = Path().apply {
                    moveTo(-r * 0.96f, -r * 0.15f)
                    lineTo(-r * 0.90f, -r * 0.85f)
                    lineTo(-r * 0.48f, -r * 0.68f)
                    lineTo(-r * 0.18f, -r * 1.26f)
                    lineTo(r * 0.14f, -r * 0.78f)
                    lineTo(r * 0.52f, -r * 1.16f)
                    lineTo(r * 0.68f, -r * 0.65f)
                    lineTo(r * 1.02f, -r * 0.78f)
                    lineTo(r * 0.95f, -r * 0.15f)
                    quadTo(0f, -r * 0.48f, -r * 0.96f, -r * 0.15f)
                    close()
                }
                canvas.drawPath(p, fill)
                if (!isStick) canvas.drawPath(p, stroke)
            }
            "bob" -> {
                val p = Path().apply {
                    moveTo(-r * 1.08f, r * 0.55f)
                    cubicTo(-r * 1.18f, -r * 1.25f, r * 1.18f, -r * 1.25f, r * 1.08f, r * 0.55f)
                    lineTo(r * 0.84f, r * 0.32f)
                    cubicTo(r * 0.72f, -r * 0.38f, -r * 0.72f, -r * 0.38f, -r * 0.84f, r * 0.32f)
                    close()
                }
                canvas.drawPath(p, fill)
                if (!isStick) canvas.drawPath(p, stroke)
            }
            "ponytail" -> {
                val bangs = Path().apply {
                    moveTo(-r * 0.96f, -r * 0.15f)
                    cubicTo(-r * 0.95f, -r * 1.12f, r * 0.95f, -r * 1.12f, r * 0.96f, -r * 0.15f)
                    quadTo(0f, -r * 0.42f, -r * 0.96f, -r * 0.15f)
                    close()
                }
                canvas.drawPath(bangs, fill)
                if (!isStick) canvas.drawPath(bangs, stroke)
            }
            "cap" -> {
                val crown = Path().apply {
                    moveTo(-r * 0.98f, -r * 0.18f)
                    cubicTo(-r * 0.96f, -r * 1.18f, r * 0.96f, -r * 1.18f, r * 0.98f, -r * 0.18f)
                    close()
                }
                fill.color = accentColor
                canvas.drawPath(crown, fill)
                canvas.drawPath(crown, stroke)
                val brim = Path().apply {
                    moveTo(-r * 0.98f, -r * 0.18f)
                    lineTo(r * 1.32f * flip, -r * 0.08f)
                    lineTo(r * 0.85f * flip, -r * 0.25f)
                    lineTo(-r * 0.98f, -r * 0.25f)
                    close()
                }
                fill.color = hairColor
                canvas.drawPath(brim, fill)
                canvas.drawPath(brim, stroke)
            }
        }
    }

    fun evaluateLipSyncOpenness(spec: CharacterSpec, timeSec: Double): Float? {
        if (!spec.lipSyncEnabled || spec.lipSyncPeaks.isEmpty()) return null
        val peaks = spec.lipSyncPeaks
        val dur = spec.loopDurationSec.toDouble().coerceAtLeast(0.4)
        val norm = ((max(0.0, timeSec) % dur) / dur).toFloat().coerceIn(0f, 1f)
        val fIdx = norm * (peaks.size - 1).coerceAtLeast(1)
        val i0 = fIdx.toInt().coerceIn(0, peaks.lastIndex)
        val i1 = (i0 + 1).coerceAtMost(peaks.lastIndex)
        val frac = fIdx - i0
        val raw = (peaks[i0] + (peaks[i1] - peaks[i0]) * frac).coerceIn(0f, 1f)
        return if (raw <= 0.14f) 0.04f else ((raw - 0.14f) / 0.86f).coerceIn(0.08f, 1f)
    }

    private fun drawFace(
        canvas: Canvas,
        r: Float,
        expression: String,
        blinkClosed: Boolean,
        timeSec: Double,
        flip: Float,
        alphaScale: Float,
        ink: Int,
        fill: Paint,
        stroke: Paint,
        lipSyncOpen: Float? = null,
    ) {
        val lookShift = r * 0.08f * flip
        val eyeY = -r * 0.02f
        val eyeOffsetX = r * 0.34f
        val eyeR = r * 0.115f

        val browPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = ink
            strokeWidth = max(2f, r * 0.085f)
        }

        if (expression == "cool") {
            val gW = r * 0.34f
            val gH = r * 0.22f
            val yTop = eyeY - gH * 0.45f
            val yBot = eyeY + gH * 0.55f
            fill.color = Color.argb((240 * alphaScale).roundToInt(), 18, 20, 28)
            val leftRect = RectF(-eyeOffsetX - gW * 0.55f + lookShift, yTop, -eyeOffsetX + gW * 0.55f + lookShift, yBot)
            val rightRect = RectF(eyeOffsetX - gW * 0.55f + lookShift, yTop, eyeOffsetX + gW * 0.55f + lookShift, yBot)
            canvas.drawRoundRect(leftRect, gH * 0.25f, gH * 0.25f, fill)
            canvas.drawRoundRect(rightRect, gH * 0.25f, gH * 0.25f, fill)
            canvas.drawLine(leftRect.right, eyeY, rightRect.left, eyeY, browPaint)
            val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb((120 * alphaScale).roundToInt(), 255, 255, 255)
                strokeWidth = max(2f, r * 0.05f)
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(leftRect.left + gW * 0.2f, yTop + gH * 0.25f, leftRect.left + gW * 0.45f, yBot - gH * 0.25f, sheen)
            canvas.drawLine(rightRect.left + gW * 0.2f, yTop + gH * 0.25f, rightRect.left + gW * 0.45f, yBot - gH * 0.25f, sheen)
        } else {
            val leftEyeClosed = blinkClosed
            val rightEyeClosed = blinkClosed || expression == "wink"

            fun drawEye(cx: Float, closed: Boolean) {
                if (closed) {
                    val arc = Path().apply {
                        moveTo(cx - eyeR, eyeY)
                        quadTo(cx, eyeY + eyeR * 0.65f, cx + eyeR, eyeY)
                    }
                    canvas.drawPath(arc, browPaint)
                } else {
                    fill.color = ink
                    canvas.drawOval(RectF(cx - eyeR * 0.85f, eyeY - eyeR * 1.15f, cx + eyeR * 0.85f, eyeY + eyeR * 1.15f), fill)
                    fill.color = Color.argb((235 * alphaScale).roundToInt(), 255, 255, 255)
                    canvas.drawCircle(cx - eyeR * 0.25f, eyeY - eyeR * 0.35f, eyeR * 0.34f, fill)
                }
            }
            drawEye(-eyeOffsetX + lookShift, leftEyeClosed)
            drawEye(eyeOffsetX + lookShift, rightEyeClosed)

            val browY = eyeY - r * 0.24f
            if (expression == "angry") {
                canvas.drawLine(-eyeOffsetX - r * 0.14f + lookShift, browY - r * 0.04f, -eyeOffsetX + r * 0.12f + lookShift, browY + r * 0.08f, browPaint)
                canvas.drawLine(eyeOffsetX - r * 0.12f + lookShift, browY + r * 0.08f, eyeOffsetX + r * 0.14f + lookShift, browY - r * 0.04f, browPaint)
            } else if (expression == "surprised") {
                canvas.drawLine(-eyeOffsetX - r * 0.12f + lookShift, browY - r * 0.08f, -eyeOffsetX + r * 0.12f + lookShift, browY - r * 0.10f, browPaint)
                canvas.drawLine(eyeOffsetX - r * 0.12f + lookShift, browY - r * 0.10f, eyeOffsetX + r * 0.12f + lookShift, browY - r * 0.08f, browPaint)
            }
        }

        val mouthY = r * 0.34f
        val mx = lookShift * 0.8f
        browPaint.color = ink
        browPaint.strokeWidth = max(2f, r * 0.08f)
        if (lipSyncOpen != null) {
            if (lipSyncOpen <= 0.12f) {
                val smile = Path().apply {
                    moveTo(mx - r * 0.19f, mouthY - r * 0.02f)
                    quadTo(mx, mouthY + r * 0.11f, mx + r * 0.19f, mouthY - r * 0.02f)
                }
                canvas.drawPath(smile, browPaint)
            } else {
                fill.color = Color.argb((240 * alphaScale).roundToInt(), 180, 45, 70)
                val mh = r * (0.04f + lipSyncOpen * 0.18f)
                val mw = r * (0.14f + lipSyncOpen * 0.08f)
                canvas.drawOval(RectF(mx - mw, mouthY - mh * 0.5f, mx + mw, mouthY + mh), fill)
                canvas.drawOval(RectF(mx - mw, mouthY - mh * 0.5f, mx + mw, mouthY + mh), browPaint)
            }
            return
        }
        when (expression) {
            "talk" -> {
                val open = (0.35f + 0.65f * abs(sin(timeSec * 12.0)).toFloat())
                fill.color = Color.argb((240 * alphaScale).roundToInt(), 180, 45, 70)
                val mh = r * (0.07f + open * 0.14f)
                val mw = r * 0.20f
                canvas.drawOval(RectF(mx - mw, mouthY - mh * 0.5f, mx + mw, mouthY + mh), fill)
                canvas.drawOval(RectF(mx - mw, mouthY - mh * 0.5f, mx + mw, mouthY + mh), browPaint)
            }
            "surprised" -> {
                fill.color = Color.argb((240 * alphaScale).roundToInt(), 180, 45, 70)
                canvas.drawOval(RectF(mx - r * 0.13f, mouthY - r * 0.10f, mx + r * 0.13f, mouthY + r * 0.18f), fill)
                canvas.drawOval(RectF(mx - r * 0.13f, mouthY - r * 0.10f, mx + r * 0.13f, mouthY + r * 0.18f), browPaint)
            }
            "angry" -> {
                val m = Path().apply {
                    moveTo(mx - r * 0.20f, mouthY + r * 0.08f)
                    quadTo(mx, mouthY - r * 0.08f, mx + r * 0.20f, mouthY + r * 0.08f)
                }
                canvas.drawPath(m, browPaint)
            }
            else -> {
                val smile = Path().apply {
                    moveTo(mx - r * 0.22f, mouthY - r * 0.03f)
                    quadTo(mx, mouthY + r * 0.20f, mx + r * 0.22f, mouthY - r * 0.03f)
                }
                canvas.drawPath(smile, browPaint)
            }
        }
    }

    /** Renders a [clip] (`kind == "character"`) to an ARGB_8888 Bitmap for GPU/CPU compositing. */
    fun renderClipBitmap(clip: JSONObject, frameW: Int, frameH: Int, localSec: Double): Bitmap {
        val spec = CharacterSpec.fromJson(clip.optJSONObject("character"))
        val fa = spec.frameAnim
        if (fa != null) {
            val targetLong = (min(frameW, frameH) * 0.68f).roundToInt().coerceIn(256, 680)
            val aw = fa.canvasW.toFloat()
            val ah = fa.canvasH.toFloat()
            val scale = targetLong / max(aw, ah)
            val outW = (aw * scale).roundToInt().coerceAtLeast(128)
            val outH = (ah * scale).roundToInt().coerceAtLeast(128)
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            drawCharacter(c, spec, outW.toFloat(), outH.toFloat(), localSec)
            return bmp
        }
        val size = (min(frameW, frameH) * 0.58f).roundToInt().coerceIn(192, 640)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawCharacter(c, spec, size.toFloat(), size.toFloat(), localSec)
        return bmp
    }
}

/** Persistent device library of custom user-created characters (`filesDir/characters.json`). */
object CharacterStore {
    private const val FILE_NAME = "characters.json"
    val version = mutableIntStateOf(0)

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    /** Optional base rig templates (never forced on first launch; available via Templates picker). */
    fun starterTemplates(): List<CharacterSpec> = listOf(
        CharacterSpec(
            id = "tpl-hero",
            name = "Hero Base",
            appearance = CharacterAppearance(
                archetype = "hero",
                skinColor = "#ffdbac",
                hairStyle = "spiky",
                hairColor = "#232533",
                shirtColor = "#00cae0",
                pantsColor = "#28324a",
                shoeColor = "#ffffff",
                expression = "happy",
                faceOverlayMode = "auto",
            ),
            motionPreset = "idle",
            speed = 1.0f,
        ),
        CharacterSpec(
            id = "tpl-chibi",
            name = "Chibi Base",
            appearance = CharacterAppearance(
                archetype = "chibi",
                skinColor = "#f1c27d",
                hairStyle = "ponytail",
                hairColor = "#5e2b5c",
                shirtColor = "#ff3b5c",
                pantsColor = "#232533",
                shoeColor = "#ffd60a",
                expression = "wink",
                faceOverlayMode = "auto",
            ),
            motionPreset = "idle",
            speed = 1.0f,
        ),
        CharacterSpec(
            id = "tpl-stick",
            name = "Stickman Base",
            appearance = CharacterAppearance(
                archetype = "stickman",
                skinColor = "#ffffff",
                hairStyle = "bald",
                hairColor = "#191b22",
                shirtColor = "#ffd60a",
                pantsColor = "#191b22",
                shoeColor = "#00cae0",
                expression = "happy",
                faceOverlayMode = "auto",
            ),
            motionPreset = "idle",
            speed = 1.0f,
        ),
    )

    private fun writeAll(context: Context, list: List<CharacterSpec>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        runCatching { file(context).writeText(arr.toString()) }
        version.intValue++
    }

    fun loadAll(context: Context): List<CharacterSpec> {
        FrameAnimEngine.init(context)
        val f = file(context)
        if (!f.exists()) return emptyList()
        val raw = runCatching { f.readText() }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(CharacterSpec::fromJson) }
    }

    fun findById(context: Context, id: String): CharacterSpec? =
        loadAll(context).firstOrNull { it.id == id }

    fun save(context: Context, spec: CharacterSpec): CharacterSpec {
        FrameAnimEngine.init(context)
        val resolvedSpec = if (spec.frameAnim != null) {
            val dir = FrameAnimEngine.animDir(context, spec.frameAnim.animDirId)
            spec.copy(frameAnim = spec.frameAnim.copy(animDirPath = dir.absolutePath))
        } else {
            spec
        }
        val list = loadAll(context).toMutableList()
        val idx = list.indexOfFirst { it.id == resolvedSpec.id }
        if (idx >= 0) list[idx] = resolvedSpec else list.add(0, resolvedSpec)
        writeAll(context, list)
        return resolvedSpec
    }

    fun duplicate(context: Context, src: CharacterSpec): CharacterSpec {
        FrameAnimEngine.init(context)
        val newId = "char-${UUID.randomUUID().toString().take(8)}"
        val copiedParts = CharacterArtCache.copyCharacterParts(context, src, newId)
        val copiedFrameAnim = src.frameAnim?.let { fa ->
            val newFaId = "fa-${UUID.randomUUID().toString().take(8)}"
            FrameAnimEngine.copyAnimDir(context, fa.animDirId, newFaId)
            val newDir = FrameAnimEngine.animDir(context, newFaId)
            val newAudioPath = if (fa.audioPath.isNotBlank()) {
                val copiedAudio = File(newDir, File(fa.audioPath).name)
                if (copiedAudio.exists()) copiedAudio.absolutePath else ""
            } else {
                ""
            }
            fa.copy(animDirId = newFaId, animDirPath = newDir.absolutePath, audioPath = newAudioPath)
        }
        val copiedRigAudio = if (src.rigAudioPath.isNotBlank() && File(src.rigAudioPath).exists()) {
            val newDir = File(context.applicationContext.filesDir, "character_parts/$newId").apply { mkdirs() }
            val dstFile = File(newDir, File(src.rigAudioPath).name)
            runCatching { File(src.rigAudioPath).copyTo(dstFile, overwrite = true) }
            if (dstFile.exists()) dstFile.absolutePath else ""
        } else {
            ""
        }
        val dup = src.copy(
            id = newId,
            name = "${src.name} copy",
            frameAnim = copiedFrameAnim,
            parts = copiedParts,
            rigAudioPath = copiedRigAudio,
            rigAudioTitle = if (copiedRigAudio.isNotBlank()) src.rigAudioTitle else "",
        )
        return save(context, dup)
    }

    fun delete(context: Context, id: String) {
        FrameAnimEngine.init(context)
        val existing = loadAll(context)
        val target = existing.firstOrNull { it.id == id }
        val list = existing.filterNot { it.id == id }
        CharacterArtCache.deleteCharacterDir(context, id)
        target?.frameAnim?.let { FrameAnimEngine.deleteAnimDir(context, it.animDirId) }
        writeAll(context, list)
    }
}
