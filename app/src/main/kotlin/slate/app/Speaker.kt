package slate.app

import android.content.Context
import android.media.*
import android.os.*
import slate.core.Tone

/** Plays the slate's sound from the built-in speaker, with the phone's volume at its top, and then restores the volume. [Tone.percent] makes it weaker. */
class Speaker(private val context: Context, private val note: (String) -> Unit = {}) {
    private val prefs = context.getSharedPreferences("slate", Context.MODE_PRIVATE)
    /** From the press until the sound leaves the speaker. Measured on this phone at every clap; the first one uses a common value. */
    var delayMs = prefs.getFloat("soundDelay", 60f).toDouble(); private set
    private val main = Handler(Looper.getMainLooper())
    private var playing: AudioTrack? = null
    private var before = 0

    fun play(tone: Tone) {
        if (playing != null) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val pressed = System.nanoTime()
        val samples = tone.samples(RATE).copyOf(RATE * 350 / 1000) // silence after it, so there is time to measure
        before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0) } // refused in Do Not Disturb
        runCatching {
            playing = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build().apply {
                    write(samples, 0, samples.size)
                    preferredDevice = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    play()
                }
        }
        main.postDelayed({ measure(pressed) }, 220)
        main.postDelayed({
            playing?.release(); playing = null
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) }
        }, 450)
    }

    /** Android tells when a sample left the speaker, and so when the first one did. */
    private fun measure(pressed: Long) {
        val ts = AudioTimestamp()
        if (playing?.getTimestamp(ts) != true || ts.framePosition <= 0) return
        val ms = (ts.nanoTime - pressed) / 1e6 - ts.framePosition * 1000.0 / RATE
        note("clap sound after %.1f ms".format(java.util.Locale.ROOT, ms))
        if (ms !in 1.0..400.0) return
        delayMs = ms
        prefs.edit().putFloat("soundDelay", ms.toFloat()).apply()
    }

    private companion object { const val RATE = 48_000 }
}
