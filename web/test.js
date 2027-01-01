// Replays what the Kotlin clock heard and compares the results. Run ./gradlew :core:test first.
const { RATES, TcClock, driftBetween, DriftCurve } = require('./clock.js'), assert = require('assert')
const lines = require('fs').readFileSync(__dirname + '/../core/build/trace.txt', 'utf8').trim().split('\n')
let c, before, n = 0, drifts = 0
for (const line of lines) {
  const [k, a, b, e, text, jumps] = line.split(' ')
  if (k === 'R') c = new TcClock(RATES[a])
  if (k === 'S') c.sample(+a, +b)
  if (k === 'P') { c.ping(+a); c.pong(+b) }
  if (k === 'A') before = c.anchor()
  if (k === 'D') { const d = driftBetween(before, c.anchor(), +a); assert(Math.abs(d.drift - b) < 1e-6 && Math.abs(d.uncertain - e) < 1e-6, line); drifts++ }
  if (k === 'T') {
    const i = c.index(+a)
    assert.equal(i, +b, line); assert(Math.abs(c.error(+a).total - e) < 1e-6, line)
    assert.equal(c.rate.text(i), text); assert.equal(c.jumps, +jumps); n++
  }
}
assert(n > 5000 && drifts === 2)
console.log(`The web clock agrees with the app in ${n} readings.`)
const points = [[8, 0, 9, 1.5], [23, 2, 19.2, 1.4], [34, 0, 15, 3]].map(([celsius, spread, ppm, uncertain]) => ({ celsius, spread, ppm, uncertain }))
const curve = require('fs').readFileSync(__dirname + '/../core/build/curve.txt', 'utf8').trim().split('\n')
for (const line of curve) { const [k, c, ppm, half] = line.split(' ').map(Number), b = new DriftCurve(points.slice(0, k)).at(c); assert(Math.abs(b.ppm - ppm) < 1e-6 && Math.abs(b.half - half) < 1e-6, line) }
assert.equal(curve.length, 40)
console.log('The web curve agrees with the app.')
