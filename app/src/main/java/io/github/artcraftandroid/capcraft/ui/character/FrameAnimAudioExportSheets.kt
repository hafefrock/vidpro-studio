package io.github.artcraftandroid.capcraft.ui.character

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.AnimExportRes
import io.github.artcraftandroid.capcraft.core.BonePartId
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.core.FrameAnimExportListener
import io.github.artcraftandroid.capcraft.core.FrameAnimExporter
import io.github.artcraftandroid.capcraft.core.FrameAnimSpec
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Audio Track Sheet for Frame-by-Frame Animation Studio:
 * import audio/music, inspect waveform bars, adjust volume & start offset, mute, or remove.
 */
@Composable
internal fun StageAudioSheet(
    fa: FrameAnimSpec,
    waveformPeaks: FloatArray,
    onPickAudio: () -> Unit,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOffsetChange: (Float) -> Unit,
    onRemoveAudio: () -> Unit,
    onDismiss: () -> Unit,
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
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(LucideIcons.Music2, Palette.Accent, size = 18.dp)
                    Text("Audio Track Animasi", style = Type.Title.copy(fontSize = 15.sp))
                }
                Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Close")
                }
            }

            if (!fa.audioEnabled) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Palette.Card)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Glyph(LucideIcons.AudioWaveform, Palette.Accent, size = 28.dp)
                    Text("Tambahkan Musik atau Voiceover", style = Type.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text(
                        "Audio akan diputar sinkron dengan timeline frame dan otomatis ikut terekspor ke MP4.",
                        style = Type.Tiny.copy(color = Palette.TextSecondary),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Accent)
                            .clickable(onClick = onPickAudio)
                            .testTag("anim_audio_import_btn"),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(LucideIcons.FileAudio2, Palette.OnAccent, size = 16.dp)
                        Spacer(Modifier.width(7.dp))
                        Text("Pilih File Audio / MP3", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                    }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF171B27))
                        .border(1.dp, if (fa.audioMuted) Palette.Divider else Palette.Accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (fa.audioMuted) Palette.Card else Palette.Accent.copy(alpha = 0.2f))
                                .clickable(onClick = onToggleMute)
                                .testTag("anim_audio_mute_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(
                                if (fa.audioMuted) LucideIcons.VolumeX else LucideIcons.Volume2,
                                if (fa.audioMuted) Palette.TextSecondary else Palette.Accent,
                                size = 16.dp,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                fa.audioTitle.ifBlank { "Audio Track" },
                                style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "Durasi animasi: ${String.format(Locale.US, "%.1fs", fa.totalDurationSec())} • Offset ${String.format(Locale.US, "%.1fs", fa.audioOffsetSec)}",
                                style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp),
                            )
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(Palette.Card)
                                .clickable(onClick = onPickAudio)
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        ) {
                            Text("Ganti", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                        }
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onRemoveAudio)
                                .testTag("anim_audio_delete_btn"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(LucideIcons.Trash2, Color(0xFFFF6B7A), size = 14.dp)
                        }
                    }

                    // Waveform Preview Bars
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0E1119))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val bars = if (waveformPeaks.isNotEmpty()) waveformPeaks else FloatArray(48) { 0.25f }
                            val count = bars.size.coerceAtLeast(1)
                            val step = size.width / count
                            val midY = size.height * 0.5f
                            val barColor = if (fa.audioMuted) Color(0xFF475068) else Palette.Accent
                            for (i in 0 until count) {
                                val amp = (bars[i] * size.height * 0.44f).coerceAtLeast(2f)
                                val x = i * step + step * 0.5f
                                drawLine(
                                    color = barColor,
                                    start = Offset(x, midY - amp),
                                    end = Offset(x, midY + amp),
                                    strokeWidth = (step * 0.55f).coerceIn(2f, 5f),
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Volume ${(fa.audioVolume * 100).roundToInt()}%", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(86.dp))
                        Slider(
                            value = fa.audioVolume,
                            onValueChange = onVolumeChange,
                            valueRange = 0f..1f,
                            modifier = Modifier.weight(1f).height(26.dp),
                            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                        )
                    }

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Offset ${String.format(Locale.US, "%.1fs", fa.audioOffsetSec)}", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(86.dp))
                        Slider(
                            value = fa.audioOffsetSec.coerceIn(0f, 30f),
                            onValueChange = onOffsetChange,
                            valueRange = 0f..30f,
                            modifier = Modifier.weight(1f).height(26.dp),
                            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Direct MP4 Export + Video Editor Handoff Sheet inside Animation Studio.
 */
@Composable
internal fun StageDirectExportSheet(
    context: Context,
    spec: CharacterSpec,
    fa: FrameAnimSpec,
    onUseOnMedia: (CharacterSpec) -> Unit,
    onUseOnBlankVideo: (CharacterSpec) -> Unit,
    onDismiss: () -> Unit,
) {
    var exportFormat by remember { mutableStateOf("mp4") } // "mp4" | "gif"
    var selectedRes by remember { mutableStateOf(AnimExportRes.HD_720) }
    var loopCount by remember { mutableIntStateOf(if (fa.totalDurationSec() < 2.0f) 2 else 1) }
    var includeAudio by remember { mutableStateOf(fa.audioEnabled && !fa.audioMuted) }
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var exportedUri by remember { mutableStateOf<Uri?>(null) }
    var exportedMime by remember { mutableStateOf("video/mp4") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (!exporting) onDismiss()
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Ekspor & Pakai Animasi", style = Type.Title.copy(fontSize = 15.sp))
                if (!exporting) {
                    Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                        Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Close")
                    }
                }
            }

            // Direct MP4 / GIF Export Panel
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF161B28))
                    .border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val totalSec = if (exportFormat == "mp4") fa.totalDurationSec() * loopCount else fa.totalDurationSec()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Glyph(
                            when (exportFormat) {
                                "gif" -> LucideIcons.ImagePlay
                                "png_zip" -> LucideIcons.Layers
                                else -> LucideIcons.Download
                            },
                            Palette.Accent,
                            size = 16.dp,
                        )
                        Text(
                            when (exportFormat) {
                                "gif" -> "Ekspor GIF Stiker"
                                "png_zip" -> "Ekspor PNG Sequence (ZIP)"
                                else -> "Ekspor MP4 Langsung"
                            },
                            style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.Bold),
                        )
                    }
                    Text(
                        when (exportFormat) {
                            "png_zip" -> "${fa.canvasRatio.id} • ${fa.frames.size} PNG"
                            else -> "${fa.canvasRatio.id} • ${fa.fps} fps • ${String.format(Locale.US, "%.1fs", totalSec)}"
                        },
                        style = Type.Tiny.copy(color = Palette.Accent, fontSize = 10.sp),
                    )
                }

                if (exportedUri != null) {
                    val uri = exportedUri!!
                    val isGif = exportedMime == "image/gif"
                    val isZip = exportedMime == "application/zip"
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF13332C))
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Glyph(LucideIcons.CircleCheck, Color(0xFF2EE6A8), size = 18.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                when {
                                    isZip -> "ZIP PNG Tersimpan!"
                                    isGif -> "GIF Tersimpan di Galeri!"
                                    else -> "MP4 Tersimpan di Galeri!"
                                },
                                style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.Bold),
                            )
                            Text(
                                when {
                                    isZip -> "Folder: Download/CapCraft"
                                    isGif -> "Folder: Pictures/CapCraft"
                                    else -> "Folder: Movies/CapCraft"
                                },
                                style = Type.Tiny.copy(color = Color(0xFFA7E8D0), fontSize = 10.sp),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Palette.Card)
                                .clickable {
                                    runCatching {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = exportedMime
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(share, null))
                                    }
                                },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Glyph(LucideIcons.Share2, Palette.Accent, size = 15.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Bagikan", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                        }
                        if (!isZip) {
                            Row(
                                Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Palette.Accent)
                                    .clickable {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW)
                                                    .setDataAndType(uri, exportedMime)
                                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    },
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Glyph(LucideIcons.Play, Palette.OnAccent, size = 15.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (isGif) "Lihat GIF" else "Putar Video",
                                    style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold),
                                )
                            }
                        }
                    }
                    Text(
                        "Ekspor ulang format lain",
                        style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.clickable { exportedUri = null },
                    )
                } else if (exporting) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                when (exportFormat) {
                                    "gif" -> "Membuat GIF animasi..."
                                    "png_zip" -> "Mengemas PNG transparan..."
                                    else -> "Merender video MP4..."
                                },
                                style = Type.Small.copy(color = Color.White),
                            )
                            Text("${(progress * 100).roundToInt()}%", style = Type.Small.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                        }
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                            color = Palette.Accent,
                            trackColor = Palette.CardPressed,
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(Color(0xFF3A1D22))
                                .clickable { FrameAnimExporter.cancel() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Batalkan", style = Type.Small.copy(color = Color(0xFFFF7A88), fontWeight = FontWeight.SemiBold))
                        }
                    }
                } else {
                    // Format selector (MP4 Video vs GIF Loop vs PNG Sequence ZIP)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Format", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(50.dp))
                        listOf("mp4" to "MP4", "gif" to "GIF", "png_zip" to "PNG ZIP").forEach { (id, label) ->
                            val on = exportFormat == id
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) Palette.Accent else Palette.Card)
                                    .clickable { exportFormat = id }
                                    .testTag("anim_export_fmt_$id")
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                            }
                        }
                    }

                    if (exportFormat == "mp4" || exportFormat == "png_zip") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Resolusi", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(50.dp))
                            AnimExportRes.entries.forEach { res ->
                                val on = selectedRes == res
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (on) Palette.Accent else Palette.Card)
                                        .clickable { selectedRes = res }
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(res.label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                                }
                            }
                        }
                    }

                    if (exportFormat == "mp4") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Ulangi", style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.width(50.dp))
                            listOf(1, 2, 3).forEach { loops ->
                                val on = loopCount == loops
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (on) Palette.Accent else Palette.Card)
                                        .clickable { loopCount = loops }
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("${loops}x Loop", style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                                }
                            }
                        }

                        if (fa.audioEnabled) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Palette.Card)
                                    .clickable { includeAudio = !includeAudio }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Glyph(if (includeAudio) LucideIcons.Volume2 else LucideIcons.VolumeX, Palette.Accent, size = 14.dp)
                                    Text("Sertakan Audio Track", style = Type.Tiny.copy(color = Palette.Text))
                                }
                                Text(
                                    if (includeAudio) "ON" else "OFF",
                                    style = Type.Tiny.copy(color = if (includeAudio) Palette.Accent else Palette.TextSecondary, fontWeight = FontWeight.Bold),
                                )
                            }
                        }
                    } else if (exportFormat == "gif") {
                        Text(
                            if (fa.paperColor == "transparent" && !(fa.staticBgEnabled && fa.staticBgVisible)) {
                                "GIF otomatis berputar (loop) dengan latar transparan — cocok untuk stiker & meme!"
                            } else {
                                "GIF otomatis berputar (loop) ringan dan siap dibagikan ke WhatsApp / media sosial."
                            },
                            style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp),
                        )
                    } else {
                        Text(
                            "Ekspor tiap frame menjadi gambar PNG terpisah dalam 1 file ZIP (${if (fa.paperColor == "transparent") "transparan" else "latar penuh"}) untuk editor lanjutan.",
                            style = Type.Tiny.copy(color = Palette.TextSecondary, fontSize = 10.sp),
                        )
                    }

                    if (errorMsg != null) {
                        Text(errorMsg!!, style = Type.Tiny.copy(color = Color(0xFFFF7A88)))
                    }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Accent)
                            .clickable {
                                errorMsg = null
                                progress = 0f
                                exporting = true
                                when (exportFormat) {
                                    "gif" -> {
                                        exportedMime = "image/gif"
                                        FrameAnimExporter.exportGif(
                                            context = context,
                                            title = spec.name,
                                            spec = fa,
                                            listener = object : FrameAnimExportListener {
                                                override fun onProgress(p: Float) { progress = p }
                                                override fun onDone(uri: Uri) {
                                                    exporting = false
                                                    exportedUri = uri
                                                }
                                                override fun onFailed(message: String, cancelled: Boolean) {
                                                    exporting = false
                                                    if (!cancelled) errorMsg = message
                                                }
                                            },
                                        )
                                    }
                                    "png_zip" -> {
                                        exportedMime = "application/zip"
                                        FrameAnimExporter.exportPngSequenceZip(
                                            context = context,
                                            title = spec.name,
                                            spec = fa,
                                            resolution = selectedRes,
                                            listener = object : FrameAnimExportListener {
                                                override fun onProgress(p: Float) { progress = p }
                                                override fun onDone(uri: Uri) {
                                                    exporting = false
                                                    exportedUri = uri
                                                }
                                                override fun onFailed(message: String, cancelled: Boolean) {
                                                    exporting = false
                                                    if (!cancelled) errorMsg = message
                                                }
                                            },
                                        )
                                    }
                                    else -> {
                                        exportedMime = "video/mp4"
                                        FrameAnimExporter.exportMp4(
                                            context = context,
                                            title = spec.name,
                                            spec = fa,
                                            resolution = selectedRes,
                                            loopCount = loopCount,
                                            includeAudio = includeAudio,
                                            listener = object : FrameAnimExportListener {
                                                override fun onProgress(p: Float) { progress = p }
                                                override fun onDone(uri: Uri) {
                                                    exporting = false
                                                    exportedUri = uri
                                                }
                                                override fun onFailed(message: String, cancelled: Boolean) {
                                                    exporting = false
                                                    if (!cancelled) errorMsg = message
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            .testTag("anim_direct_export_${exportFormat}_btn"),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(LucideIcons.Download, Palette.OnAccent, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when (exportFormat) {
                                "gif" -> "Simpan GIF ke Galeri"
                                "png_zip" -> "Simpan PNG ZIP ke Download"
                                else -> "Simpan MP4 ke Galeri"
                            },
                            style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }

            if (!exporting) {
                Text("Atau Lanjut ke Editor Timeline CapCraft", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .clickable { onUseOnMedia(spec) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Glyph(LucideIcons.ImagePlus, Palette.Accent, size = 15.dp)
                        Text("Overlay Video", style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1)
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .clickable { onUseOnBlankVideo(spec) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Glyph(LucideIcons.Film, Palette.Accent, size = 15.dp)
                        Text("Kanvas Video 5d", style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * Sheet to send the current drawn Frame/Layer PNG as a Cutout Part into Bone/Pivot Rig Mode.
 */
@Composable
internal fun SendPartToRigSheet(
    layerName: String,
    onPickBonePart: (BonePartId) -> Unit,
    onOpenRigOnly: () -> Unit,
    onDismiss: () -> Unit,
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
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Glyph(LucideIcons.Spline, Palette.Accent, size = 17.dp)
                    Text("Mode Bone & Pivot Bebas", style = Type.Title.copy(fontSize = 15.sp))
                }
                Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp)
                }
            }
            Text(
                "Jadikan gambar di \"$layerName\" sebagai bagian Cutout Puppet (bisa atur titik Pivot bebas & animasikan dengan tulang):",
                style = Type.Tiny.copy(color = Palette.TextSecondary),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BonePartId.entries.forEach { part ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Palette.Card)
                                .border(1.dp, Palette.Accent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                .clickable { onPickBonePart(part) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(part.label, style = Type.Small.copy(color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp))
                        }
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.CardPressed)
                    .clickable(onClick = onOpenRigOnly),
                contentAlignment = Alignment.Center,
            ) {
                Text("Buka Studio Bone Rig Langsung", style = Type.Small.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}
