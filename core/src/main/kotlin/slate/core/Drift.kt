package slate.core

import kotlin.math.abs

/**
 * A clock's offset at one moment. Kept when contact is lost, so that the drift can be measured when the same
 * recorder is back, also if the app was closed in between. [at] is the time of the last message.
 */
data class Anchor(val rate: Rate, val at: Double, val target: Double, val spread: Double, val delay: Double, val delayMeasured: Boolean)

/**
 * How far the phone's clock and the recorder's have drifted apart during [awayMs] without contact.
 * [driftMs] is positive when the phone runs fast, so that the slate shows too late a time.
 * [uncertainMs] is how much the radio may have disturbed the measurement, never less than 3 ms. web/clock.js has a copy: change both.
 */
data class Drift(val rate: Rate, val awayMs: Double, val driftMs: Double, val uncertainMs: Double) {
    /** Too much for two crystals: somebody has set the recorder's timecode, or it follows another source. */
    val changed get() = abs(driftMs) > 150 + awayMs * 300e-6
    /** False when the drift is so small that it cannot be told from the radio's own variation. */
    val clear get() = abs(driftMs) > uncertainMs
    val frames get() = driftMs / rate.ms
    /** Parts per million: microseconds per second. */
    val ppm get() = driftMs / awayMs * 1e6
    val ppmUncertain get() = uncertainMs / awayMs * 1e6
    val msPerHour get() = ppm * 3.6
    val framesPerHour get() = msPerHour / rate.ms
    /** Time until the two are one whole frame apart. */
    val msPerFrame get() = rate.ms / abs(ppm) * 1e6
    /** How long to stay away for a result within 2 ppm. */
    val msForGoodResult get() = uncertainMs / 2e-6

    companion object {
        /** Null if the frame rates differ, as the two timecodes cannot be compared then. */
        fun between(before: Anchor, after: Anchor, backAt: Double): Drift? {
            if (before.rate != after.rate || backAt <= before.at) return null
            val day = before.rate.perDay * before.rate.ms
            var d = (after.target - before.target) % day
            if (d > day / 2) d -= day; if (d < -day / 2) d += day
            return Drift(before.rate, backAt - before.at, d, before.spread + after.spread + abs(before.delay - after.delay) + 3)
        }
    }
}
