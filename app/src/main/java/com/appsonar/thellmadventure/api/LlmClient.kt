package com.appsonar.thellmadventure.api

import android.content.Context
import android.util.Log
import com.appsonar.common.llm.LlmRequestParams
import com.appsonar.common.llm.ModelPricing
import com.appsonar.common.llm.ModelSet
import com.appsonar.common.llm.ProviderSettings
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Shared HTTP core for Anthropic (Messages API) and OpenAI (Chat
 * Completions) – adapted from Kap-Krakenzahn, extended by:
 *  - maxTokens per call (dialogue 1024, room 4096, parcel 8192, story 12288);
 *    this means the visible answer – thinking phase and token reserve are
 *    set by [LlmRequestParams] per model,
 *  - optional Structured Outputs (JSON schema). Models that cannot do this
 *    or find a schema too complex (HTTP 400) are remembered per schema and
 *    asked again without enforcement; the schema then appears as a template
 *    in the prompt. The ContentValidator is the actual gatekeeper anyway,
 *  - two model roles (planner, narrator) of the active provider,
 *  - a system prompt split into a stable, cached part and the per-call state,
 *  - streaming for HIGH-effort calls.
 * Costs are booked via ModelPricing/ProviderSettings (:common) with the model
 * actually used.
 */
object LlmClient {

    private val JSON = "application/json".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        // Without streaming the first byte arrives only with the finished answer.
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** The real client; tests set short timeouts. */
    internal var httpClient: OkHttpClient = client

    /** [transient] = temporary server state (overload/rate limit) – a retry is worthwhile. */
    class ApiException(message: String, val transient: Boolean = false) : IOException(message)

    /** One message for the chat request. */
    class Turn(val role: String, val text: String) {
        companion object {
            const val ROLE_USER = "user"
            const val ROLE_ASSISTANT = "assistant"
        }
    }

    /** Overridable for tests (MockWebServer instead of real provider URLs). */
    var anthropicUrl = "https://api.anthropic.com/v1/messages"
    var openAiUrl = "https://api.openai.com/v1/chat/completions"

    /** Rejected schemas ("provider/model/schema") with the provider's reason. */
    private val rejectedSchemas: MutableMap<String, String> = ConcurrentHashMap()

    /** Delay before the first transient retry (tests lower it). */
    internal var retryDelayMs = 1500L

    internal fun resetForTest() {
        rejectedSchemas.clear()
        retryDelayMs = 1L
        httpClient = client
    }

    /**
     * The system prompt in two parts: [stable] stays byte-identical across
     * the calls of a run (role, rules, catalog, story header) and comes first
     * so the provider can cache it; [dynamic] changes per call (the state).
     */
    class Prompt(val stable: String, val dynamic: String = "") {
        fun full(): String = listOf(stable, dynamic).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    /**
     * One chat request by [role] (planner or narrator, see [ModelRoles]).
     * [effort] sets the thinking effort of the model (see
     * [LlmRequestParams.Effort]); a HIGH call streams its answer, so that the
     * long thinking never sits on a silent connection.
     */
    fun chat(
        context: Context,
        role: ModelRoles.Role,
        prompt: Prompt,
        turns: List<Turn>,
        maxTokens: Int = 1024,
        schema: JSONObject? = null,
        effort: LlmRequestParams.Effort = LlmRequestParams.Effort.LOW,
    ): String {
        val config = ProviderSettings.activeConfig(context, ModelSet.CURRENT)
            ?: throw ApiException("Kein aktiver API-Key — in den App-Einstellungen hinterlegen.")
        val model = ModelRoles.model(context, config, role)
        val schemaKey = schema?.let { schemaKey(config.provider, model, it) }
        val call = Call(context, config, model, turns, maxTokens, effort, stream = effort == LlmRequestParams.Effort.HIGH)

        fun send(): String {
            val enforce = schemaKey != null && schemaKey !in rejectedSchemas
            val system = if (schema == null || enforce) prompt else Prompt(withTemplate(prompt.stable, schema), prompt.dynamic)
            return requestWithRetry(call, system, schema.takeIf { enforce })
        }

        return try {
            send()
        } catch (e: SchemaRejectedException) {
            // Remember it and ask again with a written-out template instead of the schema.
            rejectedSchemas[schemaKey!!] = e.message.orEmpty()
            send()
        } catch (e: ApiException) {
            if (!e.message.orEmpty().startsWith("Leere Antwort")) throw e
            // Empty answers are mostly transient – retry once automatically.
            Log.w(TAG, "Leere Antwort vom Modell — zweiter Versuch (${e.message})")
            send()
        }
    }

    private fun schemaKey(provider: String, model: String, schema: JSONObject): String =
        "$provider/$model/${schema.toString().hashCode()}"

    private fun withTemplate(systemPrompt: String, schema: JSONObject): String =
        "$systemPrompt\n\nVEREINBARTES SCHEMA (genau diese Felder und Verschachtelung, alle Pflicht; " +
            "… steht für Inhalt bzw. weitere Einträge):\n${Schemas.template(schema)}"

    /** Why the provider rejected [schema] for the model of [role] – null if it did not. */
    fun rejectionReason(context: Context, schema: JSONObject, role: ModelRoles.Role = ModelRoles.Role.PLANNER): String? {
        val config = ProviderSettings.activeConfig(context, ModelSet.CURRENT) ?: return null
        return rejectedSchemas[schemaKey(config.provider, ModelRoles.model(context, config, role), schema)]
    }

    /** The planner model of the active provider, null without a key. */
    fun activeModel(context: Context): String? = ProviderSettings.activeConfig(context, ModelSet.CURRENT)?.model

    /** What stays the same for every attempt of one chat request; [model] is the one the role uses. */
    private class Call(
        val context: Context,
        val config: ProviderSettings.ActiveConfig,
        val model: String,
        val turns: List<Turn>,
        val maxTokens: Int,
        val effort: LlmRequestParams.Effort,
        val stream: Boolean,
    )

    /** The HTTP client for [effort]: the more the model thinks, the longer the first byte takes. */
    private fun clientFor(effort: LlmRequestParams.Effort): OkHttpClient = when (effort) {
        LlmRequestParams.Effort.LOW -> httpClient
        LlmRequestParams.Effort.MEDIUM -> httpClient.newBuilder().readTimeout(MEDIUM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
        LlmRequestParams.Effort.HIGH -> httpClient.newBuilder().readTimeout(HIGH_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    }

    /**
     * Runs the request and repeats it on temporary server errors
     * (529 Overloaded, 429 rate limit, 5xx) with a growing delay. Always
     * runs on Dispatchers.IO – Thread.sleep is fine.
     */
    private fun requestWithRetry(call: Call, prompt: Prompt, schema: JSONObject?): String {
        var delayMs = retryDelayMs
        var lastError: ApiException? = null
        repeat(MAX_TRANSIENT_ATTEMPTS) { attempt ->
            try {
                return request(call, prompt, schema)
            } catch (e: java.net.UnknownHostException) {
                // Offline/DNS: report clearly right away instead of failing generically.
                throw ApiException("Keine Internetverbindung — der KI-Dienst ist nicht erreichbar.")
            } catch (e: java.net.SocketTimeoutException) {
                // Deliberately without a retry: the provider bills the request
                // anyway, and a second attempt costs again.
                Log.w(TAG, "Zeitüberschreitung: $e")
                throw ApiException("Die KI hat nicht rechtzeitig geantwortet (Zeitüberschreitung).")
            } catch (e: SchemaRejectedException) {
                throw e
            } catch (e: StreamReader.StreamError) {
                // An error event inside a stream: overload and rate limits are worth a retry.
                val error = ApiException("API-Fehler im Stream (${e.type}): ${e.message}", transient = e.type in TRANSIENT_STREAM_ERRORS)
                if (!error.transient) throw error
                lastError = error
                Log.w(TAG, "Transienter Stream-Fehler, Versuch ${attempt + 1}/$MAX_TRANSIENT_ATTEMPTS: ${e.message}")
                Thread.sleep(delayMs)
                delayMs *= 2
            } catch (e: ApiException) {
                if (!e.transient) throw e
                lastError = e
                Log.w(TAG, "Transienter API-Fehler, Versuch ${attempt + 1}/$MAX_TRANSIENT_ATTEMPTS: ${e.message}")
                Thread.sleep(delayMs)
                delayMs *= 2
            } catch (e: IOException) {
                Log.w(TAG, "Verbindungsfehler: $e")
                throw ApiException("Die Verbindung zum KI-Dienst ist abgebrochen.")
            }
        }
        throw lastError!!
    }

    /** HTTP 400 with a schema set – candidate for the no-schema fallback. */
    private class SchemaRejectedException(message: String) : IOException(message)

    private fun request(call: Call, prompt: Prompt, schema: JSONObject?): String =
        if (call.config.provider == ProviderSettings.PROVIDER_OPENAI) {
            requestOpenAi(call, prompt, schema)
        } else {
            requestAnthropic(call, prompt, schema)
        }

    /** The Anthropic system blocks: the stable part marked for the prompt cache, then the rest. */
    internal fun anthropicSystem(prompt: Prompt): JSONArray = JSONArray().apply {
        put(JSONObject().apply {
            put("type", "text")
            put("text", prompt.stable)
            put("cache_control", JSONObject().put("type", "ephemeral"))
        })
        if (prompt.dynamic.isNotBlank()) put(JSONObject().put("type", "text").put("text", prompt.dynamic))
    }

    private fun requestAnthropic(call: Call, prompt: Prompt, schema: JSONObject?): String {
        val messages = JSONArray()
        call.turns.forEach { turn ->
            messages.put(JSONObject().apply {
                put("role", turn.role)
                put("content", turn.text)
            })
        }
        val body = JSONObject().apply {
            put("model", call.model)
            put("system", anthropicSystem(prompt))
            put("messages", messages)
            if (schema != null) {
                put("output_config", JSONObject().put("format", JSONObject().apply {
                    put("type", "json_schema")
                    put("schema", schema)
                }))
            }
            LlmRequestParams.applyAnthropic(this, call.model, call.maxTokens, call.effort)
            if (call.stream) put("stream", true)
        }

        val request = Request.Builder()
            .url(anthropicUrl)
            .header("x-api-key", call.config.apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody(JSON))
            .build()

        clientFor(call.effort).newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val responseText = response.body?.string() ?: ""
                if (response.code == 400 && schema != null) {
                    throw SchemaRejectedException(apiErrorMessage(responseText, response.code))
                }
                throw ApiException(
                    apiErrorMessage(responseText, response.code),
                    transient = response.code in TRANSIENT_CODES,
                )
            }
            val answer = if (isEventStream(response)) {
                StreamReader.anthropic(lines(response))
            } else {
                anthropicAnswer(JSONObject(response.body?.string() ?: ""))
            }
            trackCost(call.context, ProviderSettings.PROVIDER_ANTHROPIC, call.model, answer)
            if (answer.stopReason == "refusal") {
                throw ApiException("Die Anfrage wurde vom Modell abgelehnt.")
            }
            if (answer.stopReason == "max_tokens") {
                // Truncated JSON would be useless, and the error cryptic otherwise.
                throw ApiException("Antwort abgeschnitten (Token-Limit erreicht).")
            }
            // With schema_enforcement_failed the answer is useless.
            if (answer.text.isEmpty() || answer.stopReason == "schema_enforcement_failed") {
                throw ApiException("Leere Antwort vom Modell (stop_reason=${answer.stopReason}).")
            }
            return answer.text
        }
    }

    /** A non-streamed Anthropic answer: thinking blocks may precede the text; the answer is the last text block. */
    private fun anthropicAnswer(json: JSONObject): StreamReader.Answer {
        val usage = json.optJSONObject("usage")
        val contentArr = json.optJSONArray("content") ?: JSONArray()
        val text = (contentArr.length() - 1 downTo 0)
            .map { contentArr.getJSONObject(it) }
            .firstOrNull { it.optString("type") == "text" }
            ?.optString("text").orEmpty().trim()
        return StreamReader.Answer(
            text = text,
            stopReason = json.optString("stop_reason", "?"),
            inputTokens = usage?.optLong("input_tokens", 0L) ?: 0L,
            outputTokens = usage?.optLong("output_tokens", 0L) ?: 0L,
            cacheWriteTokens = usage?.optLong("cache_creation_input_tokens", 0L) ?: 0L,
            cacheReadTokens = usage?.optLong("cache_read_input_tokens", 0L) ?: 0L,
        )
    }

    private fun requestOpenAi(call: Call, prompt: Prompt, schema: JSONObject?): String {
        // OpenAI caches the longest repeated prefix by itself: stable first.
        val messages = JSONArray().put(JSONObject().apply {
            put("role", "system")
            put("content", prompt.full())
        })
        call.turns.forEach { turn ->
            messages.put(JSONObject().apply {
                put("role", turn.role)
                put("content", turn.text)
            })
        }
        val body = JSONObject().apply {
            put("model", call.model)
            put("messages", messages)
            LlmRequestParams.applyOpenAi(this, call.model, call.maxTokens, call.effort)
            if (schema != null) {
                put("response_format", JSONObject().apply {
                    put("type", "json_schema")
                    put("json_schema", JSONObject().apply {
                        put("name", "antwort")
                        put("strict", true)
                        put("schema", schema)
                    })
                })
            }
            if (call.stream) {
                put("stream", true)
                put("stream_options", JSONObject().put("include_usage", true))
            }
        }

        val request = Request.Builder()
            .url(openAiUrl)
            .header("Authorization", "Bearer ${call.config.apiKey}")
            .post(body.toString().toRequestBody(JSON))
            .build()

        clientFor(call.effort).newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val responseText = response.body?.string() ?: ""
                if (response.code == 400 && schema != null) {
                    throw SchemaRejectedException(apiErrorMessage(responseText, response.code))
                }
                throw ApiException(
                    apiErrorMessage(responseText, response.code),
                    transient = response.code in TRANSIENT_CODES,
                )
            }
            val answer = if (isEventStream(response)) {
                StreamReader.openAi(lines(response))
            } else {
                openAiAnswer(JSONObject(response.body?.string() ?: ""))
            }
            trackCost(call.context, ProviderSettings.PROVIDER_OPENAI, call.model, answer)
            if (answer.stopReason == "length") {
                throw ApiException("Antwort abgeschnitten (Token-Limit erreicht).")
            }
            if (answer.text.isEmpty()) throw ApiException("Leere Antwort vom Modell (finish_reason=${answer.stopReason}).")
            return answer.text
        }
    }

    private fun openAiAnswer(json: JSONObject): StreamReader.Answer {
        val usage = json.optJSONObject("usage")
        val choice = json.getJSONArray("choices").getJSONObject(0)
        val message = choice.getJSONObject("message")
        return StreamReader.Answer(
            text = if (message.isNull("content")) "" else message.getString("content").trim(),
            stopReason = choice.optString("finish_reason", "?"),
            inputTokens = usage?.optLong("prompt_tokens", 0L) ?: 0L,
            outputTokens = usage?.optLong("completion_tokens", 0L) ?: 0L,
        )
    }

    /** A provider may answer a streamed request without streaming (proxies, errors): both are read. */
    private fun isEventStream(response: okhttp3.Response): Boolean =
        response.header("Content-Type").orEmpty().contains("text/event-stream")

    private fun lines(response: okhttp3.Response): Iterator<String> {
        val source = response.body?.source() ?: return emptyList<String>().iterator()
        return generateSequence { source.readUtf8Line() }.iterator()
    }

    /**
     * Books the call with the model actually used. Cache writes cost a quarter
     * more than plain input, cache reads a tenth of it (Anthropic prices).
     */
    private fun trackCost(context: Context, provider: String, model: String, answer: StreamReader.Answer) {
        val input = answer.inputTokens + (answer.cacheWriteTokens * 1.25).toLong() + (answer.cacheReadTokens * 0.1).toLong()
        val micros = ModelPricing.estimateCostMicros(provider, model, input, answer.outputTokens)
        ProviderSettings.addCostMicros(context, provider, micros)
    }

    private fun apiErrorMessage(responseText: String, code: Int): String {
        val detail = runCatching {
            JSONObject(responseText).getJSONObject("error").getString("message")
        }.getOrNull()
        val message = when {
            detail != null -> "API-Fehler ($code): $detail"
            code == 401 -> "API-Key ungültig (401)."
            code == 429 -> "Rate-Limit erreicht (429) — bitte kurz warten."
            code == 529 -> "KI-Dienst gerade überlastet (529) — bitte gleich noch einmal versuchen."
            else -> "API-Fehler ($code)."
        }
        // For debugging via Logcat – the app shows errors only as a toast/comment.
        Log.w(TAG, message)
        return message
    }

    private const val TAG = "LlmAdventure"
    private const val READ_TIMEOUT_SECONDS = 300L
    private const val MEDIUM_READ_TIMEOUT_SECONDS = 600L
    private const val HIGH_READ_TIMEOUT_SECONDS = 900L

    /** Temporary server states for which a retry is worthwhile. */
    private val TRANSIENT_CODES = setOf(429, 500, 502, 503, 529)

    /** Error types inside a stream for which a retry is worthwhile. */
    private val TRANSIENT_STREAM_ERRORS =
        setOf("overloaded_error", "rate_limit_error", "api_error", "server_error", StreamReader.INCOMPLETE)
    private const val MAX_TRANSIENT_ATTEMPTS = 3

    /** Extracts the JSON object from the model answer (tolerates ``` fences and running text). */
    fun extractJson(text: String): JSONObject {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw ApiException("Antwort nicht lesbar: ${text.take(200)}")
        return JSONObject(text.substring(start, end + 1))
    }
}
