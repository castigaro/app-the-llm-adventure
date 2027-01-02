package com.appsonar.thellmadventure.api

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.world.Frame
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IntakeApiTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private val base = Frame.baseStory("pirateninsel")

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        LlmClient.resetForTest()
        LlmClient.anthropicUrl = server.url("/v1/messages").toString()
        ProviderSettings.save(
            context,
            primaryProvider = ProviderSettings.PROVIDER_ANTHROPIC,
            anthropicKey = "sk-test", anthropicModel = "claude-sonnet-5-6", anthropicEnabled = true,
            openaiKey = "", openaiModel = "gpt-6-luna", openaiEnabled = false,
        )
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun anthropic(text: String) = MockResponse().setBody(JSONObject().apply {
        put("stop_reason", "end_turn")
        put("usage", JSONObject().put("input_tokens", 10).put("output_tokens", 5))
        put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
    }.toString())

    private fun questions(count: Int, answers: Int = 3, answerText: (Int) -> String = { "Antwort $it" }): String =
        JSONObject().put("fragen", JSONArray().apply {
            repeat(count) { q ->
                put(JSONObject().apply {
                    put("frage", "Frage ${q + 1} am Strand?")
                    put("antworten", JSONArray().apply {
                        repeat(answers) { a ->
                            put(JSONObject().put("text", answerText(a)).put("richtung", "Richtung ${q + 1}.${a + 1}"))
                        }
                    })
                })
            }
        }).toString()

    @Test
    fun `the AI writes questions with three answers and a direction each`() {
        server.enqueue(anthropic(questions(4)))

        val result = IntakeApi.generate(context, base)

        assertEquals(4, result.size)
        assertTrue(result.all { it.options.size == 3 })
        assertEquals("Richtung 2.3", result[1].options[2].direction)
        val request = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("the planner writes the questions", "claude-sonnet-5-6", request.getString("model"))
        assertTrue(request.getJSONObject("output_config").has("format"))
        // Low effort: a quick answer without a large thinking reserve.
        assertEquals("low", request.getJSONObject("output_config").getString("effort"))
        assertTrue(base.settingCard in request.getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    @Test
    fun `an invalid answer is retried once with the reason`() {
        server.enqueue(anthropic(questions(2)))
        server.enqueue(anthropic(questions(3)))

        val result = IntakeApi.generate(context, base)

        assertEquals(3, result.size)
        assertEquals(2, server.requestCount)
        server.takeRequest()
        val retry = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertTrue(retry.getJSONObject(retry.length() - 1).getString("content").contains("erhalten: 2"))
    }

    @Test
    fun `two unusable answers fall back to the fixed questions`() {
        server.enqueue(anthropic(questions(3, answers = 2)))
        server.enqueue(anthropic(questions(3) { if (it == 0) "x".repeat(200) else "Antwort $it" }))

        val result = IntakeApi.generate(context, base)

        assertEquals(base.fixedIntake, result)
        assertTrue(result.all { q -> q.options.all { it.direction.isNotBlank() } })
    }

    @Test
    fun `an API error falls back to the fixed questions without a retry`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"kaputt"}}"""))

        assertEquals(base.fixedIntake, IntakeApi.generate(context, base))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `duplicate answers are rejected`() {
        val error = runCatching {
            IntakeApi.parse(JSONObject(questions(3) { "Dasselbe" }))
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty(), "doppelte Antworten" in error?.message.orEmpty())
    }
}
