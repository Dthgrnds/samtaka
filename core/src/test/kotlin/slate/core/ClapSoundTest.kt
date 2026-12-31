package slate.core

import kotlin.math.abs
import kotlin.test.*

class ClapSoundTest {
    /** Mean frequency between two moments, from the upward zero crossings. */
    private fun hz(s: ShortArray, from: Int, to: Int): Double {
        val c = (from * 48 until to * 48).filter { s[it] < 0 && s[it + 1] >= 0 }
        return (c.size - 1) * 48_000.0 / (c.last() - c.first())
    }

    @Test fun sweepRisesFrom2To4kHz() {
        val s = ClapSound.SWEEP.samples(); assertEquals(3840, s.size)
        assertEquals(2125.0, hz(s, 0, 10), 60.0); assertEquals(3000.0, hz(s, 35, 45), 60.0); assertEquals(3875.0, hz(s, 70, 79), 60.0)
    }

    @Test fun tones() { assertEquals(1000.0, hz(ClapSound.TONE_1K.samples(), 5, 75), 5.0); assertEquals(3000.0, hz(ClapSound.TONE_3K.samples(), 5, 75), 5.0); assertEquals(ClapSound.TONE_3K, ClapSound.DEFAULT) }

    @Test fun loudWithoutClicks() = ClapSound.entries.forEach {
        val s = it.samples(); assertTrue(s.maxOf { v -> abs(v.toInt()) } in 24_000..32_000, "$it"); assertEquals(0, s.first()); assertEquals(0, s.last())
    }
}
