package io.github.artcraftandroid.capcraft.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.capcraft.core.ClipBox
import io.github.artcraftandroid.capcraft.core.TextBubbles
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.Palette
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A box's four corners in the preview's pixels, rotated about its centre. */
private fun corners(b: ClipBox, w: Float, h: Float): List<Offset> {
    val cx = (b.cx * w).toFloat()
    val cy = (b.cy * h).toFloat()
    val hw = (b.width * w / 2).toFloat()
    val hh = (b.height * h / 2).toFloat()
    val r = Math.toRadians(b.rotation)
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    return listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh).map { (x, y) -> Offset(cx + x * c - y * s, cy + x * s + y * c) }
}

/** Whether [p] lies inside box [b] (on a preview [w] by [h]). */
private fun inside(b: ClipBox, p: Offset, w: Float, h: Float): Boolean {
    val cx = (b.cx * w).toFloat()
    val cy = (b.cy * h).toFloat()
    val r = -Math.toRadians(b.rotation)
    val dx = p.x - cx
    val dy = p.y - cy
    val x = dx * cos(r) - dy * sin(r)
    val y = dx * sin(r) + dy * cos(r)
    return abs(x) <= b.width * w / 2 + 12 && abs(y) <= b.height * h / 2 + 12
}

/** Maps a local unrotated normalized offset relative to box center into preview pixel coordinates. */
private fun boxPoint(b: ClipBox, localNormDx: Double, localNormDy: Double, w: Float, h: Float): Offset {
    val r = Math.toRadians(b.rotation)
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    val lx = (localNormDx * w).toFloat()
    val ly = (localNormDy * h).toFloat()
    return Offset((b.cx * w).toFloat() + lx * c - ly * s, (b.cy * h).toFloat() + lx * s + ly * c)
}

/** Active alignment guide coordinates in [0..1] preview fraction for vertical (X) and horizontal (Y) axes. */
private data class AlignGuides(val vertical: Float? = null, val horizontal: Float? = null)

/** Which corner button a press is on: 0 delete, 1 edit, 2 turn and scale, 3 duplicate; -1 none. */
private fun cornerAt(pts: List<Offset>, p: Offset, reach: Float): Int = pts.indexOfFirst { (it - p).getDistance() <= reach }

/**
 * Over the preview: the selected picture's or title's frame, a tap to select what is under the
 * finger, and dragging, pinching and twisting to move, scale and turn it. A title, sticker or
 * overlay also gets the reference's corner buttons: delete at the top left, edit (a title) at the
 * top right, duplicate at the bottom left, and a handle at the bottom right that turns and scales
 * it about its middle. One gesture is one undo step.
 */
@Composable
fun PreviewOverlay(vm: EditorViewModel, modifier: Modifier) {
    val session = vm.session
    val revision = vm.timeline?.revision ?: 0L
    val playing = vm.playing
    val playhead = if (playing) 0L else vm.playhead
    val touchSlop = LocalViewConfiguration.current.touchSlop
    /** A transform being dragged, shown before the engine has it. */
    var live by remember { mutableStateOf<ClipBox?>(null) }
    /** Whether the bubble tail handle is currently being dragged directly on the preview. */
    var draggingTail by remember { mutableStateOf(false) }
    /** Frame-center or peer-to-peer alignment guides active during dragging. */
    var guides by remember { mutableStateOf(AlignGuides()) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val boxes by produceState(emptyList<ClipBox>(), session, revision, playhead, playing) {
        if (session == null || playing) {
            value = emptyList()
            return@produceState
        }
        val sinceScrub = SystemClock.uptimeMillis() - vm.scrubbedAt
        if (vm.scrubbedAt > 0L && sinceScrub in 0L..160L) {
            delay(160L - sinceScrub)
        }
        value = withContext(Threads.commands) { runCatching { session.clipBoxes(playhead) }.getOrDefault(emptyList()) }
    }
    val selected = vm.selected
    // read inside the gesture, which must not restart when an edit brings new boxes
    val currentBoxes by androidx.compose.runtime.rememberUpdatedState(boxes)
    val deleteIcon = androidx.compose.ui.graphics.vector.rememberVectorPainter(io.github.artcraftandroid.capcraft.ui.LucideIcons.X)
    val editIcon = androidx.compose.ui.graphics.vector.rememberVectorPainter(io.github.artcraftandroid.capcraft.ui.LucideIcons.Pencil)
    val animateIcon = androidx.compose.ui.graphics.vector.rememberVectorPainter(io.github.artcraftandroid.capcraft.ui.LucideIcons.SquarePlay)
    val turnIcon = androidx.compose.ui.graphics.vector.rememberVectorPainter(io.github.artcraftandroid.capcraft.ui.LucideIcons.RotateCwSquare)
    val copyIcon = androidx.compose.ui.graphics.vector.rememberVectorPainter(io.github.artcraftandroid.capcraft.ui.LucideIcons.Copy)

    /** Sends a transform to the engine: a keyed clip by its key at the playhead, added there if missing. */
    fun push(next: ClipBox) {
        val clip = vm.clip(next.clipId)
        if (clip != null && clip.keysUs.isNotEmpty()) {
            val at = ((vm.playhead - clip.startUs).toDouble() / clip.durationUs.coerceAtLeast(1)).coerceIn(0.0, 1.0)
            val batch = org.json.JSONArray()
            for ((property, value) in listOf(
                "offsetX" to next.offsetX, "offsetY" to next.offsetY,
                "scale" to next.scale, "rotation" to normalise(next.rotation),
            )) {
                batch.put(
                    JSONObject().put("op", "setClipKey").put("clipId", next.clipId).put("property", property)
                        .put("at", at).put("value", value),
                )
            }
            vm.command(JSONObject().put("op", "batch").put("commands", batch), gesture = "preview-transform")
        } else {
            vm.command(
                JSONObject().put("op", "setClipTransform").put("clipId", next.clipId)
                    .put("offsetX", next.offsetX).put("offsetY", next.offsetY)
                    .put("scale", next.scale).put("rotation", normalise(next.rotation)),
                gesture = "preview-transform",
            )
        }
    }

    Canvas(
        modifier
            .fillMaxSize()
            .pointerInput(session) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val boxes = currentBoxes
                    val selected = vm.selected
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    // the tail handle and corner buttons of a framed selection come first
                    val framedBox = boxes.firstOrNull { it.clipId == selected }
                        ?.takeIf { vm.selectedRow != io.github.artcraftandroid.capcraft.core.RowKind.MAIN }
                    val cornerPts = framedBox?.let { corners(it, w, h) }.orEmpty()
                    val hitReach = 22.dp.toPx()
                    val button = if (framedBox != null) cornerAt(cornerPts, down.position, hitReach) else -1
                    val tailTipPos = framedBox?.takeIf { it.tailSupported }?.let { boxPoint(it, it.tailTipDx, it.tailTipDy, w, h) }
                    val tailDist = tailTipPos?.let { (down.position - it).getDistance() } ?: Float.MAX_VALUE
                    val cornerDist = if (button >= 0 && button < cornerPts.size) (cornerPts[button] - down.position).getDistance() else Float.MAX_VALUE
                    if (framedBox != null && framedBox.tailSupported && tailDist <= hitReach && (button < 0 || tailDist <= cornerDist)) {
                        // Direct tail-tip drag: rotate and extend/retract the bubble tail on canvas
                        val baseText = vm.clipJson(framedBox.clipId)?.optJSONObject("text") ?: JSONObject()
                        val coreCenter = boxPoint(framedBox, framedBox.coreCenterDx, framedBox.coreCenterDy, w, h)
                        val corePxW = (framedBox.coreW * w).toFloat().coerceAtLeast(8f)
                        val corePxH = (framedBox.coreH * h).toFloat().coerceAtLeast(8f)
                        val clipRotRad = Math.toRadians(-framedBox.rotation)
                        val cosNeg = cos(clipRotRad).toFloat()
                        val sinNeg = sin(clipRotRad).toFloat()
                        var movedTail = false
                        var lastSnapped45: Int? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.first()
                            if (!change.pressed) break
                            if (!movedTail && (change.position - down.position).getDistance() <= 1.5f) {
                                change.consume()
                                continue
                            }
                            if (!movedTail && vm.playing) vm.stop()
                            movedTail = true
                            draggingTail = true
                            val vx = change.position.x - coreCenter.x
                            val vy = change.position.y - coreCenter.y
                            val localDx = vx * cosNeg - vy * sinNeg
                            val localDy = vx * sinNeg + vy * cosNeg
                            val (newLen, rawAngle) = TextBubbles.tailLengthForPoint(framedBox.tailShape, corePxW, corePxH, localDx, localDy)
                            val nearest45 = ((rawAngle / 45f).roundToInt() * 45) % 360
                            val diff45 = abs(rawAngle - nearest45).let { if (it > 180f) 360f - it else it }
                            val snappedAngle = if (diff45 < 4f) nearest45.toFloat() else rawAngle
                            if (diff45 < 4f && lastSnapped45 != nearest45) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                lastSnapped45 = nearest45
                            } else if (diff45 >= 4f) {
                                lastSnapped45 = null
                            }
                            val tipOff = TextBubbles.tailTipOffset(framedBox.tailShape, corePxW, corePxH, newLen, snappedAngle)
                            live = framedBox.copy(
                                tailLength = newLen.toDouble(),
                                tailAngleDeg = snappedAngle.toDouble(),
                                tailTipDx = framedBox.coreCenterDx + tipOff.first / w.toDouble(),
                                tailTipDy = framedBox.coreCenterDy + tipOff.second / h.toDouble(),
                            )
                            val nextText = JSONObject(baseText.toString())
                                .put("bubbleTailLength", newLen.toDouble())
                                .put("bubbleTailAngle", snappedAngle.toDouble())
                            vm.patch(framedBox.clipId, JSONObject().put("text", nextText), gesture = "bubble-tail")
                            change.consume()
                        }
                        if (movedTail) vm.endGesture()
                        draggingTail = false
                        live = null
                        return@awaitEachGesture
                    }
                    if (framedBox != null && button == 2) {
                        // turn and scale about the middle, by where the finger goes
                        val middle = Offset((framedBox.cx * w).toFloat(), (framedBox.cy * h).toFloat())
                        val from = down.position - middle
                        val reach0 = from.getDistance().coerceAtLeast(1f)
                        val angle0 = kotlin.math.atan2(from.y, from.x)
                        var turned = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.first()
                            if (!change.pressed) break
                            val now = change.position - middle
                            val k = (now.getDistance() / reach0).toDouble()
                            val turn = Math.toDegrees((kotlin.math.atan2(now.y, now.x) - angle0).toDouble())
                            val next = framedBox.copy(
                                scale = (framedBox.scale * k).coerceIn(0.05, 8.0),
                                width = framedBox.width * k,
                                height = framedBox.height * k,
                                rotation = squared(framedBox.rotation + turn),
                            )
                            if (next.rotation != (live ?: framedBox).rotation && next.rotation % 90.0 == 0.0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (!turned && vm.playing) vm.stop()
                            turned = true
                            live = next
                            push(next)
                            change.consume()
                        }
                        if (turned) vm.endGesture()
                        live = null
                        return@awaitEachGesture
                    }
                    if (framedBox != null && button >= 0) {
                        // a tap on a button, if the finger stays on it
                        var stayed = true
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.first()
                            if ((change.position - down.position).getDistance() > touchSlop * 2) stayed = false
                            if (!change.pressed) break
                        }
                        if (stayed) {
                            val id = framedBox.clipId
                            val kind = vm.clip(id)?.kind
                            when (button) {
                                0 -> {
                                    vm.edit { delete(listOf(id)) }
                                    vm.select(null)
                                }
                                1 -> when {
                                    kind == "text" -> vm.panel = Panel.Text(id)
                                    kind == "character" -> vm.panel = Panel.CharacterMotion
                                    sticker(vm, id) -> vm.panel = Panel.Animation
                                }
                                3 -> vm.edit(select = { it.createdId.ifEmpty { null } }) { duplicate(id) }
                            }
                        }
                        return@awaitEachGesture
                    }
                    val start = boxes.firstOrNull { it.clipId == selected && inside(it, down.position, w, h) }
                        ?: boxes.firstOrNull { inside(it, down.position, w, h) }
                    // where the fingers have taken it, before the guides catch it
                    var raw = start
                    var moved = false
                    var twisted = false
                    var total = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val box = raw ?: continue
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        val turn = event.calculateRotation()
                        total += event.changes.first().positionChange()
                        if (!moved && (abs(total.x) > touchSlop || abs(total.y) > touchSlop || zoom != 1f || turn != 0f)) {
                            moved = true
                            if (vm.selected != box.clipId) vm.select(box.clipId)
                            if (vm.playing) vm.stop()
                        }
                        if (!moved) continue
                        @Suppress("UNUSED_VARIABLE") val centroid = event.calculateCentroid()
                        val next = box.copy(
                            cx = box.cx + pan.x / w,
                            cy = box.cy + pan.y / h,
                            offsetX = box.offsetX + pan.x / w,
                            offsetY = box.offsetY + pan.y / h,
                            scale = (box.scale * zoom).coerceIn(0.05, 8.0),
                            width = box.width * zoom,
                            height = box.height * zoom,
                            rotation = box.rotation + turn,
                            coreCenterDx = box.coreCenterDx * zoom,
                            coreCenterDy = box.coreCenterDy * zoom,
                            coreW = box.coreW * zoom,
                            coreH = box.coreH * zoom,
                            tailTipDx = box.tailTipDx * zoom,
                            tailTipDy = box.tailTipDy * zoom,
                        )
                        raw = next
                        if (turn != 0f) twisted = true
                        // Snap center & edges against frame center AND other visible peer objects
                        val reach = 6.dp.toPx()
                        val reachX = (reach / w).toDouble()
                        val reachY = (reach / h).toDouble()
                        val allowSelfEdges = abs(normalise(next.rotation)) < 2.0
                        val xSelf = if (allowSelfEdges) listOf(next.cx, next.cx - next.width / 2.0, next.cx + next.width / 2.0) else listOf(next.cx)
                        val ySelf = if (allowSelfEdges) listOf(next.cy, next.cy - next.height / 2.0, next.cy + next.height / 2.0) else listOf(next.cy)
                        val xTargets = ArrayList<Double>(16).apply {
                            add(0.5)
                            for (o in boxes) {
                                if (o.clipId == next.clipId) continue
                                add(o.cx)
                                if (abs(normalise(o.rotation)) < 2.0) {
                                    add(o.cx - o.width / 2.0)
                                    add(o.cx + o.width / 2.0)
                                }
                            }
                        }
                        val yTargets = ArrayList<Double>(16).apply {
                            add(0.5)
                            for (o in boxes) {
                                if (o.clipId == next.clipId) continue
                                add(o.cy)
                                if (abs(normalise(o.rotation)) < 2.0) {
                                    add(o.cy - o.height / 2.0)
                                    add(o.cy + o.height / 2.0)
                                }
                            }
                        }
                        var bestDx = 0.0
                        var bestScoreX = Double.MAX_VALUE
                        var snapX: Float? = null
                        for (sx in xSelf) {
                            for (tx in xTargets) {
                                val d = abs(sx - tx)
                                val score = if (tx == 0.5) d * 0.85 else d
                                if (d < reachX && score < bestScoreX) {
                                    bestScoreX = score
                                    bestDx = tx - sx
                                    snapX = tx.toFloat()
                                }
                            }
                        }
                        var bestDy = 0.0
                        var bestScoreY = Double.MAX_VALUE
                        var snapY: Float? = null
                        for (sy in ySelf) {
                            for (ty in yTargets) {
                                val d = abs(sy - ty)
                                val score = if (ty == 0.5) d * 0.85 else d
                                if (d < reachY && score < bestScoreY) {
                                    bestScoreY = score
                                    bestDy = ty - sy
                                    snapY = ty.toFloat()
                                }
                            }
                        }
                        val shown = next.copy(
                            cx = if (snapX != null) next.cx + bestDx else next.cx,
                            offsetX = if (snapX != null) next.offsetX + bestDx else next.offsetX,
                            cy = if (snapY != null) next.cy + bestDy else next.cy,
                            offsetY = if (snapY != null) next.offsetY + bestDy else next.offsetY,
                            rotation = if (twisted) squared(next.rotation) else next.rotation,
                        )
                        val caught = (snapX != null && snapX != guides.vertical) || (snapY != null && snapY != guides.horizontal) ||
                            (twisted && shown.rotation != next.rotation && shown.rotation != live?.rotation)
                        if (caught) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        guides = AlignGuides(snapX, snapY)
                        live = shown
                        push(shown)
                        event.changes.forEach { it.consume() }
                    }
                    val picker = vm.pickColor
                    if (!moved && picker != null) {
                        // the colour under the finger, from the frame on screen
                        vm.lastFrame?.let { frame ->
                            val px = (down.position.x / w * frame.width).toInt().coerceIn(0, frame.width - 1)
                            val py = (down.position.y / h * frame.height).toInt().coerceIn(0, frame.height - 1)
                            picker(frame.getPixel(px, py) and 0xFFFFFF)
                        }
                        vm.pickColor = null
                    } else if (moved) {
                        vm.endGesture()
                    } else {
                        // a tap: what is under the finger, or nothing
                        val hit = boxes.firstOrNull { inside(it, down.position, w, h) }
                        if (hit == null) vm.select(null) else if (hit.clipId != vm.selected) vm.select(hit.clipId)
                    }
                    live = null
                    draggingTail = false
                    guides = AlignGuides()
                }
            },
    ) {
        // alignment lines: frame center in Accent, peer-to-peer snap lines in bright sky cyan
        guides.vertical?.let { gx ->
            val isCenter = abs(gx - 0.5f) < 0.002f
            val col = if (isCenter) Palette.Accent else Color(0xFF38BDF8)
            val fx = gx * size.width
            drawLine(
                col,
                Offset(fx, 0f),
                Offset(fx, size.height),
                1.dp.toPx(),
                pathEffect = if (isCenter) null else PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
            )
        }
        guides.horizontal?.let { gy ->
            val isCenter = abs(gy - 0.5f) < 0.002f
            val col = if (isCenter) Palette.Accent else Color(0xFF38BDF8)
            val fy = gy * size.height
            drawLine(
                col,
                Offset(0f, fy),
                Offset(size.width, fy),
                1.dp.toPx(),
                pathEffect = if (isCenter) null else PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
            )
        }
        val shown = live ?: boxes.firstOrNull { it.clipId == selected } ?: return@Canvas
        if (shown.clipId != selected) return@Canvas
        val pts = corners(shown, size.width, size.height)
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            pts.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        // a main-track clip is marked by a quiet border; anything above it gets the white frame and corners
        if (vm.selectedRow == io.github.artcraftandroid.capcraft.core.RowKind.MAIN) {
            drawPath(path, Color(0xCC7A8082), style = Stroke(2.dp.toPx()))
        } else {
            drawPath(path, Color.White, style = Stroke(1.5.dp.toPx()))
            val text = vm.clip(shown.clipId)?.kind == "text"
            val r = 12.5f.dp.toPx()
            val icon = 14.dp.toPx()
            // a title's top right edits it; a sticker's animates it
            val second = if (text) editIcon else if (sticker(vm, shown.clipId)) animateIcon else null
            listOf(deleteIcon, second, turnIcon, copyIcon).forEachIndexed { i, painter ->
                if (painter == null) return@forEachIndexed
                val at = pts[i]
                drawCircle(Color(0xFF161616), r, at)
                translate(at.x - icon / 2, at.y - icon / 2) {
                    with(painter) {
                        draw(androidx.compose.ui.geometry.Size(icon, icon), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
                    }
                }
            }
            if (shown.tailSupported) {
                val tipAt = boxPoint(shown, shown.tailTipDx, shown.tailTipDy, size.width, size.height)
                if (draggingTail) {
                    val coreAt = boxPoint(shown, shown.coreCenterDx, shown.coreCenterDy, size.width, size.height)
                    drawLine(
                        Palette.Accent.copy(alpha = 0.78f),
                        coreAt,
                        tipAt,
                        1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                    )
                }
                val outerR = if (draggingTail) 10.dp.toPx() else 7.5.dp.toPx()
                val innerR = if (draggingTail) 7.5.dp.toPx() else 5.5.dp.toPx()
                drawCircle(Color.White, outerR, tipAt)
                drawCircle(Palette.Accent, innerR, tipAt)
            }
        }
    }
}

/** Whether [clipId] is a sticker: a picture on a text row. */
private fun sticker(vm: EditorViewModel, clipId: String) =
    vm.clip(clipId)?.kind == "image" && vm.rowOf(clipId)?.kind == io.github.artcraftandroid.capcraft.core.RowKind.TEXT

/** A turn within three degrees of a square one (0, 90, 180, -90) set on it, as the reference's twist catches. */
private fun squared(d: Double): Double {
    val square = Math.round(normalise(d) / 90.0) * 90.0
    return if (abs(normalise(d) - square) < 3.0) square else d
}

/** Degrees kept in (-180, 180]. */
private fun normalise(d: Double): Double {
    var r = d % 360.0
    if (r > 180) r -= 360
    if (r <= -180) r += 360
    return r
}
