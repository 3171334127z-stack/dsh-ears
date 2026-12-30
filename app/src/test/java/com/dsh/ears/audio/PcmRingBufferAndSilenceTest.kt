package com.dsh.ears.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmRingBufferAndSilenceTest {

    @Test
    fun ringBufferOverwritesOldestOnOverflow() {
        val rb = PcmRingBuffer(capacitySamples = 4)
        rb.write(floatArrayOf(1f, 2f, 3f))
        assertEquals(3, rb.size)
        rb.write(floatArrayOf(4f, 5f, 6f))
        assertEquals(4, rb.size)
        assertEquals(2L, rb.droppedSamples)

        val out = rb.readExact(4)
        assertNotNull(out)
        assertArrayEquals(floatArrayOf(3f, 4f, 5f, 6f), out!!, 0.0001f)
        assertEquals(0, rb.size)
        assertNull(rb.readExact(1))
    }

    @Test
    fun pcm16NormalizationMapsToMinusOneToOne() {
        val shorts = shortArrayOf(Short.MIN_VALUE, 0, 16384, Short.MAX_VALUE)
        val floats = SilenceDetector.pcm16ToFloat(shorts)
        assertEquals(-1.0f, floats[0], 0.0001f)
        assertEquals(0.0f, floats[1], 0.0001f)
        assertEquals(0.5f, floats[2], 0.001f)
        assertTrue(floats[3] in 0.99f..1.0f)
    }

    @Test
    fun silenceDetectorTriggersWarningAfterFiveSecondsOfZerosAndResetsOnAudio() {
        val detector = SilenceDetector(warningThresholdMs = 5_000L)
        val oneSecZero = FloatArray(16000)

        repeat(4) {
            val snap = detector.analyze(oneSecZero, 16000)
            assertTrue(snap.isAllZero)
            assertFalse(snap.showSilenceWarning)
        }
        val fifth = detector.analyze(oneSecZero, 16000)
        assertTrue(fifth.showSilenceWarning)
        assertEquals(5_000L, fifth.continuousZeroDurationMs)

        val active = FloatArray(1600) { 0.25f }
        val activeSnap = detector.analyze(active, 16000)
        assertFalse(activeSnap.isAllZero)
        assertFalse(activeSnap.showSilenceWarning)
        assertEquals(0L, activeSnap.continuousZeroDurationMs)
        assertEquals(0.25f, activeSnap.rms, 0.001f)
    }
}
