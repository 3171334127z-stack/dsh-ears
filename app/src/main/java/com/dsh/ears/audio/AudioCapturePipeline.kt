package com.dsh.ears.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Captures system playback audio via MediaProjection + AudioPlaybackCaptureConfiguration.
 * Matches USAGE_MEDIA, USAGE_GAME, and USAGE_UNKNOWN (PCM 16kHz, mono, 16-bit -> normalized FloatArray).
 *
 * NOTE: By Android platform policy, voice calls and apps declaring allowAudioPlaybackCapture="false"
 * or DRM-protected streams cannot be captured and yield silence.
 */
class AudioCapturePipeline(
    private val sampleRate: Int = SAMPLE_RATE,
    private val onAudioChunk: (FloatArray, Long) -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    private val ringBuffer = PcmRingBuffer(sampleRate * 6) // 6s bounded buffer
    private val silenceDetector = SilenceDetector(warningThresholdMs = SILENCE_WARNING_MS)
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)

    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private var consumerThread: Thread? = null

    private val _audioLevel = MutableStateFlow(AudioLevelSnapshot())
    val audioLevel: StateFlow<AudioLevelSnapshot> = _audioLevel.asStateFlow()

    val droppedSamples: Long
        get() = ringBuffer.droppedSamples

    @SuppressLint("MissingPermission")
    fun start(mediaProjection: MediaProjection) {
        if (running.getAndSet(true)) return
        paused.set(false)
        silenceDetector.reset()
        ringBuffer.clear()

        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufBytes <= 0) {
            running.set(false)
            throw IllegalStateException("设备不支持 16kHz 单声道 16-bit 音频采集 (code=$minBufBytes)")
        }

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val bufferSizeBytes = max(minBufBytes * 2, CHUNK_SAMPLES * 2 * 4)
        val record = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(captureConfig)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferSizeBytes)
            .build()

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            running.set(false)
            throw IllegalStateException("AudioRecord 初始化失败，请检查录音权限与系统音频状态")
        }

        audioRecord = record
        try {
            record.startRecording()
        } catch (e: Exception) {
            record.release()
            audioRecord = null
            running.set(false)
            throw e
        }

        captureThread = Thread({ runCaptureLoop(record) }, "dsh-ears-capture").apply {
            isDaemon = true
            start()
        }
        consumerThread = Thread({ runConsumerLoop() }, "dsh-ears-consumer").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Pauses audio consumption and resets silence warning while keeping MediaProjection and AudioRecord alive.
     */
    fun pause() {
        paused.set(true)
        ringBuffer.clear()
        silenceDetector.reset()
        _audioLevel.value = AudioLevelSnapshot()
    }

    /** Resumes forwarding captured PCM frames without re-requesting MediaProjection consent. */
    fun resume() {
        ringBuffer.clear()
        silenceDetector.reset()
        paused.set(false)
    }

    /** Stops AudioRecord and capture/consumer threads. Does NOT stop MediaProjection. */
    fun stop() {
        if (!running.getAndSet(false)) return
        paused.set(false)
        val record = audioRecord
        audioRecord = null
        try {
            record?.stop()
        } catch (_: IllegalStateException) {
            // Ignore if already stopped by system callback
        }
        captureThread?.interrupt()
        consumerThread?.interrupt()
        captureThread?.join(500)
        consumerThread?.join(500)
        captureThread = null
        consumerThread = null
        try {
            record?.release()
        } catch (_: Exception) {
        }
        ringBuffer.clear()
        silenceDetector.reset()
        _audioLevel.value = AudioLevelSnapshot()
    }

    private fun runCaptureLoop(record: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val shortBuf = ShortArray(CHUNK_SAMPLES)
        while (running.get() && !Thread.currentThread().isInterrupted) {
            val read = try {
                record.read(shortBuf, 0, shortBuf.size, AudioRecord.READ_BLOCKING)
            } catch (e: Exception) {
                if (running.get()) onError(e)
                break
            }
            if (read < 0) {
                if (running.get()) {
                    onError(IllegalStateException("AudioRecord 读取失败 (error=$read)"))
                }
                break
            }
            if (read == 0) continue

            if (paused.get()) {
                // Keep reading to drain native AudioRecord buffer, discard frames silently while paused.
                continue
            }

            val floatSamples = SilenceDetector.pcm16ToFloat(shortBuf, read)
            _audioLevel.value = silenceDetector.analyze(floatSamples, sampleRate)
            ringBuffer.write(floatSamples)
        }
    }

    private fun runConsumerLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (running.get() && !Thread.currentThread().isInterrupted) {
            if (paused.get()) {
                try {
                    Thread.sleep(30)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }
            val frame = ringBuffer.readExact(CHUNK_SAMPLES)
            if (frame != null) {
                try {
                    onAudioChunk(frame, System.currentTimeMillis())
                } catch (e: Exception) {
                    if (running.get()) onError(e)
                }
            } else {
                try {
                    Thread.sleep(12)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val CHUNK_SAMPLES = 512 // 32ms @ 16kHz — exact Silero VAD window size
        const val SILENCE_WARNING_MS = 5_000L
    }
}
