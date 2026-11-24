package com.stockbook.app.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    /** Draws [strokes] in [color] with a base pen width of [width] px. */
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
        val dot = Paint(paint).apply { style = Paint.Style.FILL }
        strokes.forEach { s ->
            if (s.isEmpty()) return@forEach
            if (s.size == 1) {
                canvas.drawCircle(s[0].x + dx, s[0].y + dy, width * 0.6f * s[0].pressure.coerceIn(0.5f, 1.5f), dot)
                return@forEach
            }
            var w = width
            var start = s[0]
            for (i in 1 until s.size) {
                val p = s[i - 1]
                val q = s[i]
                // Speed in px per ms: fast strokes thin the line (to 60%), slow ones thicken it (to 130%).
                val speed = hypot(q.x - p.x, q.y - p.y) / (q.time - p.time).coerceAtLeast(1)
                val target = width * (1.3f - speed * 0.25f).coerceIn(0.6f, 1.3f) * q.pressure.coerceIn(0.5f, 1.5f)
                w += (target - w) * 0.35f // eases the width, so it never jumps
                val midX = (p.x + q.x) / 2
                val midY = (p.y + q.y) / 2
                val path = Path().apply {
                    moveTo(start.x + dx, start.y + dy)
                    if (i == 1) {
                        lineTo(midX + dx, midY + dy)
                    } else {
                        quadTo(p.x + dx, p.y + dy, midX + dx, midY + dy)
                    }
                    if (i == s.size - 1) lineTo(q.x + dx, q.y + dy)
                }
                paint.strokeWidth = w
                canvas.drawPath(path, paint)
                start = InkPoint(midX, midY, q.time)
            }
        }
    }

    /** The box around all the ink, grown by [pad] px on every side; null when nothing was drawn. */
    fun bounds(strokes: List<List<InkPoint>>, pad: Float): FloatArray? {
        val pts = strokes.flatten()
        if (pts.isEmpty()) return null
        return floatArrayOf(
            pts.minOf {
                it.x
            } - pad,
            pts.minOf { it.y } - pad, pts.maxOf { it.x } + pad, pts.maxOf { it.y } + pad,
        )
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
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, t("Cancel")) }
                    Text(t("Draw your signature"), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    IconButton(onClick = {
                        if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
                    }, enabled = strokes.isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Filled.Undo, t("Undo"))
                    }
                    TextButton(onClick = { strokes.clear() }, enabled = strokes.isNotEmpty()) { Text(t("Clear")) }
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .border(1.dp, Color(0xFFD5D9E0), RoundedCornerShape(16.dp)).background(Color.White),
                ) {
                    // Where to sign: a line near the bottom, as on paper.
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp)) {
                        HorizontalDivider(color = Color(0xFFB0B6C0))
                        Text(
                            t("Sign above the line"),
                            fontSize = 12.sp,
                            color = TextMuted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val down = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: continue
                                    fun pointOf(c: androidx.compose.ui.input.pointer.PointerInputChange) = InkPoint(
                                        c.position.x,
                                        c.position.y,
                                        c.uptimeMillis,
                                        if (c.type == PointerType.Stylus) (c.pressure * 1.4f) else 1f,
                                    )
                                    current = listOf(pointOf(down))
                                    down.consume()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        current = current + pointOf(c)
                                        c.consume()
                                    }
                                    if (current.isNotEmpty()) strokes.add(current)
                                    current = emptyList()
                                }
                            }
                        },
                    ) {
                        drawIntoCanvas { c ->
                            SignatureInk.draw(c.nativeCanvas, strokes + listOf(current), ink.toArgb(), widthPx)
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(t("Pen"), fontSize = 13.sp, color = TextMuted)
                    listOf(2f to "Thin", 3f to "Medium", 5f to "Bold").forEach { (w, label) ->
                        FilterChip(widthDp == w, { widthDp = w }, { Text(t(label)) })
                    }
                    Spacer(Modifier.weight(1f))
                    val inks = listOf(Color(0xFF111111) to t("Black ink"), Color(0xFF123A9C) to t("Blue ink"))
                    inks.forEach { (c, label) ->
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(c)
                                .border(if (ink == c) 3.dp else 0.dp, Brand, CircleShape)
                                .semantics { contentDescription = label }
                                .clickable { ink = c },
                        )
                    }
                }
                Button(
                    onClick = { SignatureInk.toBitmap(strokes, ink.toArgb(), widthPx)?.let(onSave) },
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) { Text(t("Save signature")) }
            }
        }
    }
}
