package com.appsonar.thellmadventure.api

import android.content.Context
import android.util.Log
import com.appsonar.thellmadventure.gen.ContentValidator
import com.appsonar.thellmadventure.gen.ResponseReader
import com.appsonar.thellmadventure.world.Frame
import org.json.JSONArray
import org.json.JSONObject

/**
 * The intake at game start: from the base story the AI writes 3–4 questions
 * disguised as moments of the story, each with exactly 3 answers. Every
 * answer carries a direction – what choosing it means for the story – so
 * that different answers steer the plot differently. One retry with error
 * feedback; otherwise the fixed questions of [Frame] stand in.
 */
object IntakeApi {

    const val MIN_QUESTIONS = 3
    const val MAX_QUESTIONS = 4
    const val ANSWERS = 3
    const val MAX_QUESTION_LENGTH = 200
    const val MAX_ANSWER_LENGTH = 80
    const val MAX_DIRECTION_LENGTH = 200

    /** Never fails: without a usable answer the fixed questions of [base] come back. */
    fun generate(context: Context, base: Frame.BaseStory): List<Frame.IntakeQuestion> {
        val system = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen Adventures. Bevor die Geschichte " +
                    "beginnt, stellst du dem Spieler $MIN_QUESTIONS bis $MAX_QUESTIONS Fragen, getarnt als " +
                    "Momente dieser Welt (zweite Person, im Ton der Welt) – der Spieler soll nicht merken, " +
                    "dass er damit seine Geschichte formt. Antworte NUR mit einem JSON-Objekt nach dem " +
                    "vereinbarten Schema."
            )
            appendLine("REGELN:")
            appendLine("- frage: 1-2 kurze Sätze, höchstens $MAX_QUESTION_LENGTH Zeichen.")
            appendLine("- antworten: genau $ANSWERS, je text (höchstens $MAX_ANSWER_LENGTH Zeichen, in der Stimme des Spielers).")
            appendLine(
                "- richtung: 1 Satz, was diese Antwort für die Geschichte bedeutet (Ton, Motiv, Konflikt, " +
                    "Verbündete, Art der Rätsel oder Ziel). Die drei Antworten einer Frage lenken deutlich " +
                    "verschieden."
            )
            append("- Die Fragen decken verschiedene Seiten ab: Haltung, Umgang mit anderen, Sehnsucht oder Ziel.")
        }
        val user = buildString {
            appendLine("GRUNDTHEMA: ${base.title} – ${base.settingCard}")
            append("MOTIVE (die Geschichte mischt später 1-2 davon ein): ${base.motifs.joinToString("; ")}")
        }
        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, user))
        val schema = Schemas.intake()

        val raw = try {
            LlmClient.chat(context, ModelRoles.Role.PLANNER, LlmClient.Prompt(system), turns, maxTokens = MAX_TOKENS, schema = schema)
        } catch (e: Exception) {
            Log.e(TAG, "Fragen der Bestandsaufnahme nicht erhalten: $e / Ursache: ${e.cause}")
            return base.fixedIntake
        }
        val error = try {
            return parse(LlmClient.extractJson(raw))
        } catch (e: Exception) {
            e
        }
        Log.w(TAG, "Erste Fragen unbrauchbar (${error.message})")
        val retryTurns = turns +
            LlmClient.Turn(LlmClient.Turn.ROLE_ASSISTANT, raw) +
            LlmClient.Turn(
                LlmClient.Turn.ROLE_USER,
                "Deine Antwort war ungültig (${error.message}). Antworte erneut, exakt nach Schema, nur JSON.",
            )
        return try {
            val again = LlmClient.chat(context, ModelRoles.Role.PLANNER, LlmClient.Prompt(system), retryTurns, maxTokens = MAX_TOKENS, schema = schema)
            parse(LlmClient.extractJson(again))
        } catch (e: Exception) {
            Log.e(TAG, "Fragen der Bestandsaufnahme auch im zweiten Versuch unbrauchbar: $e / Ursache: ${e.cause}")
            base.fixedIntake
        }
    }

    /** Reads and checks the questions; throws with a readable reason. */
    fun parse(response: JSONObject): List<Frame.IntakeQuestion> {
        val json = ResponseReader.unwrap(response, "fragen")
        val arr = ResponseReader.field(json, "fragen") as? JSONArray
            ?: fail("Feld 'fragen' fehlt, erhalten: ${ResponseReader.fields(response)}")
        val questions = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.take(MAX_QUESTIONS)
            .mapIndexed { index, obj -> question(obj, index + 1) }
        if (questions.size < MIN_QUESTIONS) fail("Es braucht $MIN_QUESTIONS bis $MAX_QUESTIONS Fragen, erhalten: ${questions.size}")
        return questions
    }

    private fun question(json: JSONObject, number: Int): Frame.IntakeQuestion {
        val text = json.optString("frage").trim()
        if (text.isEmpty()) fail("Frage $number ist leer")
        if (text.length > MAX_QUESTION_LENGTH) fail("Frage $number ist länger als $MAX_QUESTION_LENGTH Zeichen")
        val answers = (ResponseReader.field(json, "antworten") as? JSONArray)
            ?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } }.orEmpty()
        if (answers.size < ANSWERS) fail("Frage $number braucht genau $ANSWERS Antworten, erhalten: ${answers.size}")
        val options = answers.take(ANSWERS).mapIndexed { i, answer ->
            val label = answer.optString("text").trim()
            val direction = answer.optString("richtung").trim()
            val where = "Frage $number, Antwort ${i + 1}"
            if (label.isEmpty() || direction.isEmpty()) fail("$where braucht text und richtung")
            if (label.length > MAX_ANSWER_LENGTH) fail("$where ist länger als $MAX_ANSWER_LENGTH Zeichen")
            if (direction.length > MAX_DIRECTION_LENGTH) fail("$where: richtung ist länger als $MAX_DIRECTION_LENGTH Zeichen")
            Frame.IntakeOption(label, direction)
        }
        if (options.map { it.label.lowercase() }.distinct().size < ANSWERS) fail("Frage $number hat doppelte Antworten")
        return Frame.IntakeQuestion(text, options)
    }

    private fun fail(reason: String): Nothing = throw ContentValidator.ValidationException(reason)

    private const val TAG = "LlmAdventure"

    /** 4 questions with 3 answers and directions stay well below this. */
    private const val MAX_TOKENS = 2048
}
