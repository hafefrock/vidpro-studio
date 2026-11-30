package io.github.artcraftandroid.capcraft.ui.character

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class AnimSelectionState(
    val floatingBmp: Bitmap,
    val baseWidth: Float,
    val baseHeight: Float,
    val centerX: Float,
    val centerY: Float,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
    val fromPaste: Boolean = false,
)

data class AnimClipboardItem(
    val bitmap: Bitmap,
    val baseWidth: Float,
    val baseHeight: Float,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
)

enum class TransformDragMode {
    NONE,
    MOVE,
    SCALE,
    ROTATE,
}

object FrameAnimSelection {

    /** Scans [bmp] for non-transparent pixel bounding box, or null if empty. */
    fun findOpaqueBounds(bmp: Bitmap): RectF? {
        if (bmp.isRecycled) return null
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) > 8) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return RectF(minX.toFloat(), minY.toFloat(), (maxX + 1).toFloat(), (maxY + 1).toFloat())
    }

    /** Lifts pixels inside [lassoPath] from [workBmp] into an [AnimSelectionState] (or null if empty). */
    fun extractLassoSelection(
        workBmp: Bitmap,
        lassoPoints: List<Offset>,
    ): Pair<AnimSelectionState, AndroidPath>? {
        if (workBmp.isRecycled || lassoPoints.size < 3) return null
        val artW = workBmp.width
        val artH = workBmp.height
        val path = AndroidPath().apply {
            moveTo(lassoPoints.first().x, lassoPoints.first().y)
            for (i in 1 until lassoPoints.size) {
                lineTo(lassoPoints[i].x, lassoPoints[i].y)
            }
            close()
        }
        val rawBounds = RectF()
        path.computeBounds(rawBounds, true)
        val left = rawBounds.left.toInt().coerceIn(0, artW - 1)
        val top = rawBounds.top.toInt().coerceIn(0, artH - 1)
        val right = kotlin.math.ceil(rawBounds.right.toDouble()).toInt().coerceIn(left + 1, artW)
        val bottom = kotlin.math.ceil(rawBounds.bottom.toDouble()).toInt().coerceIn(top + 1, artH)
        val bw = (right - left).coerceAtLeast(1)
        val bh = (bottom - top).coerceAtLeast(1)
        if (bw < 4 || bh < 4) return null

        val extracted = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(extracted)
        val localPath = AndroidPath(path).apply { offset(-left.toFloat(), -top.toFloat()) }
        c.save()
        c.clipPath(localPath)
        c.drawBitmap(workBmp, -left.toFloat(), -top.toFloat(), AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG))
        c.restore()

        val opaque = findOpaqueBounds(extracted)
        if (opaque == null) {
            extracted.recycle()
            return null
        }

        // Tighten cropped bitmap to actual opaque pixels inside lasso for snug transform box
        val oL = opaque.left.toInt().coerceIn(0, bw - 1)
        val oT = opaque.top.toInt().coerceIn(0, bh - 1)
        val oW = opaque.width().roundToInt().coerceIn(1, bw - oL)
        val oH = opaque.height().roundToInt().coerceIn(1, bh - oT)
        val tight = Bitmap.createBitmap(extracted, oL, oT, oW, oH)
        extracted.recycle()

        val worldL = left + oL
        val worldT = top + oT
        val sel = AnimSelectionState(
            floatingBmp = tight,
            baseWidth = oW.toFloat(),
            baseHeight = oH.toFloat(),
            centerX = worldL + oW * 0.5f,
            centerY = worldT + oH * 0.5f,
            fromPaste = false,
        )
        return sel to path
    }

    /** Lifts all opaque pixels of [workBmp] into a full-layer Transform Box. */
    fun extractWholeLayerSelection(workBmp: Bitmap): AnimSelectionState? {
        val opaque = findOpaqueBounds(workBmp) ?: return null
        val oL = opaque.left.toInt().coerceIn(0, workBmp.width - 1)
        val oT = opaque.top.toInt().coerceIn(0, workBmp.height - 1)
        val oW = opaque.width().roundToInt().coerceIn(1, workBmp.width - oL)
        val oH = opaque.height().roundToInt().coerceIn(1, workBmp.height - oT)
        val crop = Bitmap.createBitmap(workBmp, oL, oT, oW, oH)
        return AnimSelectionState(
            floatingBmp = crop,
            baseWidth = oW.toFloat(),
            baseHeight = oH.toFloat(),
            centerX = oL + oW * 0.5f,
            centerY = oT + oH * 0.5f,
            fromPaste = false,
        )
    }

    fun clearPathFromBitmap(workBmp: Bitmap, path: AndroidPath) {
        if (workBmp.isRecycled) return
        val c = AndroidCanvas(workBmp)
        val clearPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            style = AndroidPaint.Style.FILL
            color = AndroidColor.TRANSPARENT
        }
        c.drawPath(path, clearPaint)
    }

    fun buildMatrix(
        sel: AnimSelectionState,
        viewScaleX: Float = 1f,
        viewScaleY: Float = 1f,
        viewOffsetX: Float = 0f,
        viewOffsetY: Float = 0f,
    ): Matrix = Matrix().apply {
        postTranslate(-sel.baseWidth * 0.5f, -sel.baseHeight * 0.5f)
        val sx = sel.scale * (if (sel.flipX) -1f else 1f)
        val sy = sel.scale * (if (sel.flipY) -1f else 1f)
        postScale(sx, sy)
        postRotate(sel.rotationDeg)
        postTranslate(sel.centerX, sel.centerY)
        if (viewScaleX != 1f || viewScaleY != 1f || viewOffsetX != 0f || viewOffsetY != 0f) {
            postScale(viewScaleX, viewScaleY)
            postTranslate(viewOffsetX, viewOffsetY)
        }
    }

    fun stampSelection(workBmp: Bitmap, sel: AnimSelectionState) {
        if (workBmp.isRecycled || sel.floatingBmp.isRecycled) return
        val c = AndroidCanvas(workBmp)
        val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
        c.drawBitmap(sel.floatingBmp, buildMatrix(sel), p)
    }

    /** Transforms an artboard point into local unrotated coordinates relative to selection center. */
    fun toLocalBoxCoords(sel: AnimSelectionState, artPt: Offset): Offset {
        val dx = artPt.x - sel.centerX
        val dy = artPt.y - sel.centerY
        val rad = Math.toRadians(-sel.rotationDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        return Offset(dx * cosA - dy * sinA, dx * sinA + dy * cosA)
    }

    /** Maps local unrotated box coords back into artboard space for drawing handles cleanly. */
    fun localToArtCoords(sel: AnimSelectionState, localPt: Offset): Offset {
        val rad = Math.toRadians(sel.rotationDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val rx = localPt.x * cosA - localPt.y * sinA
        val ry = localPt.x * sinA + localPt.y * cosA
        return Offset(sel.centerX + rx, sel.centerY + ry)
    }

    fun hitTestTransformHandle(
        sel: AnimSelectionState,
        artPt: Offset,
        hitRadiusArt: Float,
        rotateStemArt: Float,
    ): TransformDragMode {
        val local = toLocalBoxCoords(sel, artPt)
        val hw = max(12f, sel.baseWidth * sel.scale * 0.5f)
        val hh = max(12f, sel.baseHeight * sel.scale * 0.5f)

        // 1. Top rotation stem handle
        val rotHandle = Offset(0f, -hh - rotateStemArt)
        if (hypot(local.x - rotHandle.x, local.y - rotHandle.y) <= hitRadiusArt * 1.15f) {
            return TransformDragMode.ROTATE
        }

        // 2. 4 corner scale handles
        val corners = listOf(
            Offset(-hw, -hh),
            Offset(hw, -hh),
            Offset(hw, hh),
            Offset(-hw, hh),
        )
        if (corners.any { c -> hypot(local.x - c.x, local.y - c.y) <= hitRadiusArt * 1.15f }) {
            return TransformDragMode.SCALE
        }

        // 3. Inside bounding box -> Move
        if (abs(local.x) <= hw + hitRadiusArt * 0.4f && abs(local.y) <= hh + hitRadiusArt * 0.4f) {
            return TransformDragMode.MOVE
        }

        return TransformDragMode.NONE
    }

    /** Snaps angles near 0 / ±90 / ±180 within 2.5 degrees for clean alignment. */
    fun snapRotation(deg: Float): Float {
        var norm = ((deg + 180f) % 360f + 360f) % 360f - 180f
        val targets = floatArrayOf(-180f, -90f, 0f, 90f, 180f)
        for (t in targets) {
            if (abs(norm - t) <= 2.5f) {
                norm = t
                break
            }
        }
        return norm
    }

    fun computeAngleDeg(center: Offset, pt: Offset): Float =
        Math.toDegrees(atan2((pt.y - center.y).toDouble(), (pt.x - center.x).toDouble())).toFloat()
}

/**
 * Floating Transform Action Dock shown at the bottom of the stage when a selection is active
 * (or compact Select All / Paste chip when Lasso/Transform is active without an open selection).
 */
@Composable
fun StageTransformBar(
    hasSelection: Boolean,
    hasClipboard: Boolean,
    hasTweenStart: Boolean = false,
    rotationDeg: Float,
    scale: Float,
    onSelectAll: () -> Unit,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    onRotate90: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onTween: () -> Unit = {},
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (hasSelection) {
        Row(
            modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xEB141822))
                .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(16.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransformActionIcon(LucideIcons.FlipHorizontal2, "Flip H", onFlipH, "anim_sel_fliph")
            TransformActionIcon(LucideIcons.FlipVertical2, "Flip V", onFlipV, "anim_sel_flipv")
            TransformActionIcon(LucideIcons.RotateCw, "Rotate 90", onRotate90, "anim_sel_rot90")
            TransformActionIcon(LucideIcons.Copy, "Copy", onCopy, "anim_sel_copy")
            if (hasClipboard) {
                TransformActionIcon(LucideIcons.Replace, "Paste", onPaste, "anim_sel_paste")
            }
            Row(
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (hasTweenStart) Color(0xFF18363E) else Palette.Card)
                    .border(1.dp, if (hasTweenStart) Palette.Accent else Color.Transparent, RoundedCornerShape(10.dp))
                    .clickable(onClick = onTween)
                    .testTag("anim_sel_tween")
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Glyph(LucideIcons.WandSparkles, if (hasTweenStart) Palette.Accent else Palette.Text, size = 13.dp, description = "Auto Tween")
                Text(
                    if (hasTweenStart) "Tween ✓" else "Tween",
                    style = Type.Tiny.copy(color = if (hasTweenStart) Palette.Accent else Palette.Text, fontWeight = FontWeight.Bold, fontSize = 10.sp),
                )
            }
            TransformActionIcon(LucideIcons.Trash2, "Delete", onDelete, "anim_sel_delete", tint = Color(0xFFFF6B7A))

            Spacer(Modifier.width(2.dp))
            Box(Modifier.width(1.dp).height(20.dp).background(Color(0xFF2E3548)))
            Spacer(Modifier.width(2.dp))

            TransformActionIcon(LucideIcons.X, "Cancel", onCancel, "anim_sel_cancel", tint = Palette.TextSecondary)

            Row(
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Accent)
                    .clickable(onClick = onApply)
                    .testTag("anim_sel_apply")
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Glyph(LucideIcons.Check, Palette.OnAccent, size = 14.dp, description = "Done")
                Text(
                    "${(scale * 100).roundToInt()}%",
                    style = Type.Tiny.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold, fontSize = 10.sp),
                )
            }
        }
    } else {
        Row(
            modifier
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xE0141822))
                .border(1.dp, Color(0xFF2E3548), RoundedCornerShape(14.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.Card)
                    .clickable(onClick = onSelectAll)
                    .testTag("anim_sel_all")
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Glyph(LucideIcons.SquareDashed, Palette.Accent, size = 13.dp)
                Text("Select Layer", style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp))
            }
            if (hasClipboard) {
                Row(
                    Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF18363E))
                        .border(1.dp, Palette.Accent, RoundedCornerShape(8.dp))
                        .clickable(onClick = onPaste)
                        .testTag("anim_sel_paste_idle")
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Glyph(LucideIcons.Replace, Palette.Accent, size = 13.dp)
                    Text("Paste", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold, fontSize = 10.5.sp))
                }
            }
        }
    }
}

@Composable
private fun TransformActionIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    tag: String,
    tint: Color = Palette.Text,
) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Palette.Card)
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, tint, size = 14.dp, description = description)
    }
}
