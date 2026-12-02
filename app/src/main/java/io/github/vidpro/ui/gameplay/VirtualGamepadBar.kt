package io.github.vidpro.ui.gameplay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vidpro.core.GameplayControlSlot
import io.github.vidpro.core.GameplayControllerProfile
import io.github.vidpro.core.GameplayDetectedControls
import io.github.vidpro.core.GameplayGamepadPreset
import io.github.vidpro.core.KeyBinding
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette
import io.github.vidpro.ui.Type
import kotlin.math.hypot

/**
 * Ergonomic virtual controller sitting below the game stage (so it never enters captured MP4/PNG).
 * Supports 4-Way D-Pad or Analog Stick, Panah/WASD/RPG/Custom key presets, tactile haptics, and
 * auto-sync with both DOM KeyboardEvents and standard W3C `navigator.getGamepads()`.
 */
@Composable
fun VirtualGamepadBar(
    profile: GameplayControllerProfile,
    detected: GameplayDetectedControls,
    onProfileChange: (GameplayControllerProfile) -> Unit,
    onKeyEvent: (binding: KeyBinding, isDown: Boolean, gpIndex: Int) -> Unit,
    onAnalogMove: (lx: Float, ly: Float) -> Unit,
    onOpenCustomKeys: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    fun buzz() {
        if (profile.hapticEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val up = profile.bindingFor(GameplayControlSlot.UP)
    val down = profile.bindingFor(GameplayControlSlot.DOWN)
    val left = profile.bindingFor(GameplayControlSlot.LEFT)
    val right = profile.bindingFor(GameplayControlSlot.RIGHT)
    val btnA = profile.bindingFor(GameplayControlSlot.BTN_A)
    val btnB = profile.bindingFor(GameplayControlSlot.BTN_B)
    val btnSpace = profile.bindingFor(GameplayControlSlot.BTN_SPACE)
    val btnStart = profile.bindingFor(GameplayControlSlot.BTN_START)

    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF10131B))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Preset & Auto-Sync Bar
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameplayGamepadPreset.entries.forEach { preset ->
                val selected = profile.preset == preset
                Box(
                    Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) Palette.Accent else Palette.Card)
                        .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                        .clickable {
                            if (preset == GameplayGamepadPreset.CUSTOM) {
                                onProfileChange(profile.copy(preset = preset))
                                onOpenCustomKeys()
                            } else {
                                onProfileChange(profile.copy(preset = preset))
                            }
                        }
                        .padding(horizontal = 9.dp)
                        .testTag("gamepad_preset_${preset.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        preset.label,
                        style = Type.Tiny.copy(
                            color = if (selected) Palette.OnAccent else Palette.Text,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp,
                        ),
                    )
                }
            }

            Box(
                Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (profile.joystickMode) Color(0xFF1E3240) else Palette.Card)
                    .border(1.dp, if (profile.joystickMode) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                    .clickable { onProfileChange(profile.copy(joystickMode = !profile.joystickMode)) }
                    .padding(horizontal = 9.dp)
                    .testTag("gamepad_joystick_toggle"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (profile.joystickMode) "Analog" else "D-Pad",
                    style = Type.Tiny.copy(
                        color = if (profile.joystickMode) Palette.Accent else Palette.TextSecondary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                    ),
                )
            }

            Box(
                Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF152028))
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Sync: ${detected.summaryBadge()}",
                    style = Type.Tiny.copy(color = Color(0xFF8BE4F2), fontSize = 9.5f.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Main D-Pad / Analog Stick + Start + Action Buttons Row
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (profile.joystickMode) {
                AnalogStickPad(
                    onMove = { lx, ly -> onAnalogMove(lx, ly) },
                    onEngage = { buzz() },
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    DPadButton(
                        icon = LucideIcons.ChevronUp,
                        subLabel = up.shortLabel,
                        description = "Atas",
                        tag = "gamepad_up",
                        onPress = { isDown ->
                            if (isDown) buzz()
                            onKeyEvent(up, isDown, 12)
                        },
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DPadButton(
                            icon = LucideIcons.ChevronLeft,
                            subLabel = left.shortLabel,
                            description = "Kiri",
                            tag = "gamepad_left",
                            onPress = { isDown ->
                                if (isDown) buzz()
                                onKeyEvent(left, isDown, 14)
                            },
                        )
                        DPadButton(
                            icon = LucideIcons.ChevronRight,
                            subLabel = right.shortLabel,
                            description = "Kanan",
                            tag = "gamepad_right",
                            onPress = { isDown ->
                                if (isDown) buzz()
                                onKeyEvent(right, isDown, 15)
                            },
                        )
                    }
                    DPadButton(
                        icon = LucideIcons.ChevronDown,
                        subLabel = down.shortLabel,
                        description = "Bawah",
                        tag = "gamepad_down",
                        onPress = { isDown ->
                            if (isDown) buzz()
                            onKeyEvent(down, isDown, 13)
                        },
                    )
                }
            }

            // Center Mini Start / Esc Button
            SmallMenuButton(
                label = btnStart.shortLabel,
                tag = "gamepad_start",
                onPress = { isDown ->
                    if (isDown) buzz()
                    onKeyEvent(btnStart, isDown, 9)
                },
            )

            // Right: A/B + Space Action Cluster
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionButton(
                        label = btnB.shortLabel,
                        accent = Color(0xFF7C5CFF),
                        tag = "gamepad_b",
                        onPress = { isDown ->
                            if (isDown) buzz()
                            onKeyEvent(btnB, isDown, 1)
                        },
                    )
                    ActionButton(
                        label = btnA.shortLabel,
                        accent = Palette.Accent,
                        tag = "gamepad_a",
                        onPress = { isDown ->
                            if (isDown) buzz()
                            onKeyEvent(btnA, isDown, 0)
                        },
                    )
                }
                SpaceBarButton(
                    label = btnSpace.shortLabel,
                    tag = "gamepad_space",
                    onPress = { isDown ->
                        if (isDown) buzz()
                        onKeyEvent(btnSpace, isDown, 2)
                    },
                )
            }
        }
    }
}

@Composable
private fun AnalogStickPad(
    onMove: (lx: Float, ly: Float) -> Unit,
    onEngage: () -> Unit,
) {
    var knobX by remember { mutableFloatStateOf(0f) }
    var knobY by remember { mutableFloatStateOf(0f) }
    var active by remember { mutableStateOf(false) }

    Box(
        Modifier
            .size(124.dp)
            .clip(CircleShape)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        active = true
                        onEngage()
                        val maxR = size.width * 0.34f
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = offset.x - cx
                        val dy = offset.y - cy
                        val dist = hypot(dx, dy).coerceAtLeast(1f)
                        val clamped = if (dist > maxR) maxR / dist else 1f
                        val nx = ((dx * clamped) / maxR).coerceIn(-1f, 1f)
                        val ny = ((dy * clamped) / maxR).coerceIn(-1f, 1f)
                        knobX = nx
                        knobY = ny
                        onMove(nx, ny)
                    },
                    onDrag = { change, _ ->
                        val maxR = size.width * 0.34f
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val dx = change.position.x - cx
                        val dy = change.position.y - cy
                        val dist = hypot(dx, dy).coerceAtLeast(1f)
                        val clamped = if (dist > maxR) maxR / dist else 1f
                        val nx = ((dx * clamped) / maxR).coerceIn(-1f, 1f)
                        val ny = ((dy * clamped) / maxR).coerceIn(-1f, 1f)
                        knobX = nx
                        knobY = ny
                        onMove(nx, ny)
                    },
                    onDragEnd = {
                        active = false
                        knobX = 0f
                        knobY = 0f
                        onMove(0f, 0f)
                    },
                    onDragCancel = {
                        active = false
                        knobX = 0f
                        knobY = 0f
                        onMove(0f, 0f)
                    },
                )
            }
            .testTag("gamepad_analog_stick"),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val baseR = size.minDimension * 0.44f
            val knobR = size.minDimension * 0.21f
            val travelR = baseR - knobR * 0.45f
            drawCircle(color = Color(0xFF171C28), radius = baseR, center = c)
            drawCircle(
                color = if (active) Color(0xFF28D6E8) else Color(0xFF2C3448),
                radius = baseR,
                center = c,
                style = Stroke(width = 2.dp.toPx()),
            )
            val knobCenter = Offset(c.x + knobX * travelR, c.y + knobY * travelR)
            drawCircle(
                color = if (active) Color(0xFF28D6E8) else Color(0xFF333D54),
                radius = knobR,
                center = knobCenter,
            )
        }
    }
}

@Composable
private fun DPadButton(
    icon: ImageVector,
    subLabel: String,
    description: String,
    tag: String,
    onPress: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(48.dp, 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) Palette.Accent.copy(alpha = 0.28f) else Palette.Card)
            .border(1.dp, if (pressed) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
            .pointerInput(subLabel) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onPress(true)
                    waitForUpOrCancellation()
                    pressed = false
                    onPress(false)
                }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, if (pressed) Palette.Accent else Palette.Text, size = 19.dp, description = "$description ($subLabel)")
    }
}

@Composable
private fun SmallMenuButton(
    label: String,
    tag: String,
    onPress: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .width(48.dp)
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) Palette.Accent else Palette.Card)
            .border(1.dp, if (pressed) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
            .pointerInput(label) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onPress(true)
                    waitForUpOrCancellation()
                    pressed = false
                    onPress(false)
                }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = Type.Tiny.copy(
                color = if (pressed) Palette.OnAccent else Palette.TextSecondary,
                fontWeight = FontWeight.Bold,
                fontSize = 9.5f.sp,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun ActionButton(
    label: String,
    accent: Color,
    tag: String,
    onPress: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(if (pressed) accent else accent.copy(alpha = 0.22f))
            .border(1.5.dp, accent, CircleShape)
            .pointerInput(label) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onPress(true)
                    waitForUpOrCancellation()
                    pressed = false
                    onPress(false)
                }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = Type.Body.copy(
                color = if (pressed) Palette.OnAccent else Color.White,
                fontWeight = FontWeight.Black,
                fontSize = 13.sp,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun SpaceBarButton(
    label: String,
    tag: String,
    onPress: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .width(112.dp)
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (pressed) Palette.Accent else Palette.Card)
            .border(1.dp, if (pressed) Palette.Accent else Palette.Divider, RoundedCornerShape(12.dp))
            .pointerInput(label) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onPress(true)
                    waitForUpOrCancellation()
                    pressed = false
                    onPress(false)
                }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = Type.Tiny.copy(
                color = if (pressed) Palette.OnAccent else Palette.TextSecondary,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            ),
            maxLines = 1,
        )
    }
}
