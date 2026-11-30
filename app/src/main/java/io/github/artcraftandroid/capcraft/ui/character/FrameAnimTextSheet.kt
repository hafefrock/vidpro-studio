package io.github.artcraftandroid.capcraft.ui.character

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class AnimTextBubbleStyle(val label: String) {
    PLAIN("Polos"),
    SPEECH("Balon"),
    THOUGHT("Pikiran"),
    CAPTION("Kotak"),
    BURST("Aksi"),
}

private val TEXT_COLOR_SWATCHES = listOf(
    Color(0xFF14161D),
    Color(0xFFFFFFFF),
    Color(0xFFFF3B5C),
    Color(0xFFFFD60A),
    Color(0xFF00CAE0),
    Color(0xFF26C485),
    Color(0xFF7B61FF),
)

private val BUBBLE_FILL_SWATCHES = listOf(
    Color(0xFFFFFFFF),
    Color(0xFFFFF6D6),
    Color(0xFF141824),
    Color(0xFF00CAE0),
    Color(0xFFFFD60A),
    Color(0xFFFF4D6D),
)

object FrameAnimTextRenderer {

    fun renderTextBubbleBitmap(
        text: String,
        style: AnimTextBubbleStyle,
        textColorArgb: Int,
        bubbleFillArgb: Int,
        borderColorArgb: Int = AndroidColor.rgb(20, 22, 29),
        fontSizePx: Float = 34f,
        bold: Boolean = true,
        outlineText: Boolean = false,
        maxArtWidth: Int = 480,
    ): Bitmap {
        val cleanText = text.trim().ifEmpty { "Halo!" }
        val maxContentW = (maxArtWidth * 0.78f).roundToInt().coerceIn(140, 420)
        val tp = TextPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = textColorArgb
            textSize = fontSizePx.coerceIn(16f, 76f)
            typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val layout = StaticLayout.Builder
            .obtain(cleanText, 0, cleanText.length, tp, maxContentW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(2f, 1.05f)
            .setIncludePad(false)
            .build()

        var textW = 1f
        for (i in 0 until layout.lineCount) {
            textW = max(textW, layout.getLineWidth(i))
        }
        val textH = layout.height.toFloat().coerceAtLeast(fontSizePx)

        val padX = when (style) {
            AnimTextBubbleStyle.PLAIN -> 12f
            AnimTextBubbleStyle.CAPTION -> 20f
            AnimTextBubbleStyle.SPEECH, AnimTextBubbleStyle.THOUGHT -> max(24f, fontSizePx * 0.65f)
            AnimTextBubbleStyle.BURST -> max(34f, fontSizePx * 0.95f)
        }
        val padY = when (style) {
            AnimTextBubbleStyle.PLAIN -> 10f
            AnimTextBubbleStyle.CAPTION -> 14f
            AnimTextBubbleStyle.SPEECH, AnimTextBubbleStyle.THOUGHT -> max(18f, fontSizePx * 0.50f)
            AnimTextBubbleStyle.BURST -> max(28f, fontSizePx * 0.80f)
        }
        val tailH = when (style) {
            AnimTextBubbleStyle.SPEECH -> 26f
            AnimTextBubbleStyle.THOUGHT -> 32f
            else -> 0f
        }

        val boxW = textW + padX * 2f
        val boxH = textH + padY * 2f
        val strokePad = 6f
        val totalW = ceil(boxW + strokePad * 2f).toInt().coerceIn(48, 560)
        val totalH = ceil(boxH + tailH + strokePad * 2f).toInt().coerceIn(40, 560)

        val bmp = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(bmp)
        val rect = RectF(strokePad, strokePad, strokePad + boxW, strokePad + boxH)

        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.style = AndroidPaint.Style.FILL
            color = bubbleFillArgb
        }
        val strokePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.style = AndroidPaint.Style.STROKE
            strokeWidth = 3.2f
            strokeJoin = AndroidPaint.Join.ROUND
            strokeCap = AndroidPaint.Cap.ROUND
            color = borderColorArgb
        }

        when (style) {
            AnimTextBubbleStyle.PLAIN -> Unit
            AnimTextBubbleStyle.CAPTION -> {
                c.drawRoundRect(rect, 10f, 10f, fillPaint)
                c.drawRoundRect(rect, 10f, 10f, strokePaint)
            }
            AnimTextBubbleStyle.SPEECH -> {
                val tailTipX = rect.left + boxW * 0.34f
                val tailBaseLeft = rect.left + boxW * 0.38f
                val tailBaseRight = rect.left + boxW * 0.54f
                val bubblePath = AndroidPath().apply {
                    addRoundRect(rect, 28f, 28f, AndroidPath.Direction.CW)
                }
                val tailPath = AndroidPath().apply {
                    moveTo(tailBaseLeft, rect.bottom - 3f)
                    lineTo(tailTipX, rect.bottom + tailH - 2f)
                    lineTo(tailBaseRight, rect.bottom - 3f)
                    close()
                }
                val combined = AndroidPath().apply {
                    op(bubblePath, tailPath, AndroidPath.Op.UNION)
                }
                c.drawPath(combined, fillPaint)
                c.drawPath(combined, strokePaint)
            }
            AnimTextBubbleStyle.THOUGHT -> {
                c.drawRoundRect(rect, min(boxH * 0.48f, 36f), min(boxH * 0.48f, 36f), fillPaint)
                c.drawRoundRect(rect, min(boxH * 0.48f, 36f), min(boxH * 0.48f, 36f), strokePaint)
                val dot1X = rect.left + boxW * 0.38f
                val dot1Y = rect.bottom + 11f
                c.drawCircle(dot1X, dot1Y, 7f, fillPaint)
                c.drawCircle(dot1X, dot1Y, 7f, strokePaint)
                val dot2X = rect.left + boxW * 0.29f
                val dot2Y = rect.bottom + 24f
                c.drawCircle(dot2X, dot2Y, 4.2f, fillPaint)
                c.drawCircle(dot2X, dot2Y, 4.2f, strokePaint)
            }
            AnimTextBubbleStyle.BURST -> {
                val cx = rect.centerX()
                val cy = rect.centerY()
                val rxOuter = boxW * 0.54f
                val ryOuter = boxH * 0.54f
                val rxInner = boxW * 0.42f
                val ryInner = boxH * 0.40f
                val spikes = 14
                val p = AndroidPath()
                for (i in 0 until spikes * 2) {
                    val angle = (i * PI / spikes).toFloat()
                    val outer = i % 2 == 0
                    val rx = if (outer) rxOuter else rxInner
                    val ry = if (outer) ryOuter else ryInner
                    val x = (cx + cos(angle) * rx).coerceIn(2f, totalW - 2f)
                    val y = (cy + sin(angle) * ry).coerceIn(2f, totalH - 2f)
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                c.drawPath(p, fillPaint)
                c.drawPath(p, strokePaint)
            }
        }

        // Draw centered text inside box
        val tx = rect.centerX() - maxContentW * 0.5f
        val ty = rect.centerY() - layout.height * 0.5f
        c.save()
        c.translate(tx, ty)
        if (style == AnimTextBubbleStyle.PLAIN && outlineText) {
            val outlineTp = TextPaint(tp).apply {
                this.style = AndroidPaint.Style.STROKE
                strokeWidth = max(3f, fontSizePx * 0.12f)
                strokeJoin = AndroidPaint.Join.ROUND
                color = if (textColorArgb == AndroidColor.WHITE || AndroidColor.red(textColorArgb) + AndroidColor.green(textColorArgb) > 360) {
                    AndroidColor.rgb(16, 18, 26)
                } else {
                    AndroidColor.WHITE
                }
            }
            val outlineLayout = StaticLayout.Builder
                .obtain(cleanText, 0, cleanText.length, outlineTp, maxContentW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(2f, 1.05f)
                .setIncludePad(false)
                .build()
            outlineLayout.draw(c)
        }
        layout.draw(c)
        c.restore()
        return bmp
    }
}

@Composable
fun FrameAnimTextSheet(
    initialColor: Color,
    artW: Int,
    onInsert: (Bitmap) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("Halo!") }
    var style by remember { mutableStateOf(AnimTextBubbleStyle.SPEECH) }
    var textColor by remember {
        mutableStateOf(
            if (initialColor.toArgb() == Color.White.toArgb()) Color(0xFF14161D) else initialColor,
        )
    }
    var bubbleFill by remember { mutableStateOf(Color.White) }
    var fontSize by remember { mutableFloatStateOf(32f) }
    var bold by remember { mutableStateOf(true) }
    var outlineText by remember { mutableStateOf(true) }

    val previewBmp = remember(text, style, textColor, bubbleFill, fontSize, bold, outlineText, artW) {
        FrameAnimTextRenderer.renderTextBubbleBitmap(
            text = text,
            style = style,
            textColorArgb = textColor.toArgb(),
            bubbleFillArgb = bubbleFill.toArgb(),
            fontSizePx = fontSize,
            bold = bold,
            outlineText = outlineText,
            maxArtWidth = artW,
        )
    }
    DisposableEffect(previewBmp) {
        onDispose {
            if (!previewBmp.isRecycled) previewBmp.recycle()
        }
    }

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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(LucideIcons.Type, Palette.Accent, size = 18.dp)
                    Text("Teks & Balon Komik", style = Type.Title.copy(fontSize = 16.sp))
                }
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Palette.Card)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 15.dp, description = "Close")
                }
            }

            // Live Preview Box
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1A1F2B))
                    .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (!previewBmp.isRecycled) {
                    Image(
                        previewBmp.asImageBitmap(),
                        contentDescription = "Preview Teks",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= 80) text = it },
                placeholder = { Text("Tulis dialog atau teks...", style = Type.Small.copy(color = Palette.TextSecondary)) },
                maxLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Palette.Accent,
                    unfocusedBorderColor = Palette.Divider,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Palette.Accent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("anim_text_input"),
            )

            // Bubble style selector
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnimTextBubbleStyle.entries.forEach { st ->
                    val on = style == st
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .border(1.dp, if (on) Palette.Accent else Palette.Divider, RoundedCornerShape(9.dp))
                            .clickable { style = st }
                            .testTag("anim_text_style_${st.name.lowercase()}")
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                    ) {
                        Text(st.label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Bold))
                    }
                }
            }

            // Font size & toggles
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Ukuran", style = Type.Tiny.copy(color = Palette.TextSecondary))
                        Text("${fontSize.roundToInt()} px", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                    }
                    Slider(
                        value = fontSize,
                        onValueChange = { fontSize = it },
                        valueRange = 20f..64f,
                        modifier = Modifier.height(26.dp),
                        colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent, inactiveTrackColor = Palette.CardPressed),
                    )
                }
                Box(
                    Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (bold) Color(0xFF18363E) else Palette.Card)
                        .border(1.dp, if (bold) Palette.Accent else Palette.Divider, RoundedCornerShape(9.dp))
                        .clickable { bold = !bold }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Tebal", style = Type.Tiny.copy(color = if (bold) Palette.Accent else Palette.Text, fontWeight = FontWeight.Bold))
                }
                if (style == AnimTextBubbleStyle.PLAIN) {
                    Box(
                        Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (outlineText) Color(0xFF18363E) else Palette.Card)
                            .border(1.dp, if (outlineText) Palette.Accent else Palette.Divider, RoundedCornerShape(9.dp))
                            .clickable { outlineText = !outlineText }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Garis Tepi", style = Type.Tiny.copy(color = if (outlineText) Palette.Accent else Palette.Text, fontWeight = FontWeight.Bold))
                    }
                }
            }

            // Text color row
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Warna Teks", style = Type.Tiny.copy(color = Palette.TextSecondary))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    TEXT_COLOR_SWATCHES.forEach { col ->
                        val on = textColor.toArgb() == col.toArgb()
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(col)
                                .border(if (on) 2.5.dp else 1.dp, if (on) Palette.Accent else Color(0x55FFFFFF), CircleShape)
                                .clickable { textColor = col },
                        )
                    }
                }
            }

            // Bubble color row (if not plain)
            if (style != AnimTextBubbleStyle.PLAIN) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Warna Balon", style = Type.Tiny.copy(color = Palette.TextSecondary))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        BUBBLE_FILL_SWATCHES.forEach { col ->
                            val on = bubbleFill.toArgb() == col.toArgb()
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(col)
                                    .border(if (on) 2.5.dp else 1.dp, if (on) Palette.Accent else Color(0x55FFFFFF), CircleShape)
                                    .clickable {
                                        bubbleFill = col
                                        if (col == Color(0xFF141824) && textColor == Color(0xFF14161D)) {
                                            textColor = Color.White
                                        }
                                    },
                            )
                        }
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Palette.Accent)
                    .clickable {
                        val finalBmp = FrameAnimTextRenderer.renderTextBubbleBitmap(
                            text = text,
                            style = style,
                            textColorArgb = textColor.toArgb(),
                            bubbleFillArgb = bubbleFill.toArgb(),
                            fontSizePx = fontSize,
                            bold = bold,
                            outlineText = outlineText,
                            maxArtWidth = artW,
                        )
                        onInsert(finalBmp)
                    }
                    .testTag("anim_text_insert_btn"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Check, Palette.OnAccent, size = 16.dp)
                Spacer(Modifier.width(6.dp))
                Text("Tempel ke Kanvas", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
            }
        }
    }
}
