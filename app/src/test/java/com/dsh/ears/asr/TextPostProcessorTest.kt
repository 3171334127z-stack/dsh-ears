package com.dsh.ears.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPostProcessorTest {

    @Test
    fun stripsSenseVoiceTagsAndExtractsLanguage() {
        val processor = TextPostProcessor()
        val cleaned = processor.clean(
            rawText = "<|ja|><|NEUTRAL|><|Speech|>こんにちは、テストです。",
            rawLang = "",
            preferredLanguage = "auto",
        )
        assertEquals("ja", cleaned.language)
        assertEquals("こんにちは、テストです。", cleaned.text)
    }

    @Test
    fun suppressesMusicHallucinationsAndFillers() {
        val processor = TextPostProcessor()
        assertTrue(processor.isHallucinationOrLowInfo("♪ ♫"))
        assertTrue(processor.isHallucinationOrLowInfo("嗯"))
        assertTrue(processor.isHallucinationOrLowInfo("啊啊啊啊啊啊"))
        assertTrue(processor.isHallucinationOrLowInfo("la la la la la"))
        assertTrue(processor.isHallucinationOrLowInfo("..."))
        assertFalse(processor.isHallucinationOrLowInfo("今天下午三点开会"))
    }

    @Test
    fun deduplicatesAdjacentIdenticalUtterances() {
        val processor = TextPostProcessor(dedupeWindowMs = 6000L)
        val first = processor.processFinal("欢迎来到直播间", "zh", "auto", 1000L, 2000L)
        val dup = processor.processFinal("欢迎来到直播间！", "zh", "auto", 2500L, 3500L)
        assertNotNull(first)
        assertNull(dup)
    }

    @Test
    fun mergesShortFragmentsWithinSameWindow() {
        val processor = TextPostProcessor(mergeWindowMs = 1200L)
        val first = processor.processFinal("我们今天", "zh", "auto", 1000L, 1600L)
        assertNotNull(first)
        assertFalse(first!!.mergedWithPrevious)

        val second = processor.processFinal("讨论架构方案", "zh", "auto", 2000L, 2800L)
        assertNotNull(second)
        assertTrue(second!!.mergedWithPrevious)
        assertEquals("我们今天讨论架构方案", second.text)
        assertEquals(1000L, second.startMs)
        assertEquals(2800L, second.endMs)
    }
}
