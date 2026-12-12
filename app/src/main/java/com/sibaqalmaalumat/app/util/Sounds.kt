package com.sibaqalmaalumat.app.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.sin

/**
 * Synthesized sounds (SPEC §6.1) — no audio files. ToneGenerator equivalent:
 * correct = 880 + 1318.5 Hz chime; wrong = 196 Hz saw-ish; win = four notes
 * (523/659/784/1046 Hz); click = 660 Hz. Music loop is off by default.
 */
class Sounds(private val context: Context) {

    private val scope = CoroutineScope(Dispatchers.Default)
    @Volatile var enabled: Boolean = true

    fun click() = tone(listOf(660.0 to 70))
    fun correct() = tone(listOf(880.0 to 120, 1318.5 to 160))
    fun wrong() = tone(listOf(196.0 to 220))
    fun win() = tone(listOf(523.0 to 140, 659.0 to 140, 784.0 to 140, 1046.0 to 260))
    fun advance() = tone(listOf(1046.0 to 60))

    private fun tone(notes: List<Pair<Double, Int>>) {
        if (!enabled) return
        scope.launch { playNotes(notes) }
    }

    private fun playNotes(notes: List<Pair<Double, Int>>) {
        try {
            val sampleRate = 22050
            val buffer = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            buffer.play()
            for ((freq, ms) in notes) {
                val count = sampleRate * ms / 1000
                val data = ShortArray(count)
                for (i in 0 until count) {
                    // Sine with a short fade-out to avoid clicks.
                    val envelope = 1.0 - (i.toDouble() / count).coerceIn(0.0, 1.0) * 0.7
                    data[i] = (sin(2 * Math.PI * freq * i / sampleRate) * 0.35 * envelope * Short.MAX_VALUE).toInt().toShort()
                }
                buffer.write(data, 0, data.size)
            }
            buffer.stop()
            buffer.release()
        } catch (_: Exception) {
            // Sound is a nice-to-have; never crash the race for it.
        }
    }
}

/** Haptics (SPEC §6.1): light on correct, a little stronger on win. */
class Haptics(private val context: Context) {

    @Volatile var enabled: Boolean = true

    private fun vibrator(): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (_: Exception) {
        null
    }

    fun correct() = buzz(40)
    fun win() = buzz(120)
    fun wrong() = buzz(80)

    private fun buzz(ms: Long) {
        if (!enabled) return
        try {
            val v = vibrator() ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(ms)
            }
        } catch (_: Exception) {
        }
    }
}
