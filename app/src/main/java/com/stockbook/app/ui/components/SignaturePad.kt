package com.stockbook.app.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stockbook.app.util.t
import kotlin.math.hypot

/** One point of a stroke: where, when (ms), and how hard a stylus pressed (1 for a finger). */
data class InkPoint(val x: Float, val y: Float, val time: Long, val pressure: Float = 1f)

/**
 * Turns strokes into ink that looks written with a pen: each stroke is a smooth curve through the middle points of
 * its segments, and the line gets thinner where the hand moved fast and thicker where it slowed down (or where a
 * stylus pressed harder). The same drawing is used on screen and for the saved picture, so they look the same.
 */
object SignatureInk {
    /** Draws [strokes] in [color] with a base pen width of [width] px, moved by ([dx], [dy]). */
    fun draw(
        canvas: android.graphics.Canvas,
        strokes: List<List<InkPoint>>,
        color: Int,
        width: Float,
        dx: Float = 0f,
        dy: Float = 0f,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        strokes.filter { it.isNotEmpty() }.forEach { drawStroke(canvas, it, paint, width, dx, dy) }
    }

    private fun drawStroke(
        canvas: android.graphics.Canvas,
        s: List<InkPoint>,
        paint: Paint,
        width: Float,
        dx: Float,
        dy: Float,
    ) {
        if (s.size == 1) {
            // A dot (a tap): a filled circle.
            val dot = Paint(paint).apply { style = Paint.Style.FILL }
            canvas.drawCircle(s[0].x + dx, s[0].y + dy, width * 0.6f * s[0].pressure.coerceIn(0.5f, 1.5f), dot)
            return
        }
        var w = width
        var start = s[0]
        for (i in 1 until s.size) {
            val p = s[i - 1]
            val q = s[i]
            w += (targetWidth(width, p, q) - w) * 0.35f // eases the width, so it never jumps
            val midX = (p.x + q.x) / 2
            val midY = (p.y + q.y) / 2
            val path = Path()
            path.moveTo(start.x + dx, start.y + dy)
            if (i == 1) path.lineTo(midX + dx, midY + dy) else path.quadTo(p.x + dx, p.y + dy, midX + dx, midY + dy)
            if (i == s.size - 1) path.lineTo(q.x + dx, q.y + dy)
            paint.strokeWidth = w
            canvas.drawPath(path, paint)
            start = InkPoint(midX, midY, q.time)
        }
    }

    /** Speed in px per ms: fast strokes thin the line (to 60%), slow ones thicken it (to 130%); stylus pressure too. */
    private fun targetWidth(width: Float, p: InkPoint, q: InkPoint): Float {
        val speed = hypot(q.x - p.x, q.y - p.y) / (q.time - p.time).coerceAtLeast(1)
        return width * (1.3f - speed * 0.25f).coerceIn(0.6f, 1.3f) * q.pressure.coerceIn(0.5f, 1.5f)
    }

    /** The box around all the ink, grown by [pad] px on every side; null when nothing was drawn. */
    fun bounds(strokes: List<List<InkPoint>>, pad: Float): FloatArray? {
        val pts = strokes.flatten()
        if (pts.isEmpty()) return null
        val left = pts.minOf { it.x } - pad
        val top = pts.minOf { it.y } - pad
        return floatArrayOf(left, top, pts.maxOf { it.x } + pad, pts.maxOf { it.y } + pad)
    }

    /** The signature as a picture: only the inked part (blank space trimmed), on white like the bill's paper. */
    fun toBitmap(strokes: List<List<InkPoint>>, color: Int, width: Float): Bitmap? {
        val b = bounds(strokes, width * 2 + 12f) ?: return null
        val w = (b[2] - b[0]).toInt().coerceAtLeast(1)
        val h = (b[3] - b[1]).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(android.graphics.Color.WHITE)
        draw(c, strokes, color, width, -b[0], -b[1])
        return bmp
    }
}

/** Collects each finger or stylus stroke: [onMove] while it is drawn, [onEnd] once the finger lifts. */
private fun Modifier.inkInput(onMove: (List<InkPoint>) -> Unit, onEnd: (List<InkPoint>) -> Unit): Modifier =
    pointerInput(Unit) {
        fun pointOf(c: PointerInputChange) = InkPoint(
            c.position.x,
            c.position.y,
            c.uptimeMillis,
            if (c.type == PointerType.Stylus) c.pressure * 1.4f else 1f,
        )
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var stroke = listOf(pointOf(down))
            onMove(stroke)
            do {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                if (c != null && c.pressed) {
                    stroke = stroke + pointOf(c)
                    c.consume()
                    onMove(stroke)
                }
            } while (c != null && c.pressed)
            onEnd(stroke)
        }
    }

/**
 * Full-screen pad for signing with a finger or a stylus. Pen thickness and ink colour can be chosen; Undo takes back
 * the last stroke. Save hands back the trimmed picture.
 */
@Composable
fun SignaturePadDialog(onDismiss: () -> Unit, onSave: (Bitmap) -> Unit) {
    val strokes = remember { mutableStateListOf<List<InkPoint>>() }
    var current by remember { mutableStateOf<List<InkPoint>>(emptyList()) }
    var widthDp by remember { mutableFloatStateOf(3f) }
    var ink by remember { mutableStateOf(Color(0xFF111111)) }
    val widthPx = with(LocalDensity.current) { widthDp.dp.toPx() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            Column(Modifier.fillMaxSize().padding(Space.L), verticalArrangement = Arrangement.spacedBy(Space.M)) {
                PadTopBar(
                    canUndo = strokes.isNotEmpty(),
                    onClose = onDismiss,
                    onUndo = { strokes.removeAt(strokes.lastIndex) },
                    onClear = { strokes.clear() },
                )
                Box(
                    Modifier.weight(1f).fillMaxWidth().clip(Corners.Card)
                        .border(1.dp, Color(0xFFD5D9E0), Corners.Card).background(Color.White),
                ) {
                    SignLine(Modifier.align(Alignment.BottomCenter))
                    Canvas(
                        Modifier.fillMaxSize().inkInput(onMove = { current = it }, onEnd = {
                            strokes.add(it)
                            current = emptyList()
                        }),
                    ) {
                        val all = strokes + listOf(current)
                        drawIntoCanvas { c -> SignatureInk.draw(c.nativeCanvas, all, ink.toArgb(), widthPx) }
                    }
                }
                PenOptions(widthDp, { widthDp = it }, ink, { ink = it })
                Button(
                    onClick = { SignatureInk.toBitmap(strokes, ink.toArgb(), widthPx)?.let(onSave) },
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(t("Save signature")) }
            }
        }
    }
}

@Composable
private fun PadTopBar(canUndo: Boolean, onClose: () -> Unit, onUndo: () -> Unit, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, t("Cancel")) }
        Text(t("Draw your signature"), Modifier.weight(1f), fontWeight = FontWeight.Bold, style = SbType.Title)
        IconButton(onClick = onUndo, enabled = canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, t("Undo")) }
        TextButton(onClick = onClear, enabled = canUndo) { Text(t("Clear")) }
    }
}

/** Where to sign: a line near the bottom of the pad, as on paper. */
@Composable
private fun SignLine(modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(Space.Xxl)) {
        HorizontalDivider(color = Color(0xFFB0B6C0))
        Text(
            t("Sign above the line"),
            style = SbType.Caption,
            color = TextMuted,
            modifier = Modifier.padding(top = Space.Xs),
        )
    }
}

/** Pen thickness (thin, medium, bold) and ink colour (black, blue). */
@Composable
private fun PenOptions(widthDp: Float, onWidth: (Float) -> Unit, ink: Color, onInk: (Color) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(t("Pen"), style = SbType.BodySmall, color = TextMuted)
        listOf(2f to t("Thin"), 3f to t("Medium"), 5f to t("Bold")).forEach { (w, label) ->
            FilterChip(widthDp == w, { onWidth(w) }, { Text(label) })
        }
        Spacer(Modifier.weight(1f))
        listOf(Color(0xFF111111) to t("Black ink"), Color(0xFF123A9C) to t("Blue ink")).forEach { (c, label) ->
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(c)
                    .border(if (ink == c) 3.dp else 0.dp, Brand, CircleShape)
                    .semantics { contentDescription = label }
                    .clickable { onInk(c) },
            )
        }
    }
}
