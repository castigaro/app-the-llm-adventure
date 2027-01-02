package com.appsonar.thellmadventure.api

import android.content.Context
import android.util.Log
import com.appsonar.common.llm.LlmRequestParams
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.MinimalPlot
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.game.PlotNames
import com.appsonar.thellmadventure.game.PlotPlacer
import com.appsonar.thellmadventure.game.PlotValidator
import com.appsonar.thellmadventure.gen.ContentValidator
import com.appsonar.thellmadventure.gen.PlotReader
import com.appsonar.thellmadventure.gen.ResponseReader
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.BuildingStyle
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.Frame
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.OutdoorMap
import com.appsonar.thellmadventure.world.Parcel
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.SecretGoal
import com.appsonar.thellmadventure.world.Story
import com.appsonar.thellmadventure.world.Terrain
import com.appsonar.thellmadventure.world.WorldState
import org.json.JSONObject

/**
 * The story synthesis at game start: ONE call turns the base story + the
 * intake answers into a new story – title, premise, the plot ("roter
 * Faden"), secret goal item, player appearance, starting inventory and the
 * starting area (the first outdoor parcel with at least one building). Story
 * and plot are then fixed for the whole session.
 *
 * The plot is proven solvable by the [PlotValidator]. If the answer or its
 * plot is unusable, the model is asked once more with the reasons; a story
 * whose plot still fails plays with the [MinimalPlot] around its goal item.
 *
 * The goal item is the finale's goal element. It is first held as
 * "versteckt" (hidden) and only placed in the world by a later generation
 * (Parcel-/RoomGenApi) – this keeps the goal machine-checkable without it
 * lying in the starting area. The goal type stays [GoalType.BESITZE_ITEM]
 * until places are built for the plot and a finale target can be bound.
 */
object StorySynthApi {

    fun synthesize(context: Context, base: Frame.BaseStory, answers: List<Frame.IntakeAnswer>): GameSave {
        val tier = PlannerTier.of(LlmClient.activeModel(context))
        val system = buildString {
            appendLine(
                "Du bist der Spielleiter eines deutschsprachigen, prozeduralen Adventures. " +
                    "Du erschaffst eine neue Geschichte aus einer Basis-Story und den Antworten " +
                    "des Spielers und spinnst dazu den roten Faden der ganzen Partie: einen festen, " +
                    "lösbaren Plan. Antworte NUR mit einem JSON-Objekt nach dem vereinbarten Schema, " +
                    "ohne Erklärtext."
            )
            appendLine(Frame.catalogText())
        }
        val user = buildString {
            appendLine("BASIS-STORY: ${base.title} – ${base.settingCard}")
            appendLine("MOTIV-SUBSET (mische 1-2 davon ein): ${base.motifs.joinToString("; ")}")
            appendLine("ANTWORTEN DES SPIELERS (aus verdeckten Fragen; jede Richtung soll im roten Faden spürbar werden):")
            answers.forEach { appendLine("- Frage: „${it.question}“ Antwort: „${it.answer}“ Richtung: ${it.direction}") }
            appendLine()
            appendLine("Erschaffe:")
            appendLine("- titel: klingender Titel der neuen Geschichte")
            appendLine("- praemisse: 2-4 Sätze, worum es geht")
            appendLine("- ton: 1-3 Wörter Stimmung")
            appendLine("- plan: der rote Faden, Regeln unten")
            appendLine(
                "- zielItem: das geheime Zielobjekt = das Element aus plan.finale.ziel, gleicher Name " +
                    "(wird später in der Welt versteckt; der Spieler gewinnt, wenn er es besitzt)"
            )
            appendLine("- zielUmschreibung: 1 Satz, warum dieses Objekt das Ziel ist")
            appendLine("- spielerAussehen: Aussehen der Spielfigur aus dem Katalog")
            appendLine("- startInventar: 0-2 Gegenstände, die der Spieler zu Beginn trägt – die Gegenstände aus plan.start, gleiche Namen")
            appendLine(
                "- startgebiet: die erste Außenparzelle (gelaende = ${Limits.PARCEL} Zeilen à " +
                    "${Limits.PARCEL} Zeichen: g Gras, w Weg, s Sand, e Erde, b Blumen, ~ Wasser, f Fels; " +
                    "Zeile 1 = Nordkante). Setze 1-${Limits.MAX_BUILDINGS} Gebäude (Grundriss 2-3 × 2-3, " +
                    "Tür an der Südseite) – ihr Inneres entsteht erst beim Betreten. Im Startgebiet ist nichts " +
                    "verschlossen, alle planId bleiben leer: die Elemente des Plans platziert das Spiel später."
            )
            appendLine("Kacheln (tx,ty) sind lokal und beginnen bei 0. Alles auf Deutsch.")
            appendLine()
            append(planRules(tier))
        }

        val turns = listOf(LlmClient.Turn(LlmClient.Turn.ROLE_USER, user))
        val schema = Schemas.storySynthesis()
        val prompt = LlmClient.Prompt(system)
        val raw = LlmClient.chat(context, ModelRoles.Role.PLANNER, prompt, turns, MAX_TOKENS, schema, LlmRequestParams.Effort.HIGH)
        val first = runCatching { build(LlmClient.extractJson(raw), base) }
        first.getOrNull()?.takeIf { it.plotErrors.isEmpty() }?.let { return it.save }

        // One retry with error feedback: the reason of the unusable story or the findings on the plot.
        val feedback = first.exceptionOrNull()?.let { "Deine Antwort war ungültig (${it.message})." }
            ?: "Dein Plan (plan) ist so nicht lösbar: ${first.getOrThrow().plotErrors.take(MAX_FEEDBACK).joinToString("; ")}."
        Log.w(TAG, "Erste Story-Antwort unbrauchbar: $feedback")
        val retryTurns = turns +
            LlmClient.Turn(LlmClient.Turn.ROLE_ASSISTANT, raw) +
            LlmClient.Turn(
                LlmClient.Turn.ROLE_USER,
                "$feedback Antworte erneut mit der vollständigen Antwort, exakt nach Schema, nur JSON.",
            )
        val second = runCatching {
            val raw2 = LlmClient.chat(context, ModelRoles.Role.PLANNER, prompt, retryTurns, MAX_TOKENS, schema, LlmRequestParams.Effort.HIGH)
            build(LlmClient.extractJson(raw2), base, goalFallback = true)
        }
        // Both answers are paid for: a usable story beats no story, its plot is already valid or minimal.
        (second.getOrNull() ?: first.getOrNull())?.let { built ->
            if (built.plotErrors.isNotEmpty()) {
                Log.e(TAG, "Plan auch im zweiten Versuch unlösbar, Minimalplan: ${built.plotErrors.joinToString("; ").take(400)}")
            }
            return built.save
        }
        // If the first answer only lacked the goal, it plays with a substitute.
        runCatching { build(LlmClient.extractJson(raw), base, goalFallback = true) }.getOrNull()?.let { return it.save }
        val error = second.exceptionOrNull() as? Exception ?: IllegalStateException(second.exceptionOrNull())
        throw withSchemaHint(context, schema, error)
    }

    /** The rules for the plan in the prompt, scoped by the planner tier. */
    internal fun planRules(tier: PlannerTier): String = buildString {
        appendLine("PLAN (der rote Faden; er steht danach fest, das Spiel führt ihn und prüft ihn auf Lösbarkeit):")
        appendLine(
            "- elemente: jede Rolle der Geschichte einmal, mit eindeutiger id und eindeutigem name (höchstens 40 Zeichen). " +
                "art: gegenstand (rolle: ziel, schluessel, werkzeug, zutat oder kram), figur (kennt etwas, hilft oder hindert), " +
                "wissen (beschreibung = was man erfährt), ort (ein Gebiet oder Raum), objekt (ein Ding in der Welt, an dem man " +
                "etwas benutzt); rolle nur bei Gegenständen, sonst leer. Elemente sind Rollen, keine festen Orte – die Welt " +
                "platziert sie später passend. IDs: G1… Gegenstände, F1… Figuren, W1… Wissen, O1… Orte, X1… Objekte, " +
                "L1… Schlösser, R1… Rezepte, H1… Geheimnisse."
        )
        appendLine(
            "- etappen: genau ${tier.stages}, nacheinander zu lösen. titel: 2-4 Wörter. ziel: 1 Satz als Hinweis, ohne die " +
                "Lösung zu verraten. wege: 1-${tier.maxWays} verschiedene Lösungswege, jeder eine Liste von Bausteinen, die " +
                "alle nötig sind: \"besitze:G1\", \"benutze:G1@X1\" (Gegenstand an einem Objekt oder Schloss), " +
                "\"erfahre:W1\", \"werke:R1\". belohnung: \"oeffne:L1\", \"gib:G2\", \"enthuelle:O1\", \"erfahre:W2\". " +
                "hinweise: {wissen, quelle} – welche Figur, welches Objekt oder welcher Gegenstand das Wissen verrät " +
                "(ab dieser Etappe)."
        )
        appendLine(
            "- schloesser: art gebaeude, tuer oder behaelter; oeffner: Bausteine wie oben (bevorzugt ein gefundener oder " +
                "gebauter Schlüssel, ein Werkzeug am Schloss oder Wissen); inhalt: nie leer – Gegenstände, Wissen oder Orte dahinter."
        )
        appendLine(
            "- rezepte: genau 2 verschiedene zutaten → 1 ergebnis (ein Gegenstand, der ein Rätsel löst); werkzeug: ein " +
                "Gegenstand, der dafür nötig ist und erhalten bleibt, sonst null. Zutaten werden verbraucht, außer sie " +
                "haben die rolle werkzeug – mindestens eine Zutat ist kein Werkzeug, und was verbraucht ist, braucht " +
                "keine spätere Etappe und kein später nötiges Schloss mehr."
        )
        appendLine(
            "- geheimnisse: 1-${PlotValidator.MAX_SECRETS} optionale Nebenrätsel mit eigenem Schloss (schloss = dessen id), " +
                "fürs Finale nicht nötig; ihr Lohn ist der Schlossinhalt (Hintergrundwissen, seltener Gegenstand, Abkürzung)."
        )
        appendLine(
            "- finale: ziel = id des Zielgegenstands (rolle ziel, dasselbe Ding wie zielItem), handlung = die letzte " +
                "Handlung in 1 Satz, zielObjekt = id eines Objekts, an dem das Ziel benutzt wird, oder null."
        )
        appendLine("- start: ids der Elemente, die der Spieler von Beginn an hat oder weiß.")
        append(
            "LÖSBARKEIT: Jede Etappe muss aus Start, frei in der Welt liegenden Elementen und den Belohnungen früherer " +
                "Etappen lösbar sein. Was in einem Schloss liegt, eine Belohnung oder ein Rezeptergebnis ist, gibt es erst " +
                "danach. Wissen braucht immer eine Quelle (Hinweis, Belohnung, Schlossinhalt oder Start). Nichts " +
                "Verschlossenes ist leer oder unöffenbar. Nutze die Bausteine abwechslungsreich; geschicktes Kombinieren " +
                "(werke) ist erwünscht."
        )
    }

    /** Adds the reason to content errors if the request was made without an enforced schema. */
    private fun withSchemaHint(context: Context, schema: JSONObject, error: Exception): Exception {
        if (error !is ContentValidator.ValidationException) return error
        val reason = LlmClient.rejectionReason(context, schema) ?: return error
        return ContentValidator.ValidationException("${error.message}; Schema abgelehnt: ${reason.take(120)}")
    }

    /** A built world; with [plotErrors] it plays with the minimal plot instead of the answer's. */
    private class Built(val save: GameSave, val plotErrors: List<String>)

    /**
     * Builds the world from the answer. [goalFallback] = true invents a missing
     * goal item instead of discarding the answer. Story errors throw; plot
     * errors are returned, the world then carries the [MinimalPlot].
     */
    private fun build(response: JSONObject, base: Frame.BaseStory, goalFallback: Boolean = false): Built {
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

        val save = GameSave(
            name = title,
            world = world,
            roomId = GameSave.PLACE_OUTDOORS,
            ptx = startTile.first,
            pty = startTile.second,
            playerLook = ContentValidator.buildLook(json.optJSONObject("spielerAussehen")),
        )

        val (plot, plotErrors) = readPlot(json, goalItem)
        attach(save, plot ?: MinimalPlot.build(goalItem.name, goalItem.description), goalItem)
        return Built(save, plotErrors)
    }

    /** The plot of the answer if it is valid, otherwise null and the reasons. */
    private fun readPlot(json: JSONObject, goalItem: Item): Pair<Plot?, List<String>> {
        val plotJson = ResponseReader.field(json, "plan", "roterFaden") as? JSONObject
            ?: return null to listOf("Feld 'plan' fehlt, erhalten: ${ResponseReader.fields(json)}")
        val read = PlotReader.read(plotJson)
        val plot = read.plot ?: return null to read.errors
        // The goal element IS the goal item: same name, one thing in the world.
        plot.element(plot.finale.goalId)?.takeIf { it.kind == ElementKind.ITEM }?.let { goal ->
            goal.name = goalItem.name
            if (goalItem.description.isNotBlank()) goal.description = goalItem.description
        }
        val errors = read.errors + PlotValidator.validate(plot)
        return (if (errors.isEmpty()) plot else null) to errors
    }

    /** Binds goal and start elements and gives the world its plot. */
    private fun attach(save: GameSave, plot: Plot, goalItem: Item) {
        val world = save.world
        plot.bindings[plot.finale.goalId] = goalItem.id
        plot.start.filter { it != plot.finale.goalId }.mapNotNull(plot::element).forEach { element ->
            when (element.kind) {
                ElementKind.ITEM -> {
                    val carried = world.inventory().firstOrNull {
                        it.id !in plot.bindings.values && PlotNames.matches(element.name, it.name)
                    } ?: Item(
                        id = world.nextId("i"),
                        name = element.name.take(40),
                        description = element.description.take(160),
                        icon = IconSpec.derived(element.name),
                        holder = Item.HOLDER_INVENTORY,
                    ).also(world::addItem)
                    plot.bindings[element.id] = carried.id
                }
                ElementKind.KNOWLEDGE -> {
                    plot.progress.learned.add(element.id)
                    plot.progress.sources[element.id] = PlotEngine.START_SOURCE
                }
                else -> Unit
            }
        }
        world.plot = plot
        world.outdoor?.parcels?.values?.firstOrNull()?.let { PlotPlacer.bindStartArea(save, it) }
        PlotEngine.observe(save)
        PlotEngine.drainNotices(save)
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

    /** Story, start area and plot: the largest single answer of the game. */
    private const val MAX_TOKENS = 12288

    /** Plot findings sent back to the model at most. */
    private const val MAX_FEEDBACK = 12

    /** Goal item in case the AI names none even when asked again ("name: description"). */
    private const val FALLBACK_GOAL = "Das verschollene Kleinod: Niemand weiß, wie es aussieht. Du wirst es erkennen."

    /** Holder value of the goal item that has not been placed yet. */
    const val HOLDER_HIDDEN = Item.HOLDER_HIDDEN
}
