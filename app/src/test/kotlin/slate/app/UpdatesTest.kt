package slate.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatesTest {
    private val prefs = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("u", Context.MODE_PRIVATE)
    private var answer: String? = null
    private var asked = 0
    private var day = 100 * Updates.DAY_MS
    private fun json(code: Int, url: String = "https://example.app/app/A.apk") = """{"versionCode":$code,"version":"1.$code","url":"$url","news":{"en":"News","sv":"Nytt"}}"""
    private fun new(own: Int = 5) = Updates(prefs, own, "Test", "example.app", { asked++; assertEquals("https://example.app/app/version.json", it); answer }, { day }, { it() }, { it() })

    @Test fun tellsAboutANewerVersionAndRemembersIt() {
        val u = new(); answer = json(6); u.ask(); assertEquals("1.6", u.found?.version); assertEquals(Updates.State.IDLE, u.state)
        assertEquals("remembered", "1.6", new().found?.version); assertNull("forgotten once it is installed", new(6).found)
        answer = json(5); u.ask(); assertNull("withdrawn", u.found); assertEquals(Updates.State.NEWEST, u.state)
    }

    @Test fun sendsNothingBeforeTheAnswer() {
        val u = new(); answer = json(6); u.daily(); assertFalse(u.answered || u.automatic); assertEquals(0, asked)
        u.chooseAutomatic(false); u.daily(); assertTrue(u.answered); new().let { it.daily(); assertTrue("the answer is remembered", it.answered) }; assertEquals(0, asked)
        u.chooseAutomatic(true); u.daily(); assertEquals(1, asked); assertEquals("1.6", u.found?.version)
    }

    @Test fun byItselfOnceADayAndSilently() {
        val u = new(); u.chooseAutomatic(true); u.daily(); assertEquals(1, asked); assertEquals("silent without internet", Updates.State.IDLE, u.state)
        answer = json(5); u.daily(); assertEquals("tries again after a failure", 2, asked); u.daily(); new().daily(); assertEquals(2, asked)
        day += Updates.DAY_MS; u.daily(); assertEquals(3, asked); day -= 9 * Updates.DAY_MS; u.daily(); assertEquals("the phone's date was wrong", 4, asked)
        day += Updates.DAY_MS; u.chooseAutomatic(false); new().daily(); assertEquals(4, asked); u.ask(); assertEquals(5, asked)
    }

    @Test fun refusesWhatItShouldNotTrust() {
        val u = new()
        listOf(null, "", "<html>", "{}", json(6, "http://example.app/A.apk"), json(6, "https://example.app.evil.com/A.apk"), json(6, "https://other.com/A.apk"), json(-1)).forEach { answer = it; u.ask(); assertNull(it, u.found); assertEquals(it, Updates.State.FAILED, u.state) }
        assertEquals("Nytt", Release.of(json(6), "example.app", "sv")?.news); assertEquals("News", Release.of(json(6), "example.app", "fi")?.news)
    }

    @Test fun downloadSendsNothingAboutThePhone() {
        val request = StringBuilder()
        fun serve(reply: String): String? = ServerSocket(0).use { s ->
            val t = thread { s.accept().use { c -> val r = c.getInputStream().bufferedReader(); while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; request.appendLine(l) }; c.getOutputStream().write(reply.toByteArray()) } }
            Updates.download("http://127.0.0.1:${s.localPort}/v", "Test").also { t.join(3000) }
        }
        assertEquals("hej å", serve("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nhej å")); assertTrue(request.toString(), "User-Agent: Test\n" in request); assertFalse("Android" in request || "Cookie" in request)
        assertNull(serve("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\nno")); assertNull(serve("HTTP/1.1 302 Found\r\nLocation: https://other.com/\r\nConnection: close\r\n\r\n"))
        assertNull("too long", serve("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n" + "x".repeat(30_000)))
    }
}
