package slate.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.*
import slate.core.DriftCurve
import kotlin.math.*

/**
 * Drift over temperature: the measurements, the most likely curve, and the two curves that hold 95 % of the next measurements.
 * A finger along it chooses a temperature to read. The same in Liuku and Samtaka.
 */
@Composable
fun DriftChart(curve: DriftCurve, chosen: Double?, ink: Color, dim: Color, paper: Color, say: String, unit: String, choose: (Double) -> Unit) {
    val measure = rememberTextMeasurer(); val small = TextStyle(dim, 12.sp, fontFeatureSettings = "tnum")
    val (bottom, top) = remember(curve) { driftSpan(curve) }
    val pick by rememberUpdatedState(choose)
    Canvas(Modifier.fillMaxWidth().height(238.dp).semantics { contentDescription = say }
        .pointerInput(Unit) { detectTapGestures { pick(celsiusAt(it.x, size.width.toFloat(), 38.dp.toPx())) } }
        .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> c.consume(); pick(celsiusAt(c.position.x, size.width.toFloat(), 38.dp.toPx())) } }) {
        val left = 38.dp.toPx(); val high = 26.dp.toPx(); val low = size.height - 22.dp.toPx(); val hair = 1.dp.toPx()
        fun x(c: Double) = left + (size.width - left) * (c / HOTTEST).toFloat()
        fun y(p: Double) = low - (low - high) * ((p - bottom) / (top - bottom)).toFloat()
        val step = listOf(5, 10, 20, 50, 100, 200).first { (top - bottom) / it <= 5.5 }
        for (p in (ceil(bottom / step) * step).toInt()..top.toInt() step step) {
            drawLine(dim.copy(alpha = if (p == 0) .7f else .25f), Offset(left, y(p.toDouble())), Offset(size.width, y(p.toDouble())), hair)
            val t = measure.measure(if (p > 0) "+$p" else "$p", small); drawText(t, topLeft = Offset(left - 6.dp.toPx() - t.size.width, y(p.toDouble()) - t.size.height / 2))
        }
        drawText(measure.measure(unit, small), topLeft = Offset(0f, 0f))
        for (c in 0..HOTTEST.toInt() step 10) { val t = measure.measure("$c°", small); drawText(t, topLeft = Offset((x(c.toDouble()) - t.size.width / 2).coerceAtMost(size.width - t.size.width), low + 5.dp.toPx())) }
        val at = (0..90).map { it * HOTTEST / 90 }; val bands = at.map { curve.at(it) }
        fun line(v: (DriftCurve.Band) -> Double) = Path().apply { at.forEachIndexed { i, c -> if (i == 0) moveTo(x(c), y(v(bands[i]))) else lineTo(x(c), y(v(bands[i]))) } }
        clipRect(left, high, size.width, low) {
            val upper = line { it.high }; val area = Path().apply { addPath(upper); at.indices.reversed().forEach { lineTo(x(at[it]), y(bands[it].low)) }; close() }
            drawPath(area, ink.copy(alpha = .13f))
            listOf(upper, line { it.low }).forEach { drawPath(it, dim, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))) }
            drawPath(line { it.ppm }, ink, style = Stroke(2.dp.toPx()))
            chosen?.let { drawLine(ink, Offset(x(it), high), Offset(x(it), low), hair) }
            curve.points.forEach { p ->
                val c = p.celsius.coerceIn(0.0, HOTTEST); drawLine(ink, Offset(x(c), y(p.ppm - p.uncertain)), Offset(x(c), y(p.ppm + p.uncertain)), 2.dp.toPx())
                drawCircle(paper, 7.dp.toPx(), Offset(x(c), y(p.ppm))); drawCircle(ink, 5.dp.toPx(), Offset(x(c), y(p.ppm)))
            }
        }
    }
}

const val HOTTEST = 45.0
private fun celsiusAt(x: Float, width: Float, left: Float) = ((x - left) / (width - left) * HOTTEST).coerceIn(0.0, HOTTEST)

/** The measurements with their uncertainty, the curve, and zero. Limits that are far away run out of the picture. */
private fun driftSpan(curve: DriftCurve): Pair<Double, Double> {
    val all = listOf(0.0) + curve.points.flatMap { listOf(it.ppm - it.uncertain, it.ppm + it.uncertain) + curve.at(it.celsius).let { b -> listOf(b.low, b.high) } } + (0..9).map { curve.at(it * 5.0).ppm }
    return (floor(all.min() / 5) * 5 - 5) to max(ceil(all.max() / 5) * 5 + 5, floor(all.min() / 5) * 5 + 15)
}
