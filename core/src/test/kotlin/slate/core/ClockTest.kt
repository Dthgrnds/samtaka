package slate.core

import kotlin.math.abs
import kotlin.test.*

class ClockTest {
    /** Runs phone and recorder together. [check] gets time, actual error and estimated error. */
    private class Rig(rate: Rate, seed: Int, start: Long = rate.index(10, 0, 0, 0)) {
        val sim = SimRecorder(rate, seed, start)
        val clock = TcClock(rate)
        var now = 0.0; var linked = true
        private var nextPing = 500.0; private var pong: Double? = null
        fun run(ms: Double, check: (Double, Double, Double) -> Unit = { _, _, _ -> }) {
            val end = now + ms
            while (now < end) {
                now += 8.3
                sim.arrivals(now).forEach { (at, i) -> if (linked) clock.sample(at, i) }
                if (linked) {
                    pong?.let { if (it <= now) { clock.pong(it); pong = null } }
                    if (now >= nextPing) { clock.ping(now); pong = now + sim.delay() + sim.delay(); nextPing = now + 1000 }
                }
                if (clock.locked) {
                    clock.index(now)
                    // Compare in ms, not whole frames.
                    val lo = clock.exact(now); val day = clock.rate.perDay * clock.rate.ms
                    var e = (lo - sim.truthMs(now)) % day
                    if (e > day / 2) e -= day; if (e < -day / 2) e += day
                    check(now, e, clock.error(now)!!.total)
                }
            }
        }
    }

    @Test fun estimatedErrorCoversTheActualOne() {
        var worst = 0.0; var n = 0; var outside = 0; var sum = 0.0
        for (rate in Rate.entries) for (seed in 1..6) Rig(rate, seed).apply {
            sim.jitter = 10.0 * seed; sim.loss = .04 * seed; sim.ppm = (seed - 3) * 10.0
            run(4000.0)
            run(60_000.0) { _, actual, estimate -> n++; sum += estimate; worst = maxOf(worst, abs(actual)); if (abs(actual) > estimate) outside++ }
        }
        println("worst actual %.1f ms, mean estimate %.1f ms, outside %.3f %%".format(worst, sum / n, 100.0 * outside / n))
        assertTrue(outside < n * .01, "$outside of $n outside the estimate")
        assertTrue(worst < 25, "worst $worst")
    }

    @Test fun unmeasuredRoundTripIsAdmitted() {
        val c = TcClock(Rate.F25)
        assertNull(c.error(0.0))
        repeat(50) { c.sample(it * 70.0 + 10, (it * 70 / 40).toLong()) }
        val e = c.error(3600.0)!!
        assertFalse(e.radioMeasured); assertEquals(15.0, e.radio)
    }

    @Test fun neverRunsBackwardsOrSkipsOnceSettled() = Rig(Rate.F2997D, 4).run {
        sim.jitter = 60.0; sim.loss = .3; run(3500.0)
        var last = clock.index(now)
        run(60_000.0) { t, _, _ -> val i = clock.index(t); assertTrue(i - last in 0..1, "step ${i - last}"); last = i }
    }

    @Test fun withoutContactTheErrorGrowsButStillCovers() = Rig(Rate.F25, 2).run {
        sim.ppm = 20.0; run(20_000.0)
        val before = clock.error(now)!!.total; linked = false
        run(30 * 60_000.0) { _, actual, estimate -> assertTrue(abs(actual) <= estimate, "$actual > $estimate") }
        val after = clock.error(now)!!.total
        assertTrue(after - before in 50.0..58.0, "grew ${after - before}")
    }

    @Test fun followsAChangedTimecode() {
        for (jump in listOf(3_600_000.0, -3_600_000.0, 400.0, -400.0)) Rig(Rate.F25, 3).run {
            run(10_000.0); sim.jam(jump); run(6000.0)
            var ok = true; run(1000.0) { _, a, e -> if (abs(a) > e) ok = false }
            assertTrue(ok, "jump $jump"); assertEquals(1, clock.jumps, "jump $jump")
        }
    }

    @Test fun badLinkIsNotTakenForAChangedTimecode() = Rig(Rate.F25, 5).run { sim.loss = .6; run(60_000.0); assertEquals(0, clock.jumps) }

    @Test fun passesMidnight() = Rig(Rate.F2997D, 1, Rate.F2997D.index(23, 59, 50, 0)).run {
        run(5000.0); run(20_000.0) { _, a, e -> assertTrue(abs(a) <= e + 5) }
        assertEquals(0, clock.jumps); assertTrue(clock.rate.text(clock.index(now)).startsWith("00:00:1"))
    }

    /** Contact, [away] ms without, and a new contact with a new clock, as in the app. Returns the measurement and the true drift. */
    private fun measured(rate: Rate, seed: Int, ppm: Double, away: Double, start: Long = rate.index(10, 0, 0, 0), meanwhile: SimRecorder.() -> Unit = {}): Pair<Drift, Double> {
        val sim = SimRecorder(rate, seed, start).also { it.ppm = ppm; it.jitter = 10.0 + seed % 5 * 12; it.loss = .03 * (seed % 6) }
        var now = 0.0
        fun contact(ms: Double): Pair<TcClock, Double> {
            val c = TcClock(rate); val end = now + ms; var ping = now + 300; var pong: Double? = null; var first: Double? = null
            while (now < end) {
                now += 10
                sim.arrivals(now).forEach { (at, i) -> if (first == null) first = at; c.sample(at, i) }
                pong?.let { if (it <= now) { c.pong(it); pong = null } }
                if (now >= ping) { c.ping(now); pong = now + sim.delay() + sim.delay(); ping = now + 1000 }
            }
            assertTrue(c.mature(now)); return c to first!!
        }
        val before = contact(15_000.0).first.anchor()!!
        sim.meanwhile(); now += away; sim.silent(now)
        val (after, back) = contact(12_000.0)
        return Drift.between(before, after.anchor()!!, back)!! to -ppm * 1e-6 * (back - before.at)
    }

    @Test fun driftIsMeasuredWithinItsUncertainty() {
        var n = 0; var outside = 0; var worst = 0.0; var sum = 0.0
        for (rate in listOf(Rate.F24, Rate.F25, Rate.F2997D)) for (seed in 1..60) for (hours in listOf(.1, 1.0, 5.0)) {
            val ppm = (seed % 9 - 4) * 7.0
            val (d, truth) = measured(rate, seed, ppm, hours * 3_600_000)
            val off = abs(d.driftMs - truth); n++; worst = maxOf(worst, off); sum += d.uncertainMs; if (off > d.uncertainMs) outside++
            assertFalse(d.changed); assertEquals(hours * 3_600_000, d.awayMs, 2000.0)
        }
        println("drift: worst off %.1f ms, mean uncertainty %.1f ms, outside %d of %d".format(worst, sum / n, outside, n))
        assertTrue(outside <= n * .02, "$outside of $n outside")
    }

    @Test fun driftInOtherUnits() {
        val d = Drift(Rate.F25, 2 * 3_600_000.0, 72.0, 7.2) // 10 ppm for two hours
        assertEquals(10.0, d.ppm, 1e-9); assertEquals(1.0, d.ppmUncertain, 1e-9); assertEquals(1.8, d.frames, 1e-9); assertEquals(36.0, d.msPerHour, 1e-9)
        assertEquals(.9, d.framesPerHour, 1e-9); assertEquals(3_600_000 / .9, d.msPerFrame, 1e-3); assertTrue(d.clear); assertEquals(3_600_000.0, d.msForGoodResult, 1e-6)
        assertFalse(d.copy(driftMs = -5.0).clear); assertTrue(d.copy(driftMs = 5000.0).changed)
    }

    @Test fun driftAcrossMidnightAndAChangedTimecode() {
        val r = Rate.F2997D
        val (d, truth) = measured(r, 3, 20.0, 3_600_000.0, r.index(23, 30, 0, 0)); assertTrue(abs(d.driftMs - truth) <= d.uncertainMs); assertFalse(d.changed); assertTrue(d.driftMs < 0, "a fast recorder leaves the phone behind")
        assertTrue(measured(r, 3, 0.0, 3_600_000.0) { jam(-40_000.0) }.first.changed)
        val a = Anchor(Rate.F25, 0.0, 0.0, 1.0, 10.0, true); assertNull(Drift.between(a, a.copy(rate = Rate.F24, at = 100.0), 100.0))
    }

    @Test fun goesOnAfterTheAppWasClosed() = Rig(Rate.F25, 4).run {
        run(20_000.0); val i = clock.index(now + 60_000); val e = clock.error(now + 60_000)!!.total
        val again = TcClock.resume(clock.anchor()!!)
        assertEquals(i.toDouble(), again.index(now + 60_000).toDouble(), 1.0); assertEquals(e, again.error(now + 60_000)!!.total, 1.0); assertTrue(again.settled(now))
    }

    @Test fun dropFrameNumbers() {
        val d = Rate.F2997D
        assertEquals("00:01:00;02", d.text(d.index(0, 0, 59, 29) + 1))
        assertEquals("00:10:00;00", d.text(d.index(0, 9, 59, 29) + 1))
        for (r in Rate.entries) for (i in 0 until r.perDay step 997) {
            val p = r.text(i).split(':', ';').map { it.toInt() }
            assertEquals(i, r.index(p[0], p[1], p[2], p[3]))
        }
    }

    @Test fun calibrationMovesTheTimecode() = Rig(Rate.F25, 1).run {
        run(5000.0); val i = clock.index(now); clock.calibrationMs = 80.0; assertEquals(i + 2, clock.index(now))
    }

    @Test fun readsTheRecorder() {
        assertEquals(Tc(10, 2, 3, 4), timecode(Frame.of(0x87, 4, 3, 2, 10)))
        assertNull(timecode(Frame.of(0x87, 127, 127, 127, 127)))
        val h = Heard().hear(Frame.of(0x94, 1, 4), 0.0).hear(Frame.of(0x92, 1), 0.0)
        assertEquals(Rate.F2997D, h.rate); assertEquals(false, h.external)
        assertFalse(h.recording(0.0)); val r = h.hear(Frame.of(0x86, 0, 0, 1, 0, 0, 0), 1000.0)
        assertTrue(r.recording(2000.0)); assertFalse(r.recording(4000.0))
    }

    @Test fun knowsAnF6AndSendsItNothingThatChangesIt() {
        fun bb(s: String) = Frame(0xBB, s.map { it.code }.toIntArray() + 0)
        assertTrue(Zoom.isF6(bb("ZOOM F6"))); assertFalse(Zoom.isF6(bb("F8n Pro"))); assertFalse(Zoom.isF6(Frame.of(0x92, 1)))
        // A1 sets a value and A2/A3 press a key: neither may ever be sent.
        assertTrue((Zoom.HANDSHAKE + Zoom.F6_HANDSHAKE + Zoom.ASK_RATE).none { it.command in 0xA1..0xA3 }); assertTrue(Zoom.F6_HANDSHAKE.all { it.toBytes().size <= 20 }, "a longer packet blocks the F6")
        // The F8n Pro is greeted as before; behind an adapter the first question is what it is.
        assertEquals(Zoom.HANDSHAKE, Zoom.greeting(Zoom.SERVICES[0])); Zoom.SERVICES.drop(1).forEach { assertEquals(listOf(0xB6, 0xBA), Zoom.greeting(it).take(2).map { f -> f.command }) }
        assertEquals("D1 12 31 2E 33 2E 30 2E 34 30 00 00 00 00 00 00 00 00 00 00", Zoom.F6_HANDSHAKE[0].toString())
    }

    /** Written for web/test.js, which checks that the web copy of the clock gives the same numbers. */
    @Test fun writesTraceForTheWebCopy() {
        val out = StringBuilder()
        for (rate in listOf(Rate.F25, Rate.F2997D)) {
            val sim = SimRecorder(rate, 9, rate.index(23, 59, 40, 0)); val c = TcClock(rate); var now = 0.0; var next = 500.0; var before: Anchor? = null; var told = false
            out.append("R ${rate.ordinal}\n")
            while (now < 60_000) {
                now += 16.7
                if (now > 40_000 && now < 40_016.8) sim.jam(5000.0)
                sim.arrivals(now).forEach { (at, i) -> c.sample(at, i); out.append("S $at $i\n") }
                if (now >= next) { val back = now + sim.delay(); c.ping(now); c.pong(back); out.append("P $now $back\n"); next += 1000 }
                if (now > 20_000 && before == null) { before = c.anchor(); out.append("A\n") }
                if (now > 35_000 && !told) { told = true; val d = Drift.between(before!!, c.anchor()!!, now)!!; out.append("D $now ${d.driftMs} ${d.uncertainMs}\n") }
                if (c.locked) { val i = c.index(now); out.append("T $now $i ${c.error(now)!!.total} ${rate.text(i)} ${c.jumps}\n") }
            }
        }
        java.io.File("build/trace.txt").writeText(out.toString())
    }
}
