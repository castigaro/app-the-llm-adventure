package com.appsonar.thellmadventure.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric provides the real org.json implementation for JVM tests.
@RunWith(RobolectricTestRunner::class)
class StreamReaderTest {

    private fun lines(text: String) = text.trimIndent().lines().iterator()

    @Test
    fun `an Anthropic stream yields the text after the thinking and its usage`() {
        val answer = StreamReader.anthropic(lines(StreamFixtures.anthropic("""{"titel": "Das Licht"}""")))

        assertEquals("""{"titel": "Das Licht"}""", answer.text)
        assertEquals("end_turn", answer.stopReason)
        assertEquals(1200L, answer.inputTokens)
        assertEquals(840L, answer.outputTokens)
        assertEquals(1000L, answer.cacheReadTokens)
    }

    @Test
    fun `a failed schema shows as the stop reason`() {
        val answer = StreamReader.anthropic(lines(StreamFixtures.anthropic("{kaputt", stopReason = "schema_enforcement_failed")))

        assertEquals("schema_enforcement_failed", answer.stopReason)
    }

    @Test
    fun `an error event throws with its type`() {
        val error = runCatching { StreamReader.anthropic(lines(StreamFixtures.anthropicOverloaded())) }.exceptionOrNull()

        assertTrue(error is StreamReader.StreamError)
        assertEquals("overloaded_error", (error as StreamReader.StreamError).type)
    }

    @Test
    fun `a stream cut off before its stop reason is an interruption`() {
        val cut = StreamFixtures.anthropic("""{"titel": "Das Licht"}""").substringBefore("event: message_delta")
        val openAiCut = StreamFixtures.openAi("""{"titel": "Das Licht"}""").substringBefore("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"")

        listOf({ StreamReader.anthropic(lines(cut)) }, { StreamReader.openAi(lines(openAiCut)) }).forEach { read ->
            val error = runCatching { read() }.exceptionOrNull() as? StreamReader.StreamError
            assertEquals(StreamReader.INCOMPLETE, error?.type)
        }
    }

    @Test
    fun `an OpenAI stream joins the deltas and reads the usage chunk`() {
        val answer = StreamReader.openAi(lines(StreamFixtures.openAi("""{"titel": "Das Licht"}""")))

        assertEquals("""{"titel": "Das Licht"}""", answer.text)
        assertEquals("stop", answer.stopReason)
        assertEquals(900L to 300L, answer.inputTokens to answer.outputTokens)
    }
}

/** Server-sent event streams as the providers send them. */
internal object StreamFixtures {

    /** Thinking first (with signature and a ping), then the text in two deltas. */
    fun anthropic(text: String, stopReason: String = "end_turn"): String {
        val half = text.length / 2
        fun quoted(part: String) = org.json.JSONObject.quote(part)
        return """
            event: message_start
            data: {"type":"message_start","message":{"id":"msg_1","usage":{"input_tokens":1200,"cache_read_input_tokens":1000,"output_tokens":1}}}

            event: content_block_start
            data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}

            event: ping
            data: {"type":"ping"}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Ich plane drei Etappen …"}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"abc"}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":0}

            event: content_block_start
            data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":${quoted(text.take(half))}}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":${quoted(text.drop(half))}}}

            event: content_block_stop
            data: {"type":"content_block_stop","index":1}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"$stopReason","stop_sequence":null},"usage":{"output_tokens":840}}

            event: message_stop
            data: {"type":"message_stop"}

        """.trimIndent() + "\n"
    }

    fun anthropicOverloaded(): String = """
        event: message_start
        data: {"type":"message_start","message":{"id":"msg_2","usage":{"input_tokens":1200,"output_tokens":1}}}

        event: error
        data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}

    """.trimIndent() + "\n"

    fun openAi(text: String): String {
        val half = text.length / 2
        fun quoted(part: String) = org.json.JSONObject.quote(part)
        return """
            data: {"choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"content":${quoted(text.take(half))}},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"content":${quoted(text.drop(half))}},"finish_reason":"stop"}]}

            data: {"choices":[],"usage":{"prompt_tokens":900,"completion_tokens":300}}

            data: [DONE]

        """.trimIndent() + "\n"
    }
}
