package io.github.artcraftandroid.capcraft.ui.ai

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ai.LockerCharacterProfile
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette

private val LOCKER_SHIRT_COLORS = listOf(
    "#00CAE0", "#FF3B5C", "#7C5CFF", "#FFB800", "#28D17C", "#252936",
)
private val LOCKER_ARCHETYPES = listOf("hero", "chibi", "stickman")
private val LOCKER_HAIRSTYLES = listOf("spiky", "short", "bob", "ponytail", "cap", "bald")
private val LOCKER_EXPRESSIONS = listOf("happy", "cool", "surprised", "wink", "angry")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CharacterLockerSheet(
    profiles: List<LockerCharacterProfile>,
    pinnedIds: Set<String>,
    availableDrafts: List<CharacterSpec>,
    onTogglePin: (String) -> Unit,
    onImportDraft: (CharacterSpec) -> Unit,
    onCreateCustom: (
        name: String,
        archetype: String,
        shirtColor: String,
        hairStyle: String,
        hairColor: String,
        skinColor: String,
        expression: String,
        notes: String,
    ) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)

    var showCreateForm by remember { mutableStateOf(false) }
    var showImportPicker by remember { mutableStateOf(false) }

    var newName by remember { mutableStateOf("") }
    var newArchetype by remember { mutableStateOf("hero") }
    var newShirtColor by remember { mutableStateOf("#00CAE0") }
    var newHairStyle by remember { mutableStateOf("spiky") }
    var newExpression by remember { mutableStateOf("happy") }
    var newNotes by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x73000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .testTag("ai_character_locker_sheet"),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(36.dp, 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Palette.Divider),
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.UserRound, Palette.Accent, size = 18.dp)
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Character Locker",
                        color = Palette.Text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Sematkan karakter agar tampil konsisten di tiap scene.",
                        color = Palette.TextSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, Palette.Text, size = 18.dp, description = "Tutup")
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (showCreateForm) Palette.Accent else Palette.Card)
                        .border(1.dp, if (showCreateForm) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                        .clickable {
                            showCreateForm = !showCreateForm
                            if (showCreateForm) showImportPicker = false
                        }
                        .padding(horizontal = 10.dp)
                        .testTag("locker_toggle_create"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Glyph(
                        LucideIcons.Plus,
                        if (showCreateForm) Palette.OnAccent else Palette.Accent,
                        size = 14.dp,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Buat Profil",
                        color = if (showCreateForm) Palette.OnAccent else Palette.Text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (showImportPicker) Palette.EffectClip else Palette.Card)
                        .border(1.dp, if (showImportPicker) Palette.EffectClip else Palette.Divider, RoundedCornerShape(10.dp))
                        .clickable {
                            showImportPicker = !showImportPicker
                            if (showImportPicker) showCreateForm = false
                        }
                        .padding(horizontal = 10.dp)
                        .testTag("locker_toggle_import"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Glyph(
                        LucideIcons.Layers,
                        if (showImportPicker) Color.White else Palette.EffectClip,
                        size = 14.dp,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Dari Draft (${availableDrafts.size})",
                        color = if (showImportPicker) Color.White else Palette.Text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            AnimatedVisibility(visible = showCreateForm) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Palette.Card)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Profil Karakter Baru",
                        color = Palette.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    LockerInputField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = "Nama karakter (mis. Raka Cyber)",
                        tag = "locker_name_input",
                    )

                    Text("Gaya Dasar", color = Palette.TextSecondary, fontSize = 11.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LOCKER_ARCHETYPES.forEach { arch ->
                            LockerChip(
                                label = arch,
                                selected = newArchetype == arch,
                                onClick = { newArchetype = arch },
                            )
                        }
                    }

                    Text("Warna Utama / Baju", color = Palette.TextSecondary, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LOCKER_SHIRT_COLORS.forEach { hex ->
                            val selected = newShirtColor.equals(hex, ignoreCase = true)
                            val col = parseLockerColor(hex, Palette.Accent)
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(col)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) Color.White else Palette.Divider,
                                        shape = CircleShape,
                                    )
                                    .clickable { newShirtColor = hex },
                            )
                        }
                    }

                    Text("Rambut & Ekspresi", color = Palette.TextSecondary, fontSize = 11.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LOCKER_HAIRSTYLES.forEach { h ->
                            LockerChip(
                                label = h,
                                selected = newHairStyle == h,
                                onClick = { newHairStyle = h },
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LOCKER_EXPRESSIONS.forEach { exp ->
                            LockerChip(
                                label = exp,
                                selected = newExpression == exp,
                                onClick = { newExpression = exp },
                            )
                        }
                    }

                    LockerInputField(
                        value = newNotes,
                        onValueChange = { newNotes = it },
                        placeholder = "Catatan ciri khas opsional (mis. jaket neon, energik)",
                        tag = "locker_notes_input",
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Accent)
                            .clickable {
                                onCreateCustom(
                                    newName.ifBlank { "Hero Neon" },
                                    newArchetype,
                                    newShirtColor,
                                    newHairStyle,
                                    "#232533",
                                    "#FFDBAC",
                                    newExpression,
                                    newNotes,
                                )
                                newName = ""
                                newNotes = ""
                                showCreateForm = false
                            }
                            .testTag("locker_save_custom"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Glyph(LucideIcons.Check, Palette.OnAccent, size = 15.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Simpan & Sematkan",
                            color = Palette.OnAccent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showImportPicker) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Palette.Card)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Ambil dari Draft Studio",
                        color = Palette.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (availableDrafts.isEmpty()) {
                        Text(
                            text = "Belum ada draft animasi di studio.",
                            color = Palette.TextSecondary,
                            fontSize = 12.sp,
                        )
                    } else {
                        availableDrafts.take(6).forEach { draft ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Palette.Panel)
                                    .clickable {
                                        onImportDraft(draft)
                                        showImportPicker = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = draft.name,
                                    color = Palette.Text,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "+ Simpan",
                                    color = Palette.Accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (profiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Locker kosong. Buat profil baru atau import dari draft.",
                        color = Palette.TextSecondary,
                        fontSize = 12.5.sp,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(profiles, key = { it.id }) { profile ->
                        val pinned = profile.id in pinnedIds
                        val shirtCol = parseLockerColor(profile.appearance.shirtColor, Palette.Accent)
                        val hairCol = parseLockerColor(profile.appearance.hairColor, Palette.TextSecondary)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (pinned) Palette.Accent.copy(alpha = 0.12f) else Palette.Card)
                                .border(
                                    width = 1.dp,
                                    color = if (pinned) Palette.Accent else Palette.Divider,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable { onTogglePin(profile.id) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("locker_item_${profile.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(shirtCol.copy(alpha = 0.25f))
                                    .border(1.5.dp, shirtCol, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(hairCol),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = profile.name,
                                        color = Palette.Text,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (profile.sourceCharId != null) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Art",
                                            color = Palette.EffectClip,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                Text(
                                    text = "${profile.appearance.archetype} • ${profile.appearance.hairStyle} • ${profile.appearance.expression}",
                                    color = Palette.TextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (profile.notes.isNotBlank()) {
                                    Text(
                                        text = profile.notes,
                                        color = Palette.TextTertiary,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (pinned) Palette.Accent else Palette.Panel)
                                    .border(
                                        1.dp,
                                        if (pinned) Palette.Accent else Palette.Divider,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = if (pinned) "Disematkan" else "Sematkan",
                                    color = if (pinned) Palette.OnAccent else Palette.Text,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .clickable { onDelete(profile.id) }
                                    .testTag("locker_delete_${profile.id}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Glyph(LucideIcons.Trash2, Palette.Danger, size = 15.dp, description = "Hapus profil")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LockerChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Palette.Accent else Palette.Panel)
            .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Palette.OnAccent else Palette.Text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun LockerInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    tag: String,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Divider, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = Palette.TextTertiary,
                fontSize = 12.5.sp,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = Palette.Text, fontSize = 12.5.sp),
            cursorBrush = SolidColor(Palette.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag),
        )
    }
}

private fun parseLockerColor(hex: String, fallback: Color): Color {
    val parsed = runCatching { android.graphics.Color.parseColor(hex.trim()) }.getOrNull() ?: return fallback
    return Color(parsed)
}
