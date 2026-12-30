package com.dsh.ears.audio

import kotlin.math.min

/**
 * Thread-safe bounded float PCM ring buffer that decouples audio capture from VAD/ASR inference.
 * When full, oldest samples are overwritten so memory stays strictly bounded and capture never blocks.
 */
class PcmRingBuffer(val capacitySamples: Int) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be positive" }
    }

    private val lock = Any()
    private val buffer = FloatArray(capacitySamples)
    private var readIndex = 0
    private var writeIndex = 0
    private var count = 0
    private var droppedSamplesTotal = 0L

    val size: Int
        get() = synchronized(lock) { count }

    val droppedSamples: Long
        get() = synchronized(lock) { droppedSamplesTotal }

    /** Writes [samples] into the ring buffer, overwriting oldest unread samples on overflow. */
    fun write(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): Int {
        if (length <= 0) return 0
        synchronized(lock) {
            var written = 0
            val start = if (length > capacitySamples) {
                val skip = length - capacitySamples
                droppedSamplesTotal += skip.toLong()
                offset + skip
            } else {
                offset
            }
            val toWrite = min(length, capacitySamples)
            val overflow = (count + toWrite) - capacitySamples
            if (overflow > 0) {
                readIndex = (readIndex + overflow) % capacitySamples
                count -= overflow
                droppedSamplesTotal += overflow.toLong()
            }
            while (written < toWrite) {
                buffer[writeIndex] = samples[start + written]
                writeIndex = (writeIndex + 1) % capacitySamples
                written++
            }
            count += toWrite
            return toWrite
        }
    }

    /** Reads up to [dest].size samples. Returns actual count read. */
    fun read(dest: FloatArray, maxSamples: Int = dest.size): Int {
        if (maxSamples <= 0) return 0
        synchronized(lock) {
            val toRead = min(count, min(dest.size, maxSamples))
            var idx = 0
            while (idx < toRead) {
                dest[idx] = buffer[readIndex]
                readIndex = (readIndex + 1) % capacitySamples
                idx++
            }
            count -= toRead
            return toRead
        }
    }

    /** Reads exactly [countNeeded] samples if available; otherwise returns null. */
    fun readExact(countNeeded: Int): FloatArray? {
        if (countNeeded <= 0) return FloatArray(0)
        synchronized(lock) {
            if (count < countNeeded) return null
            val out = FloatArray(countNeeded)
            for (i in 0 until countNeeded) {
                out[i] = buffer[readIndex]
                readIndex = (readIndex + 1) % capacitySamples
            }
            count -= countNeeded
            return out
        }
    }

    fun clear() {
        synchronized(lock) {
            readIndex = 0
            writeIndex = 0
            count = 0
        }
    }
}
