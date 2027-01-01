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

/** The same as DriftCurve.kt: points are { celsius, spread, ppm, uncertain }. With 95 % certainty the next measurement falls within ± half. */
class DriftCurve {
  constructor(points) {
    this.points = points
    const normal = [30, 5, 3.5]
    const raw = [[0.5, 0.15], [1, 0.35], [2, 0.3], [4, 0.15], [8, 0.05]].map(([s, prior]) => {
      const m = [0, 1, 2].map(i => [0, 1, 2].map(j => i === j ? 1 / (normal[i] * normal[i]) : 0)), b = [0, 0, 0]
      let fit = Math.log(prior) - normal.reduce((a, n) => a + Math.log(n), 0)
      for (const p of points) {
        const w = 1 / ((p.uncertain / 2) ** 2 + s * s), x = (p.celsius - 25) / 10, f = [1, x, x * x + (p.spread / 10) ** 2]
        for (let i = 0; i < 3; i++) { b[i] += w * f[i] * p.ppm; for (let j = 0; j < 3; j++) m[i][j] += w * f[i] * f[j] }
        fit += (Math.log(w) - w * p.ppm * p.ppm) / 2
      }
      const c = (i, j) => { const [a, e] = [0, 1, 2].filter(k => k !== i), [d, g] = [0, 1, 2].filter(k => k !== j); return (m[a][d] * m[e][g] - m[a][g] * m[e][d]) * ((i + j) % 2 ? -1 : 1) }
      const det = [0, 1, 2].reduce((a, j) => a + m[0][j] * c(0, j), 0), cov = [0, 1, 2].map(i => [0, 1, 2].map(j => c(j, i) / det))
      const mean = cov.map(r => r.reduce((a, v, j) => a + v * b[j], 0))
      return { weight: fit - Math.log(det) / 2 + mean.reduce((a, v, i) => a + v * b[i], 0) / 2, s, mean, cov }
    })
    const best = Math.max(...raw.map(r => r.weight)), sum = raw.reduce((a, r) => a + Math.exp(r.weight - best), 0)
    this.fits = raw.map(r => ({ ...r, weight: Math.exp(r.weight - best) / sum }))
  }
  at(celsius) {
    const x = (celsius - 25) / 10, f = [1, x, x * x]
    const each = this.fits.map(k => [k.mean.reduce((a, v, i) => a + v * f[i], 0), k.s * k.s + k.cov.reduce((a, r, i) => a + r.reduce((q, v, j) => q + f[i] * v * f[j], 0), 0)])
    const ppm = this.fits.reduce((a, k, i) => a + k.weight * each[i][0], 0), half = 1.96 * Math.sqrt(this.fits.reduce((a, k, i) => a + k.weight * (each[i][1] + (each[i][0] - ppm) ** 2), 0))
    return { ppm, half, low: ppm - half, high: ppm + half }
  }
}

/** The chart as in DriftChart.kt, as SVG. Colours come from the page through currentColor. */
function driftChart(curve, chosen, label) {
  const W = 340, H = 238, left = 38, high = 26, low = H - 22, at = Array.from({ length: 91 }, (_, i) => i / 2), bands = at.map(c => curve.at(c))
  const all = [0, ...curve.points.flatMap(p => { const b = curve.at(p.celsius); return [p.ppm - p.uncertain, p.ppm + p.uncertain, b.low, b.high] }), ...at.filter((_, i) => i % 10 === 0).map(c => curve.at(c).ppm)]
  const bottom = Math.floor(Math.min(...all) / 5) * 5 - 5, top = Math.max(Math.ceil(Math.max(...all) / 5) * 5 + 5, bottom + 20)
  const x = c => +(left + (W - left) * c / 45).toFixed(1), y = p => +(low - (low - high) * (p - bottom) / (top - bottom)).toFixed(1), step = [5, 10, 20, 50, 100, 200].find(s => (top - bottom) / s <= 5.5)
  const text = (X, Y, s, a = 'middle') => `<text x="${X}" y="${Y}" text-anchor="${a}" font-size="12" style="fill:currentColor;stroke:none" opacity=".7">${s}</text>`, line = k => bands.map((b, i) => `${x(at[i])},${y(b[k])}`)
  let s = text(0, 11, 'ppm', 'start')
  for (let p = Math.ceil(bottom / step) * step; p <= top; p += step) s += `<path d="M${left} ${y(p)}H${W}" stroke="currentColor" opacity="${p ? 0.2 : 0.55}"/>` + text(left - 6, y(p) + 4, p > 0 ? '+' + p : p, 'end')
  for (let c = 0; c <= 45; c += 10) s += text(x(c), H - 5, c + '°')
  s += `<svg x="${left}" y="${high}" width="${W - left}" height="${low - high}" viewBox="${left} ${high} ${W - left} ${low - high}"><polygon points="${[...line('high'), ...line('low').reverse()].join(' ')}" fill="currentColor" opacity=".13"/>`
  for (const k of ['high', 'low']) s += `<polyline points="${line(k).join(' ')}" fill="none" stroke="currentColor" opacity=".7" stroke-width="1.5" stroke-dasharray="5 4"/>`
  s += `<polyline points="${line('ppm').join(' ')}" fill="none" stroke="currentColor" stroke-width="2"/><path d="M${x(chosen)} ${high}V${low}" stroke="currentColor"/>`
  for (const p of curve.points) s += `<path d="M${x(p.celsius)} ${y(p.ppm - p.uncertain)}V${y(p.ppm + p.uncertain)}" stroke="currentColor" stroke-width="2"/><circle cx="${x(p.celsius)}" cy="${y(p.ppm)}" r="5" fill="currentColor"/>`
  return `<svg viewBox="0 0 ${W} ${H}" style="width:100%;max-width:480px;display:block" role="img" aria-label="${label}">${s}</svg></svg>`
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
if (typeof module !== 'undefined') module.exports = { RATES, TcClock, SimRecorder, driftBetween, DriftCurve }
