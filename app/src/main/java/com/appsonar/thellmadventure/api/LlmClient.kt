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
 *    in the prompt. The ContentValidator is the actual gatekeeper anyway.
 * Costs are booked via ModelPricing/ProviderSettings (:common).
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
     * One chat request. [effort] sets the thinking effort of the model (see
     * [LlmRequestParams.Effort]); higher effort also waits longer for the answer.
     */
    fun chat(
        context: Context,
        systemPrompt: String,
        turns: List<Turn>,
        maxTokens: Int = 1024,
        schema: JSONObject? = null,
        effort: LlmRequestParams.Effort = LlmRequestParams.Effort.LOW,
    ): String {
        val config = ProviderSettings.activeConfig(context, ModelSet.CURRENT)
            ?: throw ApiException("Kein aktiver API-Key — in den App-Einstellungen hinterlegen.")
        val schemaKey = schema?.let { schemaKey(config, it) }
        val call = Call(context, config, turns, maxTokens, effort)

        fun send(): String {
            val enforce = schemaKey != null && schemaKey !in rejectedSchemas
            val prompt = if (schema == null || enforce) systemPrompt else withTemplate(systemPrompt, schema)
            return requestWithRetry(call, prompt, schema.takeIf { enforce })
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

    private fun schemaKey(config: ProviderSettings.ActiveConfig, schema: JSONObject): String =
        "${config.provider}/${config.model}/${schema.toString().hashCode()}"

    private fun withTemplate(systemPrompt: String, schema: JSONObject): String =
        "$systemPrompt\n\nVEREINBARTES SCHEMA (genau diese Felder und Verschachtelung, alle Pflicht; " +
            "… steht für Inhalt bzw. weitere Einträge):\n${Schemas.template(schema)}"

    /** Why the provider rejected [schema] for the current model – null if it did not. */
    fun rejectionReason(context: Context, schema: JSONObject): String? =
        ProviderSettings.activeConfig(context, ModelSet.CURRENT)?.let { rejectedSchemas[schemaKey(it, schema)] }

    /** The model id of the active provider, null without a key. */
    fun activeModel(context: Context): String? = ProviderSettings.activeConfig(context, ModelSet.CURRENT)?.model

    /** What stays the same for every attempt of one chat request. */
    private class Call(
        val context: Context,
        val config: ProviderSettings.ActiveConfig,
        val turns: List<Turn>,
        val maxTokens: Int,
        val effort: LlmRequestParams.Effort,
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
    private fun requestWithRetry(call: Call, systemPrompt: String, schema: JSONObject?): String {
        var delayMs = retryDelayMs
        var lastError: ApiException? = null
        repeat(MAX_TRANSIENT_ATTEMPTS) { attempt ->
            try {
                return request(call, systemPrompt, schema)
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

    private fun request(call: Call, systemPrompt: String, schema: JSONObject?): String =
        if (call.config.provider == ProviderSettings.PROVIDER_OPENAI) {
            requestOpenAi(call, systemPrompt, schema)
        } else {
            requestAnthropic(call, systemPrompt, schema)
        }

    private fun requestAnthropic(call: Call, systemPrompt: String, schema: JSONObject?): String {
        val config = call.config
        val messages = JSONArray()
        call.turns.forEach { turn ->
            messages.put(JSONObject().apply {
                put("role", turn.role)
                put("content", turn.text)
            })
        }
        val body = JSONObject().apply {
            put("model", config.model)
            put("system", systemPrompt)
            put("messages", messages)
            if (schema != null) {
                put("output_config", JSONObject().put("format", JSONObject().apply {
                    put("type", "json_schema")
                    put("schema", schema)
                }))
            }
            LlmRequestParams.applyAnthropic(this, config.model, call.maxTokens, call.effort)
        }

        val request = Request.Builder()
            .url(anthropicUrl)
            .header("x-api-key", config.apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody(JSON))
            .build()

        clientFor(call.effort).newCall(request).execute().use { response ->
            val responseText = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                if (response.code == 400 && schema != null) {
                    throw SchemaRejectedException(apiErrorMessage(responseText, response.code))
                }
                throw ApiException(
                    apiErrorMessage(responseText, response.code),
                    transient = response.code in TRANSIENT_CODES,
                )
            }
            val json = JSONObject(responseText)
            json.optJSONObject("usage")?.let { usage ->
                trackCost(
                    call.context, ProviderSettings.PROVIDER_ANTHROPIC, config.model,
                    inputTokens = usage.optLong("input_tokens", 0L),
                    outputTokens = usage.optLong("output_tokens", 0L),
                )
            }
            if (json.optString("stop_reason") == "refusal") {
                throw ApiException("Die Anfrage wurde vom Modell abgelehnt.")
            }
            if (json.optString("stop_reason") == "max_tokens") {
                // Truncated JSON would be useless, and the error cryptic otherwise.
                throw ApiException("Antwort abgeschnitten (Token-Limit erreicht).")
            }
            // Thinking blocks may precede the text; the answer is the last
            // text block. With schema_enforcement_failed it is useless.
            val stopReason = json.optString("stop_reason", "?")
            val contentArr = json.getJSONArray("content")
            val text = (contentArr.length() - 1 downTo 0)
                .map { contentArr.getJSONObject(it) }
                .firstOrNull { it.optString("type") == "text" }
                ?.optString("text").orEmpty().trim()
            if (text.isEmpty() || stopReason == "schema_enforcement_failed") {
                throw ApiException("Leere Antwort vom Modell (stop_reason=$stopReason).")
            }
            return text
        }
    }

    private fun requestOpenAi(call: Call, systemPrompt: String, schema: JSONObject?): String {
        val config = call.config
        val messages = JSONArray().put(JSONObject().apply {
            put("role", "system")
            put("content", systemPrompt)
        })
        call.turns.forEach { turn ->
            messages.put(JSONObject().apply {
                put("role", turn.role)
                put("content", turn.text)
            })
        }
        val body = JSONObject().apply {
            put("model", config.model)
            put("messages", messages)
            LlmRequestParams.applyOpenAi(this, config.model, call.maxTokens, call.effort)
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
        }

        val request = Request.Builder()
            .url(openAiUrl)
            .header("Authorization", "Bearer ${config.apiKey}")
            .post(body.toString().toRequestBody(JSON))
            .build()

        clientFor(call.effort).newCall(request).execute().use { response ->
            val responseText = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                if (response.code == 400 && schema != null) {
                    throw SchemaRejectedException(apiErrorMessage(responseText, response.code))
                }
                throw ApiException(
                    apiErrorMessage(responseText, response.code),
                    transient = response.code in TRANSIENT_CODES,
                )
            }
            val json = JSONObject(responseText)
            json.optJSONObject("usage")?.let { usage ->
                trackCost(
                    call.context, ProviderSettings.PROVIDER_OPENAI, config.model,
                    inputTokens = usage.optLong("prompt_tokens", 0L),
                    outputTokens = usage.optLong("completion_tokens", 0L),
                )
            }
            val choice = json.getJSONArray("choices").getJSONObject(0)
            val finishReason = choice.optString("finish_reason", "?")
            if (finishReason == "length") {
                throw ApiException("Antwort abgeschnitten (Token-Limit erreicht).")
            }
            val message = choice.getJSONObject("message")
            val text = if (message.isNull("content")) "" else message.getString("content").trim()
            if (text.isEmpty()) throw ApiException("Leere Antwort vom Modell (finish_reason=$finishReason).")
            return text
        }
    }

    private fun trackCost(
        context: Context,
        provider: String,
        model: String,
        inputTokens: Long,
        outputTokens: Long,
    ) {
        val micros = ModelPricing.estimateCostMicros(provider, model, inputTokens, outputTokens)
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
    private const val MAX_TRANSIENT_ATTEMPTS = 3

    /** Extracts the JSON object from the model answer (tolerates ``` fences and running text). */
    fun extractJson(text: String): JSONObject {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw ApiException("Antwort nicht lesbar: ${text.take(200)}")
        return JSONObject(text.substring(start, end + 1))
    }
}
