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

    @Test fun tones() { assertEquals(1000.0, hz(ClapSound.TONE_1K.samples(), 5, 75), 5.0); assertEquals(3000.0, hz(ClapSound.TONE_3K.samples(), 5, 75), 5.0); assertEquals(ClapSound.TONE_1K, ClapSound.DEFAULT) }

    @Test fun clapperStartsHardAndDiesAway() {
        val s = ClapSound.CLAPPER.samples(); fun peak(a: Int, b: Int) = (a * 48 until b * 48).maxOf { abs(s[it].toInt()) }
        assertContentEquals(s, ClapSound.CLAPPER.samples(), "the same every time")
        assertTrue(s.indexOfFirst { abs(it.toInt()) > 16_000 } < 48, "half strength within 1 ms"); assertEquals(peak(0, 80), peak(0, 2), "strongest at the start")
        assertTrue(peak(20, 40) < 8_000); assertTrue(peak(60, 80) < 800)
    }

    @Test fun loudWithoutClicks() = ClapSound.entries.forEach {
        val s = it.samples(); assertTrue(s.maxOf { v -> abs(v.toInt()) } in 24_000..32_000, "$it"); assertEquals(0, s.first()); assertEquals(0, s.last())
    }

    @Test fun lengthAndVolume() {
        for (sound in ClapSound.entries) for (ms in Tone.LENGTHS) {
            fun peak(percent: Int) = Tone(sound, ms, percent).samples().let { s -> assertEquals(48 * ms, s.size); assertEquals(0, s.last()); s.maxOf { abs(it.toInt()) } }
            val full = peak(100); assertTrue(full >= 24_000); assertEquals(full / 2.0, peak(50).toDouble(), 2.0); assertEquals(full / 4.0, peak(25).toDouble(), 2.0)
        }
        assertEquals(1000.0, hz(Tone(ms = 40).samples(), 5, 35), 10.0); assertEquals(3875.0, hz(Tone(ClapSound.SWEEP, 160).samples(), 145, 155), 60.0)
        assertContentEquals(ClapSound.TONE_1K.samples(), Tone().samples(), "as before until something is changed")
        assertEquals(Tone(), Tone.of("gone", 7, 1000)); assertEquals(Tone(ClapSound.SWEEP, 40, 25), Tone.of("SWEEP", 40, 25))
    }
}
