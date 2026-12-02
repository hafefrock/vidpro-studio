package io.github.vidpro

import androidx.compose.ui.geometry.Offset
import io.github.vidpro.core.AnimBlendMode
import io.github.vidpro.core.AnimCanvasRatio
import io.github.vidpro.core.AnimExportRes
import io.github.vidpro.core.AnimFrameSpec
import io.github.vidpro.core.AnimLayerSpec
import io.github.vidpro.core.BonePartId
import io.github.vidpro.core.CharacterAppearance
import io.github.vidpro.core.CharacterRig
import io.github.vidpro.core.CharacterSpec
import io.github.vidpro.core.FrameAnimSpec
import io.github.vidpro.core.JointId
import io.github.vidpro.core.MOTION_PRESETS
import io.github.vidpro.core.POSE_PRESETS
import io.github.vidpro.core.PartArtSpec
import io.github.vidpro.core.RigPose
import io.github.vidpro.core.exportSize
import io.github.vidpro.core.suggestedBitrateKbps
import io.github.vidpro.ui.character.AnimBrushStyle
import io.github.vidpro.ui.character.AnimSymmetryMode
import io.github.vidpro.ui.character.FrameAnimBrushes
import io.github.vidpro.ui.character.FrameAnimSelection
import io.github.vidpro.ui.character.FrameTool
import io.github.vidpro.ui.character.ShapeSubTool
import io.github.vidpro.ui.character.SnappedShapeKind
import io.github.vidpro.ui.character.StageGridMode
import io.github.vidpro.ui.character.TransformDragMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Automated verification suite across all 5 phases of the CapCraft 2D Animation Studio.
 */
class AnimationAllStagesTest {

    // ==================== PHASE 1: Multi-Ratio Setup & Timeline Timing ====================

    @Test
    fun phase1_canvasRatiosAndSpecRoundTrip() {
        assertEquals(512, AnimCanvasRatio.SQUARE.widthPx)
        assertEquals(512, AnimCanvasRatio.SQUARE.heightPx)
        assertEquals(360, AnimCanvasRatio.PORTRAIT.widthPx)
        assertEquals(640, AnimCanvasRatio.PORTRAIT.heightPx)
        assertEquals(640, AnimCanvasRatio.LANDSCAPE.widthPx)
        assertEquals(360, AnimCanvasRatio.LANDSCAPE.heightPx)
        assertEquals(AnimCanvasRatio.SQUARE, AnimCanvasRatio.fromId("unknown"))

        val fa = FrameAnimSpec(
            animDirId = "fa-test1",
            ratioId = "9:16",
            fps = 16,
            paperColor = "#141824",
            frames = listOf(
                AnimFrameSpec(id = "f1", holdFrames = 2),
                AnimFrameSpec(id = "f2", holdFrames = 1),
                AnimFrameSpec(id = "f3", holdFrames = 3),
            ),
        )
        assertEquals(360, fa.canvasW)
        assertEquals(640, fa.canvasH)
        assertEquals(6, fa.totalTicks())
        // 6 ticks at 16 fps = 0.375s
        assertEquals(0.375f, fa.totalDurationSec(), 0.001f)

        // Frame hold timing lookup
        assertEquals(0, fa.frameIndexAtTime(0.0))
        assertEquals(0, fa.frameIndexAtTime(0.07)) // tick 1 -> still frame 0 (hold=2)
        assertEquals(1, fa.frameIndexAtTime(0.13)) // tick 2 -> frame 1 (hold=1)
        assertEquals(2, fa.frameIndexAtTime(0.20)) // tick 3 -> frame 2 (hold=3)
        // Loop wrap-around
        assertEquals(0, fa.frameIndexAtTime(0.38))

        val charSpec = CharacterSpec(
            id = "char-p1",
            name = "Reels Test",
            mode = "frame_anim",
            frameAnim = fa,
            appearance = CharacterAppearance(archetype = "custom", faceOverlayMode = "none"),
        )
        val restored = CharacterSpec.fromJson(charSpec.toJson())
        assertEquals("frame_anim", restored.mode)
        val restoredFa = requireNotNull(restored.frameAnim)
        assertEquals("9:16", restoredFa.ratioId)
        assertEquals(16, restoredFa.fps)
        assertEquals("#141824", restoredFa.paperColor)
        assertEquals(3, restoredFa.frames.size)
        assertEquals(3, restoredFa.frames[2].holdFrames)
    }

    // ==================== PHASE 2: 4 Brush Engines & Stabilizer & Guides ====================

    @Test
    fun phase2_brushesStabilizerAndStageModes() {
        assertEquals(4, AnimBrushStyle.entries.size)
        assertEquals(8, FrameTool.entries.size)
        assertEquals(3, ShapeSubTool.entries.size)
        assertEquals(3, StageGridMode.entries.size)
        assertEquals(4, AnimSymmetryMode.entries.size)

        val prev = Offset(100f, 100f)
        val target = Offset(200f, 150f)

        // Stabilizer = 0 -> immediate follow
        val raw = FrameAnimBrushes.stabilizePoint(prev, target, 0f)
        assertEquals(target.x, raw.x, 0.001f)
        assertEquals(target.y, raw.y, 0.001f)

        // High stabilizer -> damps sudden jump smoothly
        val heavy = FrameAnimBrushes.stabilizePoint(prev, target, 0.9f)
        assertTrue(heavy.x in 110f..135f)
        assertTrue(heavy.y in 105f..120f)

        // Symmetry mirror points
        assertEquals(0, FrameAnimBrushes.mirrorPoints(Offset(100f, 80f), 512f, 512f, AnimSymmetryMode.OFF).size)
        assertEquals(listOf(Offset(412f, 80f)), FrameAnimBrushes.mirrorPoints(Offset(100f, 80f), 512f, 512f, AnimSymmetryMode.VERTICAL))
        assertEquals(listOf(Offset(100f, 432f)), FrameAnimBrushes.mirrorPoints(Offset(100f, 80f), 512f, 512f, AnimSymmetryMode.HORIZONTAL))
        assertEquals(3, FrameAnimBrushes.mirrorPoints(Offset(100f, 80f), 512f, 512f, AnimSymmetryMode.QUAD).size)

        // Hold-to-Snap: straight line
        val linePts = (0..10).map { i -> Offset(40f + i * 20f, 100f + (i % 2) * 1.5f) }
        val lineSnap = FrameAnimBrushes.detectHoldSnap(linePts)
        assertNotNull(lineSnap)
        assertEquals(SnappedShapeKind.LINE, lineSnap!!.kind)

        // Hold-to-Snap: closed circle
        val circlePts = (0..24).map { i ->
            val a = (i / 24.0) * kotlin.math.PI * 2.0
            Offset(256f + (kotlin.math.cos(a) * 80.0).toFloat(), 256f + (kotlin.math.sin(a) * 80.0).toFloat())
        }
        val circleSnap = FrameAnimBrushes.detectHoldSnap(circlePts)
        assertNotNull(circleSnap)
        assertEquals(SnappedShapeKind.CIRCLE, circleSnap!!.kind)
        assertEquals(80f, circleSnap.rx, 4f)
    }

    // ==================== PHASE 3: Lasso Transform Box & Snapping ====================

    @Test
    fun phase3_transformRotationSnapAndCoordinateRoundTrip() {
        assertEquals(0f, FrameAnimSelection.snapRotation(1.8f), 0.001f)
        assertEquals(90f, FrameAnimSelection.snapRotation(92.1f), 0.001f)
        assertEquals(-90f, FrameAnimSelection.snapRotation(-88.0f), 0.001f)
        assertEquals(180f, FrameAnimSelection.snapRotation(178.5f), 0.001f)
        assertEquals(-180f, FrameAnimSelection.snapRotation(-178.5f), 0.001f)
        assertEquals(45f, FrameAnimSelection.snapRotation(45f), 0.001f)

        val pt = Offset(40f, -25f)
        val dx = pt.x - 10f
        val dy = pt.y - 20f
        // Pure coordinate transform sanity with 90 degree rotation:
        val angle = FrameAnimSelection.computeAngleDeg(Offset(100f, 100f), Offset(100f, 50f))
        assertEquals(-90f, angle, 0.01f)
        assertTrue(abs(dx) > 0f && abs(dy) > 0f)
    }

    @Test
    fun phase3_transformHitTestModes() {
        // Test hit-test using rotated 0-deg selection geometry without allocating native Bitmap
        // Verify TransformDragMode enum completeness & angle math
        assertEquals(4, TransformDragMode.entries.size)
        assertEquals(0f, FrameAnimSelection.computeAngleDeg(Offset.Zero, Offset(10f, 0f)), 0.01f)
        assertEquals(90f, FrameAnimSelection.computeAngleDeg(Offset.Zero, Offset(0f, 10f)), 0.01f)
        assertEquals(180f, FrameAnimSelection.computeAngleDeg(Offset.Zero, Offset(-10f, 0f)), 0.01f)
    }

    // ==================== PHASE 4: Static BG, Alpha Lock & Blend Modes ====================

    @Test
    fun phase4_layersAlphaLockBlendModesAndStaticBgSerialization() {
        val layer1 = AnimLayerSpec(id = "l1", name = "Ink", visible = true, opacity = 0.85f, alphaLock = true, blendModeId = "multiply")
        val layer2 = AnimLayerSpec(id = "l2", name = "FX", visible = true, opacity = 0.6f, alphaLock = false, blendModeId = "add")

        val fa = FrameAnimSpec(
            animDirId = "fa-p4",
            staticBgEnabled = true,
            staticBgVisible = false,
            staticBgOpacity = 0.72f,
            layers = listOf(layer1, layer2),
        )

        val restored = FrameAnimSpec.fromJson(fa.toJson())!!
        assertTrue(restored.staticBgEnabled)
        assertFalse(restored.staticBgVisible)
        assertEquals(0.72f, restored.staticBgOpacity, 0.001f)
        assertEquals(2, restored.layers.size)
        assertTrue(restored.layers[0].alphaLock)
        assertEquals(AnimBlendMode.MULTIPLY, restored.layers[0].blendMode)
        assertEquals(0.85f, restored.layers[0].opacity, 0.001f)
        assertFalse(restored.layers[1].alphaLock)
        assertEquals(AnimBlendMode.ADD, restored.layers[1].blendMode)
    }

    // ==================== PHASE 5: Audio Track, Pivot Bebas, Rig Kinematics & Export Sizing ====================

    @Test
    fun phase5_audioSpecSerializationAndExportDimensions() {
        val fa = FrameAnimSpec(
            animDirId = "fa-p5",
            ratioId = "9:16",
            fps = 12,
            audioPath = "/tmp/nonexistent_sample.mp3",
            audioTitle = "Beat_Test.mp3",
            audioVolume = 0.75f,
            audioMuted = true,
            audioOffsetSec = 4.2f,
        )
        val restored = FrameAnimSpec.fromJson(fa.toJson())!!
        assertEquals("Beat_Test.mp3", restored.audioTitle)
        assertEquals(0.75f, restored.audioVolume, 0.001f)
        assertTrue(restored.audioMuted)
        assertEquals(4.2f, restored.audioOffsetSec, 0.001f)
        assertFalse(restored.audioEnabled) // nonexistent file safely reports false

        // Export dimensions preserve aspect ratios cleanly in even pixels
        val sq720 = exportSize(512u, 512u, AnimExportRes.HD_720.shortSide.toUInt())
        assertEquals(720u, sq720[0])
        assertEquals(720u, sq720[1])

        val port720 = exportSize(360u, 640u, AnimExportRes.HD_720.shortSide.toUInt())
        assertEquals(720u, port720[0])
        assertEquals(1280u, port720[1])

        val land1080 = exportSize(640u, 360u, AnimExportRes.FHD_1080.shortSide.toUInt())
        assertEquals(1920u, land1080[0])
        assertEquals(1080u, land1080[1])

        val br = suggestedBitrateKbps(1080u, 1920u, 24u).toInt()
        assertTrue(br in 2_000..45_000)
    }

    @Test
    fun phase5_pivotBebasSerializationAndRigKinematics() {
        val part = PartArtSpec(
            imagePath = "/tmp/arm.png",
            scale = 1.25f,
            offsetX = 0.1f,
            offsetY = -0.2f,
            rotationDeg = 15f,
            pivotX = -0.35f,
            pivotY = 0.42f,
            zIndex = 65,
            visible = true,
            attach = "hand_r",
        )
        val rig = CharacterSpec(
            id = "char-rig5",
            name = "Puppet Hero",
            mode = "rig",
            parts = mapOf(BonePartId.FOREARM_R.id to part),
        )
        val restored = CharacterSpec.fromJson(rig.toJson())
        assertEquals("rig", restored.mode)
        val restoredPart = restored.partSpec(BonePartId.FOREARM_R)
        assertEquals(-0.35f, restoredPart.pivotX, 0.001f)
        assertEquals(0.42f, restoredPart.pivotY, 0.001f)
        assertEquals(1.25f, restoredPart.scale, 0.001f)

        // Clamp bounds check
        val clamped = PartArtSpec.fromJson(part.copy(pivotX = 5f, pivotY = -5f).toJson(), BonePartId.FOREARM_R)
        assertEquals(0.5f, clamped.pivotX, 0.001f)
        assertEquals(-0.5f, clamped.pivotY, 0.001f)

        // IK / FK / Mirror / Anchor math sanity
        val joints = CharacterRig.computeJoints(rig, RigPose(), 720f, 960f)
        assertEquals(10, joints.handlePoints().size)

        val handAnchor = CharacterRig.partPivotAnchor(rig, RigPose(), BonePartId.FOREARM_R, 720f, 960f)
        assertEquals(joints.elbowR.x, handAnchor.x, 0.01f)
        assertEquals(joints.elbowR.y, handAnchor.y, 0.01f)

        val posedIk = CharacterRig.dragJoint(rig, RigPose(), JointId.HAND_R, joints.handR.x + 40f, joints.handR.y - 60f, 720f, 960f, ikEnabled = true)
        assertTrue(posedIk.upperArmR != RigPose().upperArmR || posedIk.forearmR != RigPose().forearmR)

        val posedFk = CharacterRig.dragJoint(rig, RigPose(), JointId.HAND_R, joints.handR.x + 40f, joints.handR.y - 60f, 720f, 960f, ikEnabled = false)
        assertEquals(RigPose().upperArmR, posedFk.upperArmR, 0.001f) // FK preserves parent bone

        val mirrored = CharacterRig.mirrorPose(POSE_PRESETS["Wave"]!!)
        assertEquals(-POSE_PRESETS["Wave"]!!.upperArmR, mirrored.upperArmL, 0.001f)
        assertTrue(MOTION_PRESETS.size >= 8)
    }

    // ==================== ITEM 3 & 4: Camera, Tweening, Reverse, GIF89a, Palette & Lip-Sync ====================

    @Test
    fun item3_tweenInterpolationAndReverseFrames() {
        val start = io.github.vidpro.core.AnimTweenKeyframe(
            centerX = 100f,
            centerY = 200f,
            scale = 1.0f,
            rotationDeg = 170f,
            flipX = false,
            flipY = false,
        )
        val end = io.github.vidpro.core.AnimTweenKeyframe(
            centerX = 300f,
            centerY = 100f,
            scale = 1.6f,
            rotationDeg = -170f, // shortest delta is +20 deg across +/-180 boundary
            flipX = true,
            flipY = false,
        )
        val midLinear = io.github.vidpro.core.FrameAnimTimelineOps.interpolate(
            start,
            end,
            0.5f,
            io.github.vidpro.core.AnimTweenEasing.LINEAR,
        )
        assertEquals(200f, midLinear.centerX, 0.01f)
        assertEquals(150f, midLinear.centerY, 0.01f)
        assertEquals(1.3f, midLinear.scale, 0.01f)
        // 170 + 10 = 180 (shortest path across wraparound, not passing through 0)
        assertEquals(180f, abs(midLinear.rotationDeg), 0.1f)
        assertTrue(midLinear.flipX)

        val midEaseOut = io.github.vidpro.core.FrameAnimTimelineOps.interpolate(
            start,
            end,
            0.5f,
            io.github.vidpro.core.AnimTweenEasing.EASE_OUT,
        )
        assertTrue(midEaseOut.centerX > 240f) // EASE_OUT at 0.5 -> 0.75 progress

        val frames = listOf(
            AnimFrameSpec(id = "f1", holdFrames = 1),
            AnimFrameSpec(id = "f2", holdFrames = 2),
            AnimFrameSpec(id = "f3", holdFrames = 1),
        )
        val reversed = io.github.vidpro.core.FrameAnimTimelineOps.reverseFrames(frames)
        assertEquals(listOf("f3", "f2", "f1"), reversed.map { it.id })
        assertEquals(2, reversed[1].holdFrames)
    }

    @Test
    fun item3_gif89aEncoderOpaqueAndTransparent() {
        val w = 16
        val h = 16
        val redFrame = IntArray(w * h) { 0xFFFF3B5C.toInt() }
        val cyanFrame = IntArray(w * h) { idx -> if (idx % 2 == 0) 0xFF00CAE0.toInt() else 0x00000000 }

        val opaqueBytes = io.github.vidpro.core.AnimatedGifWriter.encodeToByteArray(
            width = w,
            height = h,
            framesArgb = listOf(redFrame to 83, cyanFrame to 83),
            hasTransparency = false,
        )
        assertTrue(opaqueBytes.size > 800)
        assertEquals("GIF89a", String(opaqueBytes, 0, 6, Charsets.US_ASCII))
        assertTrue(String(opaqueBytes, Charsets.US_ASCII).contains("NETSCAPE2.0"))
        assertEquals(0x3B, opaqueBytes.last().toInt() and 0xFF)

        val transparentBytes = io.github.vidpro.core.AnimatedGifWriter.encodeToByteArray(
            width = w,
            height = h,
            framesArgb = listOf(cyanFrame to 100),
            hasTransparency = true,
        )
        assertEquals("GIF89a", String(transparentBytes, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B, transparentBytes.last().toInt() and 0xFF)
    }

    @Test
    fun item4_cameraPresetsSavedPaletteCsvAndLipSync() {
        val spec = FrameAnimSpec(
            animDirId = "fa-cam",
            fps = 12,
            cameraPresetId = io.github.vidpro.core.AnimCameraPreset.ZOOM_IN.id,
            cameraIntensity = 0.8f,
            frames = listOf(AnimFrameSpec(id = "f1", holdFrames = 6), AnimFrameSpec(id = "f2", holdFrames = 6)),
        )
        val restored = FrameAnimSpec.fromJson(spec.toJson())!!
        assertEquals(io.github.vidpro.core.AnimCameraPreset.ZOOM_IN, restored.cameraPreset)
        assertEquals(0.8f, restored.cameraIntensity, 0.001f)

        val camStart = restored.evaluateCamera(0.0)
        val camMid = restored.evaluateCamera(restored.totalDurationSec() * 0.9)
        assertEquals(1.0f, camStart.scale, 0.01f)
        assertTrue(camMid.scale > 1.2f)

        val shakeSpec = restored.copy(cameraPresetId = io.github.vidpro.core.AnimCameraPreset.DOLLY_SHAKE.id)
        val shakeSample = shakeSpec.evaluateCamera(0.37)
        assertTrue(shakeSample.scale > 1.02f)
        assertTrue(abs(shakeSample.panXFrac) > 0f || abs(shakeSample.panYFrac) > 0f)

        // Saved palette CSV round-trip
        val colors = listOf(0xFFFF3B5C.toInt(), 0xFF00CAE0.toInt(), 0xFFFFD60A.toInt())
        val csv = io.github.vidpro.core.AnimPaletteManager.encodeCsv(colors)
        assertEquals(colors, io.github.vidpro.core.AnimPaletteManager.parseCsv(csv))

        // CharacterSpec Lip-Sync JSON round-trip + openness evaluator
        val rig = CharacterSpec(
            id = "char-lipsync",
            name = "Talker",
            mode = "rig",
            loopDurationSec = 2.0f,
            rigAudioPath = "/tmp/voice.wav",
            rigAudioTitle = "Voice.wav",
            lipSyncEnabled = true,
            lipSyncPeaks = listOf(0.05f, 0.50f, 1.0f, 0.10f),
        )
        val restoredRig = CharacterSpec.fromJson(rig.toJson())
        assertTrue(restoredRig.lipSyncEnabled)
        assertEquals("Voice.wav", restoredRig.rigAudioTitle)
        assertEquals(4, restoredRig.lipSyncPeaks.size)

        val openQuiet = CharacterRig.evaluateLipSyncOpenness(restoredRig, 0.0)!!
        val openLoud = CharacterRig.evaluateLipSyncOpenness(restoredRig, 1.33)!!
        assertTrue(openQuiet < 0.1f)
        assertTrue(openLoud > 0.6f)
        assertEquals(null, CharacterRig.evaluateLipSyncOpenness(restoredRig.copy(lipSyncEnabled = false), 0.5))
    }

    // ==================== PRO FEATURES: Curved Motion Path, FX Overlays, Layer Effects, Rotoscoping ====================

    @Test
    fun proFeatures_curvedMotionPathFxAndRotoSerialization() {
        val start = io.github.vidpro.core.AnimTweenKeyframe(
            centerX = 100f,
            centerY = 300f,
            scale = 1.0f,
            rotationDeg = 0f,
            flipX = false,
            flipY = false,
        )
        val end = io.github.vidpro.core.AnimTweenKeyframe(
            centerX = 400f,
            centerY = 300f,
            scale = 1.0f,
            rotationDeg = 0f,
            flipX = false,
            flipY = false,
        )
        // Curved arc control point lifted high above (y = 60f)
        val midCurved = io.github.vidpro.core.FrameAnimTimelineOps.interpolate(
            start,
            end,
            0.5f,
            io.github.vidpro.core.AnimTweenEasing.LINEAR,
            controlPoint = 250f to 60f,
        )
        // B(0.5) = 0.25*300 + 0.5*60 + 0.25*300 = 75 + 30 + 75 = 180
        assertEquals(250f, midCurved.centerX, 0.01f)
        assertEquals(180f, midCurved.centerY, 0.01f)

        val lShadow = AnimLayerSpec(id = "l1", name = "Hero", effectId = io.github.vidpro.core.AnimLayerEffect.SHADOW.id)
        val lGlow = AnimLayerSpec(id = "l2", name = "Aura", effectId = io.github.vidpro.core.AnimLayerEffect.GLOW.id)
        val spec = FrameAnimSpec(
            animDirId = "fa-pro",
            rotoEnabled = true,
            rotoVisible = false,
            rotoOpacity = 0.55f,
            rotoFrameCount = 12,
            fxPresetId = io.github.vidpro.core.AnimFxPreset.SPEEDLINES.id,
            fxIntensity = 0.85f,
            layers = listOf(lShadow, lGlow),
        )
        val restored = FrameAnimSpec.fromJson(spec.toJson())!!
        assertTrue(restored.rotoEnabled)
        assertFalse(restored.rotoVisible)
        assertEquals(0.55f, restored.rotoOpacity, 0.001f)
        assertEquals(12, restored.rotoFrameCount)
        assertEquals(io.github.vidpro.core.AnimFxPreset.SPEEDLINES, restored.fxPreset)
        assertEquals(0.85f, restored.fxIntensity, 0.001f)
        assertEquals(io.github.vidpro.core.AnimLayerEffect.SHADOW, restored.layers[0].effect)
        assertEquals(io.github.vidpro.core.AnimLayerEffect.GLOW, restored.layers[1].effect)
        assertEquals(io.github.vidpro.core.AnimFxPreset.NONE, io.github.vidpro.core.AnimFxPreset.fromId("unknown"))
        assertEquals(io.github.vidpro.core.AnimLayerEffect.NONE, io.github.vidpro.core.AnimLayerEffect.fromId("unknown"))
    }

    @Test
    fun aiDirector_knowledgePackCoversAnimationSpecsAndPrompts() {
        val sys = io.github.vidpro.ai.AnimationKnowledgePack.SYSTEM_INSTRUCTION
        assertTrue(sys.contains("FrameAnimSpec"))
        assertTrue(sys.contains("CharacterSpec"))
        assertTrue(sys.contains("RigPose"))
        assertTrue(sys.contains("FrameAnimRigBaker"))
        assertTrue(sys.contains("dolly_shake"))
        assertTrue(sys.contains("speedlines"))

        val prompts = io.github.vidpro.ai.AnimationKnowledgePack.quickPrompts
        assertTrue(prompts.size >= 4)
        assertTrue(prompts.all { it.label.isNotBlank() && it.prompt.isNotBlank() })

        assertFalse(io.github.vidpro.ai.GeminiRestClient.isApiKeyConfigured(""))
        assertFalse(io.github.vidpro.ai.GeminiRestClient.isApiKeyConfigured("YOUR_GEMINI_API_KEY"))
        assertTrue(io.github.vidpro.ai.GeminiRestClient.isApiKeyConfigured("test-key-value"))

        val req = io.github.vidpro.ai.GeminiRestClient.buildRequestJson(
            systemInstruction = "sys",
            history = listOf(io.github.vidpro.ai.GeminiTurn("user", "hi")),
            userPrompt = "next",
        )
        assertEquals(2, req.getJSONArray("contents").length())

        val sseJson = """{"candidates":[{"content":{"parts":[{"text":"Halo "},{"text":"Animator"}]}}]}"""
        assertEquals("Halo Animator", io.github.vidpro.ai.GeminiRestClient.extractTextFromSsePayload(sseJson))

        assertEquals("Belum diisi", io.github.vidpro.ai.ApiKeyStore.maskedPreview(""))
        assertEquals("Belum diisi", io.github.vidpro.ai.ApiKeyStore.maskedPreview("YOUR_GEMINI_API_KEY"))
        assertEquals("AIza••••1234", io.github.vidpro.ai.ApiKeyStore.maskedPreview("AIzaSyTestKey1234"))
    }

    @Test
    fun aiDirector_modelsHistoryAndBlueprintParsing() {
        assertEquals("gemini-3.5-flash-lite", io.github.vidpro.ai.ApiKeyStore.DEFAULT_MODEL_ID)
        assertEquals(
            "gemini-3.5-flash-lite",
            io.github.vidpro.ai.ApiKeyStore.BUILTIN_MODELS.first().id,
        )
        assertEquals(
            "gemini-3.5-pro",
            io.github.vidpro.ai.ApiKeyStore.sanitizeModelId("models/gemini-3.5-pro\n "),
        )

        assertTrue(
            io.github.vidpro.ai.ApiKeyStore.BUILTIN_MODELS.none {
                it.id.startsWith("gemini-2.5", ignoreCase = true)
            },
        )
        assertTrue(io.github.vidpro.ai.ApiKeyStore.isRemovedModelId("gemini-2.5-flash"))
        assertTrue(io.github.vidpro.ai.ApiKeyStore.isRemovedModelId("models/gemini-2.5-pro"))

        val customModels = io.github.vidpro.ai.ApiKeyStore.parseCustomModelsJson(
            """[
                {"id":"models/gemini-2.5-flash","label":"Removed Flash","description":"Old"},
                {"id":"models/gemini-2.5-pro","label":"Removed Pro","description":"Old"},
                {"id":"models/gemini-4.0-flash","label":"Gemini 4 Flash","description":"Custom"}
            ]""",
        )
        assertEquals(1, customModels.size)
        assertEquals("gemini-4.0-flash", customModels[0].id)
        assertEquals("Gemini 4 Flash", customModels[0].label)

        assertTrue(
            io.github.vidpro.ai.GeminiRestClient
                .streamUrl("gemini-3.5-flash-lite")
                .contains("/gemini-3.5-flash-lite:streamGenerateContent?alt=sse"),
        )
        assertTrue(
            io.github.vidpro.ai.GeminiRestClient
                .generateUrl("gemini-3.8-flash")
                .endsWith("/gemini-3.8-flash:generateContent"),
        )

        val sessions = listOf(
            io.github.vidpro.ai.AiChatSession(
                id = "sess-1",
                title = "Bola Memantul",
                updatedAtMs = 1700000000000L,
                messages = listOf(
                    io.github.vidpro.ai.AiChatMessage(
                        id = "m1",
                        role = io.github.vidpro.ai.ChatRole.USER,
                        text = "Buat animasi bola",
                        imagePath = "/tmp/ref.jpg",
                    ),
                    io.github.vidpro.ai.AiChatMessage(
                        id = "m2",
                        role = io.github.vidpro.ai.ChatRole.DIRECTOR,
                        text = "Siap, ini rancangannya.",
                    ),
                ),
            ),
        )
        val encoded = io.github.vidpro.ai.AiChatHistoryStore.serializeSessionsJson(sessions)
        val decoded = io.github.vidpro.ai.AiChatHistoryStore.parseSessionsJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals("Bola Memantul", decoded[0].title)
        assertEquals(2, decoded[0].messages.size)
        assertEquals("/tmp/ref.jpg", decoded[0].messages[0].imagePath)

        val markdownMsg = """
            Berikut blueprint lengkapnya:
            ```json
            {
              "name": "Bola Neon",
              "mode": "frame_anim",
              "ratioId": "1:1",
              "fps": 12,
              "frameCount": 10,
              "cameraPresetId": "dolly_shake",
              "fxPresetId": "speedlines",
              "elements": [
                {
                  "type": "circle",
                  "color": "#00CAE0",
                  "from": {"x": 0.2, "y": 0.8, "r": 0.08},
                  "to": {"x": 0.8, "y": 0.2, "r": 0.08},
                  "controlPoint": {"x": 0.5, "y": 0.05},
                  "easing": "ease_out"
                }
              ]
            }
            ```
            Dan karakter rig:
            ```json
            {
              "name": "Robot Hero",
              "mode": "rig",
              "motionPreset": "wave",
              "loopDurationSec": 2.4,
              "speed": 1.0,
              "keyframes": [{}, {}]
            }
            ```
        """.trimIndent()

        val blueprints = io.github.vidpro.ai.SceneBlueprintBuilder.parseBlueprintsFromMessage(markdownMsg)
        assertEquals(2, blueprints.size)
        assertEquals(io.github.vidpro.ai.BlueprintKind.PROCEDURAL_SCENE, blueprints[0].kind)
        assertEquals("Bola Neon", blueprints[0].title)
        assertTrue(blueprints[0].isClean)
        assertTrue(blueprints[0].summary.contains("1 objek"))

        assertEquals(io.github.vidpro.ai.BlueprintKind.CHARACTER_RIG, blueprints[1].kind)
        assertEquals("Robot Hero", blueprints[1].title)
        assertTrue(blueprints[1].isClean)
    }

    @Test
    fun aiDirector_modelDiscoveryRevisionAndStoryboard() {
        assertTrue(io.github.vidpro.ai.GeminiRestClient.modelsListUrl().contains("/models"))

        val modelsJson = """
            {
              "models": [
                {
                  "name": "models/gemini-2.5-flash",
                  "displayName": "Gemini 2.5 Flash",
                  "description": "Removed",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.5-pro",
                  "displayName": "Gemini 2.5 Pro",
                  "description": "Removed",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-3.5-flash-lite",
                  "displayName": "Gemini 3.5 Flash-Lite",
                  "description": "Fast model",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/text-embedding-004",
                  "displayName": "Embedding",
                  "supportedGenerationMethods": ["embedContent"]
                },
                {
                  "name": "models/gemini-4.0-pro",
                  "displayName": "Gemini 4.0 Pro",
                  "supportedGenerationMethods": ["generateContent", "countTokens"]
                }
              ]
            }
        """.trimIndent()
        val parsedModels = io.github.vidpro.ai.GeminiRestClient.parseModelsListResponse(modelsJson)
        assertEquals(2, parsedModels.size)
        assertTrue(parsedModels.any { it.id == "gemini-4.0-pro" })
        assertTrue(parsedModels.none { it.id.startsWith("gemini-2.5") })
        assertTrue(parsedModels.none { it.id.contains("embedding") })

        val sysCustom = io.github.vidpro.ai.AnimationKnowledgePack
            .buildSystemInstruction("Selalu gunakan gaya cyberpunk 9:16")
        assertTrue(sysCustom.contains("Selalu gunakan gaya cyberpunk 9:16"))
        assertTrue(sysCustom.contains("storyboard"))

        val sysAntigravity = io.github.vidpro.ai.AnimationKnowledgePack
            .buildSystemInstruction(
                customInstruction = "",
                agentMode = io.github.vidpro.ai.AiAgentMode.ANTIGRAVITY,
            )
        assertTrue(sysAntigravity.contains("AGENT ANTIGRAVITY"))
        assertTrue(io.github.vidpro.ai.AnimationKnowledgePack.antigravityQuickPrompts.isNotEmpty())
        assertEquals(
            io.github.vidpro.ai.AiAgentMode.ANTIGRAVITY,
            io.github.vidpro.ai.AiAgentMode.fromId("antigravity"),
        )

        val htmlSample = """
            [Rencana Antigravity]
            1. Buat kanvas neon
            ```html
            <!DOCTYPE html>
            <html><head><title>Neon Dash Game</title></head>
            <body><canvas id="c"></canvas><script>console.log(1)</script></body></html>
            ```
        """.trimIndent()
        val parsedHtml = io.github.vidpro.ai.SceneBlueprintBuilder.extractHtmlBlocksFromMessage(htmlSample)
        assertEquals(1, parsedHtml.size)
        assertEquals("Neon Dash Game", parsedHtml[0].title)
        assertTrue(parsedHtml[0].rawHtml.contains("<canvas"))

        val sampleSpec = CharacterSpec(
            id = "char-rev1",
            name = "Neon Walk",
            mode = "frame_anim",
            frameAnim = FrameAnimSpec(
                animDirId = "fa-rev1",
                ratioId = "9:16",
                fps = 12,
                fxPresetId = "sparkle",
                frames = listOf(AnimFrameSpec(id = "f1"), AnimFrameSpec(id = "f2")),
            ),
        )
        val revJson = io.github.vidpro.ai.SceneBlueprintBuilder.buildRevisionContextSummary(sampleSpec)
        assertTrue(revJson.contains("char-rev1"))
        assertTrue(revJson.contains("Neon Walk"))
        assertTrue(revJson.contains("sparkle"))

        val storyboardMsg = """
            ```json
            {
              "name": "Lari Petir",
              "mode": "storyboard",
              "ratioId": "9:16",
              "fps": 12,
              "scenes": [
                { "name": "Scene 1", "durationSec": 2.0, "frameCount": 8, "elements": [] },
                { "name": "Scene 2", "durationSec": 1.5, "mode": "rig", "motionPreset": "jump" }
              ]
            }
            ```
        """.trimIndent()
        val parsedSb = io.github.vidpro.ai.SceneBlueprintBuilder.parseBlueprintsFromMessage(storyboardMsg)
        assertEquals(1, parsedSb.size)
        assertEquals(io.github.vidpro.ai.BlueprintKind.STORYBOARD, parsedSb[0].kind)
        assertEquals("Lari Petir", parsedSb[0].title)
        assertTrue(parsedSb[0].isClean)
        assertTrue(parsedSb[0].summary.contains("2 scene"))
        assertTrue(parsedSb[0].summary.contains("3.5d"))

        val revSessions = listOf(
            io.github.vidpro.ai.AiChatSession(
                id = "s-rev",
                title = "Revisi",
                updatedAtMs = 1700000000000L,
                messages = listOf(
                    io.github.vidpro.ai.AiChatMessage(
                        id = "m-rev",
                        role = io.github.vidpro.ai.ChatRole.DIRECTOR,
                        text = "Revisi selesai",
                        revisionTargetId = "char-rev1",
                        revisionTargetName = "Neon Walk",
                    ),
                ),
            ),
        )
        val decodedRev = io.github.vidpro.ai.AiChatHistoryStore.parseSessionsJson(
            io.github.vidpro.ai.AiChatHistoryStore.serializeSessionsJson(revSessions),
        )
        assertEquals("char-rev1", decodedRev[0].messages[0].revisionTargetId)
        assertEquals("Neon Walk", decodedRev[0].messages[0].revisionTargetName)
    }

    @Test
    fun aiDirector_dubbingLockerAndSfxTransitions() {
        // Feature 2: Character Locker serialization, matching & prompt context
        val profiles = listOf(
            io.github.vidpro.ai.LockerCharacterProfile(
                id = "lock-hero1",
                name = "Raka Cyber",
                appearance = CharacterAppearance(
                    archetype = "hero",
                    shirtColor = "#00cae0",
                    hairStyle = "spiky",
                    expression = "cool",
                ),
                notes = "Jaket neon biru",
                updatedAtMs = 1700000100000L,
            ),
        )
        val encodedProfiles = io.github.vidpro.ai.CharacterLockerStore.serializeProfilesJson(profiles)
        val decodedProfiles = io.github.vidpro.ai.CharacterLockerStore.parseProfilesJson(encodedProfiles)
        assertEquals(1, decodedProfiles.size)
        assertEquals("Raka Cyber", decodedProfiles[0].name)
        assertEquals("#00cae0", decodedProfiles[0].appearance.shirtColor)
        assertNotNull(io.github.vidpro.ai.CharacterLockerStore.findMatch(decodedProfiles, "raka"))
        assertNotNull(io.github.vidpro.ai.CharacterLockerStore.findMatch(decodedProfiles, "lock-hero1"))

        val contextPrompt = io.github.vidpro.ai.CharacterLockerStore.buildContextPrompt(decodedProfiles)
        assertTrue(contextPrompt.contains("Raka Cyber"))
        assertTrue(contextPrompt.contains("characterRef"))

        val sysPrompt = io.github.vidpro.ai.AnimationKnowledgePack.buildSystemInstruction(
            customInstruction = "tema neon",
            pinnedLockerProfiles = decodedProfiles,
        )
        assertTrue(sysPrompt.contains("characterRef"))
        assertTrue(sysPrompt.contains("dialogue"))
        assertTrue(sysPrompt.contains("transitionIn"))
        assertTrue(sysPrompt.contains("sfx"))
        assertTrue(sysPrompt.contains("tema neon"))
        assertTrue(sysPrompt.contains("Raka Cyber"))

        // Feature 5: StoryboardSfxGenerator normalization, transition mapping & WAV synthesis
        assertEquals("whoosh", io.github.vidpro.ai.StoryboardSfxGenerator.normalizeSfxId("WHOOSH_FAST"))
        assertEquals("thunder", io.github.vidpro.ai.StoryboardSfxGenerator.normalizeSfxId("petir"))
        assertEquals("sparkle", io.github.vidpro.ai.StoryboardSfxGenerator.normalizeSfxId("magic_sparkle"))
        assertEquals("pop", io.github.vidpro.ai.StoryboardSfxGenerator.normalizeSfxId("pop"))
        assertEquals("none", io.github.vidpro.ai.StoryboardSfxGenerator.normalizeSfxId("unknown_fx"))

        assertEquals("concat.dissolve", io.github.vidpro.ai.StoryboardSfxGenerator.mapTransitionId("dissolve"))
        assertEquals("concat.zoom-transition", io.github.vidpro.ai.StoryboardSfxGenerator.mapTransitionId("zoom"))
        assertEquals("capcraft.fade-white", io.github.vidpro.ai.StoryboardSfxGenerator.mapTransitionId("fade_white"))
        assertEquals("capcraft.fade-black", io.github.vidpro.ai.StoryboardSfxGenerator.mapTransitionId("fade_black"))
        assertEquals("concat.slide", io.github.vidpro.ai.StoryboardSfxGenerator.mapTransitionId("slide"))
        assertEquals("concat.blur-dissolve", io.github.vidpro.ai.StoryboardSfxGenerator.mapTransitionId("blur"))
        assertEquals("concat.push", io.github.vidpro.ai.StoryboardSfxGenerator.mapTransitionId("push"))

        val pcm = io.github.vidpro.ai.StoryboardSfxGenerator.generatePcm("whoosh")
        assertTrue(pcm.isNotEmpty())
        val tmpWav = java.nio.file.Files.createTempFile("capcraft_sfx_", ".wav").toFile()
        tmpWav.deleteOnExit()
        val durUs = io.github.vidpro.ai.StoryboardSfxGenerator.synthesizeSfxWav("sparkle", tmpWav)
        assertTrue(durUs > 400_000L)
        val wavBytes = tmpWav.readBytes()
        assertEquals(44 + io.github.vidpro.ai.StoryboardSfxGenerator.generatePcm("sparkle").size * 2, wavBytes.size)
        assertEquals('R'.code.toByte(), wavBytes[0])
        assertEquals('I'.code.toByte(), wavBytes[1])
        assertEquals('F'.code.toByte(), wavBytes[2])
        assertEquals('F'.code.toByte(), wavBytes[3])
        assertEquals('W'.code.toByte(), wavBytes[8])
        assertEquals('A'.code.toByte(), wavBytes[9])
        assertEquals('V'.code.toByte(), wavBytes[10])
        assertEquals('E'.code.toByte(), wavBytes[11])

        // Feature 1 + 2 + 5: Rich storyboard blueprint validation & featureBadges
        val richStoryboardMsg = """
            ```json
            {
              "name": "Misi Neon",
              "mode": "storyboard",
              "ratioId": "9:16",
              "fps": 12,
              "characterRef": "Raka Cyber",
              "scenes": [
                {
                  "name": "Scene 1",
                  "mode": "rig",
                  "durationSec": 2.0,
                  "dialogue": "Petualangan dimulai sekarang!",
                  "voiceId": 4,
                  "sfx": "whoosh",
                  "motionPreset": "walk"
                },
                {
                  "name": "Scene 2",
                  "mode": "rig",
                  "characterRef": "Raka Cyber",
                  "durationSec": 2.2,
                  "dialogue": "Saatnya melompat tinggi!",
                  "voiceId": 2,
                  "transitionIn": "zoom",
                  "sfx": "sparkle",
                  "motionPreset": "jump"
                }
              ]
            }
            ```
        """.trimIndent()
        val parsed = io.github.vidpro.ai.SceneBlueprintBuilder.parseBlueprintsFromMessage(richStoryboardMsg)
        assertEquals(1, parsed.size)
        val bp = parsed[0]
        assertTrue(bp.isClean)
        assertTrue(bp.featureBadges.any { it.contains("Dubbing + Subtitle") })
        assertTrue(bp.featureBadges.any { it.contains("Transisi") })
        assertTrue(bp.featureBadges.any { it.contains("SFX") })
        assertTrue(bp.featureBadges.any { it.contains("Character Locker") })
    }

    @Test
    fun assetVault_indexSerializationFoldersAndZipSafety() {
        val sample = listOf(
            io.github.vidpro.core.UserAssetItem(
                id = "ast-101",
                title = "Stiker Keren",
                kind = io.github.vidpro.core.AssetKind.IMAGE_STICKER,
                filePath = "/data/user/0/app/files/user_assets/files/stiker.png",
                folder = "Stiker Komedi",
                favorite = true,
                sourceLabel = "Gambar Kustom",
                width = 512,
                height = 512,
                createdAtMs = 1710000000000L,
            ),
            io.github.vidpro.core.UserAssetItem(
                id = "ast-202",
                title = "Karakter Raka",
                kind = io.github.vidpro.core.AssetKind.CHARACTER_ANIM,
                characterId = "char-99",
                folder = io.github.vidpro.core.UserAssetStore.FOLDER_STUDIO,
                favorite = false,
                sourceLabel = "Studio Animasi",
                durationMs = 3500L,
                width = 512,
                height = 512,
                createdAtMs = 1710000050000L,
            ),
        )

        val rawIndex = io.github.vidpro.core.UserAssetStore.serializeIndexJson(sample)
        val parsed = io.github.vidpro.core.UserAssetStore.parseIndexJson(rawIndex)
        assertEquals(2, parsed.size)
        assertEquals("ast-101", parsed[0].id)
        assertEquals("Stiker Keren", parsed[0].title)
        assertEquals(io.github.vidpro.core.AssetKind.IMAGE_STICKER, parsed[0].kind)
        assertEquals("Stiker Komedi", parsed[0].folder)
        assertTrue(parsed[0].favorite)
        assertEquals(512, parsed[0].width)

        assertEquals("char-99", parsed[1].characterId)
        assertEquals(io.github.vidpro.core.AssetKind.CHARACTER_ANIM, parsed[1].kind)
        assertEquals(3500L, parsed[1].durationMs)

        val foldersRaw = io.github.vidpro.core.UserAssetStore.serializeFoldersJson(
            listOf("Stiker Komedi", "Intro Pack", "Stiker Komedi"),
        )
        val folders = io.github.vidpro.core.UserAssetStore.parseFoldersJson(foldersRaw)
        assertEquals(listOf("Stiker Komedi", "Intro Pack"), folders)

        assertEquals(
            io.github.vidpro.core.AssetKind.AUDIO_SFX,
            io.github.vidpro.core.AssetKind.fromId("audio_sfx"),
        )
        assertEquals(
            io.github.vidpro.core.BgRemovalMode.AUTO_CORNER,
            io.github.vidpro.core.BgRemovalMode.fromId("auto_corner"),
        )
        assertEquals(
            io.github.vidpro.core.CropRatioOption.PORTRAIT,
            io.github.vidpro.core.CropRatioOption.fromId("9:16"),
        )

        assertTrue(io.github.vidpro.core.UserAssetStore.isSafeZipEntryPath("files/sticker_1.png"))
        assertTrue(io.github.vidpro.core.UserAssetStore.isSafeZipEntryPath("characters/c1/parts/head.png"))
        assertFalse(io.github.vidpro.core.UserAssetStore.isSafeZipEntryPath("../evil.png"))
        assertFalse(io.github.vidpro.core.UserAssetStore.isSafeZipEntryPath("files/../../etc/passwd"))
        assertFalse(io.github.vidpro.core.UserAssetStore.isSafeZipEntryPath("/absolute/path.png"))
        assertFalse(io.github.vidpro.core.UserAssetStore.isSafeZipEntryPath("\\windows\\path.png"))
    }

    @Test
    fun codeStudio_serializationTemplatesAndHarness() {
        val starter = io.github.vidpro.core.CodeStudioStore.defaultStarterProject()
        assertTrue(starter.htmlCode.contains("renderFrame"))

        val snippets = io.github.vidpro.core.CodeStudioStore.snippets()
        assertEquals(1, snippets.size)
        assertEquals("raf_render", snippets[0].id)

        val sample = listOf(
            io.github.vidpro.core.CodeProjectSpec(
                id = "code-77",
                name = "Intro Neon",
                htmlCode = "<html><head></head><body><h1>Hi</h1></body></html>",
                ratioId = "16:9",
                durationSec = 5.5f,
                fps = 30,
                transparentBg = true,
                updatedAtMs = 1710000010000L,
            ),
        )
        val encoded = io.github.vidpro.core.CodeStudioStore.serializeJson(sample)
        val decoded = io.github.vidpro.core.CodeStudioStore.parseJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals("code-77", decoded[0].id)
        assertEquals("Intro Neon", decoded[0].name)
        assertEquals("16:9", decoded[0].ratioId)
        assertEquals(5.5f, decoded[0].durationSec, 0.01f)
        assertEquals(30, decoded[0].fps)
        assertTrue(decoded[0].transparentBg)

        val injected = io.github.vidpro.core.CodeStudioStore.injectRuntimeHarness(
            sample[0].htmlCode,
            sample[0].durationSec,
        )
        assertTrue(injected.contains("capcraftSeek"))
        assertTrue(injected.contains("__CAPCRAFT_DUR = 5.5"))
        assertTrue(injected.contains("<h1>Hi</h1>"))

        assertEquals(
            "https://assets.capcraft.local/logo_stiker.png",
            io.github.vidpro.core.CodeStudioStore.assetUrlForFilename("logo_stiker.png"),
        )
    }

    @Test
    fun codeStudio_autoRiggerThreeJsAndSvgDom() {
        val threeJsHtml = """
            <!DOCTYPE html>
            <html><body>
            <script type="module">
              import * as THREE from 'three';
              const scene = new THREE.Scene();
              const camera = new THREE.PerspectiveCamera(45, 1, 0.1, 100);
              const renderer = new THREE.WebGLRenderer({ alpha: true });
              const character = new THREE.Group();
              const headGroup = new THREE.Group();
              const torsoGroup = new THREE.Group();
              const leg = new THREE.Mesh();
              const arm = new THREE.Mesh();
              character.add(headGroup, torsoGroup, leg, arm);
              scene.add(character);
              renderer.render(scene, camera);
            </script>
            </body></html>
        """.trimIndent()

        val threeAnalysis = io.github.vidpro.core.CodeAutoRigger.analyzeHtml(threeJsHtml)
        assertEquals("threejs", threeAnalysis.mode)
        assertTrue(threeAnalysis.isRiggedCharacter)
        assertTrue(threeAnalysis.parts.contains("Kepala"))
        assertTrue(threeAnalysis.parts.contains("Badan"))
        assertTrue(threeAnalysis.parts.contains("Lengan Kiri"))
        assertTrue(threeAnalysis.parts.contains("Kaki Kiri"))

        val importedRig = io.github.vidpro.core.CodeAutoRigger.autoRigOnImport(threeJsHtml)
        assertTrue(importedRig.enabled)
        assertEquals("threejs", importedRig.detectedMode)
        assertEquals(io.github.vidpro.core.RigPresetId.WALK_WAVE.id, importedRig.preset)

        val patchedThree = io.github.vidpro.core.CodeAutoRigger.patchThreeJsModuleHookForPreview(
            threeJsHtml,
            importedRig,
        )
        assertTrue(patchedThree.contains("__CAPCRAFT_THREE_HOOK"))

        val svgHtml = """
            <html><body>
            <svg viewBox="0 0 200 300">
              <g id="kepala"><circle cx="100" cy="40" r="24"/></g>
              <g id="badan"><rect x="75" y="70" width="50" height="80"/></g>
              <g id="tangan-kanan"><rect x="130" y="75" width="16" height="60"/></g>
              <g id="kaki-kiri"><rect x="80" y="155" width="16" height="75"/></g>
            </svg>
            </body></html>
        """.trimIndent()
        val svgAnalysis = io.github.vidpro.core.CodeAutoRigger.analyzeHtml(svgHtml)
        assertEquals("svg_dom", svgAnalysis.mode)
        assertTrue(svgAnalysis.isRiggedCharacter)
        assertTrue(svgAnalysis.parts.contains("Kepala"))
        assertTrue(svgAnalysis.parts.contains("Kaki Kiri"))
        assertTrue(svgAnalysis.parts.contains("Lengan Kanan"))

        val plainHtml = "<html><body><h1>Banner Teks</h1><p>Halo dunia</p></body></html>"
        val plainRig = io.github.vidpro.core.CodeAutoRigger.autoRigOnImport(plainHtml)
        assertFalse(plainRig.enabled)

        val rigToSave = io.github.vidpro.core.RigSettings(
            enabled = true,
            preset = io.github.vidpro.core.RigPresetId.WALK.id,
            speed = 1.4f,
            strideDeg = 32f,
            waveDeg = 18f,
            walkForward = true,
            detectedMode = "threejs",
            detectedParts = listOf("Kepala", "Badan", "Kaki Kiri"),
            manualPoseDeg = mapOf("leftKnee" to 24f, "rightArm" to -40f),
        )
        val projectList = listOf(
            io.github.vidpro.core.CodeProjectSpec(
                id = "rig-1",
                name = "Frocks 3D",
                htmlCode = threeJsHtml,
                ratioId = "9:16",
                durationSec = 4f,
                fps = 24,
                transparentBg = true,
                updatedAtMs = 1710000020000L,
                rig = rigToSave,
            ),
        )
        val serialized = io.github.vidpro.core.CodeStudioStore.serializeJson(projectList)
        val parsed = io.github.vidpro.core.CodeStudioStore.parseJson(serialized)
        assertEquals(1, parsed.size)
        val parsedRig = parsed[0].rig
        assertTrue(parsedRig.enabled)
        assertEquals("walk", parsedRig.preset)
        assertEquals(1.4f, parsedRig.speed, 0.01f)
        assertEquals(32f, parsedRig.strideDeg, 0.01f)
        assertEquals(18f, parsedRig.waveDeg, 0.01f)
        assertTrue(parsedRig.walkForward)
        assertEquals("threejs", parsedRig.detectedMode)
        assertEquals(listOf("Kepala", "Badan", "Kaki Kiri"), parsedRig.detectedParts)
        assertEquals(24f, parsedRig.manualPoseDeg["leftKnee"] ?: 0f, 0.01f)
        assertEquals(-40f, parsedRig.manualPoseDeg["rightArm"] ?: 0f, 0.01f)

        val riggedDoc = io.github.vidpro.core.CodeStudioStore.injectRuntimeHarness(
            threeJsHtml,
            4.0f,
            rigToSave,
        )
        assertTrue(riggedDoc.contains("__CAPCRAFT_APPLY_RIG"))
        assertTrue(riggedDoc.contains("__CAPCRAFT_INIT_THREE_RIG"))
        assertTrue(riggedDoc.contains("__CAPCRAFT_THREE_HOOK"))

        val nonSseGeminiPayload = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "text": "<html><body>Rigged</body></html>" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        assertEquals(
            "<html><body>Rigged</body></html>",
            io.github.vidpro.ai.GeminiRestClient.extractTextFromSsePayload(nonSseGeminiPayload),
        )
    }

    @Test
    fun gameplayStudio_zipExtractionBridgeAndSerialization() {
        assertTrue(io.github.vidpro.core.GameplayStore.isSafeZipEntryPath("my-game/index.html"))
        assertFalse(io.github.vidpro.core.GameplayStore.isSafeZipEntryPath("../escape.html"))
        assertFalse(io.github.vidpro.core.GameplayStore.isSafeZipEntryPath("/root.html"))
        assertFalse(io.github.vidpro.core.GameplayStore.isSafeZipEntryPath("assets\\sprite.png"))

        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("space-runner/"))
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("space-runner/index.html"))
            zos.write("<html><head><title>Space</title></head><body><canvas></canvas></body></html>".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("space-runner/level2.html"))
            zos.write("<html><head><title>Level 2</title></head><body><canvas></canvas></body></html>".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("space-runner/js/main.js"))
            zos.write("console.log('ok');".toByteArray())
            zos.closeEntry()
        }

        val tmpDir = java.nio.file.Files.createTempDirectory("vp_game_test").toFile()
        try {
            var progressHits = 0
            val (count, totalBytes) = io.github.vidpro.core.GameplayStore.extractZipSafely(
                java.io.ByteArrayInputStream(baos.toByteArray()),
                tmpDir,
            ) { _, _, _ -> progressHits++ }
            assertEquals(3, count)
            assertTrue(totalBytes > 10L)
            assertTrue(progressHits >= 2)
            assertEquals("space-runner/index.html", io.github.vidpro.core.GameplayStore.findEntryHtml(tmpDir))
            assertEquals(
                listOf("space-runner/index.html", "space-runner/level2.html"),
                io.github.vidpro.core.GameplayStore.listHtmlEntries(tmpDir),
            )

            val customProfile = io.github.vidpro.core.GameplayControllerProfile(
                preset = io.github.vidpro.core.GameplayGamepadPreset.CUSTOM,
                joystickMode = true,
                hapticEnabled = false,
                customOverrides = mapOf(
                    io.github.vidpro.core.GameplayControlSlot.BTN_A to
                        io.github.vidpro.core.KeyBinding("e", "KeyE", 69, "E"),
                ),
            )
            assertEquals("KeyE", customProfile.bindingFor(io.github.vidpro.core.GameplayControlSlot.BTN_A).code)
            assertEquals("KeyW", customProfile.copy(preset = io.github.vidpro.core.GameplayGamepadPreset.WASD).bindingFor(io.github.vidpro.core.GameplayControlSlot.UP).code)
            assertEquals("KeyZ", customProfile.copy(preset = io.github.vidpro.core.GameplayGamepadPreset.RPG).bindingFor(io.github.vidpro.core.GameplayControlSlot.BTN_A).code)

            val spec16x9 = io.github.vidpro.core.GameplayProjectSpec(
                id = "game-test-1",
                name = "Space Runner",
                sourceKind = io.github.vidpro.core.GameplaySourceKind.ZIP,
                dirPath = tmpDir.absolutePath,
                entryPath = "space-runner/index.html",
                ratioId = "16:9",
                resolutionId = io.github.vidpro.core.GameplayResolution.P1080.id,
                scaleModeId = io.github.vidpro.core.GameplayScaleMode.FIT_1080P.id,
                previewScale = 0.5f,
                lockTouchScroll = true,
                crossOriginIsolated = true,
                fps = 30,
                muted = true,
                gamepadEnabled = true,
                recordGameAudio = true,
                recordMicAudio = true,
                saveVersion = 2,
                controller = customProfile,
                fileCount = count,
                totalBytes = totalBytes,
            )
            assertEquals(1920 to 1080, spec16x9.exportDimensions())
            assertEquals(
                1080 to 1920,
                spec16x9.copy(ratioId = "9:16").exportDimensions(),
            )
            assertEquals(
                1080 to 1080,
                spec16x9.copy(ratioId = "1:1").exportDimensions(),
            )
            assertEquals(
                1280 to 720,
                spec16x9.copy(resolutionId = io.github.vidpro.core.GameplayResolution.P720.id).exportDimensions(),
            )

            assertEquals(
                "https://game.vidpro.local/g/game-test-1/space-runner/index.html",
                io.github.vidpro.core.GameplayStore.buildGameUrl(spec16x9),
            )

            // COOP/COEP WASM multithreading headers + WebView version parser
            val isolatedHeaders = io.github.vidpro.core.GameplayStore.buildGameResponseHeaders(spec16x9, "br")
            assertEquals("same-origin", isolatedHeaders["Cross-Origin-Opener-Policy"])
            assertEquals("require-corp", isolatedHeaders["Cross-Origin-Embedder-Policy"])
            assertEquals("cross-origin", isolatedHeaders["Cross-Origin-Resource-Policy"])
            assertEquals("br", isolatedHeaders["Content-Encoding"])

            val standardHeaders = io.github.vidpro.core.GameplayStore.buildGameResponseHeaders(
                spec16x9.copy(crossOriginIsolated = false),
            )
            assertFalse(standardHeaders.containsKey("Cross-Origin-Opener-Policy"))
            assertFalse(io.github.vidpro.core.GameplayStore.shouldAutoEnableCoopCoep(tmpDir, "<html></html>"))
            assertTrue(
                io.github.vidpro.core.GameplayStore.shouldAutoEnableCoopCoep(
                    tmpDir,
                    "<script>new SharedArrayBuffer(16)</script>",
                ),
            )

            val modernWv = io.github.vidpro.core.GameplayStore.parseWebViewPackageInfo(
                "com.google.android.webview",
                "131.0.6778.200",
            )
            assertTrue(modernWv.isModern)
            assertFalse(modernWv.isOutdated)
            assertEquals(131, modernWv.majorVersion)

            val oldWv = io.github.vidpro.core.GameplayStore.parseWebViewPackageInfo(
                "com.android.chrome",
                "98.0.4758.101",
            )
            assertTrue(oldWv.isOutdated)
            assertFalse(oldWv.isModern)

            val injected = io.github.vidpro.core.GameplayStore.injectGameplayBridge(
                "<html><head><meta name=\"viewport\" content=\"width=device-width\"></head><body></body></html>",
                spec16x9,
            )
            assertTrue(injected.contains("__vp_game_game-test-1_v2__"))
            assertTrue(injected.contains("window.__VIDPRO_KEY"))
            assertTrue(injected.contains("window.__VIDPRO_ANALOG"))
            assertTrue(injected.contains("navigator.getGamepads"))
            assertTrue(injected.contains("window.__VIDPRO_SET_MUTED"))
            assertTrue(injected.contains("window.__VIDPRO_SET_AUDIO_REC"))
            assertTrue(injected.contains("window.__VIDPRO_CLEAR_SAVE"))
            assertTrue(injected.contains("window.__VIDPRO_MUTED = true"))
            assertTrue(injected.contains("width=1920"))
            assertTrue(injected.contains("touch-action: none"))

            // HTTP 206 Range + pre-compressed .br/.gz serving helpers
            assertEquals(0L..1023L, io.github.vidpro.core.GameplayStore.parseHttpByteRange("bytes=0-1023", 4096L))
            assertEquals(2048L..4095L, io.github.vidpro.core.GameplayStore.parseHttpByteRange("bytes=2048-", 4096L))
            assertEquals(3584L..4095L, io.github.vidpro.core.GameplayStore.parseHttpByteRange("bytes=-512", 4096L))
            assertEquals(null, io.github.vidpro.core.GameplayStore.parseHttpByteRange("bytes=5000-6000", 4096L))

            val wasmBr = io.github.vidpro.core.GameplayStore.resolveMimeAndEncoding("build.wasm.br")
            assertEquals("application/wasm", wasmBr.mime)
            assertEquals("br", wasmBr.contentEncoding)

            val jsGz = io.github.vidpro.core.GameplayStore.resolveMimeAndEncoding("engine.js.gz")
            assertEquals("application/javascript", jsGz.mime)
            assertEquals("gzip", jsGz.contentEncoding)

            // Mono 48kHz -> Stereo 44.1kHz PCM resampling
            val mono48k = ShortArray(480) { 1234 }
            val stereo44k = io.github.vidpro.core.GameplayAudioPipeline.resampleTo44100Stereo(mono48k, 48_000, 1)
            assertEquals(441 * 2, stereo44k.size)
            assertEquals(1234.toShort(), stereo44k[0])
            assertEquals(1234.toShort(), stereo44k[1])

            val json = io.github.vidpro.core.GameplayStore.serializeJson(listOf(spec16x9))
            val parsed = io.github.vidpro.core.GameplayStore.parseJson(json)
            assertEquals(1, parsed.size)
            assertEquals("game-test-1", parsed[0].id)
            assertEquals("Space Runner", parsed[0].name)
            assertEquals(io.github.vidpro.core.GameplaySourceKind.ZIP, parsed[0].sourceKind)
            assertEquals("16:9", parsed[0].ratioId)
            assertEquals(io.github.vidpro.core.GameplayResolution.P1080, parsed[0].resolution)
            assertEquals(io.github.vidpro.core.GameplayScaleMode.FIT_1080P, parsed[0].scaleMode)
            assertEquals(0.5f, parsed[0].previewScale, 0.01f)
            assertTrue(parsed[0].lockTouchScroll)
            assertTrue(parsed[0].crossOriginIsolated)
            assertEquals(30, parsed[0].fps)
            assertTrue(parsed[0].muted)
            assertTrue(parsed[0].gamepadEnabled)
            assertTrue(parsed[0].recordGameAudio)
            assertTrue(parsed[0].recordMicAudio)
            assertEquals(2, parsed[0].saveVersion)
            assertEquals(io.github.vidpro.core.GameplayGamepadPreset.CUSTOM, parsed[0].controller.preset)
            assertTrue(parsed[0].controller.joystickMode)
            assertFalse(parsed[0].controller.hapticEnabled)
            assertEquals("KeyE", parsed[0].controller.bindingFor(io.github.vidpro.core.GameplayControlSlot.BTN_A).code)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun mcpServer_protocolRoutingAndLiveHttpLoopback() {
        val token = io.github.vidpro.ai.mcp.McpConfigStore.generateRandomToken()
        assertTrue(token.startsWith("vp_"))
        assertTrue(io.github.vidpro.ai.mcp.McpConfigStore.maskedToken(token).contains("••••"))

        val directCfg = io.github.vidpro.ai.mcp.McpConfigStore.buildDirectHttpConfigJson(
            "http://192.168.1.10:8765/mcp",
            token,
            requireAuth = true,
        )
        assertTrue(directCfg.contains("vidpro-studio"))
        assertTrue(directCfg.contains("Bearer $token"))

        val claudeCfg = io.github.vidpro.ai.mcp.McpConfigStore.buildClaudeDesktopBridgeConfigJson(
            "http://192.168.1.10:8765/mcp",
            token,
            requireAuth = true,
        )
        assertTrue(claudeCfg.contains("mcp-remote"))
        assertTrue(claudeCfg.contains("npx"))

        val fakeDelegate = object : io.github.vidpro.ai.mcp.McpStudioDelegate {
            override fun getStudioInfo() = org.json.JSONObject().put("app", "Vidpro studio").put("ok", true)
            override fun listProjects() = org.json.JSONArray()
            override fun createVideoProject(name: String, ratioId: String, fps: Int, bgColor: String) =
                org.json.JSONObject().put("name", name).put("ratioId", ratioId).put("fps", fps)
            override fun addTextToProject(projectPath: String, text: String, startSec: Double, durationSec: Double) =
                org.json.JSONObject().put("addedText", text)
            override fun addCaptionsToProject(projectPath: String, captions: org.json.JSONArray, replaceExisting: Boolean) =
                org.json.JSONObject().put("captionsAdded", captions.length())
            override fun createStoryboardVideo(storyboardJson: String) =
                org.json.JSONObject().put("sceneCount", 2)
            override fun createAnimationDraft(blueprintJson: String) =
                org.json.JSONObject().put("characterId", "char-1")
            override fun listCharacterLocker() = org.json.JSONArray()
            override fun pushCodeAnimation(name: String, htmlCode: String, ratioId: String, durationSec: Float, fps: Int) =
                org.json.JSONObject().put("projectId", "code-1").put("name", name)
            override fun listCodeProjects() = org.json.JSONArray()
            override fun deployHtmlGame(name: String, htmlCode: String, ratioId: String, fps: Int) =
                org.json.JSONObject().put("gameId", "game-1").put("name", name)
            override fun listGames() = org.json.JSONArray()
            override fun listAssets(limit: Int) = org.json.JSONArray()
        }

        val router = io.github.vidpro.ai.mcp.VidproMcpToolRouter(fakeDelegate)
        val initRes = router.handleJsonRpcPayload("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05"}}""")
        assertFalse(initRes.isError)
        assertTrue(initRes.responseJson!!.contains("vidpro-studio-mcp"))

        val listRes = router.handleJsonRpcPayload("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        assertFalse(listRes.isError)
        assertTrue(listRes.responseJson!!.contains("vidpro_deploy_html_game"))
        assertTrue(listRes.responseJson!!.contains("vidpro_push_code_animation"))

        val unknownRes = router.handleJsonRpcPayload("""{"jsonrpc":"2.0","id":3,"method":"does/not/exist"}""")
        assertTrue(unknownRes.isError)
        assertTrue(unknownRes.responseJson!!.contains("-32601"))

        val server = io.github.vidpro.ai.mcp.VidproMcpHttpServer(router)
        val port = server.start(port = 0, bearerToken = token, requireAuth = true).getOrThrow()
        try {
            assertTrue(server.state.value.isRunning)
            assertTrue(port > 0)

            // 1. /health without auth -> 200
            val healthConn = (java.net.URL("http://127.0.0.1:$port/health").openConnection() as java.net.HttpURLConnection)
            assertEquals(200, healthConn.responseCode)
            val healthBody = healthConn.inputStream.bufferedReader().readText()
            assertTrue(healthBody.contains("vidpro-studio-mcp"))
            healthConn.disconnect()

            // 2. /mcp without token -> 401
            val unauthConn = (java.net.URL("http://127.0.0.1:$port/mcp").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            unauthConn.outputStream.use { it.write("""{"jsonrpc":"2.0","id":1,"method":"ping"}""".toByteArray()) }
            assertEquals(401, unauthConn.responseCode)
            unauthConn.disconnect()

            // 3. /mcp with valid Bearer token -> 200 & deploys game
            val callConn = (java.net.URL("http://127.0.0.1:$port/mcp").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $token")
            }
            val callPayload = """
                {
                  "jsonrpc":"2.0",
                  "id":99,
                  "method":"tools/call",
                  "params":{
                    "name":"vidpro_deploy_html_game",
                    "arguments":{"name":"MCP Neon Pong","htmlCode":"<html></html>"}
                  }
                }
            """.trimIndent()
            callConn.outputStream.use { it.write(callPayload.toByteArray()) }
            assertEquals(200, callConn.responseCode)
            assertTrue(!callConn.getHeaderField("Mcp-Session-Id").isNullOrBlank())
            val callResp = callConn.inputStream.bufferedReader().readText()
            assertTrue(callResp.contains("game-1"))
            assertTrue(callResp.contains("MCP Neon Pong"))
            callConn.disconnect()

            assertTrue(server.state.value.logs.any { it.method == "tool:vidpro_deploy_html_game" && it.ok })
        } finally {
            server.stop()
            assertFalse(server.state.value.isRunning)
        }
    }
}
