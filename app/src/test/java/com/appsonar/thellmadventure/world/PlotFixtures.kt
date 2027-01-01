package com.appsonar.thellmadventure.world

import org.json.JSONArray
import org.json.JSONObject

/**
 * A solvable four-stage plot around a lighthouse, once as model and once in
 * the German form of the synthesis answer. Stage 2 has two ways, stage 3
 * needs a planned recipe with a tool, the goal lies behind a door lock that
 * the reward of stage 3 opens, and one secret hides background knowledge.
 */
object PlotFixtures {

    fun plot(): Plot = Plot(
        elements = listOf(
            PlotElement("G1", ElementKind.ITEM, "Leuchtstein", "Er speichert das Licht.", ItemRole.GOAL),
            PlotElement("G2", ElementKind.ITEM, "Leere Laterne", "Verbeult, aber dicht.", ItemRole.INGREDIENT),
            PlotElement("G3", ElementKind.ITEM, "Lampenöl", "Riecht nach Fisch.", ItemRole.INGREDIENT),
            PlotElement("G4", ElementKind.ITEM, "Feuerstein", "Schlägt Funken.", ItemRole.TOOL),
            PlotElement("G5", ElementKind.ITEM, "Gefüllte Laterne", "Bereit zu brennen.", ItemRole.KEY),
            PlotElement("G6", ElementKind.ITEM, "Rostiger Schlüssel", "Für eine schwere Tür.", ItemRole.KEY),
            PlotElement("F1", ElementKind.CHARACTER, "Alte Fischerin", "Sie hat den Turm noch brennen sehen."),
            PlotElement("W1", ElementKind.KNOWLEDGE, "Signalfolge", "Drei kurz, einmal lang."),
            PlotElement("W2", ElementKind.KNOWLEDGE, "Die Meuterei", "Der Wärter hat die Meuterer verraten."),
            PlotElement("X1", ElementKind.OBJECT, "Leuchtfeuer", "Die kalte Feuerschale oben im Turm."),
            PlotElement("O1", ElementKind.PLACE, "Turmkammer", "Die Kammer unter dem Feuer."),
        ),
        locks = listOf(
            Lock("L1", LockKind.DOOR, "Tür des Leuchtturms", listOf(Block.Use("G6", "L1")), listOf("G1")),
            Lock("L2", LockKind.CONTAINER, "Versiegelte Flasche", listOf(Block.Use("G4", "L2")), listOf("W2")),
        ),
        recipes = listOf(PlotRecipe("R1", listOf("G2", "G3"), "G4", "G5")),
        stages = listOf(
            Stage(
                "S1", "Angespült", "Finde etwas, das Licht halten kann.",
                ways = listOf(Way(listOf(Block.Own("G2")))),
                rewards = listOf(Reward.GiveItem("G6")),
                hints = listOf(Hint("W1", "F1")),
            ),
            Stage(
                "S2", "Das Signal", "Finde heraus, wie man dem Turm ein Zeichen gibt.",
                ways = listOf(Way(listOf(Block.Learn("W1"))), Way(listOf(Block.Own("G3"), Block.Own("G6")))),
                rewards = listOf(Reward.RevealPlace("O1")),
                hints = emptyList(),
            ),
            Stage(
                "S3", "Licht im Turm", "Bring das Leuchtfeuer zum Brennen.",
                ways = listOf(Way(listOf(Block.Craft("R1"), Block.Use("G5", "X1")))),
                rewards = listOf(Reward.OpenLock("L1")),
                hints = emptyList(),
            ),
            Stage(
                "S4", "Der Stein", "Nimm an dich, was das Licht bewahrt.",
                ways = listOf(Way(listOf(Block.Own("G1")))),
                rewards = emptyList(),
                hints = emptyList(),
            ),
        ),
        secrets = listOf(Secret("H1", "Die Flaschenpost", "L2")),
        finale = Finale("G1", "Halte den Leuchtstein ins Licht.", "X1"),
        start = listOf("G4"),
    )

    /** The same plot as the synthesis writes it (schema `Schemas.plan`). */
    fun planJson(): JSONObject = JSONObject().apply {
        put("elemente", JSONArray().apply {
            put(element("G1", "gegenstand", "Leuchtstein", "ziel"))
            put(element("G2", "gegenstand", "Leere Laterne", "zutat"))
            put(element("G3", "gegenstand", "Lampenöl", "zutat"))
            put(element("G4", "gegenstand", "Feuerstein", "werkzeug"))
            put(element("G5", "gegenstand", "Gefüllte Laterne", "schluessel"))
            put(element("G6", "gegenstand", "Rostiger Schlüssel", "schluessel"))
            put(element("F1", "figur", "Alte Fischerin", ""))
            put(element("W1", "wissen", "Signalfolge", ""))
            put(element("W2", "wissen", "Die Meuterei", ""))
            put(element("X1", "objekt", "Leuchtfeuer", ""))
            put(element("O1", "ort", "Turmkammer", ""))
        })
        put("schloesser", JSONArray().apply {
            put(lock("L1", "tuer", "Tür des Leuchtturms", "benutze:G6@L1", "G1"))
            put(lock("L2", "behaelter", "Versiegelte Flasche", "benutze:G4@L2", "W2"))
        })
        put("rezepte", JSONArray().put(JSONObject().apply {
            put("id", "R1"); put("zutaten", JSONArray().put("G2").put("G3")); put("werkzeug", "G4"); put("ergebnis", "G5")
        }))
        put("etappen", JSONArray().apply {
            put(stage("Angespült", listOf(listOf("besitze:G2")), listOf("gib:G6"), listOf("W1" to "F1")))
            put(stage("Das Signal", listOf(listOf("erfahre:W1"), listOf("besitze:G3", "besitze:G6")), listOf("enthuelle:O1"), emptyList()))
            put(stage("Licht im Turm", listOf(listOf("werke:R1", "benutze:G5@X1")), listOf("oeffne:L1"), emptyList()))
            put(stage("Der Stein", listOf(listOf("besitze:G1")), emptyList(), emptyList()))
        })
        put("geheimnisse", JSONArray().put(JSONObject().put("id", "H1").put("titel", "Die Flaschenpost").put("schloss", "L2")))
        put("finale", JSONObject().put("ziel", "G1").put("handlung", "Halte den Leuchtstein ins Licht.").put("zielObjekt", "X1"))
        put("start", JSONArray().put("G4"))
    }

    private fun element(id: String, kind: String, name: String, role: String) = JSONObject().apply {
        put("id", id); put("art", kind); put("name", name); put("beschreibung", "$name, wie er im Buche steht."); put("rolle", role)
    }

    private fun lock(id: String, kind: String, name: String, opener: String, content: String) = JSONObject().apply {
        put("id", id); put("art", kind); put("name", name)
        put("oeffner", JSONArray().put(opener)); put("inhalt", JSONArray().put(content))
    }

    private fun stage(title: String, ways: List<List<String>>, rewards: List<String>, hints: List<Pair<String, String>>) =
        JSONObject().apply {
            put("titel", title)
            put("ziel", "Ziel von $title.")
            put("wege", JSONArray().also { arr -> ways.forEach { arr.put(JSONArray(it)) } })
            put("belohnung", JSONArray(rewards))
            put("hinweise", JSONArray().also { arr ->
                hints.forEach { (knowledge, source) -> arr.put(JSONObject().put("wissen", knowledge).put("quelle", source)) }
            })
        }
}
