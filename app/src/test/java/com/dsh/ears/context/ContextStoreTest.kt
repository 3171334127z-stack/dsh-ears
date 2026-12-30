package com.dsh.ears.context

import com.dsh.ears.state.ListeningState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextStoreTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun snapshotSerializesExactModuleCSchema() {
        val store = ContextStore(maxEntries = 10, summaryMaxChars = 80, clock = { 1735536000000L })
        store.updateState(ListeningState.LISTENING)
        store.updatePartial("正在识别中", "zh", 1735536000500L)
        store.appendFinal(id = "e1", text = "你好，世界", detectedLanguage = "zh", timestampMs = 1735536001000L)

        val encoded = json.encodeToString(store.snapshot.value)
        val obj = json.parseToJsonElement(encoded).jsonObject

        assertTrue(obj.containsKey("session_id"))
        assertEquals("LISTENING", obj["listening_status"]!!.jsonPrimitive.content)
        assertEquals("zh", obj["language"]!!.jsonPrimitive.content)
        assertEquals("你好，世界", obj["latest_transcript"]!!.jsonPrimitive.content)
        assertEquals("1735536001000", obj["latest_timestamp"]!!.jsonPrimitive.content)
        assertEquals("你好，世界", obj["rolling_summary"]!!.jsonPrimitive.content)
        assertEquals("SILENT_PASSIVE", obj["notification_policy"]!!.jsonPrimitive.content)

        val ctx = obj["conversation_context"]!!.jsonArray
        assertEquals(1, ctx.size)
        val first = ctx[0].jsonObject
        assertEquals("e1", first["id"]!!.jsonPrimitive.content)
        assertEquals("system_audio", first["speaker"]!!.jsonPrimitive.content)
        assertEquals("你好，世界", first["text"]!!.jsonPrimitive.content)
        assertEquals("true", first["is_final"]!!.jsonPrimitive.content)
    }

    @Test
    fun slidingWindowTrimsOldestEntriesAndPartialGetsReplacedOnFinal() {
        val store = ContextStore(maxEntries = 10, summaryMaxChars = 120)
        repeat(12) { i ->
            store.appendFinal(id = "id-$i", text = "句子 $i", detectedLanguage = "zh", timestampMs = 1000L + i)
        }
        val snap = store.snapshot.value
        assertEquals(10, snap.conversationContext.size)
        assertEquals("id-2", snap.conversationContext.first().id)
        assertEquals("id-11", snap.conversationContext.last().id)

        store.updatePartial("临时预览", "zh", 2000L)
        assertEquals(11, store.snapshot.value.conversationContext.size)
        assertEquals(false, store.snapshot.value.conversationContext.last().isFinal)

        store.replaceLastFinal("句子 11 补充", "zh", 2100L)
        assertEquals(10, store.snapshot.value.conversationContext.size)
        assertEquals("句子 11 补充", store.snapshot.value.conversationContext.last().text)
    }
}
