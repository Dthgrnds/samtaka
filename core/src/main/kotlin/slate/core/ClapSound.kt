package slate.core

import kotlin.math.*

/**
 * The slate's sound, made to be heard by a camera's microphone from a phone's small speaker.
 * Both are at their best at 2 to 4 kHz, above the rumble of traffic and wind.
 */
enum class ClapSound {
    /** The usual tone in many places, but at the edge of what a small speaker can do. */
    TONE_1K,
    TONE_3K,
    /** 2 to 4 kHz. Echoes can cancel one tone where the camera stands, but seldom a whole sweep. It sounds odd, so it is not the default. */
    SWEEP;

    fun samples(ms: Int = 80, rate: Int = 48_000): ShortArray {
        val n = rate * ms / 1000
        val raw = when (this) {
            SWEEP -> DoubleArray(n) { val t = it.toDouble() / rate; sin(2 * PI * (LOW * t + (HIGH - LOW) * t * t / (2 * ms / 1000.0))) }
            TONE_1K -> tone(1000, n, rate)
            TONE_3K -> tone(3000, n, rate)
        }
        val peak = raw.maxOf { abs(it) }
        val edge = rate / 500.0 // 2 ms, so there is no click at the ends
        return ShortArray(n) { (raw[it] / peak * minOf(1.0, it / edge, (n - 1 - it) / edge) * 32_000).toInt().toShort() }
    }

    private fun tone(hz: Int, n: Int, rate: Int) = DoubleArray(n) { sin(2 * PI * hz * it / rate) }

    companion object {
        val DEFAULT = TONE_3K
        private const val LOW = 2000.0
        private const val HIGH = 4000.0
    }
}
