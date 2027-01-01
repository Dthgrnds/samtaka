package slate.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import slate.core.*
import java.util.Locale

private fun f(pattern: String, vararg v: Any) = String.format(Locale.ROOT, pattern, *v)

/** What to measure next. */
fun advice(c: DriftCurve): String {
    val at = c.points.map { it.celsius }
    return when {
        at.isEmpty() -> t("Nothing measured yet. Connect, stay away for two hours or more, and connect again.")
        at.size == 1 -> t("One more measurement, and the slate can be corrected.")
        at.none { it < 15 } -> t("Nothing measured below 15 °C yet.")
        at.none { it > 30 } -> t("Nothing measured above 30 °C yet.")
        else -> t("Cold, middle and warm are measured. More measurements make the limits narrower.")
    }
}

@Composable
fun DieHard(s: Slate, recording: Boolean) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant; val digits = TextStyle(fontFeatureSettings = "tnum")
    @Composable fun small(text: String) = Text(text, color = dim, fontSize = 14.sp)
    small(t("For those who want to measure their own phone. The app reads the phone's temperature during each absence and learns how fast its clock runs when it is cold or warm."))
    Row { FilterChip(s.dieHard, { s.chooseDieHard(!s.dieHard) }, { Text(t("Die hard mode")) }, enabled = !recording) }
    if (!s.dieHard) return
    val curve = s.curve; var chosen by remember { mutableStateOf<Double?>(null) }
    val at = (chosen ?: s.celsius ?: 23.0).coerceIn(0.0, HOTTEST); val band = curve.at(at)
    if (curve.points.isNotEmpty()) {
        val words = t("At %s °C the phone drifts %s ppm. With 95 %% certainty the next measurement falls between %s and %s.", f("%.0f", at), f("%+.1f", band.ppm), f("%+.1f", band.low), f("%+.1f", band.high))
        DriftChart(curve, at, MaterialTheme.colorScheme.onSurface, dim, MaterialTheme.colorScheme.background, t("Drift over temperature") + ". " + words, "ppm") { chosen = it }
        Text(words, fontWeight = FontWeight.Bold)
        small(t("The line is the most likely drift. The dashed lines hold 95 %% of the next measurements. Drag along the chart to read it. 1 ppm is 3.6 ms an hour.", ""))
    }
    s.celsius?.let { small(t("The phone is %s °C now.", f("%.1f", it))) }
    Text(advice(curve))
    FilterChip(s.correcting, { s.chooseCorrecting(!s.correcting) }, { Text(t("Correct the slate while it runs by itself")) }, enabled = !recording)
    small(t("Needs two measurements. Where the curve is uncertain, nothing is corrected and the ordinary error is shown. New, and should be checked against your recorder before you rely on it."))
    s.drifts.filter { it.conditions != null }.take(20).forEach { r ->
        val c = r.conditions!!; val used = s.onCurve(r) && CurvePoint.of(r.drift, c) != null
        val why = when { c.leftOut -> t("left out"); used -> ""; !s.onCurve(r) -> t("another recorder or timecode source"); !c.known -> t("temperature not known"); r.drift.changed -> t("timecode was changed"); else -> t("too short") }
        Row(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)).clickable(enabled = !recording) { s.leaveOut(r) }.padding(10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(f("%.0f °C", c.celsius), Modifier.width(52.dp), fontWeight = FontWeight.Bold, style = digits, textDecoration = if (used) null else TextDecoration.LineThrough)
            Column(Modifier.weight(1f)) { Text(f("%+.1f ppm, ±%.1f", r.drift.ppm, r.drift.ppmUncertain), style = digits); Text(duration(r.drift.awayMs) + ", " + r.endedAt + if (why.isEmpty()) "" else ", $why", color = dim, fontSize = 13.sp) }
        }
    }
    if (s.drifts.any { it.conditions != null }) small(t("Tap a measurement to leave it out, or to use it again."))
    Text(t("How to measure"), fontWeight = FontWeight.Bold)
    small(t("Connect to the recorder for 20 seconds, then disconnect. Leave the recorder on, at room temperature. After two hours or more, connect again. Do not restart the phone in between."))
    small(t("Cold: put the phone, not the recorder, in the fridge, in a sealed bag. Let it warm up before you open the bag, or water can form in the phone. Warm: no more than about 35 °C. Never an oven, a radiator or a hot car."))
}
