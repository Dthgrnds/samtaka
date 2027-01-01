package slate.core

import kotlin.math.*

/** The phone's temperature at one moment. [up] is the phone's clock that stands still while it sleeps. */
data class Reading(val at: Double, val celsius: Double, val up: Double)

/**
 * What the phone went through while the recorder was away. [celsius] is the mean, [spread] the standard deviation and [gapMin] the longest
 * time without a reading. [correctedMs] is what the app had already taken away. [recorder] tells recorders apart and is never shown or shared.
 */
data class Conditions(val celsius: Double, val spread: Double, val low: Double, val high: Double, val gapMin: Double, val asleep: Double, val correctedMs: Double, val recorder: String, val leftOut: Boolean = false) {
    /** Otherwise the temperature between the readings is a guess. */
    val known get() = gapMin <= GAP_MIN
    fun line() = listOf(celsius, spread, low, high, gapMin, asleep, correctedMs, recorder, leftOut).joinToString(" ")

    companion object {
        const val GAP_MIN = 30.0
        fun of(line: String?) = runCatching { line!!.split(' ').let { p -> Conditions(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble(), p[6].toDouble(), p[7], p[8].toBooleanStrict()) } }.getOrNull()

        /** Each reading counts until the next one. Null if the phone was never read. */
        fun during(readings: List<Reading>, from: Double, to: Double, correctedMs: Double, recorder: String): Conditions? {
            val first = readings.lastOrNull { it.at <= from && from - it.at <= GAP_MIN * 60_000 }
            val r = listOfNotNull(first) + readings.filter { it.at > from && it.at <= to }
            if (r.isEmpty() || to <= from) return null
            val times = r.mapIndexed { i, x -> (r.getOrNull(i + 1)?.at ?: to) - if (i == 0) from else x.at }
            val mean = r.indices.sumOf { times[it] * r[it].celsius } / (to - from)
            val spread = sqrt(r.indices.sumOf { times[it] * (r[it].celsius - mean).pow(2) } / (to - from))
            val gap = maxOf(r.zipWithNext { a, b -> b.at - a.at }.maxOrNull() ?: 0.0, to - r.last().at, r.first().at - from)
            val real = r.last().at - r.first().at
            val asleep = if (real <= 0) 0.0 else (1 - (r.last().up - r.first().up) / real).coerceIn(0.0, 1.0)
            return Conditions(mean, spread, r.minOf { it.celsius }, r.maxOf { it.celsius }, gap / 60_000, asleep, correctedMs, recorder)
        }
    }
}

/** One measurement on the curve. */
class CurvePoint(val celsius: Double, val spread: Double, val ppm: Double, val uncertain: Double) {
    companion object {
        /** Null if it cannot be used: the timecode was changed, the temperature is not known, or the time was too short to say anything. */
        fun of(d: Drift, c: Conditions?) = c?.takeIf { !d.changed && it.known && !it.leftOut && d.awayMs >= 20 * 60_000 }?.let { CurvePoint(it.celsius, it.spread, d.ppm, d.ppmUncertain) }
    }
}

/**
 * How fast this phone runs against this recorder at each temperature, from all measurements together (Bayesian regression).
 *
 * The curve is a parabola, as for a crystal. Before any measurement it may lie anywhere within what is normal for phones, so one measurement
 * gives a level, two give a slope and three a bend, and the limits are wide wherever nothing has been measured. Each measurement counts by how
 * exact it is. How much the same phone varies from day to day is not known beforehand, so several answers are tried and weighed by how well
 * they fit. Shared with Liuku, and web/clock.js has a copy: change all three.
 */
class DriftCurve(val points: List<CurvePoint>) {
    /** The drift in ppm. With 95 % certainty the next measurement falls within ±[half]. */
    class Band(val ppm: Double, val half: Double) { val low get() = ppm - half; val high get() = ppm + half }

    private class Fit(val weight: Double, val varies: Double, val mean: DoubleArray, val cov: Array<DoubleArray>)
    private val fits: List<Fit>

    init {
        val raw = VARIES.map { (s, prior) ->
            val m = Array(3) { i -> DoubleArray(3) { j -> if (i == j) 1 / (NORMAL[i] * NORMAL[i]) else 0.0 } }; val b = DoubleArray(3)
            var fit = ln(prior) - NORMAL.sumOf { ln(it) }
            points.forEach { p ->
                // The uncertainty is a limit that is hardly ever passed, so about two standard deviations.
                val w = 1 / ((p.uncertain / 2).pow(2) + s * s); val x = (p.celsius - MIDDLE) / 10; val f = doubleArrayOf(1.0, x, x * x + (p.spread / 10).pow(2))
                for (i in 0..2) { b[i] += w * f[i] * p.ppm; for (j in 0..2) m[i][j] += w * f[i] * f[j] }
                fit += (ln(w) - w * p.ppm * p.ppm) / 2
            }
            val (cov, det) = inverse(m); val mean = DoubleArray(3) { i -> (0..2).sumOf { cov[i][it] * b[it] } }
            Fit(fit - ln(det) / 2 + (0..2).sumOf { mean[it] * b[it] } / 2, s, mean, cov)
        }
        val best = raw.maxOf { it.weight }; val sum = raw.sumOf { exp(it.weight - best) }
        fits = raw.map { Fit(exp(it.weight - best) / sum, it.varies, it.mean, it.cov) }
    }

    fun at(celsius: Double): Band {
        val x = (celsius - MIDDLE) / 10; val f = doubleArrayOf(1.0, x, x * x)
        val each = fits.map { k -> (0..2).sumOf { k.mean[it] * f[it] } to k.varies * k.varies + (0..2).sumOf { i -> (0..2).sumOf { j -> f[i] * k.cov[i][j] * f[j] } } }
        val mean = fits.indices.sumOf { fits[it].weight * each[it].first }
        val variance = fits.indices.sumOf { fits[it].weight * (each[it].second + (each[it].first - mean).pow(2)) }
        return Band(mean, 1.96 * sqrt(variance))
    }

    /** One measurement alone could be a mistake. */
    val enough get() = points.size >= 2

    companion object {
        const val MIDDLE = 25.0
        /** What is normal for a phone: ppm at 25 °C, ppm for 10 °C, and ppm for 10 °C squared. */
        private val NORMAL = doubleArrayOf(30.0, 5.0, 3.5)
        /** Variation in ppm from one time to another at the same temperature, and how likely it is thought to be. */
        private val VARIES = listOf(.5 to .15, 1.0 to .35, 2.0 to .3, 4.0 to .15, 8.0 to .05)

        private fun inverse(m: Array<DoubleArray>): Pair<Array<DoubleArray>, Double> {
            fun c(i: Int, j: Int): Double { val (a, b) = (0..2).filter { it != i }; val (d, e) = (0..2).filter { it != j }; return (m[a][d] * m[b][e] - m[a][e] * m[b][d]) * if ((i + j) % 2 == 0) 1 else -1 }
            val det = (0..2).sumOf { m[0][it] * c(0, it) }
            return Array(3) { i -> DoubleArray(3) { j -> c(j, i) / det } } to det
        }
    }
}

/**
 * What the slate takes away while it runs by itself [from] the last message. Each reading counts until the next one, so nothing already shown is changed.
 * Where the curve knows less than the ordinary limit of ±[LIMIT] ppm, nothing is taken away and the ordinary limit holds.
 */
class Correction(curve: DriftCurve, readings: List<Reading>, from: Double) {
    private class Step(val from: Double, val until: Double, val ppm: Double, val half: Double, val ms: Double, val uncertain: Double)
    private val steps = ArrayList<Step>()

    init {
        var ms = 0.0; var uncertain = 0.0
        fun add(a: Double, b: Double, ppm: Double, half: Double) { steps += Step(a, b, ppm, half, ms, uncertain); if (b < Double.MAX_VALUE) { ms += (b - a) * ppm * 1e-6; uncertain += (b - a) * half * 1e-6 } }
        val gap = Conditions.GAP_MIN * 60_000
        val r = (listOfNotNull(readings.lastOrNull { it.at <= from && from - it.at <= gap }) + readings.filter { it.at > from })
        if (r.isEmpty() || r[0].at > from) add(from, r.firstOrNull()?.at ?: Double.MAX_VALUE, 0.0, LIMIT)
        r.forEachIndexed { i, x ->
            val a = max(from, x.at); val b = r.getOrNull(i + 1)?.at ?: Double.MAX_VALUE; val band = curve.at(x.celsius); val good = curve.enough && band.half < LIMIT
            val ppm = if (good) band.ppm else 0.0; val stale = x.at + gap
            add(a, min(b, stale), ppm, if (good) band.half else LIMIT)
            if (b > stale) add(stale, b, ppm, LIMIT)
        }
    }

    private fun step(now: Double) = steps.lastOrNull { it.from <= now } ?: steps[0]
    fun ms(now: Double) = step(now).let { it.ms + max(0.0, now - it.from) * it.ppm * 1e-6 }
    fun uncertainMs(now: Double) = step(now).let { it.uncertain + max(0.0, now - it.from) * it.half * 1e-6 }

    companion object { const val LIMIT = 30.0 }
}
