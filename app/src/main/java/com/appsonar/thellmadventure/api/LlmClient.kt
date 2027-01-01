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
 * Gemeinsamer HTTP-Kern für Anthropic (Messages API) und OpenAI (Chat
 * Completions) — adaptiert von Kap-Krakenzahn, erweitert um:
 *  - maxTokens pro Aufruf (Dialog 1024, Raum 4096, Story/Parzelle 8192);
 *    gemeint ist die sichtbare Antwort — Denkphase und Token-Reserve regelt
 *    [LlmRequestParams] je Modell,
 *  - optionale Structured Outputs (JSON-Schema). Modelle, die das nicht
 *    können oder denen ein Schema zu komplex ist (HTTP 400), werden je Schema
 *    gemerkt und ohne Zwang erneut gefragt; das Schema steht dann als Vorlage
 *    im Prompt. Der ContentValidator ist ohnehin der eigentliche Torwächter.
 * Kosten werden über ModelPricing/ProviderSettings (:common) verbucht.
 */
object LlmClient {

    private val JSON = "application/json".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        // Ohne Streaming kommt das erste Byte erst mit der fertigen Antwort.
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** Der echte Client; Tests setzen kurze Zeitlimits. */
    internal var httpClient: OkHttpClient = client

    /** [transient] = vorübergehender Serverzustand (Overload/Rate-Limit) — Wiederholung lohnt. */
    class ApiException(message: String, val transient: Boolean = false) : IOException(message)

    /** Ein Gesprächsbeitrag für die Chat-Anfrage. */
    class Turn(val role: String, val text: String) {
        companion object {
            const val ROLE_USER = "user"
            const val ROLE_ASSISTANT = "assistant"
        }
    }

    /** Für Tests überschreibbar (MockWebServer statt echter Anbieter-URLs). */
    var anthropicUrl = "https://api.anthropic.com/v1/messages"
    var openAiUrl = "https://api.openai.com/v1/chat/completions"

    /** Abgelehnte Schemas ("provider/model/schema") mit dem Grund des Anbieters. */
    private val abgelehnteSchemas: MutableMap<String, String> = ConcurrentHashMap()

    /** Wartezeit vor der ersten Transient-Wiederholung (Tests setzen sie herunter). */
    internal var retryDelayMs = 1500L

    internal fun resetForTest() {
        abgelehnteSchemas.clear()
        retryDelayMs = 1L
        httpClient = client
    }

    fun chat(
        context: Context,
        systemPrompt: String,
        turns: List<Turn>,
        maxTokens: Int = 1024,
        schema: JSONObject? = null,
    ): String {
        val config = ProviderSettings.activeConfig(context, ModelSet.AKTUELL)
            ?: throw ApiException("Kein aktiver API-Key — in den App-Einstellungen hinterlegen.")
        val schemaKey = schema?.let { schemaKey(config, it) }

        fun anfragen(): String {
            val erzwingen = schemaKey != null && schemaKey !in abgelehnteSchemas
            val prompt = if (schema == null || erzwingen) systemPrompt else mitVorlage(systemPrompt, schema)
            return requestWithRetry(context, config, prompt, turns, maxTokens, schema.takeIf { erzwingen })
        }

        return try {
            anfragen()
        } catch (e: SchemaRejectedException) {
            // Merken und mit ausgeschriebener Vorlage statt Schema erneut fragen.
            abgelehnteSchemas[schemaKey!!] = e.message.orEmpty()
            anfragen()
        } catch (e: ApiException) {
            if (!e.message.orEmpty().startsWith("Leere Antwort")) throw e
            // Leere Antworten sind meist transient — einmal automatisch wiederholen.
            Log.w(TAG, "Leere Antwort vom Modell — zweiter Versuch (${e.message})")
            anfragen()
        }
    }

    private fun schemaKey(config: ProviderSettings.ActiveConfig, schema: JSONObject): String =
        "${config.provider}/${config.model}/${schema.toString().hashCode()}"

    private fun mitVorlage(systemPrompt: String, schema: JSONObject): String =
        "$systemPrompt\n\nVEREINBARTES SCHEMA (genau diese Felder und Verschachtelung, alle Pflicht; " +
            "… steht für Inhalt bzw. weitere Einträge):\n${Schemas.vorlage(schema)}"

    /** Warum der Anbieter [schema] beim aktuellen Modell abgelehnt hat — null, wenn nicht geschehen. */
    fun ablehnungsgrund(context: Context, schema: JSONObject): String? =
        ProviderSettings.activeConfig(context, ModelSet.AKTUELL)?.let { abgelehnteSchemas[schemaKey(it, schema)] }

    /**
     * Führt die Anfrage aus und wiederholt sie bei vorübergehenden
     * Serverfehlern (529 Overloaded, 429 Rate-Limit, 5xx) mit wachsender
     * Wartezeit. Läuft immer auf Dispatchers.IO — Thread.sleep ist okay.
     */
    private fun requestWithRetry(
        context: Context,
        config: ProviderSettings.ActiveConfig,
        systemPrompt: String,
        turns: List<Turn>,
        maxTokens: Int,
        schema: JSONObject?,
    ): String {
        var delayMs = retryDelayMs
        var lastError: ApiException? = null
        repeat(MAX_TRANSIENT_ATTEMPTS) { attempt ->
            try {
                return request(context, config, systemPrompt, turns, maxTokens, schema)
            } catch (e: java.net.UnknownHostException) {
                // Offline/DNS: sofort klar melden statt generisch zu scheitern.
                throw ApiException("Keine Internetverbindung — der KI-Dienst ist nicht erreichbar.")
            } catch (e: java.net.SocketTimeoutException) {
                // Bewusst ohne Wiederholung: Der Anbieter rechnet die Anfrage
                // trotzdem ab, ein zweiter Versuch kostet noch einmal.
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

    /** HTTP 400 mit gesetztem Schema — Kandidat für den Ohne-Schema-Fallback. */
    private class SchemaRejectedException(message: String) : IOException(message)

    private fun request(
        context: Context,
        config: ProviderSettings.ActiveConfig,
        systemPrompt: String,
        turns: List<Turn>,
        maxTokens: Int,
        schema: JSONObject?,
    ): String = if (config.provider == ProviderSettings.PROVIDER_OPENAI) {
        requestOpenAi(context, config, systemPrompt, turns, maxTokens, schema)
    } else {
        requestAnthropic(context, config, systemPrompt, turns, maxTokens, schema)
    }

    private fun requestAnthropic(
        context: Context,
        config: ProviderSettings.ActiveConfig,
        systemPrompt: String,
        turns: List<Turn>,
        maxTokens: Int,
        schema: JSONObject?,
    ): String {
        val messages = JSONArray()
        turns.forEach { turn ->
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
            LlmRequestParams.applyAnthropic(this, config.model, maxTokens)
        }

        val request = Request.Builder()
            .url(anthropicUrl)
            .header("x-api-key", config.apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody(JSON))
            .build()

        httpClient.newCall(request).execute().use { response ->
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
                    context, ProviderSettings.PROVIDER_ANTHROPIC, config.model,
                    inputTokens = usage.optLong("input_tokens", 0L),
                    outputTokens = usage.optLong("output_tokens", 0L),
                )
            }
            if (json.optString("stop_reason") == "refusal") {
                throw ApiException("Die Anfrage wurde vom Modell abgelehnt.")
            }
            if (json.optString("stop_reason") == "max_tokens") {
                // Abgeschnittenes JSON wäre unbrauchbar und der Fehler sonst kryptisch.
                throw ApiException("Antwort abgeschnitten (Token-Limit erreicht).")
            }
            // Vor dem Text können Denk-Blöcke stehen; die Antwort ist der letzte
            // Textblock. Bei schema_enforcement_failed ist er unbrauchbar.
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

    private fun requestOpenAi(
        context: Context,
        config: ProviderSettings.ActiveConfig,
        systemPrompt: String,
        turns: List<Turn>,
        maxTokens: Int,
        schema: JSONObject?,
    ): String {
        val messages = JSONArray().put(JSONObject().apply {
            put("role", "system")
            put("content", systemPrompt)
        })
        turns.forEach { turn ->
            messages.put(JSONObject().apply {
                put("role", turn.role)
                put("content", turn.text)
            })
        }
        val body = JSONObject().apply {
            put("model", config.model)
            put("messages", messages)
            LlmRequestParams.applyOpenAi(this, config.model, maxTokens)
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

        httpClient.newCall(request).execute().use { response ->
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
                    context, ProviderSettings.PROVIDER_OPENAI, config.model,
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
        // Fürs Debugging via Logcat — die App zeigt Fehler nur als Toast/Kommentar.
        Log.w(TAG, message)
        return message
    }

    private const val TAG = "LlmAdventure"
    private const val READ_TIMEOUT_SECONDS = 300L

    /** Vorübergehende Serverzustände, bei denen eine Wiederholung lohnt. */
    private val TRANSIENT_CODES = setOf(429, 500, 502, 503, 529)
    private const val MAX_TRANSIENT_ATTEMPTS = 3

    /** Zieht das JSON-Objekt aus der Modellantwort (toleriert ```-Zäune und Fließtext). */
    fun extractJson(text: String): JSONObject {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw ApiException("Antwort nicht lesbar: ${text.take(200)}")
        return JSONObject(text.substring(start, end + 1))
    }
}
