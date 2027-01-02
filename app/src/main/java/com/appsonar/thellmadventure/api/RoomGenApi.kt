package com.appsonar.thellmadventure.api

import android.content.Context
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.PlotPlacer
import com.appsonar.thellmadventure.game.StateDigest
import com.appsonar.thellmadventure.gen.ResponseReader
import com.appsonar.thellmadventure.gen.ContentValidator
import com.appsonar.thellmadventure.gen.PlanTags
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Frame
import com.appsonar.thellmadventure.world.Interiors
import com.appsonar.thellmadventure.world.Room
import org.json.JSONObject

/**
 * Room generation on passing through an undiscovered door: ONE call invents
 * the room behind it, matching the story and the world so far (digest).
 * The room manifests permanently; the door is wired and the back door is
 * enforced. The room realises the plot elements the [PlotPlacer] chooses
 * ("PLATZIERE HIER"); behind an opened plot lock that is the lock's content.
 */
object RoomGenApi {

    /** Result: the new room (already manifested and wired). */
    fun generate(context: Context, save: GameSave, originRoom: Room, door: Door): Room {
        val user = buildString {
            appendLine(
                "Der Spieler durchschreitet die Tür „${door.label}“ (Wand ${door.wall.name}) " +
                    "von ${originRoom.id} ${originRoom.name}."
            )
            append("Erfinde den Raum dahinter (raum). ")
        }
        val behind = save.world.doorKey(originRoom.id, door)
        val building = Interiors.buildingOf(save.world, originRoom.id)
        val allowed = Interiors.newDoorsAllowed(save.world, building, door)
        return request(context, save, user + doorRule(allowed), behind, allowed) { json, tags ->
            build(json, save, origin = originRoom to door, outside = null, tags, allowed).also {
                door.targetRoomId = it.id
                save.world.addFact("${it.id} ${it.name} entdeckt hinter ${originRoom.id}.${door.wall.name}")
            }
        }
    }

    /**
     * Interior of a building on the outdoor map: the back door to the outside
     * is enforced on the south wall (target `welt:<buildingId>`); deeper doors
     * lead as usual into further, freshly generated rooms.
     */
    fun generateInterior(context: Context, save: GameSave, building: Building): Room {
        val user = buildString {
            appendLine(
                "Der Spieler betritt das Gebäude „${building.name}“ " +
                    "(${building.style.name.lowercase()}, ${building.w}×${building.h} Grundriss) von draußen."
            )
            append(
                "Erfinde den Innenraum (raum), passend zum Äußeren. Die Tür nach draußen liegt an der " +
                    "Südwand und existiert bereits. "
            )
        }
        val allowed = Interiors.newDoorsAllowed(save.world, building, null)
        return request(context, save, user + doorRule(allowed), building.id, allowed) { json, tags ->
            build(json, save, origin = null, outside = building, tags, allowed).also {
                building.targetRoomId = it.id
                save.world.addFact("${it.id} ${it.name} – das Innere von ${building.id} (${building.name})")
            }
        }
    }

    /** How many doors into the unknown the new room may have – a building is not a labyrinth. */
    private fun doorRule(allowed: Int): String = when {
        allowed == Int.MAX_VALUE -> "Mindestens eine weitere Tür darf ins Ungewisse führen.\n"
        allowed <= 0 -> "Dies ist der letzte Raum dieses Gebäudes: keine Tür ins Ungewisse, nur die zurück.\n"
        else -> "Das Gebäude hat noch Platz für $allowed weitere Räume: höchstens $allowed Türen ins Ungewisse.\n"
    }

    /** Shared flow: build the prompt, one attempt, one retry with feedback. */
    private fun request(
        context: Context,
        save: GameSave,
        userIntro: String,
        behind: String,
        allowed: Int,
        buildFrom: (JSONObject, PlanTags) -> Room,
    ): Room {
        val placements = PlotPlacer.nextBindings(save, PlotPlacer.PlaceKind.ROOM, behind, newDoorsAllowed = allowed)

        val system = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen, prozeduralen Adventures. " +
                    "Der Spieler betritt unentdecktes Gebiet; du erfindest den Raum dahinter – " +
                    "passend zur Story, im Ton der Welt, mit Verweisen auf Bestehendes wo sinnvoll. " +
                    "Antworte NUR mit einem JSON-Objekt nach dem vereinbarten Schema."
            )
            appendLine(Frame.catalogText())
            appendLine(PLACE_RULE)
            appendLine()
            append(StateDigest.header(save))
        }
        // The planner at low effort: the engine already guarantees the plot placements and
        // checks every place, so a thinking pass would only make each door wait longer.
        val prompt = LlmClient.Prompt(system, StateDigest.body(save))
        val user = buildString {
            append(userIntro)
            appendLine("fakt: EIN knapper Satz, was dieser Raum zur Geschichte beiträgt.")
            PlotPlacer.promptLines(placements, PlotPlacer.PlaceKind.ROOM).takeIf { it.isNotEmpty() }?.let(::appendLine)
            append("musikNeu: optional eine kurze, sanfte Melodie für diesen Raum (oder null).")
        }

        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, user))
        val raw = LlmClient.chat(context, ModelRoles.Role.PLANNER, prompt, turns, maxTokens = 4096, schema = Schemas.roomGeneration())
        return try {
            buildFrom(LlmClient.extractJson(raw), PlotPlacer.tags(save, placements))
        } catch (e: Exception) {
            if (e is LlmClient.ApiException && !e.message.orEmpty().startsWith("Antwort nicht lesbar")) throw e
            val retryTurns = turns +
                LlmClient.Turn(LlmClient.Turn.ROLE_ASSISTANT, raw) +
                LlmClient.Turn(
                    LlmClient.Turn.ROLE_USER,
                    "Deine Antwort war ungültig (${e.message}). Antworte erneut, exakt nach Schema, nur JSON.",
                )
            val raw2 = LlmClient.chat(context, ModelRoles.Role.PLANNER, prompt, retryTurns, maxTokens = 4096, schema = Schemas.roomGeneration())
            buildFrom(LlmClient.extractJson(raw2), PlotPlacer.tags(save, placements))
        }
    }

    private fun build(
        json: JSONObject,
        save: GameSave,
        origin: Pair<Room, Door>?,
        outside: Building?,
        tags: PlanTags,
        allowed: Int,
    ): Room {
        val world = save.world
        // Without an enforced schema the room sometimes sits directly at the top level.
        val roomJson = ResponseReader.field(json, "raum") as? JSONObject
            ?: json.takeIf { ResponseReader.field(it, "tueren", "requisiten") != null }
            ?: throw ContentValidator.ValidationException("Feld 'raum' fehlt, erhalten: ${ResponseReader.fields(json)}")

        val room = ContentValidator.buildRoom(
            roomJson, world,
            origin = origin,
            outsideId = outside?.let { "$WORLD_PREFIX${it.id}" },
            tags = tags,
            maxNewDoors = allowed,
        )
        world.addRoom(room)
        PlotPlacer.settle(save, PlotPlacer.Place.InRoom(room), tags)

        // Melody (playback from phase 5 on; the data manifests already now)
        json.optJSONObject("musikNeu")?.let { melJson ->
            ContentValidator.buildMelody(melJson, world)?.let { spec ->
                world.melodies[spec.id] = spec
                room.melodyId = spec.id
            }
        }

        json.optString("fakt").takeIf { it.isNotBlank() }?.let { world.addFact(it.take(140)) }
        return room
    }

    /** The rule for every place prompt: promise only what exists. */
    internal const val PLACE_RULE =
        "Hinweise, Andeutungen und Beschriftungen nur auf Dinge, die es gibt: Elemente des roten Fadens, die schon " +
            "stehen oder hier platziert werden, und Dinge aus dem Zustand unten. Füllinhalte versprechen nichts. " +
            "Höchstens EIN Hinweis-Ding (Schild, Notiz, Inschrift) je Ort, nie ein Hinweis, den es anderswo schon " +
            "gibt (siehe Zustand und Fakten), und ein Hinweis sagt, wo das Gesuchte zu finden ist."

    /** Prefix of a door target that leads outside: `welt:<buildingId>`. */
    const val WORLD_PREFIX = "welt:"
}
