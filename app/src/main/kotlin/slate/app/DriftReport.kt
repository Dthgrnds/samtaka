package slate.app

import slate.core.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

private fun f(pattern: String, vararg v: Any) = String.format(Locale.ROOT, pattern, *v)

fun duration(ms: Double): String {
    val s = (ms / 1000).toLong()
    return when {
        s < 60 -> "$s s"
        s < 3600 -> if (s % 60 == 0L || s >= 600) "${s / 60} min" else "${s / 60} min ${s % 60} s"
        s < 86_400 -> "${s / 3600} h ${s / 60 % 60} min"
        else -> "${s / 86_400} days ${s / 3600 % 24} h"
    }
}

/** The error in ms and in frames. Rounded up, so it is never made smaller. */
fun errorFigure(ms: Double, rate: Rate): String {
    val part = ceil(ms / rate.ms * 100) / 100
    return "±${ceil(ms).toInt()} ms · " + (if (part >= 10) f("%.0f", ceil(part)) else f("%.2f", part)) + if (part > 1) " frames" else " frame"
}

/** One absence from the recorder. [estimateMs] is the error the slate itself claimed when contact came back. */
data class DriftReport(val endedAt: String, val recorder: String, val external: Boolean?, val drift: Drift, val estimateMs: Double) {
    val headline get() = when {
        drift.changed -> "The recorder's timecode was changed meanwhile, so the drift could not be measured."
        !drift.clear -> f("Less than %.0f ms, too little to measure.", ceil(drift.uncertainMs))
        else -> f("The phone's clock ran %s by %.1f ms.", if (drift.driftMs > 0) "ahead" else "behind", abs(drift.driftMs))
    }

    fun rows(): List<Pair<String, String>> = buildList {
        val d = drift
        add("Without contact" to duration(d.awayMs))
        if (d.changed) return@buildList
        add("Drift" to f("%+.1f ms, ±%.1f", d.driftMs, d.uncertainMs))
        add("In frames at ${d.rate.label}" to f("%+.2f, ±%.2f", d.frames, d.uncertainMs / d.rate.ms))
        add("Drift rate" to f("%+.2f ppm, ±%.2f", d.ppm, d.ppmUncertain))
        add("Per hour" to f("%+.1f ms, %+.3f frame", d.msPerHour, d.framesPerHour))
        if (d.clear) add("One whole frame off after" to duration(d.msPerFrame))
        add("Slate's own estimate" to f("±%.0f ms, ", ceil(estimateMs)) + if (abs(d.driftMs) <= estimateMs) "was enough" else "WAS TOO LOW")
    }

    val advice get() = if (!drift.changed && drift.ppmUncertain > 2) "For a drift rate within ±2 ppm, stay away for at least ${duration(drift.msForGoodResult)}." else null

    fun text() = (listOf(endedAt, "Recorder: $recorder, ${when (external) { true -> "external timecode"; false -> "its own clock"; null -> "source not known" }}", headline) +
        rows().map { "${it.first}: ${it.second}" } + listOfNotNull(advice)).joinToString("\n")

    fun line() = listOf(endedAt, recorder.replace(Regex("[\t\n]"), " "), external, drift.rate.name, drift.awayMs, drift.driftMs, drift.uncertainMs, estimateMs).joinToString("\t")

    companion object {
        const val NOTE = "+ means that the phone runs fast and the slate shows too late a time. ppm is millionths: 1 ppm is 3.6 ms an hour."
        fun of(line: String) = runCatching {
            val p = line.split('\t')
            DriftReport(p[0], p[1], p[2].toBooleanStrictOrNull(), Drift(Rate.valueOf(p[3]), p[4].toDouble(), p[5].toDouble(), p[6].toDouble()), p[7].toDouble())
        }.getOrNull()
    }
}
