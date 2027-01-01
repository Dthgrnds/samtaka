package slate.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.*
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.Settings
import slate.core.Reading

/**
 * Reads the phone's temperature every ten minutes or so, also while it sleeps, so that a drift can be compared with it. Only in die hard mode,
 * and for a day after the last contact with a recorder. Android tells every app the battery's temperature, so no permission is needed.
 * Nothing leaves the phone. The same in Liuku and Samtaka.
 */
class Heat(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("heat", Context.MODE_PRIVATE)
    private fun now() = SystemClock.elapsedRealtimeNanos() / 1e6
    private fun boot() = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)

    fun celsius(): Double? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it != 0 }?.let { it / 10.0 }

    /** Oldest first. The steady clock starts again with the phone, so readings from before that are worth nothing. */
    fun readings(): List<Reading> = if (prefs.getInt("boot", -1) != boot()) emptyList() else
        prefs.getString("readings", "").orEmpty().split(';').mapNotNull { r -> runCatching { r.split(',').let { Reading(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) } }.getOrNull() }

    private fun read() {
        val c = celsius() ?: return; val t = now()
        val all = readings().filter { t - it.at < KEEP_MS } + Reading(t, c, SystemClock.uptimeMillis().toDouble())
        prefs.edit().putInt("boot", boot()).putString("readings", all.joinToString(";") { "${it.at},${it.celsius},${it.up}" }).apply()
    }

    private fun alarm() = PendingIntent.getBroadcast(app, 7, Intent(app, HeatAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun again() = app.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY_MS, alarm())

    /** Call while there is contact, and when the app is opened. */
    fun keep(contact: Boolean) {
        if (contact) prefs.edit().putString("contact", now().toString()).apply()
        if (now() - (readings().lastOrNull()?.at ?: -1e12) >= EVERY_MS) { read(); again() }
    }
    /** From the alarm. */
    fun wake() {
        val contact = prefs.getString("contact", null)?.toDoubleOrNull() ?: return
        if (now() - contact !in 0.0..FOLLOW_MS) return
        read(); again()
    }
    fun stop() { app.getSystemService(AlarmManager::class.java).cancel(alarm()); prefs.edit().clear().apply() }

    companion object { const val EVERY_MS = 600_000L; const val FOLLOW_MS = 86_400_000.0; const val KEEP_MS = 2 * 86_400_000.0 }
}

class HeatAlarm : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Heat(c).wake() }
