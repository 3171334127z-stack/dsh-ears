package com.dsh.ears.audio

import kotlin.math.abs
import kotlin.math.sqrt

data class AudioLevelSnapshot(
    val rms: Float = 0f,
    val peak: Float = 0f,
    val isAllZero: Boolean = true,
    val continuousZeroDurationMs: Long = 0L,
    val showSilenceWarning: Boolean = false,
)

/**
 * Computes real-time RMS/peak levels and detects continuous all-zero PCM streams
 * exceeding [warningThresholdMs] (default 5,000 ms) so the UI can surface a gentle notice
 * when no audio is playing or the foreground app blocks playback capture.
 */
class SilenceDetector(
    private val warningThresholdMs: Long = 5_000L,
    private val zeroEpsilon: Float = 1e-6f,
) {
    private var continuousZeroMs: Long = 0L

    fun analyze(samples: FloatArray, sampleRate: Int): AudioLevelSnapshot {
        if (samples.isEmpty() || sampleRate <= 0) {
            return AudioLevelSnapshot()
        }
        var sumSq = 0.0
        var peak = 0f
        var allZero = true
        for (sample in samples) {
            val a = abs(sample)
            if (a > peak) peak = a
            if (a > zeroEpsilon) allZero = false
            sumSq += sample.toDouble() * sample.toDouble()
        }
        val rms = sqrt(sumSq / samples.size).toFloat().coerceIn(0f, 1f)
        val chunkMs = ((samples.size * 1000L) / sampleRate).coerceAtLeast(1L)
        if (allZero) {
            continuousZeroMs += chunkMs
        } else {
            continuousZeroMs = 0L
        }
        return AudioLevelSnapshot(
            rms = rms,
            peak = peak.coerceIn(0f, 1f),
            isAllZero = allZero,
            continuousZeroDurationMs = continuousZeroMs,
            showSilenceWarning = continuousZeroMs >= warningThresholdMs,
        )
    }

    fun reset() {
        continuousZeroMs = 0L
    }

    companion object {
        /** Normalizes 16-bit signed linear PCM samples into [-1.0f, 1.0f]. */
        fun pcm16ToFloat(pcm: ShortArray, length: Int = pcm.size): FloatArray {
            val out = FloatArray(length)
            for (i in 0 until length) {
                out[i] = (pcm[i] / 32768.0f).coerceIn(-1.0f, 1.0f)
            }
            return out
        }
    }
}
