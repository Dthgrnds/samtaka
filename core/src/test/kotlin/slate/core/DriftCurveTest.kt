package slate.core

import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

class DriftCurveTest {
    private fun point(c: Double, ppm: Double, u: Double = 1.5) = CurvePoint(c, 0.0, ppm, u)

    @Test fun narrowWhereMeasuredAndWideElsewhere() {
        val none = DriftCurve(emptyList()); assertEquals(0.0, none.at(20.0).ppm, 1e-9); assertTrue(none.at(25.0).half > 50)
        val one = DriftCurve(listOf(point(23.0, 19.2))); assertEquals(19.2, one.at(23.0).ppm, .3); assertTrue(one.at(23.0).half < 9, "${one.at(23.0).half}"); assertTrue(one.at(0.0).half > 2 * one.at(23.0).half); assertFalse(one.enough)
        val two = DriftCurve(listOf(point(23.0, 19.2), point(24.0, 18.8))); assertTrue(two.at(23.0).half < one.at(23.0).half); assertTrue(two.enough)
        val apart = DriftCurve(listOf(point(8.0, 9.0), point(23.0, 19.2), point(35.0, 15.0))); assertTrue(apart.at(15.0).half < two.at(15.0).half); assertEquals(19.2, apart.at(23.0).ppm, 1.5)
        println("one %.1f two %.1f three %.1f at 23; one %.1f three %.1f at 15".format(one.at(23.0).half, two.at(23.0).half, apart.at(23.0).half, one.at(15.0).half, apart.at(15.0).half))
    }

    @Test fun measurementsThatDisagreeWidenTheLimits() {
        val agree = DriftCurve(List(4) { point(23.0, 19.0 + it % 2 * .5) }); val not = DriftCurve(List(4) { point(23.0, 12.0 + it % 2 * 14) })
        assertTrue(not.at(23.0).half > 3 * agree.at(23.0).half)
    }

    /** The promise: 95 % of the next measurements fall within the limits. Many made-up phones, measured at random temperatures. */
    @Test fun theLimitsHoldForMadeUpPhones() {
        val r = Random(7); fun normal() = sqrt(-2 * ln(1 - r.nextDouble())) * cos(2 * PI * r.nextDouble())
        for (n in listOf(1, 2, 3, 6, 12)) {
            var inside = 0; val all = 3000
            repeat(all) {
                val a = 30 * normal(); val b = 5 * normal(); val c = 3.5 * normal(); val varies = listOf(.5, 1.0, 1.0, 2.0, 2.0, 4.0)[r.nextInt(6)]
                fun measure(t: Double, u: Double) = ((t - 25) / 10).let { x -> a + b * x + c * x * x } + varies * normal() + u / 2 * normal()
                val curve = DriftCurve(List(n) { val t = 5 + 35 * r.nextDouble(); val u = .5 + 3 * r.nextDouble(); point(t, measure(t, u), u) })
                val t = 5 + 35 * r.nextDouble(); val band = curve.at(t); if (measure(t, 0.0) in band.low..band.high) inside++
            }
            println("$n measurements: %.1f %% inside".format(100.0 * inside / all)); assertTrue(inside >= all * .935, "$n: $inside of $all")
        }
    }

    private fun readings(min: Int, every: Int = 10, celsius: (Int) -> Double) = (0..min step every).map { Reading(it * 60_000.0, celsius(it), it * 6000.0) }

    @Test fun conditionsOfAnAbsence() {
        val fridge = readings(120) { if (it in 10..109) 8.0 else 23.0 }; val c = Conditions.during(fridge, 0.0, 120 * 60_000.0, 3.5, "ab")!!
        assertEquals(10.5, c.celsius, .01); assertEquals(8.0, c.low); assertEquals(23.0, c.high); assertEquals(.9, c.asleep, 1e-9); assertEquals(10.0, c.gapMin, 1e-9); assertTrue(c.known); assertEquals(c, Conditions.of(c.line()))
        assertFalse(Conditions.during(fridge.take(2), 0.0, 120 * 60_000.0, 0.0, "ab")!!.known, "the phone could not be read"); assertNull(Conditions.during(emptyList(), 0.0, 1.0, 0.0, "")); assertNull(Conditions.of(null)); assertNull(Conditions.of("x"))
        val d = Drift(Rate.F25, 7_200_000.0, 144.0, 10.0); assertEquals(20.0, CurvePoint.of(d, c)!!.ppm, 1e-9)
        assertNull(CurvePoint.of(d, c.copy(leftOut = true))); assertNull(CurvePoint.of(d, null)); assertNull(CurvePoint.of(d.copy(driftMs = 9e5), c)); assertNull(CurvePoint.of(d.copy(awayMs = 60_000.0), c))
    }

    @Test fun theCorrectionFollowsTheTemperature() {
        val curve = DriftCurve(listOf(point(8.0, 9.0, 1.0), point(9.0, 9.0, 1.0), point(23.0, 19.0, 1.0), point(24.0, 19.0, 1.0)))
        val h = 3_600_000.0; val c = Correction(curve, readings(120) { if (it < 60) 23.0 else 8.0 }, 0.0)
        assertEquals((curve.at(23.0).ppm + curve.at(8.0).ppm) * 3.6, c.ms(2 * h), .01); assertEquals((curve.at(23.0).half + curve.at(8.0).half) * 3.6, c.uncertainMs(2 * h), .01)
        // A later reading never changes what has been shown.
        val before = Correction(curve, readings(50) { 23.0 }, 0.0); val after = Correction(curve, readings(60) { if (it < 60) 23.0 else 8.0 }, 0.0); assertEquals(before.ms(h - 1), after.ms(h - 1), 1e-9)
        // Without readings for long the ordinary limit is back, and never less than it from there on.
        assertEquals(before.uncertainMs(80 * 60_000.0) + 30 * 3.6, before.uncertainMs(140 * 60_000.0), .01)
        // One measurement, or a temperature nobody has measured, corrects nothing.
        for (k in listOf(Correction(DriftCurve(listOf(point(23.0, 19.0))), readings(60) { 23.0 }, 0.0), Correction(curve, readings(60) { 70.0 }, 0.0), Correction(curve, emptyList(), 0.0))) { assertEquals(0.0, k.ms(h)); assertEquals(108.0, k.uncertainMs(h), 1e-6) }
    }

    /** The whole way: the clock alone for four hours on a phone that runs 19 ppm fast. */
    @Test fun theSlateStaysNearer() {
        val curve = DriftCurve(List(3) { point(22.0 + it, 19.0, 1.0) }); val at = 4 * 3_600_000.0
        val anchor = Anchor(Rate.F25, 0.0, 0.0, 4.0, 10.0, true); val plain = TcClock.resume(anchor); val better = TcClock.resume(anchor).also { it.correction = Correction(curve, readings(240) { 23.0 }, 0.0) }
        val truth = at - at * 19e-6 // what the recorder shows when the phone's clock says [at]
        assertEquals(273.6, plain.exact(at) - truth, .1); val off = abs(better.exact(at) - truth); assertTrue(off < 10, "$off")
        assertTrue(off <= better.error(at)!!.total); assertTrue(better.error(at)!!.total < plain.error(at)!!.total / 3); assertEquals(plain.anchor(), better.anchor(), "the drift is measured as before"); assertEquals(0.0, better.correctedMs(4000.0))
    }
    /** Read by web/test.js, which checks the web copy. */
    @Test fun writesTraceForTheWebCopy() {
        val p = listOf(point(8.0, 9.0), CurvePoint(23.0, 2.0, 19.2, 1.4), point(34.0, 15.0, 3.0))
        java.io.File("build/curve.txt").writeText((0..3).flatMap { n -> val c = DriftCurve(p.take(n)); (0..45 step 5).map { t -> "$n $t ${c.at(t.toDouble()).ppm} ${c.at(t.toDouble()).half}" } }.joinToString("\n"))
    }
}
