package slate.app

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.content.*
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import slate.core.*
import java.io.File
import java.util.Locale

enum class Link { NONE, CONNECTING, CONNECTED, SIMULATED }
class Found(val device: BluetoothDevice, val name: String)
/** [day] is empty for claps saved by 0.1.0. */
data class Clap(val timecode: String, val scene: String, val take: String, val error: String, val day: String = "") {
    fun line() = listOf(timecode, scene, take, error, day).joinToString("\t") { it.replace(Regex("[\t\n]"), " ") }
    companion object { fun of(line: String) = line.split('\t').takeIf { it.size in 4..5 }?.let { Clap(it[0], it[1], it[2], it[3], it.getOrElse(4) { "" }) } }
}

/** Back must come twice within this time to leave the slate. */
const val LEAVE_MS = 4000.0

val FIELDS = listOf("Production", "Scene", "Take", "Roll", "Director", "Camera")

/** All state of the app. Times are ms on [BleLink.clock]. */
class Slate(app: Application) : AndroidViewModel(app), BleLink.Listener {
    private val prefs = app.getSharedPreferences("slate", Context.MODE_PRIVATE)
    private val ble = BleLink(app, this)
    init { language = prefs.getString("language", ENGLISH) ?: ENGLISH }
    fun chooseLanguage(code: String) { language = code; message = null; prefs.edit().putString("language", code).apply(); updates.reread() }
    var updates = Updates(prefs, BuildConfig.VERSION_CODE, "Samtaka", "samtaka.app")
    private var sim: SimRecorder? = null
    private var job: Job? = null

    var link by mutableStateOf(Link.NONE); private set
    var scanning by mutableStateOf(false); private set
    val found = mutableStateListOf<Found>()
    var message by mutableStateOf<String?>(null)
    var heard by mutableStateOf(Heard()); private set
    var clock by mutableStateOf<TcClock?>(null); private set
    var open by mutableStateOf(false)
    var frozen by mutableStateOf<Clap?>(null); private set
    /** When the clap's sound leaves the speaker. The picture is inverted at that moment. */
    var soundAt by mutableDoubleStateOf(-1e9); private set
    private val speaker = Speaker(app) { note(it) }
    var tone by mutableStateOf(Tone.of(prefs.getString("sound", null), prefs.getInt("toneMs", 0), prefs.getInt("toneVolume", 0))); private set
    val claps = mutableStateListOf<Clap>().apply {
        prefs.getString("claps", "").orEmpty().lines().mapNotNull(Clap::of).forEach { add(it) }
    }
    val fields = mutableStateMapOf<String, String>().apply { FIELDS.forEach { put(it, prefs.getString(it, "").orEmpty()) } }
    /** Null follows the recorder. */
    var manualRate by mutableStateOf(prefs.getInt("rate", -1).let { Rate.entries.getOrNull(it) }); private set
    var calibration by mutableIntStateOf(prefs.getInt("calibration", 0)); private set
    /** A frame number too high for the chosen rate was seen, so the rate must be wrong. */
    var rateWrong by mutableStateOf(false); private set
    private var clapAt = -1e9
    /** White text on black, or the other way round. */
    var dark by mutableStateOf(prefs.getBoolean("dark", true)); private set
    fun chooseDark(v: Boolean) { dark = v; prefs.edit().putBoolean("dark", v).apply() }

    // Contact lost and found again. The old clock is shown until the new one is ready, and the difference is the drift.
    private var next: TcClock? = null
    private var renewing = false
    private var recorder: Pair<String, String>? = prefs.getString("recorder", null)?.split('\t')?.takeIf { it.size == 2 }?.let { it[0] to it[1] } // address, name
    private var real = false
    private var backAt: Double? = null
    private var estimate = 0.0
    private var corrected = 0.0
    private val heat = Heat(app)
    /** For those who want to measure their own phone: temperatures, a curve, and a correction. */
    var dieHard by mutableStateOf(prefs.getBoolean("dieHard", false)); private set
    var correcting by mutableStateOf(prefs.getBoolean("correcting", false)); private set
    /** The phone's temperature now. */
    var celsius by mutableStateOf<Double?>(null); private set
    /** Tells recorders apart without keeping their address in a report. */
    private val recorderKey get() = recorder?.let { Integer.toHexString(it.first.hashCode()) }
    val curve by derivedStateOf { DriftCurve(drifts.filter(::onCurve).mapNotNull { CurvePoint.of(it.drift, it.conditions) }) }
    /** The curve belongs to this phone and the recorder used last. Timecode from outside says nothing about the recorder's own clock. */
    fun onCurve(r: DriftReport) = r.conditions?.recorder == key && r.external != true
    private var key by mutableStateOf<String?>(null)
    fun chooseDieHard(v: Boolean) { dieHard = v; prefs.edit().putBoolean("dieHard", v).apply(); if (!v) heat.stop(); warm() }
    fun chooseCorrecting(v: Boolean) { correcting = v; prefs.edit().putBoolean("correcting", v).apply(); warm() }
    fun leaveOut(r: DriftReport) { val i = drifts.indexOf(r); val c = r.conditions ?: return; if (i < 0) return; drifts[i] = r.copy(conditions = c.copy(leftOut = !c.leftOut)); keepDrifts(); warm() }
    private fun keepDrifts() = prefs.edit().putString("drifts", drifts.joinToString("\n", transform = DriftReport::line)).apply()
    /** Reads the temperature now and then, and lets the slate use it. */
    fun warm() {
        key = recorderKey
        if (!dieHard) { celsius = null; clock?.correction = null; return }
        celsius = heat.celsius()
        if (real && recorder != null && clock != null) heat.keep(link == Link.CONNECTED && away == null)
        val c = clock ?: return; val since = c.lastSampleAt ?: return
        c.correction = if (correcting && real && !renewing && BleLink.clock() - since > TcClock.CORRECT_AFTER_MS || correcting && renewing && c.correction != null) Correction(curve, heat.readings(), since) else null
    }
    /** Where the clock was when contact was lost. Null when there is nothing to measure. */
    var away by mutableStateOf<Anchor?>(null); private set
    val drifts = mutableStateListOf<DriftReport>().apply { prefs.getString("drifts", "").orEmpty().lines().mapNotNull(DriftReport::of).forEach { add(it) } }
    /** Without contact, and running on time from a recorder. */
    val alone get() = link == Link.NONE && real && clock?.locked == true
    val measuring get() = link == Link.CONNECTED && away != null

    init { restore(); warm(); viewModelScope.launch { while (true) { delay(10_000); warm() } } }
    private val log = ArrayDeque<String>()

    val rate get() = manualRate ?: heard.rate ?: Rate.F25
    val rateKnown get() = manualRate != null || heard.rate != null
    /** Set by hand to something else than the recorder uses. */
    val rateDiffers get() = manualRate != null && heard.rate != null && manualRate != heard.rate

    fun setField(name: String, value: String) { fields[name] = value; prefs.edit().putString(name, value).apply() }
    fun chooseRate(r: Rate?) { manualRate = r; prefs.edit().putInt("rate", r?.ordinal ?: -1).apply(); checkRate() }
    fun calibrate(ms: Int) { calibration = ms.coerceIn(-500, 500); clock?.calibrationMs = calibration.toDouble(); prefs.edit().putInt("calibration", calibration).apply() }

    /** Also plays it. Not while the recorder runs, as it would end up in the recording. */
    fun chooseTone(v: Tone) { if (heard.recording(BleLink.clock())) return; tone = v; prefs.edit().putString("sound", v.sound.name).putInt("toneMs", v.ms).putInt("toneVolume", v.percent).apply(); speaker.play(v) }

    private fun checkRate() { if (clock != null && clock?.rate != rate) { clock = null; next = null; renewing = false; rateWrong = false; if (away?.rate != rate) away = null } }

    // --- Drift without contact ---

    private fun boot() = android.provider.Settings.Global.getInt(getApplication<Application>().contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0)

    /** Also survives that Android closes the app. The phone's steady clock starts again when the phone does, so the start is noted. */
    private fun save() {
        val a = away ?: clock?.takeIf { real }?.anchor() ?: return
        val r = recorder ?: return
        prefs.edit().putString("recorder", r.first + "\t" + r.second.replace('\t', ' '))
            .putString("anchor", listOf(boot(), a.rate.name, a.at, a.target, a.spread, a.delay, a.delayMeasured).joinToString(" ")).apply()
    }

    private fun restore() {
        val p = prefs.getString("anchor", null)?.split(' ') ?: return
        val now = BleLink.clock()
        val a = runCatching { Anchor(Rate.valueOf(p[1]), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble(), p[6].toBoolean()) }.getOrNull() ?: return
        if (recorder == null || p[0] != boot().toString() || now < a.at || now - a.at > 7 * 86_400_000.0) return
        if (manualRate != null && manualRate != a.rate) return
        heard = Heard(rate = a.rate); clock = TcClock.resume(a).also { it.calibrationMs = calibration.toDouble() }; away = a; real = true
    }

    private fun lost() { if (real && away == null) away = clock?.anchor(); backAt = null; save() }

    private fun measure(now: Double) {
        val before = away ?: return
        val c = clock?.takeIf { !renewing && it.mature(now) } ?: return
        val d = Drift.between(before, c.anchor() ?: return, backAt ?: return)
        away = null; save()
        // A blink of the contact says nothing about the clocks.
        if (d == null || d.awayMs < 10_000) return
        val time = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        val r = DriftReport(time, recorder?.second ?: t("unknown"), heard.external, d, estimate,
            if (dieHard) Conditions.during(heat.readings(), before.at, backAt ?: now, corrected, recorderKey.orEmpty()) else null)
        drifts.add(0, r); if (drifts.size > 50) drifts.removeAt(drifts.lastIndex)
        keepDrifts(); warm()
        note("DRIFT " + r.copy(conditions = null).line())
    }

    fun shareDrift(): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, t("Samtaka drift report"))
        .putExtra(Intent.EXTRA_TEXT, "Samtaka ${BuildConfig.VERSION_NAME}, ${android.os.Build.MODEL}\n${t(DriftReport.NOTE)}\n\n" + drifts.joinToString("\n\n") { it.text() }), t("Share drift report"))

    // --- Connection ---

    fun scan() {
        if (!ble.bluetoothOn) { message = t("Turn on Bluetooth to find the recorder."); return }
        found.clear(); message = null; scanning = true
        ble.startScan()
        job?.cancel(); job = viewModelScope.launch { delay(20_000); scanning = false; ble.stopScan() }
    }

    private fun fresh() { job?.cancel(); scanning = false; message = null; sim = null; clock = null; next = null; renewing = false; away = null; backAt = null; real = false; heard = Heard(); rateWrong = false; frozen = null; log.clear() }

    /** The slate runs on by itself until the new contact has given a better time. */
    fun begin(address: String, name: String) {
        val old = clock?.takeIf { real && it.locked }; val before = if (recorder?.first == address) away ?: old?.anchor() else null; val rate = heard.rate
        fresh()
        recorder = address to name; real = true
        if (old != null) { clock = old; heard = Heard(rate = rate); renewing = true; away = before }
        link = Link.CONNECTING
    }
    fun connect(f: Found) { begin(f.device.address, f.name); ble.connect(f.device) }

    fun simulate() {
        fresh(); ble.disconnect()
        val start = BleLink.clock()
        val s = SimRecorder().also { sim = it }
        heard = Heard(Rate.F25, false, "SIM-T001")
        link = Link.SIMULATED
        var pingAt = 0.0
        job = viewModelScope.launch {
            while (true) {
                val now = BleLink.clock()
                s.arrivals(now - start).forEach { (at, i) -> sample(at + start, i) }
                if (now > pingAt) { pingAt = now + 1000; clock?.ping(now); clock?.pong(now + s.delay() + s.delay()) }
                delay(10)
            }
        }
    }

    /** Lets go of the recorder; the slate runs on by itself with a slowly growing error. */
    fun release() { job?.cancel(); if (link == Link.CONNECTED) lost(); sim = null; if (link == Link.SIMULATED) link = Link.NONE else ble.disconnect() }

    private fun sample(at: Double, index: Long) {
        if (backAt == null) { backAt = at; estimate = clock?.error(at)?.total ?: 0.0; corrected = clock?.correctedMs(at) ?: 0.0 }
        fun new() = TcClock(rate).also { it.calibrationMs = calibration.toDouble() }
        if (renewing) {
            val n = next ?: new().also { next = it }
            n.sample(at, index)
            if (n.settled(at)) { clock = n; next = null; renewing = false }
        } else (clock ?: new().also { clock = it }).sample(at, index)
        measure(at)
    }

    override fun onFound(device: BluetoothDevice, name: String) { if (found.none { it.device.address == device.address }) found += Found(device, name) }
    override fun onScanFailed(message: String) { scanning = false; this.message = message }
    override fun onHandshakeSent() {
        link = Link.CONNECTED
        job?.cancel()
        job = viewModelScope.launch {
            launch { while (true) { delay(10_000); save() } }
            launch { delay(6000); if (backAt == null) message = t("Connected, but no timecode has arrived. Check that timecode is on in the recorder.") }
            while (true) { ble.askRate(); delay(1000) }
        }
    }
    override fun onAsked(at: Double) { (next ?: clock)?.ping(at) }
    override fun onClosed(error: String?) {
        if (link == Link.SIMULATED) return
        job?.cancel(); if (link == Link.CONNECTED) lost(); link = Link.NONE; renewing = false; next = null
        if (error != null) message = if (clock?.locked == true) error + " " + t("The slate runs on by itself.") else error
    }
    override fun onLog(direction: String, text: String) { if (!text.startsWith("83")) note("$direction $text") }

    override fun onFrame(frame: Frame, at: Double) {
        if (link != Link.CONNECTED && link != Link.CONNECTING) return
        if (frame.command == 0x94) (next ?: clock)?.pong(at)
        heard = heard.hear(frame, at)
        checkRate()
        val t = timecode(frame) ?: return
        if (t.f >= rate.nominal) { rateWrong = true; return }
        val i = rate.index(t.h, t.m, t.s, t.f)
        note("TC %.2f %s %d".format(Locale.ROOT, at, rate.text(i), i))
        sample(at, i)
    }

    // --- Slate ---

    fun clap() {
        val now = BleLink.clock()
        if (now - clapAt < 800) return // a bounce must not start it again
        clapAt = now
        if (frozen != null) { frozen = null; return }
        val c = clock?.takeIf { it.locked } ?: return
        // The sound comes a little after the press. The frozen timecode and the flash belong to the sound.
        val delay = speaker.delayMs
        c.index(now)
        val clap = Clap(c.rate.text(Math.floor(c.exact(now + delay) / c.rate.ms).toLong()), fields["Scene"].orEmpty(), fields["Take"].orEmpty(), errorText(now), java.time.LocalDate.now().toString())
        frozen = clap
        soundAt = now + delay
        speaker.play(tone)
        claps.add(0, clap); if (claps.size > 200) claps.removeAt(claps.lastIndex)
        prefs.edit().putString("claps", claps.joinToString("\n", transform = Clap::line)).apply()
        note("CLAP %.2f %s".format(Locale.ROOT, now, clap))
    }

    fun close() { open = false; frozen = null; leaving = null }
    /** The slate has no button for leaving it. The phone's own back must be used twice, so that one slip does nothing. */
    fun back(now: Double = BleLink.clock()) { if (leaving?.let { now - it < LEAVE_MS } == true) close() else leaving = now }
    /** When back was last used on the slate. */
    var leaving by mutableStateOf<Double?>(null); private set

    fun errorText(now: Double) = clock?.let { c -> c.error(now)?.let { errorFigure(it.total, c.rate) } } ?: "–"

    private fun note(line: String) { if (log.size > 30_000) log.removeFirst(); log += "%.2f %s".format(Locale.ROOT, BleLink.clock(), line) }

    /** Raw arrival times and timecodes, for judging the real accuracy afterwards. */
    fun shareLog(): Intent {
        val app = getApplication<Application>()
        val file = File(app.cacheDir, "logs").apply { mkdirs() }.resolve("samtaka-log.txt")
        file.writeText("rate=${rate.label} known=$rateKnown calibration=$calibration ${android.os.Build.MODEL}\n" + log.joinToString("\n"))
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .apply { clipData = ClipData.newRawUri(null, uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), t("Share log"))
    }

    override fun onCleared() { ble.stopScan(); ble.disconnect() }
}
