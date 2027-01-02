package com.appsonar.thellmadventure.api

import org.json.JSONObject
import java.io.IOException

/**
 * Reads streamed answers (server-sent events) so that a long thinking call
 * never sits on a silent connection. Thinking deltas are skipped; the
 * answer is the last text block. An error event throws [StreamError].
 */
object StreamReader {

    class Answer(
        val text: String,
        val stopReason: String,
        val inputTokens: Long,
        val outputTokens: Long,
        val cacheWriteTokens: Long = 0L,
        val cacheReadTokens: Long = 0L,
    )

    /** An error event inside the stream; [type] is the provider's error type. */
    class StreamError(val type: String, message: String) : IOException(message)

    /** Error type of a stream that ended before its stop reason – an interruption, not an answer. */
    const val INCOMPLETE = "incomplete_stream"

    /** Anthropic Messages API stream (`message_start` … `message_stop`). */
    fun anthropic(lines: Iterator<String>): Answer {
        val texts = sortedMapOf<Int, StringBuilder>()
        var stop = "?"
        var input = 0L
        var output = 0L
        var cacheWrite = 0L
        var cacheRead = 0L
        var stopped = false
        for (data in events(lines)) {
            val json = JSONObject(data)
            when (json.optString("type")) {
                "message_start" -> json.optJSONObject("message")?.optJSONObject("usage")?.let { usage ->
                    input = usage.optLong("input_tokens", 0L)
                    output = usage.optLong("output_tokens", 0L)
                    cacheWrite = usage.optLong("cache_creation_input_tokens", 0L)
                    cacheRead = usage.optLong("cache_read_input_tokens", 0L)
                }
                "content_block_start" -> json.optJSONObject("content_block")?.let { block ->
                    if (block.optString("type") == "text") texts[json.optInt("index")] = StringBuilder(block.optString("text"))
                }
                "content_block_delta" -> json.optJSONObject("delta")?.let { delta ->
                    if (delta.optString("type") == "text_delta") {
                        texts.getOrPut(json.optInt("index")) { StringBuilder() }.append(delta.optString("text"))
                    }
                }
                "message_delta" -> {
                    json.optJSONObject("delta")?.optString("stop_reason")?.takeIf { it.isNotBlank() && it != "null" }?.let {
                        stop = it
                        stopped = true
                    }
                    json.optJSONObject("usage")?.let { output = it.optLong("output_tokens", output) }
                }
                "error" -> json.optJSONObject("error").let { error ->
                    throw StreamError(error?.optString("type").orEmpty(), error?.optString("message").orEmpty())
                }
                "message_stop" -> {
                    stopped = true
                    break
                }
            }
        }
        if (!stopped) throw StreamError(INCOMPLETE, "Antwort abgebrochen")
        val text = texts.values.lastOrNull()?.toString().orEmpty().trim()
        return Answer(text, stop, input, output, cacheWrite, cacheRead)
    }

    /** OpenAI Chat Completions stream (chunks up to `[DONE]`, usage in the last chunk). */
    fun openAi(lines: Iterator<String>): Answer {
        val text = StringBuilder()
        var finish = "?"
        var input = 0L
        var output = 0L
        for (data in events(lines)) {
            if (data.trim() == "[DONE]") break
            val json = JSONObject(data)
            json.optJSONObject("error")?.let { throw StreamError(it.optString("type"), it.optString("message")) }
            json.optJSONArray("choices")?.optJSONObject(0)?.let { choice ->
                choice.optJSONObject("delta")?.let { delta ->
                    if (!delta.isNull("content")) text.append(delta.optString("content"))
                }
                choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }?.let { finish = it }
            }
            json.optJSONObject("usage")?.let { usage ->
                input = usage.optLong("prompt_tokens", input)
                output = usage.optLong("completion_tokens", output)
            }
        }
        if (finish == "?") throw StreamError(INCOMPLETE, "Antwort abgebrochen")
        return Answer(text.toString().trim(), finish, input, output)
    }

    /** The data payloads of the events; `event:` lines, comments and keep-alives are skipped. */
    private fun events(lines: Iterator<String>): Sequence<String> = sequence {
        val data = StringBuilder()
        for (line in lines) {
            when {
                line.isEmpty() -> if (data.isNotEmpty()) {
                    yield(data.toString())
                    data.clear()
                }
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").trimStart())
                }
            }
        }
        if (data.isNotEmpty()) yield(data.toString())
    }
}
