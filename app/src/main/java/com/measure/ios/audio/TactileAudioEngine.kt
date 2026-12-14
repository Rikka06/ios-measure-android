package com.measure.ios.audio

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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Synthesizes subtle, physical instrument-grade acoustic cues & precision haptics
 * without external audio files.
 */
class TactileAudioEngine(context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sampleRate = 44100

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vm?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun playAnchorDrop(segmentMeters: Float = 0f) {
        hapticTick(strong = true)
        // Map length (0.05m .. 3.0m) inversely to a warm marimba-like pitch (660Hz .. 330Hz)
        val clamped = segmentMeters.coerceIn(0.05f, 3.0f)
        val freq = if (segmentMeters <= 0.001f) 587.33 else 680.0 - (clamped / 3.0) * 340.0
        playTone(freqHz = freq, durationMs = 55, gain = 0.22f, decay = 48.0)
    }

    fun playSnapDetent(isRightAngle: Boolean = false) {
        hapticTick(strong = false)
        val freq = if (isRightAngle) 1046.5 else 880.0
        playTone(freqHz = freq, durationMs = 24, gain = 0.14f, decay = 95.0)
    }

    fun playLoopClosed(isSpecialProportion: Boolean) {
        hapticDoubleLock()
        scope.launch {
            playToneSync(freqHz = 523.25, durationMs = 80, gain = 0.20f, decay = 28.0)
            if (isSpecialProportion) {
                playToneSync(freqHz = 783.99, durationMs = 130, gain = 0.18f, decay = 18.0)
            }
        }
    }

    fun playLevelLock() {
        hapticDoubleLock()
        playTone(freqHz = 659.25, durationMs = 95, gain = 0.18f, decay = 24.0)
    }

    fun playShutter() {
        hapticTick(strong = true)
        playTone(freqHz = 1320.0, durationMs = 18, gain = 0.20f, decay = 130.0)
    }

    fun playUndo() {
        hapticTick(strong = false)
        playTone(freqHz = 392.0, durationMs = 38, gain = 0.14f, decay = 65.0)
    }

    private fun hapticTick(strong: Boolean) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val effect = if (strong) {
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            } else {
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            }
            v.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(if (strong) 18L else 8L)
        }
    }

    private fun hapticDoubleLock() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val timings = longArrayOf(0, 14, 45, 22)
        val amplitudes = intArrayOf(0, 140, 0, 220)
        v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    private fun playTone(freqHz: Double, durationMs: Int, gain: Float, decay: Double) {
        scope.launch {
            playToneSync(freqHz, durationMs, gain, decay)
        }
    }

    private fun playToneSync(freqHz: Double, durationMs: Int, gain: Float, decay: Double) {
        val numSamples = (sampleRate * durationMs) / 1000
        if (numSamples <= 0) return
        val buffer = ShortArray(numSamples)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            val env = exp(-t * decay)
            val wave = sin(2.0 * PI * freqHz * t) * 0.8 + sin(4.0 * PI * freqHz * t) * 0.2
            buffer[i] = (wave * env * gain * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(buffer.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        runCatching {
            track.write(buffer, 0, buffer.size)
            track.play()
            Thread.sleep(durationMs.toLong() + 15L)
            track.stop()
        }
        track.release()
    }
}
