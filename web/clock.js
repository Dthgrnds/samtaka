// The same clock as core/src/main/kotlin/slate/core (Rate.kt, TcClock.kt, SimRecorder.kt). Change both.
// `node web/test.js` checks that they agree.
const RATES = [
  ['23.976', 24, 1001 / 24], ['24', 24, 1000 / 24], ['25', 25, 40], ['29.97 ND', 30, 1001 / 30],
  ['29.97 DF', 30, 1001 / 30, true], ['30 ND', 30, 1000 / 30], ['30 DF', 30, 1000 / 30, true],
].map(([label, nominal, ms, drop = false]) => ({
  label, nominal, ms, drop, perDay: drop ? 2589408 : 86400 * nominal,
  index(h, m, s, f) {
    const minutes = h * 60 + m, n = (minutes * 60 + s) * nominal + f
    return drop ? n - 2 * (minutes - Math.floor(minutes / 10)) : n
  },
  text(index) {
    let n = ((index % this.perDay) + this.perDay) % this.perDay
    if (drop) { const rest = n % 17982; n += 18 * Math.floor(n / 17982) + (rest >= 2 ? 2 * Math.floor((rest - 2) / 1798) : 0) }
    const s = Math.floor(n / nominal), two = v => String(v).padStart(2, '0')
    return `${two(Math.floor(s / 3600))}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}${drop ? ';' : ':'}${two(n % nominal)}`
  },
}))

class TcClock {
  constructor(rate) {
    Object.assign(this, { rate, samples: [], trips: [], pingAt: null, target: 0, spread: 0, shown: 0, shownAt: 0,
      lockedAt: null, early: 0, lastSampleAt: null, jumps: 0, calibrationMs: 0 })
  }
  get locked() { return this.lockedAt !== null }
  mature(now) { return this.locked && this.trips.length >= 5 && now - this.lockedAt >= 10000 }
  anchor() { return this.locked ? { rate: this.rate, at: this.lastSampleAt, target: this.target, spread: this.spread, delay: this.delay() } : null }
  settled(now) { return this.locked && now - this.lockedAt >= 3000 }
  ping(now) { this.pingAt = now }
  pong(now) {
    if (this.pingAt === null) return
    this.trips.push({ at: now, offset: now - this.pingAt }); this.pingAt = null
    while (now - this.trips[0].at > 60000) this.trips.shift()
  }
  sample(at, index) {
    let offset = at - index * this.rate.ms
    if (this.locked) {
      const day = this.rate.perDay * this.rate.ms
      while (offset - this.shown > day / 2) offset -= day
      while (offset - this.shown < -day / 2) offset += day
    }
    this.lastSampleAt = at
    this.samples.push({ at, offset })
    while (at - this.samples[0].at > 10000) this.samples.shift()
    if (this.locked) {
      const previous = this.target + this.delay()
      this.early = offset < previous - 150 ? this.early + 1 : 0
      const recent = this.samples.filter(s => at - s.at <= 1500)
      const late = at - this.samples[0].at > 1500 && recent.length >= 5 && recent.every(s => s.offset > previous + 150)
      if (this.early >= 3 || late) {
        this.samples = late ? recent : this.samples.slice(-3)
        this.lockedAt = null; this.early = 0; this.jumps++
      } else if (this.early > 0) return
    }
    const lowest = this.samples.map(s => s.offset).sort((a, b) => a - b)
    this.target = lowest[0] - this.delay()
    this.spread = lowest.length < 4 ? this.rate.ms : lowest[3] - lowest[0]
    if (this.lockedAt === null) this.lockedAt = at
    else if (this.settled(at)) return
    this.shown = this.target; this.shownAt = at
  }
  delay() { return this.trips.length ? Math.min(...this.trips.map(t => t.offset)) / 2 : 15 }
  exact(now) { return now - this.shown + this.calibrationMs }
  index(now) {
    const step = Math.max(0, now - this.shownAt) * 0.005
    this.shown += Math.min(step, Math.max(-step, this.target - this.shown))
    this.shownAt = now
    return Math.floor(this.exact(now) / this.rate.ms)
  }
  error(now) {
    if (!this.locked) return null
    const e = { radio: this.delay(), measured: this.trips.length > 0, spread: this.spread,
      drift: Math.max(0, now - this.lastSampleAt) * 30e-6, correcting: Math.abs(this.target - this.shown) }
    e.total = e.radio + e.spread + e.drift + e.correcting
    return e
  }
}

/** The same as Drift.kt. Positive when the phone runs fast. Null if the frame rates differ. */
function driftBetween(before, after, backAt) {
  if (before.rate !== after.rate || backAt <= before.at) return null
  const day = before.rate.perDay * before.rate.ms, away = backAt - before.at
  let d = (after.target - before.target) % day
  if (d > day / 2) d -= day; if (d < -day / 2) d += day
  const uncertain = before.spread + after.spread + Math.abs(before.delay - after.delay) + 3, ppm = d / away * 1e6
  return { rate: before.rate, away, drift: d, uncertain, ppm, ppmUncertain: uncertain / away * 1e6, frames: d / before.rate.ms, msPerHour: ppm * 3.6,
    framesPerHour: ppm * 3.6 / before.rate.ms, msPerFrame: before.rate.ms / Math.abs(ppm) * 1e6, msForGoodResult: uncertain / 2e-6,
    changed: Math.abs(d) > 150 + away * 300e-6, clear: Math.abs(d) > uncertain }
}

/** A recorder and a radio link with known faults. */
class SimRecorder {
  constructor(rate, startIndex) { Object.assign(this, { rate, minDelay: 8, jitter: 25, loss: 0.05, ppm: 8, base: startIndex * rate.ms, start: null, nextSend: 0, air: [] }) }
  truthMs(now) { return this.base + now * (1 + this.ppm * 1e-6) }
  truth(now) { return ((Math.floor(this.truthMs(now) / this.rate.ms) % this.rate.perDay) + this.rate.perDay) % this.rate.perDay }
  jam(ms) { this.base += ms }
  /** Nobody listens until then, so nothing is sent. */
  silent(now) { this.air = []; this.nextSend = Math.max(this.nextSend, now) }
  /** Changes the drift without making the timecode jump. */
  drift(now, ppm) { this.base += now * (this.ppm - ppm) * 1e-6; this.ppm = ppm }
  delay() {
    let d = this.minDelay + this.jitter * Math.random() * Math.random()
    while (Math.random() < this.loss) d += 30
    return d
  }
  arrivals(now) {
    while (this.nextSend <= now) {
      this.air.push([Math.max(this.nextSend + this.delay(), this.air.length ? this.air[this.air.length - 1][0] : 0), this.truth(this.nextSend)])
      this.nextSend += 60 + Math.random() * 30
    }
    const here = this.air.filter(a => a[0] <= now)
    this.air = this.air.filter(a => a[0] > now)
    return here
  }
}
if (typeof module !== 'undefined') module.exports = { RATES, TcClock, SimRecorder, driftBetween }
