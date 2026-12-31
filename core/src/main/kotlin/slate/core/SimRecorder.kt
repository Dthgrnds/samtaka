package slate.core

import kotlin.random.Random

/** A recorder and a radio link with known faults. It knows the right answer, so the error estimate can be checked. */
class SimRecorder(val rate: Rate = Rate.F25, seed: Int = 1, startIndex: Long = rate.index(10, 0, 0, 0)) {
    var minDelay = 8.0
    var jitter = 25.0
    /** Share of messages that must be sent again, which takes one or more 30 ms intervals. */
    var loss = 0.05
    /** How much faster the recorder's clock runs than the phone's, in parts per million. */
    var ppm = 8.0
    private val random = Random(seed)
    private var base = startIndex * rate.ms
    private var nextSend = 0.0
    private val air = ArrayList<Pair<Double, Long>>()

    fun truthMs(now: Double) = base + now * (1 + ppm * 1e-6)
    fun truth(now: Double) = Math.floorMod(Math.floor(truthMs(now) / rate.ms).toLong(), rate.perDay)
    fun jam(ms: Double) { base += ms }

    /** Nobody listens until [now], so nothing is sent. */
    fun silent(now: Double) { air.clear(); nextSend = maxOf(nextSend, now) }

    fun delay(): Double {
        var d = minDelay + jitter * random.nextDouble() * random.nextDouble()
        while (random.nextDouble() < loss) d += 30
        return d
    }

    /** Messages that arrived up to [now], as arrival time and frame number. */
    fun arrivals(now: Double): List<Pair<Double, Long>> {
        while (nextSend <= now) {
            // In order, as Bluetooth delivers them.
            air += maxOf(nextSend + delay(), air.lastOrNull()?.first ?: 0.0) to truth(nextSend)
            nextSend += 60 + random.nextDouble() * 30
        }
        return air.filter { it.first <= now }.also { air.removeAll(it) }
    }
}
