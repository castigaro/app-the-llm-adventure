package com.appsonar.thellmadventure.world

/**
 * The fixed FRAME of the game: the three base stories with their hidden
 * intake questions. The questions are disguised as in-fiction moments – the
 * player does not notice that they are configuring their story right now.
 * The answer tags feed into the story synthesis and mix a new story from the
 * motif subset, which is then fixed for the session.
 */
object Frame {

    class IntakeOption(val label: String, val tag: String)

    class IntakeQuestion(val text: String, val options: List<IntakeOption>)

    class BaseStory(
        val id: String,
        val title: String,
        val subtitle: String,
        /** Setting card for the synthesis prompt. */
        val settingCard: String,
        /** Motif subset ("partial stories") the synthesis mixes from. */
        val motifs: List<String>,
        val intake: List<IntakeQuestion>,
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
            intake = listOf(
                IntakeQuestion(
                    "Die Welle hat dich an Land gespült. Was hältst du noch umklammert?",
                    listOf(
                        IntakeOption("Ein rostiges Entermesser", "kämpferisch"),
                        IntakeOption("Das Logbuch des Käpt'ns", "rätselnd"),
                        IntakeOption("Einen zwitschernden Kompass", "wunderlich"),
                    ),
                ),
                IntakeQuestion(
                    "Aus dem Dickicht ruft eine Stimme deinen Namen. Du …",
                    listOf(
                        IntakeOption("rufst zurück", "gesellig"),
                        IntakeOption("duckst dich ins Schilf", "vorsichtig"),
                        IntakeOption("gehst dem Klang nach", "neugierig"),
                    ),
                ),
                IntakeQuestion(
                    "Die Sonne sinkt. Wovon träumst du am Feuer?",
                    listOf(
                        IntakeOption("Von Gold, das niemandem fehlt", "schatzsuche"),
                        IntakeOption("Von einem Hafen, der Heimat heißt", "heimkehr"),
                        IntakeOption("Von einer offenen Rechnung", "vergeltung"),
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
            intake = listOf(
                IntakeQuestion(
                    "Der Funkspruch knackt: „Wen sollen wir wecken?“ Du flüsterst …",
                    listOf(
                        IntakeOption("„Die Technikerin.“", "praktisch"),
                        IntakeOption("„Den Botaniker.“", "behutsam"),
                        IntakeOption("„Die Kommandantin.“", "entschlossen"),
                    ),
                ),
                IntakeQuestion(
                    "Im Korridor flackert das Licht. Zuerst prüfst du …",
                    listOf(
                        IntakeOption("die Luftwerte", "vorsichtig"),
                        IntakeOption("das Stationslogbuch", "rätselnd"),
                        IntakeOption("die Werkzeugkiste", "praktisch"),
                    ),
                ),
                IntakeQuestion(
                    "Hinter dem Bullauge hängt die Erde. Was fühlst du?",
                    listOf(
                        IntakeOption("Heimweh", "heimkehr"),
                        IntakeOption("Ruhe", "gelassen"),
                        IntakeOption("Trotz", "eigensinnig"),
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
            intake = listOf(
                IntakeQuestion(
                    "Der Aufzugknopf glüht. Welche Richtung ruft dich?",
                    listOf(
                        IntakeOption("Nach oben", "ehrgeizig"),
                        IntakeOption("Nach unten", "geheimnisvoll"),
                        IntakeOption("Der Knopf ohne Zahl", "wunderlich"),
                    ),
                ),
                IntakeQuestion(
                    "In deinem Briefkasten liegt heute …",
                    listOf(
                        IntakeOption("ein Schlüssel ohne Anhänger", "neugierig"),
                        IntakeOption("eine Rechnung mit falschem Namen", "rätselnd"),
                        IntakeOption("das Foto einer Tür", "entschlossen"),
                    ),
                ),
                IntakeQuestion(
                    "Die Nachbarin nickt dir zu. Du …",
                    listOf(
                        IntakeOption("grüßt freundlich", "gesellig"),
                        IntakeOption("fragst nach dem 13. Stock", "direkt"),
                        IntakeOption("tust, als sähst du nichts", "vorsichtig"),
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
