package com.appsonar.thellmadventure.api

import android.content.Context
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.StateDigest
import com.appsonar.thellmadventure.gen.ResponseReader
import com.appsonar.thellmadventure.gen.ContentValidator
import com.appsonar.thellmadventure.world.Frame
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONObject

/**
 * Parcel generation on entering a fog edge: ONE call invents the 12×12
 * terrain behind it, matching the story and the world so far (digest).
 * The seam edges of all existing neighbours are passed to the AI verbatim
 * (continue paths/water); but only the validator makes the seam reliable –
 * playability never depends on the AI. The pattern (one attempt, one retry
 * with error feedback) matches RoomGenApi.
 */
object ParcelGenApi {

    /** Result: the new parcel (already manifested and registered). */
    fun generate(context: Context, save: GameSave, gx: Int, gy: Int): Parcel {
        val world = save.world
        val goalItem = world.story?.secretGoal?.goalId?.let { world.items[it] }
        val goalUnplaced = goalItem?.holder == StorySynthApi.HOLDER_HIDDEN
        val forcePlace = goalUnplaced && world.placeCount() >= Limits.MAX_PLACES - 2

        val system = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen, prozeduralen Adventures. " +
                    "Der Spieler betritt unerforschtes Land am Rand der Außenkarte; du erfindest die " +
                    "12×12-Parzelle dahinter — passend zur Story, im Ton der Welt, mit Verweisen auf " +
                    "Bestehendes wo sinnvoll. Antworte NUR mit einem JSON-Objekt nach dem vereinbarten Schema."
            )
            appendLine(Frame.catalogText())
            appendLine()
            appendLine(StateDigest.build(save))
        }
        val user = buildString {
            appendLine("Der Spieler betritt unerforschtes Land: die Parzelle am Raster ($gx,$gy).")
            val seams = seamLines(world, gx, gy)
            if (seams.isNotEmpty()) {
                appendLine("NAHTKANTEN (fortsetzen — Wege/Wasser nicht abrupt enden lassen):")
                seams.forEach { appendLine("  $it") }
            }
            appendLine(
                "gelaende: genau ${Limits.PARCEL} Zeilen à ${Limits.PARCEL} Zeichen " +
                    "(g Gras, w Weg, s Sand, e Erde, b Blumen, ~ Wasser, f Fels). " +
                    "Zeile 1 ist die Nordkante, Zeichen 1 die Westkante."
            )
            appendLine(
                "gebaeude: 0-${Limits.MAX_BUILDINGS} Gebäude (Grundriss 2-3 × 2-3, tx/ty lokal 0..${Limits.PARCEL - 1}, " +
                    "Tür an der Südseite). Das Innere entsteht erst beim Betreten."
            )
            appendLine("requisiten/figuren: tx/ty ebenfalls lokal 0..${Limits.PARCEL - 1}, nur auf begehbarem Gelände.")
            appendLine("fakt: EIN knapper Satz, was dieses Gebiet zur Geschichte beiträgt.")
            if (goalUnplaced && world.placeCount() + 1 >= Limits.GOAL_MIN_PLACES) {
                appendLine(
                    "Das geheime Zielobjekt ${goalItem!!.id} (${goalItem.name}) ist noch nicht versteckt. " +
                        if (forcePlace) "Verstecke es JETZT hier: setze zielHier auf true."
                        else "Setze zielHier auf true, wenn es hier gut versteckt wäre (nicht zu früh)."
                )
            } else {
                appendLine("zielHier: immer false.")
            }
            append("musikNeu: optional eine kurze, sanfte Melodie für dieses Gebiet (oder null).")
        }

        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, user))
        // 8192: 12 terrain rows + buildings + props (all fields required in the
        // schema) easily exceed 2048 tokens.
        val raw = LlmClient.chat(context, system, turns, maxTokens = 8192, schema = Schemas.parcelGeneration())
        return try {
            build(LlmClient.extractJson(raw), save, gx, gy, goalItem, forcePlace)
        } catch (e: Exception) {
            if (e is LlmClient.ApiException && !e.message.orEmpty().startsWith("Antwort nicht lesbar")) throw e
            val retryTurns = turns +
                LlmClient.Turn(LlmClient.Turn.ROLE_ASSISTANT, raw) +
                LlmClient.Turn(
                    LlmClient.Turn.ROLE_USER,
                    "Deine Antwort war ungültig (${e.message}). Antworte erneut, exakt nach Schema, nur JSON.",
                )
            val raw2 = LlmClient.chat(context, system, retryTurns, maxTokens = 8192, schema = Schemas.parcelGeneration())
            build(LlmClient.extractJson(raw2), save, gx, gy, goalItem, forcePlace)
        }
    }

    /** The edges of existing neighbours as literal strings for the prompt. */
    private fun seamLines(world: WorldState, gx: Int, gy: Int): List<String> {
        val outdoor = world.outdoor ?: return emptyList()
        val g = Limits.PARCEL
        val lines = mutableListOf<String>()
        outdoor.parcelAt(gx - 1, gy)?.let { p ->
            val edge = (0 until g).map { p.terrainLocal(g - 1, it).symbol }.joinToString("")
            lines.add("WEST-Kante deiner Parzelle grenzt an ${p.id} „${p.name}“ (deren Ostkante): \"$edge\"")
        }
        outdoor.parcelAt(gx + 1, gy)?.let { p ->
            val edge = (0 until g).map { p.terrainLocal(0, it).symbol }.joinToString("")
            lines.add("OST-Kante deiner Parzelle grenzt an ${p.id} „${p.name}“ (deren Westkante): \"$edge\"")
        }
        outdoor.parcelAt(gx, gy - 1)?.let { p ->
            val edge = (0 until g).map { p.terrainLocal(it, g - 1).symbol }.joinToString("")
            lines.add("NORD-Kante deiner Parzelle grenzt an ${p.id} „${p.name}“ (deren Südkante): \"$edge\"")
        }
        outdoor.parcelAt(gx, gy + 1)?.let { p ->
            val edge = (0 until g).map { p.terrainLocal(it, 0).symbol }.joinToString("")
            lines.add("SÜD-Kante deiner Parzelle grenzt an ${p.id} „${p.name}“ (deren Nordkante): \"$edge\"")
        }
        return lines
    }

    private fun build(
        json: JSONObject,
        save: GameSave,
        gx: Int,
        gy: Int,
        goalItem: Item?,
        forcePlace: Boolean,
    ): Parcel {
        val world = save.world
        // Without an enforced schema the parcel sometimes sits directly at the top level.
        val parcelJson = ResponseReader.field(json, "parzelle") as? JSONObject
            ?: json.takeIf { ResponseReader.field(it, "gelaende") != null }
            ?: throw ContentValidator.ValidationException("Feld 'parzelle' fehlt, erhalten: ${ResponseReader.fields(json)}")

        // buildParcel registers the parcel with its buildings/NPCs/items itself.
        val parcel = ContentValidator.buildParcel(parcelJson, world, gx, gy)

        // Hide the goal item if wanted or forced – with the same hard guard
        // against a premature game end as for rooms.
        val goalHereAllowed =
            json.optBoolean("zielHier", false) && world.placeCount() >= Limits.GOAL_MIN_PLACES
        if (goalItem != null && goalItem.holder == StorySynthApi.HOLDER_HIDDEN &&
            (goalHereAllowed || forcePlace)
        ) {
            placeGoalItem(world, parcel, goalItem)
        }

        json.optJSONObject("musikNeu")?.let { melJson ->
            ContentValidator.buildMelody(melJson, world)?.let { spec ->
                world.melodies[spec.id] = spec
                parcel.melodyId = spec.id
            }
        }

        json.optString("fakt").takeIf { it.isNotBlank() }?.let { world.addFact(it.take(140)) }
        world.addFact("${parcel.id} ${parcel.name} aufgedeckt am Raster ($gx,$gy)")
        return parcel
    }

    /** Hides the goal item in a container prop of the new parcel. */
    private fun placeGoalItem(world: WorldState, parcel: Parcel, goalItem: Item) {
        val container = parcel.props.firstOrNull { it.itemId == null && it.type in RoomGenApi.CONTAINER_TYPES }
            ?: parcel.props.firstOrNull { it.itemId == null }
            ?: createFallbackContainer(world, parcel)
        container.itemId = goalItem.id
        goalItem.holder = Item.holderProp(container.id)
        world.addFact("${goalItem.id} ruht nun in ${container.id} (${parcel.id})")
    }

    private fun createFallbackContainer(world: WorldState, parcel: Parcel): Prop {
        val outdoor = world.outdoor
        val g = Limits.PARCEL
        var tile = parcel.originTx() + g / 2 to parcel.originTy() + g / 2
        outer@ for (ly in 1 until g - 1) {
            for (lx in 1 until g - 1) {
                val tx = parcel.originTx() + lx
                val ty = parcel.originTy() + ly
                val free = parcel.terrainLocal(lx, ly).walkable &&
                    parcel.props.none { it.tx == tx && it.ty == ty } &&
                    outdoor?.buildings?.values?.none { it.covers(tx, ty) || it.doorTile() == tx to ty } != false
                if (free) {
                    tile = tx to ty
                    break@outer
                }
            }
        }
        val prop = Prop(
            id = world.nextId("p"),
            type = PropType.KISTE,
            tx = tile.first,
            ty = tile.second,
            name = "Unscheinbare Kiste",
            colorSlot = 6,
        )
        parcel.props.add(prop)
        return prop
    }
}
