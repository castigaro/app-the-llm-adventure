package com.appsonar.thellmadventure.world

import org.json.JSONArray
import org.json.JSONObject

/**
 * The fixed FRAME of the game: the three base stories with their setting,
 * motifs and fixed intake questions. The intake questions are disguised as
 * in-fiction moments – the player does not notice that they are configuring
 * their story right now. Normally the AI writes the questions per run
 * (`IntakeApi`); the fixed ones here are the fallback. Question, chosen
 * answer and its direction feed into the story synthesis, which then fixes
 * the story and its plot for the session.
 */
object Frame {

    /** One answer; [direction] says what choosing it means for the story. */
    data class IntakeOption(val label: String, val direction: String) {
        fun toJson(): JSONObject = JSONObject().put("label", label).put("direction", direction)

        companion object {
            fun fromJson(json: JSONObject): IntakeOption? {
                val label = json.optString("label").takeIf { it.isNotBlank() } ?: return null
                return IntakeOption(label, json.optString("direction"))
            }
        }
    }

    data class IntakeQuestion(val text: String, val options: List<IntakeOption>) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("text", text)
            put("options", JSONArray().also { arr -> options.forEach { arr.put(it.toJson()) } })
        }

        companion object {
            fun fromJson(json: JSONObject): IntakeQuestion? {
                val text = json.optString("text").takeIf { it.isNotBlank() } ?: return null
                val options = mutableListOf<IntakeOption>()
                json.optJSONArray("options")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { IntakeOption.fromJson(it)?.let(options::add) }
                }
                return if (options.isEmpty()) null else IntakeQuestion(text, options)
            }

            fun listToJson(questions: List<IntakeQuestion>): String =
                JSONArray().also { arr -> questions.forEach { arr.put(it.toJson()) } }.toString()

            fun listFromJson(text: String?): List<IntakeQuestion>? {
                if (text.isNullOrBlank()) return null
                val arr = runCatching { JSONArray(text) }.getOrNull() ?: return null
                return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::fromJson) }
            }
        }
    }

    /** What the player answered, verbatim – the synthesis reads all three parts. */
    data class IntakeAnswer(val question: String, val answer: String, val direction: String) {
        fun toJson(): JSONObject = JSONObject().put("question", question).put("answer", answer).put("direction", direction)

        companion object {
            fun of(question: IntakeQuestion, option: IntakeOption) =
                IntakeAnswer(question.text, option.label, option.direction)

            fun listToJson(answers: List<IntakeAnswer>): String =
                JSONArray().also { arr -> answers.forEach { arr.put(it.toJson()) } }.toString()

            fun listFromJson(text: String?): List<IntakeAnswer> {
                if (text.isNullOrBlank()) return emptyList()
                val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
                return (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let {
                        IntakeAnswer(it.optString("question"), it.optString("answer"), it.optString("direction"))
                    }
                }
            }
        }
    }

    class BaseStory(
        val id: String,
        val title: String,
        val subtitle: String,
        /** Setting card for the intake and synthesis prompts. */
        val settingCard: String,
        /** Motif subset ("partial stories") the synthesis mixes from. */
        val motifs: List<String>,
        /** Fixed intake questions, used when the AI cannot write its own. */
        val fixedIntake: List<IntakeQuestion>,
    )

    val BASE_STORIES: List<BaseStory> = listOf(
        BaseStory(
            id = "pirateninsel",
            title = "Pirateninsel",
            subtitle = "Gestrandet zwischen Palmen, Wracks und alten Flüchen.",
            settingCard = "Eine abgelegene Pirateninsel: Strände, Dschungel, Schmugglerhöhlen, " +
                "ein halb versunkenes Wrack. Salz, Teer und Geheimnisse in der Luft. " +
                "Technik-Level: Segelzeit. Stimmung zwischen Abenteuer und leiser Melancholie.",
            motifs = listOf(
                "eine Meuterei, die nie aufgeklärt wurde",
                "eine Karte, die sich selbst verändert",
                "ein Seeungeheuer, das Angst vor etwas hat",
                "Schmuggler mit einem seltsamen Ehrenkodex",
                "ein Leuchtfeuer, das niemand anzündet",
            ),
            fixedIntake = listOf(
                IntakeQuestion(
                    "Die Welle hat dich an Land gespült. Was hältst du noch umklammert?",
                    listOf(
                        IntakeOption("Ein rostiges Entermesser", "Die Geschichte wird kämpferisch: Gefahren stellen sich offen in den Weg und wollen mutig bestanden werden."),
                        IntakeOption("Das Logbuch des Käpt'ns", "Die Geschichte wird rätselhaft: alte Aufzeichnungen und Spuren führen Schritt für Schritt weiter."),
                        IntakeOption("Einen zwitschernden Kompass", "Die Geschichte wird wunderlich: Dinge mit eigenem Willen zeigen den Weg."),
                    ),
                ),
                IntakeQuestion(
                    "Aus dem Dickicht ruft eine Stimme deinen Namen. Du …",
                    listOf(
                        IntakeOption("rufst zurück", "Verbündete und Gespräche tragen die Geschichte; Figuren helfen gern weiter."),
                        IntakeOption("duckst dich ins Schilf", "Vorsicht zahlt sich aus: Beobachten und Verbergen öffnen Wege."),
                        IntakeOption("gehst dem Klang nach", "Neugier wird belohnt: Entdeckungen abseits der Wege bringen die Geschichte voran."),
                    ),
                ),
                IntakeQuestion(
                    "Die Sonne sinkt. Wovon träumst du am Feuer?",
                    listOf(
                        IntakeOption("Von Gold, das niemandem fehlt", "Das Ziel ist ein verborgener Schatz, den es zu heben gilt."),
                        IntakeOption("Von einem Hafen, der Heimat heißt", "Das Ziel ist der Weg von der Insel nach Hause."),
                        IntakeOption("Von einer offenen Rechnung", "Das Ziel ist, ein altes Unrecht aufzudecken und zu begleichen."),
                    ),
                ),
            ),
        ),
        BaseStory(
            id = "mondstation",
            title = "Mondstation",
            subtitle = "Allein erwacht in einer stillen Station über der Erde.",
            settingCard = "Eine Forschungsstation auf dem Mond: Korridore, Labore, Hydroponik, " +
                "ein Funkraum mit toten Lampen. Draußen Staub und Sterne. " +
                "Technik-Level: nahe Zukunft. Stimmung zwischen Staunen und sanfter Unruhe.",
            motifs = listOf(
                "eine KI, die höflich lügt",
                "ein Gewächshaus, das nachts wächst",
                "eine Crew, die nie eingecheckt hat",
                "ein Signal von der dunklen Seite",
                "ein Vorrat, der für zwei reicht — du bist allein",
            ),
            fixedIntake = listOf(
                IntakeQuestion(
                    "Der Funkspruch knackt: „Wen sollen wir wecken?“ Du flüsterst …",
                    listOf(
                        IntakeOption("„Die Technikerin.“", "Technik und Reparaturen stehen im Mittelpunkt; eine Technikerin spielt eine Rolle."),
                        IntakeOption("„Den Botaniker.“", "Leben und Wachstum stehen im Mittelpunkt; ein Botaniker spielt eine Rolle."),
                        IntakeOption("„Die Kommandantin.“", "Verantwortung und Entscheidungen stehen im Mittelpunkt; eine Kommandantin spielt eine Rolle."),
                    ),
                ),
                IntakeQuestion(
                    "Im Korridor flackert das Licht. Zuerst prüfst du …",
                    listOf(
                        IntakeOption("die Luftwerte", "Vorsicht zahlt sich aus: Die Station ist verletzlich, Sicherheit geht vor."),
                        IntakeOption("das Stationslogbuch", "Die Geschichte wird rätselhaft: Logbücher und Aufzeichnungen verbergen die Wahrheit."),
                        IntakeOption("die Werkzeugkiste", "Praktisches Handeln führt weiter: Dinge werden repariert und zu Neuem verbunden."),
                    ),
                ),
                IntakeQuestion(
                    "Hinter dem Bullauge hängt die Erde. Was fühlst du?",
                    listOf(
                        IntakeOption("Heimweh", "Das Ziel ist die Rückkehr zur Erde."),
                        IntakeOption("Ruhe", "Die Geschichte bleibt gelassen und staunend; das Ziel ist ein stilles Geheimnis der Station."),
                        IntakeOption("Trotz", "Die Geschichte wird eigensinnig: Das Ziel ist, sich gegen einen falschen Befehl zu behaupten."),
                    ),
                ),
            ),
        ),
        BaseStory(
            id = "hochhaus",
            title = "Hochhaus",
            subtitle = "Ein Haus ohne oberstes Stockwerk. Du kennst nur deins.",
            settingCard = "Ein endloses Hochhaus: Flure mit Zeitungsstapeln, ein launischer " +
                "Aufzug, Türen mit Nummern, die nicht zählen wollen. " +
                "Technik-Level: Gegenwart mit Rissen. Stimmung: Alltagsmagie, leicht unheimlich, warmherzig.",
            motifs = listOf(
                "ein Stockwerk, das nur dienstags existiert",
                "eine Hausverwaltung, die niemand je sah",
                "Briefe, die vor dem Absender ankommen",
                "ein Nachbar, der Erinnerungen tauscht",
                "der 13. Stock, den alle leugnen",
            ),
            fixedIntake = listOf(
                IntakeQuestion(
                    "Der Aufzugknopf glüht. Welche Richtung ruft dich?",
                    listOf(
                        IntakeOption("Nach oben", "Der Weg führt hinauf: Ehrgeiz und das Unerreichte ganz oben im Haus."),
                        IntakeOption("Nach unten", "Der Weg führt hinab: Keller, Fundamente und die alten Geheimnisse des Hauses."),
                        IntakeOption("Der Knopf ohne Zahl", "Die Geschichte wird wunderlich: Stockwerke und Türen, die es nicht geben dürfte."),
                    ),
                ),
                IntakeQuestion(
                    "In deinem Briefkasten liegt heute …",
                    listOf(
                        IntakeOption("ein Schlüssel ohne Anhänger", "Ein Schlüssel ohne passende Tür wird zum Faden der Geschichte."),
                        IntakeOption("eine Rechnung mit falschem Namen", "Eine Verwechslung von Namen wird zum Rätsel der Geschichte."),
                        IntakeOption("das Foto einer Tür", "Eine bestimmte Tür im Haus wird zum Ziel der Geschichte."),
                    ),
                ),
                IntakeQuestion(
                    "Die Nachbarin nickt dir zu. Du …",
                    listOf(
                        IntakeOption("grüßt freundlich", "Nachbarn sind Verbündete; Gespräche bringen die Geschichte voran."),
                        IntakeOption("fragst nach dem 13. Stock", "Die Geschichte steuert geradewegs auf den 13. Stock zu."),
                        IntakeOption("tust, als sähst du nichts", "Vorsicht zahlt sich aus: Nicht jeder im Haus meint es gut."),
                    ),
                ),
            ),
        ),
    )

    fun baseStory(id: String): BaseStory =
        BASE_STORIES.firstOrNull { it.id == id } ?: BASE_STORIES.first()

    /** Catalog description for the system prompts (what the AI may choose). */
    fun catalogText(): String = buildString {
        appendLine("KATALOG (nur daraus wählen, Werte kleingeschrieben):")
        appendLine("Requisiten-Typen: " + PropType.values().joinToString(", ") { it.name.lowercase() })
        appendLine("Paletten: " + Palette.values().joinToString(", ") { it.name.lowercase() })
        appendLine("Icon-Motive: " + IconArchetype.values().joinToString(", ") { it.name.lowercase() })
        appendLine("Icon-Materialien: " + IconMaterial.values().joinToString(", ") { it.name.lowercase() })
        appendLine(
            "Wähle je Gegenstand das Motiv, das ihm am ähnlichsten sieht; " +
                "leuchtet nur für magische/aktive Dinge, abgenutzt für altes/beschädigtes."
        )
        appendLine("Körperformen: " + BodyShape.values().joinToString(", ") { it.name.lowercase() })
        appendLine("Kopfbedeckungen: " + Headgear.values().joinToString(", ") { it.name.lowercase() })
        appendLine("Zustände: " + PROP_STATES.joinToString(", "))
        appendLine("Farb-Slots: 0..7, Wände: n, o, s, w")
        append(
            "Raumgröße ${Limits.MIN_ROOM_W}..${Limits.MAX_ROOM_W} × " +
                "${Limits.MIN_ROOM_H}..${Limits.MAX_ROOM_H} Kacheln, " +
                "max ${Limits.MAX_PROPS} Requisiten, max ${Limits.MAX_NPCS} Figuren, " +
                "${Limits.MIN_DOORS}..${Limits.MAX_DOORS} Türen je Raum."
        )
    }
}
