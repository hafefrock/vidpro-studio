package io.github.vidpro.ui.gameplay

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vidpro.core.AnimCanvasRatio
import io.github.vidpro.core.GameplayControlSlot
import io.github.vidpro.core.GameplayControllerProfile
import io.github.vidpro.core.GameplayGamepadPreset
import io.github.vidpro.core.GameplayProjectSpec
import io.github.vidpro.core.GameplayResolution
import io.github.vidpro.core.GameplayScaleMode
import io.github.vidpro.core.GameplaySourceKind
import io.github.vidpro.core.GameplayStore
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette
import io.github.vidpro.ui.Type
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class GameplayEditorMode {
    NATIVE_RATIO,
    SHORTS_BLUR_9_16,
}

@Composable
internal fun GameplayLibrarySheet(
    games: List<GameplayProjectSpec>,
    activeGameId: String?,
    onDismiss: () -> Unit,
    onImportNew: () -> Unit,
    onSelectGame: (GameplayProjectSpec) -> Unit,
    onChangeEntryHtml: (GameplayProjectSpec, String) -> Unit,
    onResetSaveData: (GameplayProjectSpec) -> Unit,
    onRequestRename: (GameplayProjectSpec) -> Unit,
    onDeleteGame: (GameplayProjectSpec) -> Unit,
) {
    var expandedEntriesId by remember { mutableStateOf<String?>(null) }

    GameplayModalSheet(title = "Pustaka Game HTML & ZIP", onDismiss = onDismiss) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Accent)
                .clickable(onClick = onImportNew)
                .padding(horizontal = 14.dp)
                .testTag("gameplay_sheet_import_btn"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(LucideIcons.Download, Palette.OnAccent, size = 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                "Impor File .HTML atau Bundle .ZIP",
                style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold),
            )
        }

        if (games.isEmpty()) {
            Text(
                "Belum ada game tersimpan. Pilih file HTML atau arsip ZIP yang berisi index.html.",
                style = Type.Tiny.copy(color = Palette.TextSecondary),
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                games.forEach { item ->
                    val selected = item.id == activeGameId
                    val htmlEntries = remember(item.id, item.dirPath) {
                        GameplayStore.listHtmlEntries(File(item.dirPath))
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Color(0xFF17363F) else Palette.Card)
                            .border(1.dp, if (selected) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { onSelectGame(item) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (item.sourceKind == GameplaySourceKind.ZIP) Color(0xFF231D3B) else Color(0xFF17363F))
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    item.sourceKind.badge,
                                    style = Type.Tiny.copy(
                                        color = if (item.sourceKind == GameplaySourceKind.ZIP) Color(0xFFC4B5FD) else Palette.Accent,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp,
                                    ),
                                )
                            }
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.name,
                                    style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${item.ratioId} • ${item.resolution.id} • ${GameplayStore.formatBytes(item.totalBytes)} • ${item.fileCount} file",
                                    style = Type.Tiny.copy(color = Palette.TextSecondary),
                                )
                            }
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { onResetSaveData(item) }
                                    .testTag("gameplay_reset_save_${item.id}"),
                                contentAlignment = Alignment.Center,
                            ) { Glyph(LucideIcons.RotateCcw, Palette.TextSecondary, size = 15.dp, description = "Reset Save Data") }
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).clickable { onRequestRename(item) },
                                contentAlignment = Alignment.Center,
                            ) { Glyph(LucideIcons.Pencil, Palette.TextSecondary, size = 15.dp, description = "Ubah Nama") }
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).clickable { onDeleteGame(item) },
                                contentAlignment = Alignment.Center,
                            ) { Glyph(LucideIcons.Trash2, Color(0xFFFF7A88), size = 15.dp, description = "Hapus") }
                        }

                        if (htmlEntries.size > 1) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF0E131D))
                                    .clickable {
                                        expandedEntriesId = if (expandedEntriesId == item.id) null else item.id
                                    }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Entry: ${item.entryPath}",
                                    style = Type.Tiny.copy(color = Palette.Accent, fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "Ganti (${htmlEntries.size})",
                                    style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                )
                            }
                            if (expandedEntriesId == item.id) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    htmlEntries.forEach { entry ->
                                        val isCur = entry == item.entryPath
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (isCur) Palette.Accent else Palette.Panel)
                                                .border(1.dp, if (isCur) Palette.Accent else Palette.Divider, RoundedCornerShape(6.dp))
                                                .clickable {
                                                    onChangeEntryHtml(item, entry)
                                                    expandedEntriesId = null
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        ) {
                                            Text(
                                                entry,
                                                style = Type.Tiny.copy(
                                                    color = if (isCur) Palette.OnAccent else Palette.Text,
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GameplayRenameSheet(
    target: GameplayProjectSpec,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draftName by remember(target.id) { mutableStateOf(target.name) }
    GameplayModalSheet(title = "Ubah Nama Game", onDismiss = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Card)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            BasicTextField(
                value = draftName,
                onValueChange = { draftName = it.take(40) },
                singleLine = true,
                textStyle = Type.Body.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Accent)
                .clickable { onConfirm(draftName) },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(LucideIcons.Check, Palette.OnAccent, size = 16.dp)
            Spacer(Modifier.width(6.dp))
            Text("Simpan Nama", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
        }
    }
}

@Composable
internal fun GameplaySettingsSheet(
    game: GameplayProjectSpec,
    onDismiss: () -> Unit,
    onUpdate: (GameplayProjectSpec) -> Unit,
    onSelectAudioMode: (recordGameAudio: Boolean, recordMicAudio: Boolean) -> Unit,
    onOpenCustomKeys: () -> Unit,
) {
    GameplayModalSheet(title = "Setelan Layar, Audio & Kontrol", onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 450.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Rasio Layar Game (HP Tetap Portrait)", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimCanvasRatio.entries.forEach { ratio ->
                    val on = game.ratioId == ratio.id
                    val ratioIcon = when (ratio) {
                        AnimCanvasRatio.SQUARE -> LucideIcons.Square
                        AnimCanvasRatio.PORTRAIT -> LucideIcons.RectangleVertical
                        AnimCanvasRatio.LANDSCAPE -> LucideIcons.RectangleHorizontal
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { onUpdate(game.copy(ratioId = ratio.id)) }
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(ratioIcon, if (on) Palette.OnAccent else Palette.Accent, size = 14.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            ratio.id,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.OnAccent else Palette.Text,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }

            val (outW, outH) = game.exportDimensions()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Resolusi Video & Snapshot", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
                Text("${outW}×${outH} px", style = Type.Tiny.copy(color = Palette.Accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GameplayResolution.entries.forEach { res ->
                    val on = game.resolution == res
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { onUpdate(game.copy(resolutionId = res.id)) }
                            .testTag("gameplay_res_${res.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            res.label,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.OnAccent else Palette.Text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }

            Text("Frame Rate Rekam", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(18, 24, 30).forEach { fps ->
                    val on = game.fps == fps
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { onUpdate(game.copy(fps = fps)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$fps FPS",
                            style = Type.Tiny.copy(
                                color = if (on) Palette.OnAccent else Palette.Text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }

            Text("Ukuran Preview di Layar (Rekam Tetap ${outW}×${outH})", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.50f to "Kecil 50%", 0.75f to "Sedang 75%", 1.0f to "Penuh 100%").forEach { (scaleVal, label) ->
                    val on = abs(game.previewScale - scaleVal) < 0.05f
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { onUpdate(game.copy(previewScale = scaleVal)) }
                            .testTag("gameplay_preview_scale_${(scaleVal * 100).roundToInt()}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.OnAccent else Palette.Text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.5f.sp,
                            ),
                        )
                    }
                }
            }

            Text("Skala Konten Game (Viewport)", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GameplayScaleMode.entries.forEach { mode ->
                    val on = game.scaleMode == mode
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { onUpdate(game.copy(scaleModeId = mode.id)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            mode.label,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.OnAccent else Palette.Text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }

            // Audio Options
            Text("Audio Rekaman MP4", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val modes = listOf(
                    Triple(false to false, "Bisu", "gameplay_audio_mode_silent"),
                    Triple(true to false, "Game", "gameplay_audio_mode_game"),
                    Triple(false to true, "Mic Saja", "gameplay_audio_mode_mic"),
                    Triple(true to true, "Game+Mic", "gameplay_audio_mode_both"),
                )
                modes.forEach { (flags, label, tag) ->
                    val on = game.recordGameAudio == flags.first && game.recordMicAudio == flags.second
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                            .clickable { onSelectAudioMode(flags.first, flags.second) }
                            .testTag(tag),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.OnAccent else Palette.Text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.5f.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
            SettingToggleRow(
                title = "Rekam Audio Internal Game",
                subtitle = "Matikan jika ingin rekam tanpa suara bawaan game",
                checked = game.recordGameAudio,
                testTag = "gameplay_toggle_game_audio",
                onCheckedChange = { onSelectAudioMode(it, game.recordMicAudio) },
            )
            SettingToggleRow(
                title = "Rekam Mic Komentar",
                subtitle = "Campur suara mikrofon; matikan kedua opsi untuk video bisu",
                checked = game.recordMicAudio,
                testTag = "gameplay_toggle_mic_audio",
                onCheckedChange = { onSelectAudioMode(game.recordGameAudio, it) },
            )

            // Touch & Controller Options
            Text("Kontrol & Kenyamanan", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            SettingToggleRow(
                title = "Kunci Scroll Halaman",
                subtitle = "Mencegah layar bergeser saat menggeser kontrol game",
                checked = game.lockTouchScroll,
                testTag = "gameplay_toggle_touch_lock",
                onCheckedChange = { onUpdate(game.copy(lockTouchScroll = it)) },
            )
            SettingToggleRow(
                title = "Getar Tombol Gamepad",
                subtitle = "Umpan balik getar halus saat menekan D-Pad & tombol aksi",
                checked = game.controller.hapticEnabled,
                testTag = "gameplay_toggle_haptic",
                onCheckedChange = { onUpdate(game.copy(controller = game.controller.copy(hapticEnabled = it))) },
            )

            GameplayActionRow(
                icon = LucideIcons.Keyboard,
                title = "Atur Pemetaan Tombol Kustom",
                subtitle = "Ubah tombol Atas/Bawah/A/B/Spasi/Menu sesuai kebutuhan game",
                onClick = onOpenCustomKeys,
            )

            // Browser Engine & WASM Multithreading
            val ctx = LocalContext.current
            val webViewInfo = remember { GameplayStore.inspectSystemWebView() }
            Text("Mesin Browser & WASM", style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold))
            SettingToggleRow(
                title = "Mode WASM Multithread (COOP/COEP)",
                subtitle = "Aktifkan SharedArrayBuffer untuk game berat Godot 4 / Unity",
                checked = game.crossOriginIsolated,
                testTag = "gameplay_toggle_coop_coep",
                onCheckedChange = { onUpdate(game.copy(crossOriginIsolated = it)) },
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Card)
                    .border(
                        1.dp,
                        if (webViewInfo.isOutdated) Color(0xFFFFB800).copy(alpha = 0.55f) else Palette.Divider,
                        RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        webViewInfo.friendlyEngineName,
                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "v${webViewInfo.versionName} • ${webViewInfo.badgeLabel}",
                        style = Type.Tiny.copy(
                            color = when {
                                webViewInfo.isOutdated -> Color(0xFFFFCA3A)
                                webViewInfo.isModern -> Palette.Accent
                                else -> Palette.TextSecondary
                            },
                            fontSize = 10.5f.sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (webViewInfo.isOutdated) Color(0xFFFFB800) else Color(0xFF17363F))
                        .clickable {
                            val pkg = webViewInfo.packageName
                            val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            val webIntent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://play.google.com/store/apps/details?id=$pkg"),
                            ).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { ctx.startActivity(marketIntent) }.onFailure {
                                runCatching { ctx.startActivity(webIntent) }
                            }
                        }
                        .padding(horizontal = 10.dp)
                        .testTag("gameplay_update_webview_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (webViewInfo.isOutdated) "Update" else "Play Store",
                        style = Type.Tiny.copy(
                            color = if (webViewInfo.isOutdated) Palette.OnAccent else Palette.Accent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5f.sp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
internal fun GameplayCustomKeySheet(
    profile: GameplayControllerProfile,
    onDismiss: () -> Unit,
    onSave: (GameplayControllerProfile) -> Unit,
) {
    var editingSlot by remember { mutableStateOf<GameplayControlSlot?>(null) }

    GameplayModalSheet(title = "Pemetaan Tombol Kustom", onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GameplayControlSlot.entries.forEach { slot ->
                val cur = profile.bindingFor(slot)
                val expanded = editingSlot == slot
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card)
                        .border(1.dp, if (expanded) Palette.Accent else Palette.Divider, RoundedCornerShape(10.dp))
                        .clickable { editingSlot = if (expanded) null else slot }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(slot.defaultLabel, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF17363F))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "${cur.shortLabel} (${cur.code})",
                                style = Type.Tiny.copy(color = Palette.Accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                            )
                        }
                    }
                    if (expanded) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GameplayControllerProfile.BINDABLE_KEY_CHOICES.forEach { choice ->
                                val active = choice.code == cur.code
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) Palette.Accent else Palette.Panel)
                                        .border(1.dp, if (active) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                                        .clickable {
                                            val updatedMap = profile.customOverrides.toMutableMap()
                                            updatedMap[slot] = choice
                                            onSave(profile.copy(preset = GameplayGamepadPreset.CUSTOM, customOverrides = updatedMap))
                                            editingSlot = null
                                        }
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        choice.shortLabel,
                                        style = Type.Tiny.copy(
                                            color = if (active) Palette.OnAccent else Palette.Text,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GameplayPostRecordSheet(
    clipFile: File,
    elapsedText: String,
    ratio: AnimCanvasRatio,
    highlightCount: Int,
    onDismissDiscard: () -> Unit,
    onOpenInEditor: (GameplayEditorMode) -> Unit,
    onSaveToAssets: () -> Unit,
    onExportToGallery: () -> Unit,
) {
    val subNote = if (highlightCount > 0) {
        " • $highlightCount momen ditandai akan otomatis terpotong di timeline"
    } else {
        ""
    }
    GameplayModalSheet(
        title = "Rekaman Selesai ($elapsedText)",
        onDismiss = onDismissDiscard,
    ) {
        if (highlightCount > 0) {
            Text(
                "$highlightCount penanda highlight terekam ($ratio$subNote).",
                style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold),
            )
        }
        GameplayActionRow(
            icon = LucideIcons.Film,
            title = "Masukkan ke Video Editor (${ratio.id})",
            subtitle = "Buka klip gameplay sesuai rasio asli di timeline untuk diedit atau tambah efek",
            onClick = { onOpenInEditor(GameplayEditorMode.NATIVE_RATIO) },
        )
        if (ratio != AnimCanvasRatio.PORTRAIT) {
            GameplayActionRow(
                icon = LucideIcons.LayoutTemplate,
                title = "Buka sebagai 9:16 Shorts (Blur Latar)",
                subtitle = "Bingkai otomatis untuk Reels/TikTok/Shorts dengan latar gameplay blur atas-bawah",
                onClick = { onOpenInEditor(GameplayEditorMode.SHORTS_BLUR_9_16) },
            )
        }
        GameplayActionRow(
            icon = LucideIcons.Shapes,
            title = "Simpan ke My Assets",
            subtitle = "Simpan klip video ke folder Gameplay di My Assets",
            onClick = onSaveToAssets,
        )
        GameplayActionRow(
            icon = LucideIcons.Download,
            title = "Ekspor MP4 ke Galeri",
            subtitle = "Simpan ke Movies/Vidpro studio dan juga My Assets",
            onClick = onExportToGallery,
        )
        GameplayActionRow(
            icon = LucideIcons.Trash2,
            title = "Buang Rekaman",
            subtitle = "Hapus rekaman ini dan lanjutkan bermain",
            tint = Color(0xFFFF7A88),
            onClick = onDismissDiscard,
        )
    }
}

@Composable
internal fun GameplaySnapshotSheet(
    resolutionLabel: String,
    onDismissDiscard: () -> Unit,
    onSaveAssetsAndGallery: () -> Unit,
    onSaveAssetsOnly: () -> Unit,
) {
    GameplayModalSheet(
        title = "Snapshot $resolutionLabel Berhasil",
        onDismiss = onDismissDiscard,
    ) {
        GameplayActionRow(
            icon = LucideIcons.Camera,
            title = "Simpan PNG ke Galeri & My Assets",
            subtitle = "Tangkapan layar murni tanpa HUD ke Pictures/Vidpro studio & folder Gameplay",
            onClick = onSaveAssetsAndGallery,
        )
        GameplayActionRow(
            icon = LucideIcons.Shapes,
            title = "Simpan ke My Assets Saja",
            subtitle = "Jadikan stiker/latar siap pakai di Video Editor",
            onClick = onSaveAssetsOnly,
        )
        GameplayActionRow(
            icon = LucideIcons.Trash2,
            title = "Buang Snapshot",
            subtitle = "Hapus tangkapan layar ini",
            tint = Color(0xFFFF7A88),
            onClick = onDismissDiscard,
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary))
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Palette.OnAccent,
                checkedTrackColor = Palette.Accent,
            ),
        )
    }
}

@Composable
internal fun GameplayActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color = Palette.Accent,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(icon, tint, size = 18.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary))
        }
    }
}

@Composable
internal fun GameplayModalSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = Type.Title.copy(fontSize = 16.sp, color = Palette.Text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }
            content()
        }
    }
}
