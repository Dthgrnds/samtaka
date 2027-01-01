package slate.core

import kotlin.math.*
import kotlin.random.Random

/** The sound as the user has set it. */
data class Tone(val sound: ClapSound = ClapSound.DEFAULT, val ms: Int = 80, val percent: Int = 100) {
    /** The phone's own volume is always at its top, so that the choice here gives the same loudness every time. */
    fun samples(rate: Int = 48_000) = sound.samples(ms, rate).also { s -> if (percent < 100) for (i in s.indices) s[i] = (s[i] * percent / 100).toShort() }

    companion object {
        /** Two frames of film is 80 ms. Three steps each. */
        val LENGTHS = listOf(40, 80, 160)
        /** 50 % is 6 dB less, and 25 % is 12 dB less. */
        val VOLUMES = listOf(25, 50, 100)
        /** As saved; anything unknown gives the normal choice. */
        fun of(sound: String?, ms: Int, percent: Int) =
            Tone(ClapSound.entries.find { it.name == sound } ?: ClapSound.DEFAULT, ms.takeIf { it in LENGTHS } ?: 80, percent.takeIf { it in VOLUMES } ?: 100)
    }
}

/**
 * The slate's sound, made to be heard by a camera's microphone from a phone's small speaker.
 * Both are at their best at 2 to 4 kHz, above the rumble of traffic and wind. The default, 1 kHz, is the user's choice.
 */
enum class ClapSound {
    /** The usual tone in many places, but at the edge of what a small speaker can do. */
    TONE_1K,
    TONE_3K,
    /** 2 to 4 kHz. Echoes can cancel one tone where the camera stands, but seldom a whole sweep. It sounds odd, so it is not the default. */
    SWEEP,
    /** Two pieces of wood: a knock, and tones that die away. It starts at full strength, so the start is the point to sync to. */
    CLAPPER;

    fun samples(ms: Int = 80, rate: Int = 48_000): ShortArray {
        val n = rate * ms / 1000
        val raw = when (this) {
            SWEEP -> DoubleArray(n) { val t = it.toDouble() / rate; sin(2 * PI * (LOW * t + (HIGH - LOW) * t * t / (2 * ms / 1000.0))) }
            CLAPPER -> { val noise = Random(8); DoubleArray(n) { val t = it.toDouble() / rate
                (noise.nextDouble() * 2 - 1) * exp(-t / 0.003) + WOOD.sumOf { (hz, level, fade) -> level * cos(2 * PI * hz * t) * exp(-t / fade) } } }
            TONE_1K -> tone(1000, n, rate)
            TONE_3K -> tone(3000, n, rate)
        }
        val peak = raw.maxOf { abs(it) }
        val edge = rate / 500.0 // 2 ms, so there is no click at the ends
        val start = if (this == CLAPPER) rate / 5000.0 else edge // 0.2 ms: a knock must not fade in
        return ShortArray(n) { (raw[it] / peak * minOf(1.0, it / start, (n - 1 - it) / edge) * 32_000).toInt().toShort() }
    }

    private fun tone(hz: Int, n: Int, rate: Int) = DoubleArray(n) { sin(2 * PI * hz * it / rate) }

    companion object {
        val DEFAULT = TONE_1K
        private const val LOW = 2000.0
        private const val HIGH = 4000.0
        /** Tones of the wood: Hz, strength, and seconds to fade. */
        private val WOOD = listOf(Triple(1150.0, 0.7, 0.012), Triple(1900.0, 0.6, 0.009), Triple(2900.0, 0.5, 0.006))
    }
}
