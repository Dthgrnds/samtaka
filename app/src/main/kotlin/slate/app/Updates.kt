package slate.app

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** A version that can be downloaded. */
data class Release(val code: Int, val version: String, val url: String, val news: String) {
    companion object {
        /** Reads the version file. Only a download over https from [host] is accepted. */
        fun of(json: String, host: String, language: String = "en"): Release? = runCatching {
            val o = JSONObject(json); val news = o.optJSONObject("news")
            Release(o.getInt("versionCode"), o.getString("version").take(20), o.getString("url"), news?.optString(language).orEmpty().ifEmpty { news?.optString("en").orEmpty() }.take(300))
        }.getOrNull()?.takeIf { it.url.startsWith("https://$host/") && it.code > 0 && it.version.isNotEmpty() }
    }
}

/**
 * Looks for a newer version of the app: when the user asks, or at most once a day if they have said yes to that. Before
 * the answer nothing is sent. It only tells; the browser downloads, and Android asks before it installs. Shared with the other app (Liuku, Samtaka): change both.
 */
class Updates(private val prefs: SharedPreferences, private val own: Int, app: String, private val host: String,
    private val fetch: (String) -> String? = { download(it, app) },
    private val today: () -> Long = System::currentTimeMillis,
    private val work: (() -> Unit) -> Unit = { thread(isDaemon = true, block = it) },
    private val show: (() -> Unit) -> Unit = { Handler(Looper.getMainLooper()).post(it) }) {
    enum class State { IDLE, CHECKING, NEWEST, FAILED }
    var state by mutableStateOf(State.IDLE); private set
    /** Remembered, so that it is still told when there is no internet. */
    var found by mutableStateOf(newer(prefs.getString("update", null))); private set
    var automatic by mutableStateOf(prefs.getBoolean("updateAuto", false)); private set
    /** False until the user has said yes or no to the daily check. */
    var answered by mutableStateOf(prefs.contains("updateAuto")); private set
    private var busy = false

    fun chooseAutomatic(on: Boolean) { automatic = on; answered = true; prefs.edit().putBoolean("updateAuto", on).apply() }
    private fun newer(json: String?) = json?.let { Release.of(it, host, prefs.getString("language", null) ?: "en") }?.takeIf { it.code > own }
    /** After a change of language: the news comes in both. */
    fun reread() { found = newer(prefs.getString("update", null)) }

    /** Nothing is said if this fails. */
    fun daily() { if (automatic && today() - prefs.getLong("updateAt", 0) !in 0 until DAY_MS) start(false) }
    fun ask() = start(true)

    private fun start(asked: Boolean) {
        if (asked) state = State.CHECKING
        if (busy) return
        busy = true
        work { val text = runCatching { fetch("https://$host/app/version.json") }.getOrNull(); show { finish(text) } }
    }

    private fun finish(text: String?) {
        busy = false
        val ok = text != null && Release.of(text, host) != null
        if (ok) { found = newer(text); prefs.edit().putString("update", text).putLong("updateAt", today()).apply() }
        if (state == State.CHECKING) state = if (!ok) State.FAILED else if (found == null) State.NEWEST else State.IDLE
    }

    companion object {
        const val DAY_MS = 86_400_000L
        private const val LIMIT = 20_000

        /** Android would otherwise send the phone's model as the name of the client. */
        fun download(address: String, client: String): String? {
            val c = URL(address).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false; c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", client)
                if (c.responseCode != 200) return null
                val bytes = c.inputStream.use { s -> val b = ByteArray(LIMIT + 1); var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) }
                return if (bytes.size > LIMIT) null else String(bytes, Charsets.UTF_8)
            } finally { c.disconnect() }
        }
    }
}
