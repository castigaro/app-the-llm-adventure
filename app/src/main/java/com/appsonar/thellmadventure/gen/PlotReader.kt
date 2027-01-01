package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.Finale
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.LockKind
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotElement
import com.appsonar.thellmadventure.world.PlotRecipe
import com.appsonar.thellmadventure.world.Reward
import com.appsonar.thellmadventure.world.Secret
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Way
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads the plan of the story synthesis (German keys and block verbs, see
 * `Schemas.plan`) into a [Plot]. Lenient like [ResponseReader]: unreadable
 * parts are dropped and reported as German error texts, which the synthesis
 * sends back together with the findings of the `PlotValidator`.
 *
 * Block verbs: `besitze:G1`, `benutze:G1@X1`, `erfahre:W1`, `werke:R1`.
 * Reward verbs: `oeffne:L1`, `gib:G1`, `enthuelle:O1`, `erfahre:W1`.
 */
object PlotReader {

    class Result(val plot: Plot?, val errors: List<String>)

    fun read(json: JSONObject): Result {
        val errors = mutableListOf<String>()

        val elements = objects(json, "elemente").mapNotNull { obj ->
            val id = id(obj.optString("id")) ?: return@mapNotNull null
            val kindText = obj.optString("art")
            val kind = KINDS[norm(kindText)] ?: run {
                errors.add("Element $id hat die unbekannte Art „$kindText“ (erlaubt: gegenstand, figur, wissen, ort, objekt)")
                return@mapNotNull null
            }
            PlotElement(
                id = id,
                kind = kind,
                name = obj.optString("name").trim().take(40),
                description = obj.optString("beschreibung").trim().take(200),
                role = if (kind == ElementKind.ITEM) ROLES[norm(obj.optString("rolle"))] ?: ItemRole.JUNK else null,
            )
        }

        val locks = objects(json, "schloesser", "schlösser").mapNotNull { obj ->
            val id = id(obj.optString("id")) ?: return@mapNotNull null
            Lock(
                id = id,
                kind = LOCK_KINDS[norm(obj.optString("art"))] ?: LockKind.CONTAINER,
                name = obj.optString("name").trim().take(40),
                opener = strings(obj, "oeffner", "öffner").mapNotNull { block(it, errors) },
                content = strings(obj, "inhalt").mapNotNull(::id),
            )
        }

        val recipes = objects(json, "rezepte").mapNotNull { obj ->
            val id = id(obj.optString("id")) ?: return@mapNotNull null
            PlotRecipe(
                id = id,
                inputs = strings(obj, "zutaten").mapNotNull(::id),
                toolId = obj.optString("werkzeug").takeIf { it != "null" }?.let(::id),
                outputId = id(obj.optString("ergebnis")).orEmpty(),
            )
        }

        val stages = objects(json, "etappen").mapIndexed { index, obj ->
            val ways = mutableListOf<Way>()
            (ResponseReader.field(obj, "wege") as? JSONArray)?.let { arr ->
                for (i in 0 until arr.length()) {
                    val blocks = when (val way = arr.opt(i)) {
                        is JSONArray -> (0 until way.length()).mapNotNull { block(way.optString(it), errors) }
                        is String -> listOfNotNull(block(way, errors))
                        else -> emptyList()
                    }
                    if (blocks.isNotEmpty()) ways.add(Way(blocks))
                }
            }
            Stage(
                id = "S${index + 1}",
                title = obj.optString("titel").trim().take(60),
                goal = obj.optString("ziel").trim().take(240),
                ways = ways,
                rewards = strings(obj, "belohnung", "belohnungen").mapNotNull { reward(it, errors) },
                hints = objects(obj, "hinweise").mapNotNull { hint ->
                    val knowledge = id(hint.optString("wissen")) ?: return@mapNotNull null
                    val source = id(hint.optString("quelle")) ?: return@mapNotNull null
                    Hint(knowledge, source)
                },
            )
        }

        val secrets = objects(json, "geheimnisse").mapNotNull { obj ->
            val id = id(obj.optString("id")) ?: return@mapNotNull null
            Secret(id, obj.optString("titel").trim().take(60), id(obj.optString("schloss")).orEmpty())
        }

        val finaleJson = ResponseReader.field(json, "finale") as? JSONObject
        val goalId = finaleJson?.let { id(it.optString("ziel")) }
        if (goalId == null) {
            errors.add("Das Finale nennt keinen Zielgegenstand (finale.ziel)")
            return Result(null, errors)
        }
        val finale = Finale(
            goalId = goalId,
            action = finaleJson.optString("handlung").trim().take(200),
            targetId = finaleJson.optString("zielObjekt").takeIf { it != "null" }?.let(::id),
        )

        val plot = Plot(
            elements = elements,
            locks = locks,
            recipes = recipes,
            stages = stages,
            secrets = secrets,
            finale = finale,
            start = strings(json, "start").mapNotNull(::id),
        )
        return Result(plot, errors)
    }

    /** One way block in German notation; null (with an error) if unreadable. */
    fun block(text: String, errors: MutableList<String>? = null): Block? {
        val verb = norm(text.substringBefore(':', ""))
        val body = text.substringAfter(':', "").trim()
        val block = when (verb) {
            "besitze" -> id(body)?.let { Block.Own(it) }
            "benutze" -> {
                val item = id(body.substringBefore('@', ""))
                val target = id(body.substringAfter('@', ""))
                if (item != null && target != null) Block.Use(item, target) else null
            }
            "erfahre" -> id(body)?.let { Block.Learn(it) }
            "werke" -> id(body)?.let { Block.Craft(it) }
            else -> null
        }
        if (block == null) {
            errors?.add("Baustein „${text.take(40)}“ ist unlesbar (erlaubt: besitze:G1, benutze:G1@X1, erfahre:W1, werke:R1)")
        }
        return block
    }

    private fun reward(text: String, errors: MutableList<String>): Reward? {
        val verb = norm(text.substringBefore(':', ""))
        val body = id(text.substringAfter(':', ""))
        val reward = body?.let {
            when (verb) {
                "oeffne", "offne" -> Reward.OpenLock(it)
                "gib" -> Reward.GiveItem(it)
                "enthuelle", "enthulle" -> Reward.RevealPlace(it)
                "erfahre" -> Reward.TeachKnowledge(it)
                else -> null
            }
        }
        if (reward == null) {
            errors.add("Belohnung „${text.take(40)}“ ist unlesbar (erlaubt: oeffne:L1, gib:G1, enthuelle:O1, erfahre:W1)")
        }
        return reward
    }

    /** Plan ids are trimmed and upper case, so they never look like world ids. */
    private fun id(text: String?): String? =
        text?.trim()?.uppercase()?.take(12)?.takeIf { it.isNotEmpty() && it != "NULL" }

    /** Comparison form of a key word: lower case, umlauts folded, letters only. */
    private fun norm(text: String): String = text.trim().lowercase()
        .replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ß", "ss")
        .filter { it.isLetter() }

    private fun objects(json: JSONObject, vararg names: String): List<JSONObject> {
        val arr = ResponseReader.field(json, *names) as? JSONArray ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun strings(json: JSONObject, vararg names: String): List<String> {
        val arr = ResponseReader.field(json, *names) as? JSONArray ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optString(i).trim().takeIf { it.isNotEmpty() } }
    }

    private val KINDS = mapOf(
        "gegenstand" to ElementKind.ITEM,
        "figur" to ElementKind.CHARACTER,
        "wissen" to ElementKind.KNOWLEDGE,
        "ort" to ElementKind.PLACE,
        "objekt" to ElementKind.OBJECT,
    )

    private val ROLES = mapOf(
        "ziel" to ItemRole.GOAL,
        "schlussel" to ItemRole.KEY,
        "schluessel" to ItemRole.KEY,
        "werkzeug" to ItemRole.TOOL,
        "zutat" to ItemRole.INGREDIENT,
        "kram" to ItemRole.JUNK,
    )

    private val LOCK_KINDS = mapOf(
        "gebaude" to LockKind.BUILDING,
        "gebaeude" to LockKind.BUILDING,
        "tur" to LockKind.DOOR,
        "tuer" to LockKind.DOOR,
        "behalter" to LockKind.CONTAINER,
        "behaelter" to LockKind.CONTAINER,
    )
}
