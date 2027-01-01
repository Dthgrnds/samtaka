package slate.app

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowSystemClock
import slate.core.*
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-port-420dpi")
class ScreenTest {
    @get:Rule val rule = createComposeRule()
    private val s by lazy { Slate(ApplicationProvider.getApplicationContext<Application>()) }

    /** Real recorder messages, without a radio. */
    private fun feed(ms: Int, rate: Rate = Rate.F25) {
        s.onFrame(Frame.of(0x94, 1, rate.ordinal), BleLink.clock())
        repeat(ms / 70) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(70))
            val now = BleLink.clock()
            val t = rate.text((now / rate.ms).toLong() + rate.index(10, 0, 0, 0)).split(':', ';').map { it.toInt() }
            s.onAsked(now - 20); s.onFrame(Frame.of(0x94, 1, rate.ordinal), now)
            s.onFrame(Frame.of(0x87, t[3], t[2], t[1], t[0]), now)
        }
    }
    private fun connect(address: String = "A") { s.begin(address, "F8n Pro"); s.onHandshakeSent(); listOf("Production" to "Nordljus", "Scene" to "12A", "Take" to "3", "Roll" to "A007", "Director" to "E. Lind", "Camera" to "A").forEach { (k, v) -> s.setField(k, v) } }
    private fun show() { rule.mainClock.autoAdvance = false; rule.setContent { SlateApp(s, {}, {}) }; frames() }
    private fun frames() { Snapshot.sendApplyNotifications(); repeat(5) { rule.mainClock.advanceTimeByFrame() } }
    private fun shot(n: String) { frames(); rule.onRoot().captureRoboImage("build/screens/$n.png") }
    private fun clap() { ShadowSystemClock.advanceBy(Duration.ofSeconds(1)); rule.onNodeWithContentDescription("Clap").performTouchInput { down(center); up() }; Snapshot.sendApplyNotifications() }

    /** Every text in the code has its Swedish, with as many values in it. */
    @Test fun everyTextIsTranslated() {
        val used = java.io.File("src/main/kotlin/slate/app").listFiles()!!.filter { it.name != "Words.kt" }
            .flatMap { f -> Regex("""\bt\((?:if \([^"]*\) )?"([^"]*)"(?: else "([^"]*)")?""").findAll(f.readText()).flatMap { it.groupValues.drop(1) }.filter(String::isNotEmpty) } + FIELDS + DriftReport.NOTE
        org.junit.Assert.assertTrue("found ${used.size}", used.size > 110)
        org.junit.Assert.assertEquals(emptyList<String>(), used.filter { it !in SWEDISH })
        SWEDISH.forEach { (en, sv) -> org.junit.Assert.assertEquals(en, en.split("%s").size, sv.split("%s").size) }
    }
    /** English also on a Swedish phone, until Swedish is chosen. */
    @Test @Config(qualifiers = "sv-w360dp-h3600dp-port-420dpi") fun chooseSwedish() {
        connect(); feed(5000); show(); rule.onNodeWithText("In sync with the recorder").assertExists()
        rule.onNodeWithText("Svenska").performClick(); frames()
        rule.onNodeWithText("I synk med inspelaren").assertExists(); rule.onNodeWithText("Öppna klappan").assertExists(); shot("home-swedish")
        org.junit.Assert.assertEquals("sv", ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("slate", 0).getString("language", null))
        s.open = true; frames(); rule.onNodeWithText("Tagning").assertExists(); rule.onNodeWithContentDescription("Klappa").assertExists()
        s.open = false; frames(); rule.onNodeWithText("English").performClick(); frames(); rule.onNodeWithText("Open the slate").assertExists()
    }

    @Test fun home() { show(); shot("home-empty"); connect(); feed(5000); shot("home") }

    private fun slate(name: String) {
        connect(); feed(5000); s.open = true; show(); shot(name)
        rule.onNodeWithText("±", substring = true).assertIsDisplayed(); rule.onNodeWithText("In sync with the recorder").assertIsDisplayed()
    }
    @Test fun portrait() = slate("slate-portrait")
    @Test @Config(qualifiers = "w780dp-h360dp-land-420dpi") fun landscape() = slate("slate-landscape")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tablet() = slate("slate-tablet")

    @Test fun clapFreezesAndRunsAgain() {
        connect(); feed(5000); s.open = true; show()
        clap(); ShadowSystemClock.advanceBy(Duration.ofMillis(60)); assertTrue("the flash comes with the sound", s.shown(BleLink.clock()).flash); shot("clap-flash"); val at = s.frozen!!.timecode
        assertEquals(1, s.claps.size)
        rule.onNodeWithContentDescription("Clap").performTouchInput { down(center); up() }
        assertNotNull("a bounce does not start it", s.frozen)
        feed(700); shot("clap-frozen"); rule.onNodeWithText(at).assertIsDisplayed()
        clap(); assertNull(s.frozen)
        assertEquals("claps are remembered", at, Slate(ApplicationProvider.getApplicationContext<Application>()).claps[0].timecode)
    }

    @Test fun soundIsChosenAndLockedWhileRecording() {
        connect(); feed(5000); show(); assertEquals(Tone(), s.tone); s.chooseTone(Tone(ClapSound.CLAPPER)); frames(); rule.onNodeWithText("Classic clapper").assertIsSelected(); shot("sounds")
        rule.onNodeWithText("2–4 kHz, rising").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); assertEquals(ClapSound.SWEEP, s.tone.sound)
        listOf("160 ms", "25 %").forEach { rule.onNodeWithText(it).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }; val all = Tone(ClapSound.SWEEP, 160, 25); assertEquals(all, s.tone)
        assertEquals("remembered", all, Slate(ApplicationProvider.getApplicationContext<Application>()).tone)
        repeat(4) { s.onFrame(Frame.of(0x92, 1), BleLink.clock()); s.onFrame(Frame.of(0x86, 0, 0, it, 0, 0, 0), BleLink.clock()) }; assertTrue(s.heard.recording(BleLink.clock()))
        frames(); rule.onNodeWithText("1 kHz").assertIsNotEnabled(); s.chooseTone(Tone()); assertEquals(all, s.tone)
    }

    @Test @Config(qualifiers = "w360dp-h3600dp-port-420dpi") fun updates() {
        var answer: String? = null
        s.updates = Updates(ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("u", 0), 1, "Samtaka", "samtaka.app", { answer }, { 9 * Updates.DAY_MS }, { it() }, { it() })
        show(); rule.onNodeWithText("Check for updates?").assertIsDisplayed(); shot("update-question"); rule.onNodeWithText("No").performClick(); frames(); rule.onNodeWithText("Check for updates?").assertDoesNotExist()
        rule.onNodeWithText("Check for updates").performClick(); frames(); rule.onNodeWithText("Could not check", substring = true).assertIsDisplayed()
        answer = """{"versionCode":2,"version":"9.9.0","url":"https://samtaka.app/app/x.apk","news":{"en":"Something useful."}}"""
        rule.onNodeWithText("Check for updates").performClick(); frames(); rule.onNodeWithText("Version 9.9.0 is available").assertIsDisplayed(); shot("update")
    }

    @Test fun whiteSlate() {
        connect(); feed(5000); s.chooseDark(false); s.open = true; show(); shot("slate-white"); clap(); ShadowSystemClock.advanceBy(Duration.ofMillis(60)); shot("slate-white-flash")
        assertFalse("remembered", Slate(ApplicationProvider.getApplicationContext<Application>()).dark)
    }

    @Test fun clapsFromTheFirstVersionAreKept() {
        assertEquals(Clap("10:00:00:00", "12A", "3", "±8 ms"), Clap.of("10:00:00:00\t12A\t3\t±8 ms")); assertNull(Clap.of(""))
        val c = Clap("10:00:00:00", "1\t2", "", "±8 ms", "2026-12-31"); assertEquals(c.copy(scene = "1 2"), Clap.of(c.line()))
    }

    /** The recorder's clock is [ppm] faster than the phone's from here. Frames are sent as they change, so the measurement is exact. */
    private fun feedDrifting(ms: Int, ppm: Double) {
        s.onFrame(Frame.of(0x94, 1, Rate.F25.ordinal), BleLink.clock()); val end = BleLink.clock() + ms
        while (BleLink.clock() < end) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(10)); val now = BleLink.clock(); val r = now * (1 + ppm * 1e-6)
            val i = (r / 40).toLong(); if (i == ((now - 10) * (1 + ppm * 1e-6) / 40).toLong()) continue
            if (i % 25 == 0L) { s.onAsked(now - 20); s.onFrame(Frame.of(0x94, 1, Rate.F25.ordinal), now) }
            val t = Rate.F25.text(i + Rate.F25.index(10, 0, 0, 0)).split(':').map { it.toInt() }; s.onFrame(Frame.of(0x87, t[3], t[2], t[1], t[0]), now)
        }
    }

    @Test @Config(qualifiers = "w360dp-h1300dp-port-420dpi") fun driftIsReportedWhenTheRecorderIsBack() {
        connect(); feedDrifting(15_000, 10.0); s.onClosed("Connection lost."); assertTrue(s.alone); assertNotNull(s.away)
        show(); rule.onNodeWithText("Running by itself. Connect", substring = true).assertExists(); shot("home-alone")
        ShadowSystemClock.advanceBy(Duration.ofHours(2)); val claimed = s.shown(BleLink.clock()).error!!.total
        connect(); assertNotNull("runs on while connecting", s.clock); feedDrifting(2000, 10.0); assertTrue(s.measuring); assertTrue(s.drifts.isEmpty()); feedDrifting(16_000, 10.0)
        val r = s.drifts.single(); assertEquals(-10.0, r.drift.ppm, 3.0); assertEquals(-72.0, r.drift.driftMs, 15.0); assertEquals(claimed, r.estimateMs, 2.0); assertFalse(s.measuring)
        assertEquals("2 h 0 min", duration(r.drift.awayMs)); assertEquals(r, DriftReport.of(r.line())); assertTrue(r.text(), "ran behind by" in r.text() && "was enough" in r.text())
        assertEquals("remembered", r, Slate(ApplicationProvider.getApplicationContext<Application>()).drifts.single())
        frames(); rule.onNodeWithText("Drift rate").assertIsDisplayed(); rule.onNodeWithText("Share drift report").assertIsDisplayed(); shot("drift"); println(r.text())
    }

    private val MINE = "F8:00:12:34:56:78"
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun warmth(c: Double) { @Suppress("DEPRECATION") app.sendStickyBroadcast(android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED).putExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, (c * 10).toInt())) }
    /** Two hours away at [c] degrees. The alarm reads the phone, as when the app is closed. */
    private fun absence(c: Double) {
        s.onClosed("Connection lost."); warmth(c)
        repeat(12) { ShadowSystemClock.advanceBy(Duration.ofMinutes(10)); Heat(app).wake() }; s.warm()
    }

    @Test @Config(qualifiers = "w360dp-h3000dp-port-420dpi") fun dieHardMode() {
        warmth(22.0); s.chooseDieHard(true); connect(MINE); feedDrifting(15_000, 10.0); s.warm(); absence(21.0); connect(MINE); feedDrifting(18_000, 10.0)
        val c = s.drifts.single().conditions!!; assertEquals(21.0, c.celsius, .2); assertTrue(c.known); assertEquals(0.0, c.correctedMs, 0.0); assertEquals(1, s.curve.points.size)
        s.chooseCorrecting(true); s.warm(); absence(23.0); assertEquals("one measurement corrects nothing", 0.0, s.clock!!.correctedMs(BleLink.clock()), 0.0); connect(MINE); feedDrifting(18_000, 10.0)
        assertEquals(2, s.curve.points.size); s.warm(); absence(22.0)
        val now = BleLink.clock(); assertEquals("the phone is 10 ppm slow", -72.0, s.clock!!.correctedMs(now), 15.0); val claimed = s.clock!!.error(now)!!.drift; assertTrue("$claimed", claimed < 72)
        connect(MINE); feedDrifting(18_000, 10.0); val r = s.drifts.first(); assertEquals("measured as before", -10.0, r.drift.ppm, 3.0); assertEquals(-72.0, r.conditions!!.correctedMs, 15.0); assertTrue(r.text(), "was enough" in r.text() && "Corrected by the app" in r.text())
        assertFalse("the recorder's address is never shared", r.conditions!!.recorder in r.text()); assertEquals(r, DriftReport.of(r.line()))
        show(); rule.onNodeWithText("Correct the slate while it runs by itself").assertExists(); shot("die-hard")
        s.leaveOut(r); assertEquals(2, s.curve.points.size); frames(); rule.onNodeWithText("left out", substring = true).assertExists(); assertEquals("remembered", s.drifts.toList(), Slate(app).drifts.toList())
        s.release(); s.onClosed(null); s.begin("B", "Another"); s.warm(); assertEquals("another recorder has its own curve", 0, s.curve.points.size)
        s.chooseDieHard(false); assertTrue(Heat(app).readings().isEmpty()); Heat(app).wake(); assertTrue("the alarm stops", Heat(app).readings().isEmpty())
    }

    @Test @Config(qualifiers = "w360dp-h3000dp-port-420dpi") fun dieHardChart() {
        warmth(24.0); s.chooseDieHard(true); connect(); feed(3000); s.warm(); val key = Integer.toHexString("A".hashCode())
        listOf(8.2 to 8.4, 22.5 to 19.2, 34.1 to 15.8).forEachIndexed { i, (c, p) -> s.drifts.add(0, DriftReport("2027-01-0${i + 2} 15:01", "F8n Pro", false, Drift(Rate.F25, 7_200_000.0, p * 7.2, 9.0), 230.0, Conditions(c, 1.0, c - 2, c + 1, 10.0, .8, 0.0, key))) }
        show(); shot("die-hard-chart"); s.chooseLanguage("sv"); frames(); shot("die-hard-swedish")
    }

    @Test fun driftSurvivesThatTheAppIsClosed() {
        connect(); feedDrifting(15_000, 0.0); s.release(); s.onClosed(null); val then = s.shown(BleLink.clock() + 60_000).timecode
        val again = Slate(ApplicationProvider.getApplicationContext<Application>()); assertTrue(again.alone); assertEquals(then, again.shown(BleLink.clock() + 60_000).timecode)
    }

    @Test fun anotherRecorderGivesNoReport() {
        connect(); feedDrifting(15_000, 0.0); s.onClosed("Connection lost."); ShadowSystemClock.advanceBy(Duration.ofHours(1))
        connect("B"); assertNull(s.away); feedDrifting(15_000, 0.0); assertTrue(s.drifts.isEmpty()); assertTrue(s.clock!!.settled(BleLink.clock()))
    }

    @Test fun rateShowsWhereItComesFrom() {
        fun badge(t: String) { frames(); rule.onNodeWithContentDescription(t).assertIsDisplayed() }
        show(); badge("25 frames per second, assumed, not known")
        connect(); feed(5000); badge("25 frames per second, from the recorder")
        s.chooseRate(Rate.F24); badge("24 frames per second, set by you"); feed(4000); assertEquals("The recorder is set to 25", s.shown(BleLink.clock()).let { if (s.rateWrong) "The recorder is set to 25" else it.state }); shot("home-manual")
        s.chooseRate(null); feed(5000); s.onClosed("Connection lost."); badge("25 frames per second, from the recorder, which is not connected now")
        assertEquals("±13 ms · 0.32 frame", errorFigure(12.5, Rate.F25)); assertEquals("±41 ms · 1.01 frames", errorFigure(40.3, Rate.F25))
    }

    @Test fun zebraAndTimecodeDoNothing() {
        connect(); feed(5000); s.open = true; show()
        rule.onRoot().performTouchInput { listOf(.02f to .5f, .98f to .5f, .02f to .9f, .5f to .5f, .5f to .2f).forEach { (x, y) -> down(percentOffset(x, y)); up() } }
        assertNull(s.frozen); assertTrue(s.open)
    }

    @Test fun leavingTheSlateTakesTwoBacksOrAHold() {
        connect(); feed(5000); s.open = true; show(); shot("slate-opened"); rule.onNodeWithText("BACK").assertDoesNotExist()
        rule.onNodeWithText("To leave: go back twice", substring = true).assertIsDisplayed()
        rule.mainClock.advanceTimeBy(4500); frames(); rule.onNodeWithText("To leave", substring = true).assertDoesNotExist()
        s.back(); frames(); assertTrue(s.open); rule.onNodeWithText("Go back once more", substring = true).assertIsDisplayed(); shot("slate-leaving")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5)); s.back(); assertTrue("too late counts as the first", s.open)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1)); s.back(); assertFalse(s.open); assertNull(s.leaving)
        s.open = true; frames(); val name = rule.onNodeWithContentDescription("Leave the slate")
        name.performTouchInput { down(center) }; rule.mainClock.advanceTimeBy(700); name.performTouchInput { up() }; frames(); assertTrue("a short touch does nothing", s.open)
        name.performTouchInput { down(center) }; rule.mainClock.advanceTimeBy(1200); frames(); assertFalse(s.open)
    }

    @Test fun lostContactRunsOnAndSaysSo() {
        connect(); feed(5000); s.open = true; show()
        val before = s.shown(BleLink.clock()).error!!.total
        s.onClosed("Connection lost."); ShadowSystemClock.advanceBy(Duration.ofMinutes(20))
        val v = s.shown(BleLink.clock())
        assertEquals("Running by itself, 20 min", v.state); assertEquals(36.0, v.error!!.total - before, 1.0); assertTrue(v.timecode.startsWith("10:20:"))
        shot("free-running")
    }

    @Test fun wrongRateIsNoticed() { connect(); s.chooseRate(Rate.F24); s.onFrame(Frame.of(0x87, 27, 0, 0, 10), BleLink.clock()); assertTrue(s.rateWrong) }
    @Test fun unknownRateIsNeverGreen() { connect(); repeat(80) { ShadowSystemClock.advanceBy(Duration.ofMillis(70)); s.onFrame(Frame.of(0x87, (BleLink.clock() / 40 % 25).toInt(), (BleLink.clock() / 1000 % 60).toInt(), 0, 10), BleLink.clock()) }
        assertTrue(s.shown(BleLink.clock()).state.startsWith("Frame rate not known")) }
    @Test fun simulatorLocks() {
        s.simulate(); val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()); repeat(500) { main.idleFor(Duration.ofMillis(10)) }
        assertTrue(s.clock!!.settled(BleLink.clock())); assertEquals(Link.SIMULATED, s.link); s.release()
    }
}
