package com.appsonar.thellmadventure.api

import android.content.Context
import android.util.Log
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.gen.ResponseReader
import com.appsonar.thellmadventure.gen.ContentValidator
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.Frame
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Story
import com.appsonar.thellmadventure.world.Terrain
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONObject

/**
 * The story synthesis at game start: ONE call turns the base story + hidden
 * intake answers into a new story – title, premise, secret goal item,
 * player appearance, starting inventory and the starting area (the first
 * outdoor parcel with at least one building). The story is then fixed for
 * the whole session.
 *
 * The goal item is first held as "versteckt" (hidden) and only placed in the
 * world by a later generation (Parcel-/RoomGenApi) – this keeps the goal
 * machine-checkable without it lying in the starting area.
 */
object StorySynthApi {

    fun synthesize(context: Context, base: Frame.BaseStory, tags: List<String>): GameSave {
        val system = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen, prozeduralen Adventures. " +
                    "Du erschaffst eine neue Geschichte aus einer Basis-Story und den Neigungen " +
                    "des Spielers. Antworte NUR mit einem JSON-Objekt nach dem vereinbarten Schema, " +
                    "ohne Erklärtext."
            )
            appendLine(Frame.catalogText())
        }
        val user = buildString {
            appendLine("BASIS-STORY: ${base.title} — ${base.settingCard}")
            appendLine("MOTIV-SUBSET (mische 1-2 davon ein): ${base.motifs.joinToString("; ")}")
            appendLine("NEIGUNGEN DES SPIELERS (aus verdeckten Fragen): ${tags.joinToString(", ")}")
            appendLine()
            appendLine("Erschaffe:")
            appendLine("- titel: klingender Titel der neuen Geschichte")
            appendLine("- praemisse: 2-4 Sätze roter Faden")
            appendLine("- ton: 1-3 Wörter Stimmung")
            appendLine("- zielItem: das geheime Zielobjekt (wird später in der Welt versteckt; Spieler gewinnt, wenn er es besitzt)")
            appendLine("- zielUmschreibung: 1 Satz, warum dieses Objekt das Ziel ist")
            appendLine("- spielerAussehen: Aussehen der Spielfigur aus dem Katalog")
            appendLine("- startInventar: 0-2 Gegenstände, die der Spieler zu Beginn trägt")
            appendLine(
                "- startgebiet: die erste Außenparzelle (gelaende = ${Limits.PARCEL} Zeilen à " +
                    "${Limits.PARCEL} Zeichen: g Gras, w Weg, s Sand, e Erde, b Blumen, ~ Wasser, f Fels; " +
                    "Zeile 1 = Nordkante). Setze 1-${Limits.MAX_BUILDINGS} Gebäude (Grundriss 2-3 × 2-3, " +
                    "Tür an der Südseite) — ihr Inneres entsteht erst beim Betreten."
            )
            append("Kacheln (tx,ty) sind lokal und beginnen bei 0. Alles auf Deutsch.")
        }

        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, user))
        // 8192: the starting area (12 terrain rows, buildings, props) is the
        // largest single answer of the game – 4096 would be tight.
        val schema = Schemas.storySynthesis()
        val raw = LlmClient.chat(context, system, turns, maxTokens = 8192, schema = schema)
        val error = try {
            return build(LlmClient.extractJson(raw), base)
        } catch (e: Exception) {
            e
        }
        // One retry with error feedback.
        Log.w(TAG, "Erste Story-Antwort unbrauchbar (${error.message})")
        val retryTurns = turns +
            LlmClient.Turn(LlmClient.Turn.ROLE_ASSISTANT, raw) +
            LlmClient.Turn(
                LlmClient.Turn.ROLE_USER,
                "Deine Antwort war ungültig (${error.message}). Antworte erneut, exakt nach Schema, nur JSON.",
            )
        return try {
            val raw2 = LlmClient.chat(context, system, retryTurns, maxTokens = 8192, schema = schema)
            build(LlmClient.extractJson(raw2), base, goalFallback = true)
        } catch (e: Exception) {
            // Both answers are paid for: if the first one only lacked the goal,
            // it plays with a substitute – better than no story at all.
            runCatching { build(LlmClient.extractJson(raw), base, goalFallback = true) }.getOrNull()
                ?: throw withSchemaHint(context, schema, e)
        }
    }

    /** Adds the reason to content errors if the request was made without an enforced schema. */
    private fun withSchemaHint(context: Context, schema: JSONObject, error: Exception): Exception {
        if (error !is ContentValidator.ValidationException) return error
        val reason = LlmClient.rejectionReason(context, schema) ?: return error
        return ContentValidator.ValidationException("${error.message}; Schema abgelehnt: ${reason.take(120)}")
    }

    /**
     * Builds the world from the answer. [goalFallback] = true invents a missing
     * goal item instead of discarding the answer.
     */
    private fun build(response: JSONObject, base: Frame.BaseStory, goalFallback: Boolean = false): GameSave {
        val json = ResponseReader.unwrap(response, "startgebiet")
        val areaJson = ResponseReader.field(json, "startgebiet") as? JSONObject
            ?: throw ContentValidator.ValidationException(
                "Feld 'startgebiet' fehlt, erhalten: ${ResponseReader.fields(response)}"
            )

        val world = WorldState()
        world.outdoor = OutdoorMap()

        val goalItem = ResponseReader.item(ResponseReader.field(json, "zielItem", "zielObjekt", "zielGegenstand"), world)
            ?: (if (goalFallback) ResponseReader.item(FALLBACK_GOAL, world) else null)
            ?: throw ContentValidator.ValidationException(
                "Feld 'zielItem' fehlt oder hat keinen Namen, erhalten: ${ResponseReader.fields(json)}"
            )
        goalItem.holder = HOLDER_HIDDEN
        world.addItem(goalItem)

        // buildParcel registers the parcel with its buildings/NPCs/items itself.
        val start = ContentValidator.buildParcel(areaJson, world, gx = 0, gy = 0)
        // At least one building – the room flow must stay reachable.
        if (start.buildingIds.isEmpty()) {
            createFallbackHut(world, start)
        }

        // Starting inventory (max 2)
        json.optJSONArray("startInventar")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 2)) {
                ResponseReader.item(arr.opt(i), world)?.let { item ->
                    item.holder = Item.HOLDER_INVENTORY
                    world.addItem(item)
                }
            }
        }

        val title = json.optString("titel").ifBlank { base.title }.take(60)
        world.story = Story(
            title = title,
            premise = json.optString("praemisse").take(600),
            tone = json.optString("ton").take(40),
            secretGoal = SecretGoal(
                type = GoalType.BESITZE_ITEM,
                goalId = goalItem.id,
                paraphrase = json.optString("zielUmschreibung").take(200),
            ),
            baseStory = base.id,
        )
        world.addFact("Geschichte „$title“ beginnt in ${start.id} ${start.name}")

        // Start position: a free, walkable tile near the parcel centre
        val startTile = findStartTile(world, start)

        return GameSave(
            name = title,
            world = world,
            roomId = GameSave.PLACE_OUTDOORS,
            ptx = startTile.first,
            pty = startTile.second,
            playerLook = ContentValidator.buildLook(json.optJSONObject("spielerAussehen")),
        )
    }

    /** Emergency hut in case the AI placed no buildings (central, with a margin). */
    private fun createFallbackHut(world: WorldState, parcel: Parcel) {
        val outdoor = world.outdoor ?: return
        val g = Limits.PARCEL
        val hut = Building(
            id = world.nextId("b"),
            name = "Windschiefe Hütte",
            tx = parcel.originTx() + g / 2 - 1,
            ty = parcel.originTy() + g / 2 - 2,
            w = 2,
            h = 2,
            style = BuildingStyle.HUETTE,
        )
        // Clear the footprint and entrance (props give way, terrain becomes grass)
        parcel.props.removeAll { p -> hut.covers(p.tx, p.ty) || hut.doorTile() == p.tx to p.ty }
        for (y in hut.ty until hut.ty + hut.h) {
            for (x in hut.tx until hut.tx + hut.w) {
                parcel.setTerrainLocal(x - parcel.originTx(), y - parcel.originTy(), Terrain.GRAS)
            }
        }
        val dt = hut.doorTile()
        parcel.setTerrainLocal(dt.first - parcel.originTx(), dt.second - parcel.originTy(), Terrain.GRAS)
        outdoor.buildings[hut.id] = hut
        parcel.buildingIds.add(hut.id)
    }

    /** Walkable tile near the parcel centre (not on a building door). */
    private fun findStartTile(world: WorldState, parcel: Parcel): Pair<Int, Int> {
        val outdoor = world.outdoor
        val g = Limits.PARCEL
        val cx = parcel.originTx() + g / 2
        val cy = parcel.originTy() + g / 2
        fun suitable(tx: Int, ty: Int): Boolean =
            outdoor != null && outdoor.walkable(tx, ty) &&
                outdoor.buildingDoorAt(tx, ty) == null
        if (suitable(cx, cy)) return cx to cy
        for (r in 1..g) {
            for (ty in (cy - r)..(cy + r)) {
                for (tx in (cx - r)..(cx + r)) {
                    if (suitable(tx, ty)) return tx to ty
                }
            }
        }
        return cx to cy
    }

    private const val TAG = "LlmAdventure"

    /** Goal item in case the AI names none even when asked again ("name: description"). */
    private const val FALLBACK_GOAL = "Das verschollene Kleinod: Niemand weiß, wie es aussieht. Du wirst es erkennen."

    /** Holder value of the goal item that has not been placed yet. */
    const val HOLDER_HIDDEN = "versteckt"
}
