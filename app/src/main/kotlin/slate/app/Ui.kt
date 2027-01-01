package slate.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import slate.core.*

private val Good = Color(0xFF39C463); private val Fair = Color(0xFFFFC02E); private val Bad = Color(0xFFFF4A3D)
private val digits = TextStyle(fontFeatureSettings = "tnum")

/** What the slate says at one moment. */
class Shown(val timecode: String, val error: TcClock.Error?, val state: String, val colour: Color, val recording: Boolean, val flash: Boolean)

fun Slate.shown(now: Double): Shown {
    val c = clock; val e = c?.error(now)
    val free = link == Link.NONE || (c?.lastSampleAt?.let { now - it > 2000 } ?: false)
    val state = when {
        e == null || c == null -> t("No timecode")
        !rateKnown -> t("Frame rate not known, %s assumed", rate.label)
        rateWrong -> t("Wrong frame rate")
        rateDiffers -> t("The recorder is set to %s", heard.rate?.label.orEmpty())
        free -> t("Running by itself, %s", (now - (c.lastSampleAt ?: now)).let { if (it < 3_600_000) "${(it / 60_000).toInt()} min" else duration(it) })
        !c.settled(now) -> t("Synchronising")
        else -> if (link == Link.SIMULATED) t("Simulated recorder") else t("In sync with the recorder")
    }
    val colour = when {
        e == null || c == null || !rateKnown || rateWrong || rateDiffers || e.total > c.rate.ms -> Bad
        e.total > c.rate.ms / 2 || !c.settled(now) -> Fair
        else -> Good
    }
    return Shown(frozen?.timecode ?: c?.takeIf { it.locked }?.let { it.rate.text(it.index(now)) } ?: "--:--:--:--", e, state, colour,
        !free && heard.recording(now), now - soundAt + 25 in 0.0..80.0) // the picture takes about 25 ms to reach the glass
}

@Composable
fun rememberShown(s: Slate, clock: () -> Double): State<Shown> = produceState(s.shown(clock()), s) { while (true) withFrameNanos { value = s.shown(clock()) } }

@Composable
fun SlateApp(s: Slate, onScan: () -> Unit, onShare: () -> Unit, onShareDrift: () -> Unit = {}, clock: () -> Double = BleLink::clock) {
    MaterialTheme(darkColorScheme(primary = Color.White, onPrimary = Color.Black, background = Color.Black, surface = Color.Black, onSurface = Color(0xFFF2F4F6), onSurfaceVariant = Color(0xFFA9B1BC), outline = Color(0xFF59616C))) {
        Surface(Modifier.fillMaxSize()) { if (s.open) SlateScreen(s, clock) else Home(s, onScan, onShare, onShareDrift, clock) }
    }
}

// --- The slate ---

@Composable
private fun SlateScreen(s: Slate, clock: () -> Double) {
    BackHandler { s.back() }
    // Shown for a moment when the slate opens, and when back has been used once.
    var said by remember { mutableStateOf(true) }
    LaunchedEffect(s.leaving) { said = true; kotlinx.coroutines.delay(LEAVE_MS.toLong()); said = false }
    val shown by rememberShown(s, clock)
    val dark = s.dark != shown.flash
    val bg = if (dark) Color.Black else Color.White
    val ink = if (dark) Color.White else Color.Black
    BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
        val wide = maxWidth > maxHeight
        if (wide) Column {
            Zebra(ink, Modifier.fillMaxWidth().height(34.dp))
            Row(Modifier.weight(1f)) {
                Column(Modifier.width(84.dp).fillMaxHeight(), Arrangement.Bottom) { LeaveLogo(s, ink, 17.sp, Modifier.padding(start = 5.dp)) }
                Content(s, shown, ink, Modifier.weight(1f).fillMaxHeight())
                ClapArea(s, ink, Modifier.width(150.dp).fillMaxHeight())
            }
            Zebra(ink, Modifier.fillMaxWidth().height(34.dp))
        } else Row {
            Zebra(ink, Modifier.width(30.dp).fillMaxHeight())
            Column(Modifier.weight(1f)) {
                Spacer(Modifier.height(48.dp)) // the camera's place on many phones
                Content(s, shown, ink, Modifier.weight(1f).fillMaxWidth())
                ClapArea(s, ink, Modifier.fillMaxWidth().height(172.dp))
                LeaveLogo(s, ink, 20.sp, Modifier.padding(start = 8.dp))
            }
            Zebra(ink, Modifier.width(30.dp).fillMaxHeight())
        }
        if (said) Text(if (s.leaving == null) t("To leave: go back twice, or hold the name samtaka") else t("Go back once more to leave the slate"),
            Modifier.align(Alignment.TopCenter).padding(top = if (wide) 38.dp else 44.dp, start = 40.dp, end = 40.dp).background(ink, RoundedCornerShape(8.dp)).padding(12.dp, 6.dp),
            bg, 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** Room for the fingers. Touching it does nothing. */
@Composable
private fun Zebra(ink: Color, modifier: Modifier) = Canvas(modifier.clipToBounds()) {
    val w = minOf(size.width, size.height) * 1.1f
    val lean = minOf(size.width, size.height)
    val along = maxOf(size.width, size.height)
    val wide = size.width > size.height
    var at = -lean
    while (at < along) {
        drawPath(Path().apply {
            if (wide) { moveTo(at, size.height); lineTo(at + lean, 0f); lineTo(at + lean + w, 0f); lineTo(at + w, size.height) }
            else { moveTo(0f, at + lean); lineTo(size.width, at); lineTo(size.width, at + w); lineTo(0f, at + lean + w) }
            close()
        }, ink)
        at += 2 * w
    }
}

/** Holding the name for a second leaves the slate, for phones where the back gesture is hard to reach. A tap does nothing. */
@Composable
private fun LeaveLogo(s: Slate, ink: Color, size: TextUnit, modifier: Modifier) = Box(Modifier.heightIn(min = 48.dp)
    .semantics { contentDescription = t("Leave the slate"); role = Role.Button; onClick { s.close(); true } }
    .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); if (withTimeoutOrNull(1000) { waitForUpOrCancellation(); true } == null) s.close() } }.then(modifier), Alignment.CenterStart) { Logo(ink, size) }

/** Reacts when the finger lands, not when it lifts. */
@Composable
private fun ClapArea(s: Slate, ink: Color, modifier: Modifier) = Box(modifier.padding(8.dp).border(2.dp, ink.copy(alpha = .6f), RoundedCornerShape(14.dp))
    .semantics { contentDescription = t("Clap"); role = Role.Button; onClick { s.clap(); true } }
    .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); s.clap() } }, Alignment.Center) {
    Text(if (s.frozen == null) t("CLAP") else t("RUN"), color = ink.copy(alpha = .7f), fontSize = 32.sp, fontWeight = FontWeight.Black)
}

@Composable
private fun Content(s: Slate, v: Shown, ink: Color, modifier: Modifier) = BoxWithConstraints(modifier) {
    // Larger text on a tablet; a phone keeps the ordinary size.
    val k = minOf(maxWidth / 520.dp, maxHeight / 300.dp).coerceIn(1f, 2.4f)
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.platform.LocalDensity.current.let { Density(it.density * k, it.fontScale) }) { Body(s, v, ink) }
}

@Composable
private fun Body(s: Slate, v: Shown, ink: Color) = Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), Arrangement.SpaceEvenly) {
    Fields(s, ink)
    BoxWithConstraints(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = t("Timecode") }) {
        val size = with(androidx.compose.ui.platform.LocalDensity.current) { (maxWidth / 5.75f).toSp() }
        Text(v.timecode, Modifier.fillMaxWidth(), ink, size, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false, textAlign = TextAlign.Center, style = digits, lineHeight = size)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        ErrorFigure(s.frozen?.error ?: v.error?.let { errorFigure(it.total, s.rate) } ?: "– ms", v.colour)
        Column(Modifier.weight(1f)) {
            Text(if (s.frozen != null) t("Frozen") else v.state, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Row(Modifier.padding(top = 3.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                RateBadge(s, ink)
                s.heard.take?.let { Text(it, color = ink.copy(alpha = .75f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (v.recording) Text("REC", Modifier.background(Color(0xFFD3231A), RoundedCornerShape(6.dp)).padding(8.dp, 3.dp), Color.White, 17.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun ErrorFigure(text: String, colour: Color) = Column(Modifier.background(colour, RoundedCornerShape(8.dp)).padding(10.dp, 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val parts = text.split(" · ")
    Text(parts[0], color = Color.Black, fontSize = 24.sp, lineHeight = 26.sp, fontWeight = FontWeight.Black, maxLines = 1, style = digits)
    parts.getOrNull(1)?.let { Text(it, color = Color.Black, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = digits) }
}

/** The name as on the web page, and the version. */
@Composable
private fun Logo(ink: Color, size: TextUnit) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    val high = with(androidx.compose.ui.platform.LocalDensity.current) { (size * .78f).toDp() }
    Image(androidx.compose.ui.res.painterResource(R.drawable.wordmark), "samtaka", Modifier.height(high), colorFilter = ColorFilter.tint(ink))
    Spacer(Modifier.height(2.dp))
    Text(BuildConfig.VERSION_NAME, color = ink.copy(alpha = .7f), fontSize = 11.sp, lineHeight = 12.sp, maxLines = 1)
}

private enum class RateFrom(val say: String) {
    RECORDER("from the recorder"), HELD("from the recorder, which is not connected now"), USER("set by you"), UNKNOWN("assumed, not known")
}

/** The frame rate inside a frame of film, and a sign for where it comes from: a chain for the recorder, a broken chain when it is away, a person when set by hand. */
@Composable
private fun RateBadge(s: Slate, ink: Color) {
    val from = when { s.manualRate != null -> RateFrom.USER; s.heard.rate == null -> RateFrom.UNKNOWN; s.link == Link.NONE || s.link == Link.CONNECTING -> RateFrom.HELD; else -> RateFrom.RECORDER }
    val wrong = s.rateWrong || s.rateDiffers || from == RateFrom.UNKNOWN
    Row(Modifier.clearAndSetSemantics { contentDescription = t("%s frames per second, %s", s.rate.label, t(from.say)) }, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Box(Modifier.height(30.dp).drawBehind {
            val line = 1.6.dp.toPx(); val hole = 3.dp.toPx(); val n = (size.width / (hole * 2.4f)).toInt(); val step = size.width / n
            drawRoundRect(ink, style = Stroke(line), cornerRadius = CornerRadius(3.dp.toPx()))
            for (i in 0 until n) for (y in listOf(hole * .9f, size.height - hole * 1.9f)) drawRect(ink, Offset(step * (i + .5f) - hole / 2, y), Size(hole, hole))
        }.padding(horizontal = 7.dp), Alignment.Center) { Text(s.rate.label, color = ink, fontSize = 13.sp, lineHeight = 14.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false, style = digits) }
        val c = if (wrong) Bad else ink
        if (from == RateFrom.UNKNOWN) Text("?", color = c, fontSize = 19.sp, fontWeight = FontWeight.Black)
        else Canvas(Modifier.size(20.dp)) {
            val u = size.width / 24; val pen = Stroke(2.2f * u, cap = StrokeCap.Round)
            if (from == RateFrom.USER) {
                drawCircle(c, 4.2f * u, Offset(12 * u, 7.5f * u), style = pen)
                drawArc(c, 180f, 180f, false, Offset(4 * u, 14.5f * u), Size(16 * u, 13 * u), style = pen)
            } else rotate(-45f) {
                val gap = if (from == RateFrom.HELD) 2.5f * u else 0f
                for (x in listOf(.5f * u - gap / 2, 11.5f * u + gap / 2)) drawRoundRect(c, Offset(x, 8 * u), Size(12 * u, 8 * u), CornerRadius(4 * u), pen)
                if (from == RateFrom.HELD) drawLine(c, Offset(12 * u, 1 * u), Offset(12 * u, 23 * u), 2.2f * u, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun Fields(s: Slate, ink: Color) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    @Composable fun RowScope.cell(name: String, size: TextUnit) = Column(Modifier.weight(1f)) {
        Text(t(name), color = ink.copy(alpha = .7f), fontSize = 13.sp, maxLines = 1)
        Text(s.fields[name].orEmpty().ifEmpty { "–" }, color = ink, fontSize = size, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Row { cell("Scene", 30.sp); cell("Take", 30.sp); cell("Roll", 30.sp) }
    Row { cell("Production", 16.sp); cell("Director", 16.sp); cell("Camera", 16.sp) }
}

// --- Connection and settings ---

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Home(s: Slate, onScan: () -> Unit, onShare: () -> Unit, onShareDrift: () -> Unit, clock: () -> Double) {
    val v by rememberShown(s, clock)
    @Composable fun title(text: String) = Text(text, Modifier.padding(top = 10.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.safeDrawingPadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth(), Alignment.TopEnd) { Logo(MaterialTheme.colorScheme.onSurface, 22.sp) }
        BoxWithConstraints { val size = with(androidx.compose.ui.platform.LocalDensity.current) { (maxWidth / 6f).toSp() }
            Text(v.timecode, fontSize = size, lineHeight = size, fontWeight = FontWeight.Black, maxLines = 1, style = digits) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ErrorFigure(v.error?.let { errorFigure(it.total, s.rate) } ?: "– ms", v.colour)
            RateBadge(s, MaterialTheme.colorScheme.onSurface)
            Text(v.state, Modifier.weight(1f), fontWeight = FontWeight.Bold)
        }
        Button({ s.open = true }, Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(12.dp)) { Text(t("Open the slate"), fontSize = 19.sp, fontWeight = FontWeight.Bold) }
        Text(t("To leave the slate, go back twice, or hold the name samtaka for a second."), color = dim, fontSize = 14.sp)
        s.message?.let { Text(it, Modifier.fillMaxWidth().background(Color(0xFF3A2A00), RoundedCornerShape(8.dp)).padding(12.dp), Color(0xFFFFDC8A)) }

        s.updates.found?.let { r ->
            val browser = androidx.compose.ui.platform.LocalUriHandler.current
            Column(Modifier.fillMaxWidth().border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)).padding(14.dp), Arrangement.spacedBy(6.dp)) {
                Text(t("Version %s is available", r.version), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                if (r.news.isNotEmpty()) Text(r.news)
                Button({ if (runCatching { browser.openUri(r.url) }.isFailure) s.message = t("No browser was found. The address is %s", r.url) }) { Text(t("Download")) }
                Text(t("The browser downloads it. Open the file, and Android asks before it installs. Your claps and reports stay."), color = dim, fontSize = 14.sp)
            }
        }

        if (!s.updates.answered) Column(Modifier.fillMaxWidth().border(1.dp, dim, RoundedCornerShape(12.dp)).padding(14.dp), Arrangement.spacedBy(6.dp)) {
            Text(t("Check for updates?"), fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(t("Once a day, when you open it, Samtaka can read on samtaka.app which version is newest. It sends only its own name. You can change this at the bottom."))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ s.updates.chooseAutomatic(true); s.updates.daily() }) { Text(t("Yes, once a day")) }
                OutlinedButton({ s.updates.chooseAutomatic(false) }) { Text(t("No")) }
            }
        }

        title(t("Recorder"))
        when (s.link) {
            Link.NONE -> {
                Text(t("On an F8n Pro: MENU, SYSTEM, Bluetooth, F8 Control, Yes. On an F6 with a BTA-1: MENU, SYSTEM, Bluetooth, F6 Control, Connect. Only one app can be connected at a time."), color = dim)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onScan, enabled = !s.scanning) { Text(if (s.scanning) t("Searching") else t("Find recorder")) }
                    OutlinedButton({ s.simulate() }) { Text(t("Simulated recorder")) }
                }
                s.found.forEach { f -> OutlinedButton({ s.connect(f) }, Modifier.fillMaxWidth().height(56.dp)) { Text(t("Connect to %s", f.name)) } }
            }
            Link.CONNECTING -> Row(verticalAlignment = Alignment.CenterVertically) { Text(t("Connecting"), Modifier.weight(1f)); TextButton({ s.release() }) { Text(t("Cancel")) } }
            else -> {
                Text((s.heard.take?.let { t("File %s. ", it) } ?: "") + t("Timecode source: %s.", when (s.heard.external) { true -> t("external"); false -> t("internal"); null -> t("not known") }), color = dim)
                OutlinedButton({ s.release() }) { Text(t("Disconnect and run by itself")) }
            }
        }

        title(t("Drift without the recorder"))
        when {
            s.measuring -> Text(t("Measuring the drift. It takes about 12 seconds."), fontWeight = FontWeight.Bold)
            s.away != null -> Text(t("Running by itself. Connect to the same recorder again, and the drift is measured. The longer the time, the more exact the result."), color = dim)
            s.drifts.isEmpty() -> Text(t("Disconnect, wait, and connect to the same recorder again. The app then tells how far the two clocks have drifted apart."), color = dim)
        }
        s.drifts.firstOrNull()?.let { r ->
            Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).padding(14.dp), Arrangement.spacedBy(5.dp)) {
                Text("${r.endedAt}, ${r.recorder}", color = dim, fontSize = 14.sp)
                Text(r.headline, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                r.rows().forEach { (n, v) -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(n, Modifier.weight(1f), color = dim); Text(v, Modifier.weight(1.15f), textAlign = TextAlign.End, style = digits) } }
                r.advice?.let { Text(it, color = dim, fontSize = 14.sp) }
                Text(t(DriftReport.NOTE), color = dim, fontSize = 14.sp)
            }
            OutlinedButton(onShareDrift) { Text(if (s.drifts.size == 1) t("Share drift report") else t("Share all %s drift reports", s.drifts.size)) }
        }

        title(t("Die hard mode"))
        DieHard(s, v.recording)

        title(t("Estimated error"))
        v.error?.let { e ->
            listOf(t("Radio delay, %s", if (e.radioMeasured) t("half the fastest round trip") else t("not measured, assumed")) to e.radio, t("Spread between messages") to e.spread,
                t("Drift since the last message") to e.drift, t("Correction in progress") to e.correcting).forEach { (n, ms) ->
                Row { Text(n, Modifier.weight(1f), color = dim); Text("%.1f ms".format(java.util.Locale.ROOT, ms), style = digits) }
            }
        }
        Text(t("Delays inside the recorder and in this screen are not included. To remove them, film the phone next to the recorder's display and correct the difference here."), color = dim, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton({ s.calibrate(s.calibration - 5) }) { Text("−5 ms") }
            Text("%+d ms".format(s.calibration), fontWeight = FontWeight.Bold, style = digits)
            OutlinedButton({ s.calibrate(s.calibration + 5) }) { Text("+5 ms") }
        }

        title(t("Sound of the clap"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ClapSound.TONE_1K to "1 kHz", ClapSound.TONE_3K to "3 kHz", ClapSound.SWEEP to t("2–4 kHz, rising"), ClapSound.CLAPPER to t("Classic clapper")).forEach { (k, t) -> FilterChip(s.tone.sound == k, { s.chooseTone(s.tone.copy(sound = k)) }, { Text(t) }, enabled = !v.recording) }
        }
        Text(t("Length"), color = dim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tone.LENGTHS.forEach { n -> FilterChip(s.tone.ms == n, { s.chooseTone(s.tone.copy(ms = n)) }, { Text("$n ms") }, enabled = !v.recording) } }
        Text(t("Volume"), color = dim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tone.VOLUMES.forEach { n -> FilterChip(s.tone.percent == n, { s.chooseTone(s.tone.copy(percent = n)) }, { Text("$n %") }, enabled = !v.recording) } }
        Text(t("If the camera does not hear 1 kHz well, try 3 kHz, which most phones play louder, or the rising sound. A longer sound is easier to hear. A tap plays it, so it is locked while the recorder is recording."), color = dim, fontSize = 14.sp)

        title(t("Frame rate"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(s.manualRate == null, { s.chooseRate(null) }, { Text(t("From recorder") + (s.heard.rate?.let { ": ${it.label}" } ?: "")) })
            Rate.entries.forEach { r -> FilterChip(s.manualRate == r, { s.chooseRate(r) }, { Text(r.label) }) }
        }

        title(t("Slate text"))
        FIELDS.forEach { f -> OutlinedTextField(s.fields[f].orEmpty(), { s.setField(f, it) }, Modifier.fillMaxWidth(), label = { Text(t(f)) }, singleLine = true) }

        title(t("Slate colours"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(true to t("Black slate"), false to t("White slate")).forEach { (k, t) -> FilterChip(s.dark == k, { s.chooseDark(k) }, { Text(t) }) } }

        title(t("Claps"))
        if (s.claps.isEmpty()) Text(t("None yet."), color = dim)
        s.claps.take(20).forEach { Text("${it.timecode}   ${it.error}   ${listOf(it.scene, it.take).filter(String::isNotEmpty).joinToString(" / ")}   ${it.day}", style = digits) }
        OutlinedButton(onShare) { Text(t("Share log")) }

        title(t("Language"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { LANGUAGES.forEach { (code, name) -> FilterChip(language == code, { s.chooseLanguage(code) }, { Text(name) }) } }

        title(t("Updates"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
            val u = s.updates
            OutlinedButton({ u.ask() }, enabled = u.state != Updates.State.CHECKING) { Text(t("Check for updates")) }
            FilterChip(u.automatic, { u.chooseAutomatic(!u.automatic) }, { Text(t("Check once a day")) })
        }
        Text(when (s.updates.state) {
            Updates.State.CHECKING -> t("Checking…")
            Updates.State.NEWEST -> t("You have the newest version.")
            Updates.State.FAILED -> t("Could not check. Is the phone on the internet?")
            else -> if (s.updates.found != null) t("A new version is shown at the top.") else t("Only reads which version is newest, from samtaka.app. Nothing about you or your recordings is sent.")
        }, color = dim, fontSize = 14.sp)
    }
}
