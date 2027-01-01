package slate.core

import kotlin.math.abs

/**
 * Runs timecode on the phone's own clock and keeps it in step with the recorder's messages.
 *
 * A message can only arrive late, never early, so the messages that seem earliest are the best ones.
 * From those the clock takes its offset, minus half the fastest round trip to the recorder.
 * All times are milliseconds on one steady clock. web/clock.js is a copy of this: change both.
 */
class TcClock(val rate: Rate) {
    /** Parts of the estimated error, in ms. [total] is what the slate shows. */
    data class Error(val radio: Double, val radioMeasured: Boolean, val spread: Double, val drift: Double, val correcting: Double) {
        val total get() = radio + spread + drift + correcting
    }

    private class Sample(val at: Double, val offset: Double)
    private val samples = ArrayDeque<Sample>()
    private val trips = ArrayDeque<Sample>()
    private var pingAt: Double? = null
    private var target = 0.0
    private var spread = 0.0
    private var shown = 0.0
    private var shownAt = 0.0
    private var lockedAt: Double? = null
    private var early = 0
    var lastSampleAt: Double? = null; private set
    /** How often the recorder's timecode was found to have been changed. */
    var jumps = 0; private set
    /** Added by hand after filming the phone next to the recorder. Positive shows later timecode. */
    var calibrationMs = 0.0

    /** Takes away the phone's known drift while the recorder is silent. The offset itself is never touched, so the drift can still be measured. */
    var correction: Correction? = null
    private fun alone(now: Double) = correction?.takeIf { now - (lastSampleAt ?: now) > CORRECT_AFTER_MS }
    fun correctedMs(now: Double) = alone(now)?.ms(now) ?: 0.0

    val locked get() = lockedAt != null
    /** Has listened long enough for its best value, so that a drift can be measured against it. */
    fun mature(now: Double) = trips.size >= 5 && lockedAt?.let { now - it >= WINDOW_MS } ?: false
    fun anchor(): Anchor? = lastSampleAt?.takeIf { locked }?.let { Anchor(rate, it, target, spread, delay(), trips.isNotEmpty()) }
    fun settled(now: Double) = lockedAt?.let { now - it >= SETTLE_MS } ?: false

    fun ping(now: Double) { pingAt = now }
    fun pong(now: Double) {
        val sent = pingAt ?: return
        pingAt = null
        trips += Sample(now, now - sent)
        while (now - trips.first().at > TRIP_WINDOW_MS) trips.removeFirst()
    }

    /** [index] is the frame number in a message that arrived at [at]. */
    fun sample(at: Double, index: Long) {
        var offset = at - index * rate.ms
        if (locked) { // midnight
            val day = rate.perDay * rate.ms
            while (offset - shown > day / 2) offset -= day
            while (offset - shown < -day / 2) offset += day
        }
        lastSampleAt = at
        samples += Sample(at, offset)
        while (at - samples.first().at > WINDOW_MS) samples.removeFirst()
        if (locked) {
            // Far too early cannot be delay. Far too late for a while is most likely a changed timecode as well.
            val previous = target + delay()
            early = if (offset < previous - JUMP_MS) early + 1 else 0
            val recent = samples.filter { at - it.at <= LATE_FOR_MS }
            val late = at - samples.first().at > LATE_FOR_MS && recent.size >= 5 && recent.all { it.offset > previous + JUMP_MS }
            if (early >= 3 || late) {
                val keep = if (late) recent else samples.takeLast(3)
                samples.clear(); samples += keep
                lockedAt = null; early = 0; jumps++
            } else if (early > 0) return // wait and see
        }
        val lowest = samples.map { it.offset }.sorted()
        target = lowest[0] - delay()
        // How far apart the best messages are: with many good ones they agree closely.
        spread = if (lowest.size < 4) rate.ms else lowest[3] - lowest[0]
        if (lockedAt == null) { lockedAt = at; shown = target; shownAt = at }
        if (!settled(at)) { shown = target; shownAt = at }
    }

    private fun delay() = trips.minOfOrNull { it.offset }?.let { it / 2 } ?: ASSUMED_DELAY_MS

    /** The frame to show. Corrections are slow, so it never jumps or runs backwards once settled. */
    fun index(now: Double): Long {
        val step = (now - shownAt).coerceAtLeast(0.0) * SLEW
        shown += (target - shown).coerceIn(-step, step)
        shownAt = now
        return Math.floor(exact(now) / rate.ms).toLong()
    }

    /** Timecode in ms, before it is cut to whole frames. */
    fun exact(now: Double) = now - shown - correctedMs(now) + calibrationMs

    /**
     * Not included: time the recorder spends before it sends, and the phone's screen. Both are constant,
     * and are removed with [calibrationMs].
     */
    fun error(now: Double): Error? {
        val last = lastSampleAt ?: return null
        if (!locked) return null
        return Error(delay(), trips.isNotEmpty(), spread, alone(now)?.uncertainMs(now) ?: ((now - last).coerceAtLeast(0.0) * DRIFT), abs(target - shown))
    }

    companion object {
        /** Goes on from [a], as if the app had never been closed. */
        fun resume(a: Anchor) = TcClock(a.rate).apply {
            target = a.target; shown = a.target; shownAt = a.at; spread = a.spread; lastSampleAt = a.at; lockedAt = a.at - SETTLE_MS
            if (a.delayMeasured) trips += Sample(a.at, a.delay * 2)
        }
        const val CORRECT_AFTER_MS = 5000.0
        const val WINDOW_MS = 10_000.0
        const val TRIP_WINDOW_MS = 60_000.0
        const val SETTLE_MS = 3_000.0
        const val JUMP_MS = 150.0
        const val LATE_FOR_MS = 1_500.0
        /** Largest correction: 5 ms per second. */
        const val SLEW = 0.005
        /** Two ordinary crystals may drift apart by this much: 30 parts per million, 1.8 ms a minute. */
        const val DRIFT = 30e-6
        /** Used until a round trip is measured: half of a 30 ms connection interval. */
        const val ASSUMED_DELAY_MS = 15.0
    }
}
