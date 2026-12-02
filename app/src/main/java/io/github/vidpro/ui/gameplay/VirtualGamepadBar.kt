package io.github.vidpro.ui.gameplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette
import io.github.vidpro.ui.Type

/**
 * Ergonomic virtual D-Pad and Action buttons positioned cleanly **below** the game preview WebView
 * so keyboard-driven HTML/ZIP games play smoothly on mobile without polluting screen-region MP4 captures.
 */
@Composable
fun VirtualGamepadBar(
    onKeyEvent: (key: String, code: String, keyCode: Int, isDown: Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF10131B))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left: Tactile 4-way D-Pad
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            DPadButton(
                icon = LucideIcons.ChevronUp,
                description = "Atas",
                tag = "gamepad_up",
                onPress = { down -> onKeyEvent("ArrowUp", "ArrowUp", 38, down) },
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DPadButton(
                    icon = LucideIcons.ChevronLeft,
                    description = "Kiri",
                    tag = "gamepad_left",
                    onPress = { down -> onKeyEvent("ArrowLeft", "ArrowLeft", 37, down) },
                )
                DPadButton(
                    icon = LucideIcons.ChevronRight,
                    description = "Kanan",
                    tag = "gamepad_right",
                    onPress = { down -> onKeyEvent("ArrowRight", "ArrowRight", 39, down) },
                )
            }
            DPadButton(
                icon = LucideIcons.ChevronDown,
                description = "Bawah",
                tag = "gamepad_down",
                onPress = { down -> onKeyEvent("ArrowDown", "ArrowDown", 40, down) },
            )
        }

        // Right: Space + A/B Action Buttons
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(
                    label = "B",
                    accent = Color(0xFF7C5CFF),
                    tag = "gamepad_b",
                    onPress = { down -> onKeyEvent("x", "KeyX", 88, down) },
                )
                ActionButton(
                    label = "A",
                    accent = Palette.Accent,
                    tag = "gamepad_a",
                    onPress = { down -> onKeyEvent("Enter", "Enter", 13, down) },
                )
            }
            Spacer(Modifier.height(2.dp))
            SpaceBarButton(
                tag = "gamepad_space",
                onPress = { down -> onKeyEvent(" ", "Space", 32, down) },
            )
        }
    }
}

@Composable
private fun DPadButton(
    icon: ImageVector,
    description: String,
    tag: String,
    onPress: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(48.dp, 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) Palette.Accent.copy(alpha = 0.28f) else Palette.Card)
            .border(1.dp, if (pressed) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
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
        Glyph(icon, if (pressed) Palette.Accent else Palette.Text, size = 20.dp, description = description)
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
            .pointerInput(Unit) {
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
                fontSize = 15.sp,
            ),
        )
    }
}

@Composable
private fun SpaceBarButton(
    tag: String,
    onPress: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .width(112.dp)
            .height(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (pressed) Palette.Accent else Palette.Card)
            .border(1.dp, if (pressed) Palette.Accent else Palette.Divider, RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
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
            "SPASI",
            style = Type.Tiny.copy(
                color = if (pressed) Palette.OnAccent else Palette.TextSecondary,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            ),
        )
    }
}
