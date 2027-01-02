# The LLM Adventure

Ein isometrisches Android-Adventure, das sich **während des Spielens selbst
erschafft**. KI und Mensch bauen die Welt gemeinsam: Räume, Figuren,
Gegenstände, Rätsel und ihre Lösungen entstehen erst beim Spielen — und
bleiben dann bestehen. Jede Partie ist anders.

## Idee

Es gibt eine schlichte Ausgangsbasis (ein isometrischer Raum). Jede Tür ins
Ungewisse öffnet einen Raum, den die KI **im Moment des Durchschreitens**
erfindet und der sich danach dauerhaft manifestiert. Der Spieler tippt nie
freien Text — die KI erzeugt in Echtzeit auswählbare Antwortmöglichkeiten.
Sie filtert dabei nach Sinnhaftigkeit: Es ist **nicht möglich, das Spiel
durch eigene Eingaben kaputtzumachen**.

Zu Beginn wählt man eine von drei Grundstorys (Pirateninsel, Mondstation,
Hochhaus). Die KI stellt dazu drei bis vier verdeckte, als In-Fiction-Momente
getarnte Fragen; jede Antwort lenkt die Geschichte in eine andere Richtung.
Aus den Antworten spinnt sie eine neue Geschichte mit einem **geheimen Ziel**
und einem **roten Faden**: einem festen Plan aus Etappen, der für die ganze
Partie gilt. Das Spiel – nicht die KI – führt diesen Faden, prüft ihn vorab
auf Lösbarkeit und schaltet die Etappen weiter.

## Bausteine

- **Isometrischer Renderer mit Kamera** — Räume dürfen größer als das Display
  sein und werden gescrollt (Ein-Finger-Ziehen schwenkt, ⌖ zentriert).
  Alles ist prozedural gezeichnet, ohne Grafik-Assets, damit die KI Inhalte
  als reine Daten erschaffen kann. Räume haben Material, Lichtquellen und
  Schatten; draußen liegt Nebel über dem, was es noch nicht gibt. „Einfache
  Grafik" in den Spiel-Einstellungen spart Akku auf älteren Geräten.
- **Zwei Sicherheitskanäle** — die KI darf (a) nur vorab freigegebene,
  zustandsgeprüfte Effekte auslösen (Whitelist) und (b) neue Inhalte nur als
  streng gegen ein festes Vokabular validiertes, in den Rahmen geklemmtes
  JSON erschaffen.
- **Roter Faden** – drei bis fünf Etappen mit ein bis drei Lösungswegen
  (Gegenstand besitzen, an einem Objekt benutzen, Wissen erfahren, Rezept
  herstellen), Belohnungen, Hinweisquellen und optionalen Geheimnissen. Neue
  Orte entstehen passend zum Plan: Das Spiel sagt der KI, welche Gegenstände,
  Figuren, Objekte und Schlösser hier ihren Platz haben, und legt sie selbst
  hin, falls die KI sie vergisst.
- **Schlösser nur mit Sinn** – verschlossen sind allein Gebäude, Türen und
  Behälter des Plans. Jedes hat einen Öffner (Schlüssel, Werkzeug, Wissen)
  und einen Inhalt; das Spiel öffnet es, sobald der Öffner angewendet wird.
- **Gespräche mit Plan-Wissen** – Figuren verraten ihr Wissen erst ab ihrer
  Etappe; dieselbe Wahl bringt dieselbe Antwort. Geplante Verwendungen von
  Gegenständen entscheidet das Spiel, die KI erzählt nur.
- **Werkbank mit zwei Plätzen** – nur geplante Rezepte gelingen, ohne
  KI-Aufruf; Werkzeuge bleiben erhalten. Alles andere passt nicht, mit einer
  kurzen Begründung. Aufgesammelte Gegenstände verschwinden aus dem Raum.
- **Tagebuch** – im Spielmenü: geschaffte Etappen, das aktuelle Ziel als
  Hinweis und alles Erfahrene mit seiner Quelle, nie die Lösung.
- **Kompaktes Weltgedächtnis** — der Spielstand wird in der kompaktesten Form
  gehalten, damit die KI tokensparend darauf zugreifen und sich merken kann,
  was es schon gibt.
- **Musik je Raum** — sanfte, datengetriebene „MIDI"-Schleifen; eingebaute
  Melodien plus solche, die die KI zur Laufzeit komponiert. Ein kleiner Synth
  arrangiert sie in Stereo mit Saiten, Flöte, Glocken und Hall.
- **Geräusche je Ort** — Feuer, Wasser, Wind, Vögel oder Grillen, lauter aus
  der Nähe; Schritte klingen nach dem Boden. Auch das ist berechnet, ohne
  Audio-Dateien. Lautstärken getrennt einstellbar.
- **Getrennte Menüs** – App-Menü (Provider/API-Key, Modell für Gespräche,
  Update) auf dem Startbildschirm, Spielmenü (Tagebuch, Speichern, Als neue
  Geschichte sichern, Spiel-Einstellungen, Vollbild) im laufenden Spiel.

## API-Key nötig

Das Spiel lebt von der KI-Generierung — es gibt bewusst **keinen
Offline-Modus**. Ohne hinterlegten Anthropic- oder OpenAI-Key führt der
Spielstart zu einem Einrichtungsbildschirm. Die Key-Verwaltung stammt aus der
gemeinsamen Bibliothek
[`android-apps-common`](https://github.com/castigaro/android-apps-common)
(`com.appsonar.common.llm.ProviderSettings`); der Key bleibt auf dem Gerät,
die geschätzten Kosten werden mitgezählt.

Zwei Modelle desselben Anbieters teilen sich die Arbeit: Der **Planer** (das
in den Provider-Einstellungen gewählte Modell) stellt die Fragen, spinnt
Geschichte und Plan und baut die Orte. Der **Erzähler** spricht für die
Figuren, beurteilt Aktionen und begründet, was an der Werkbank nicht passt –
standardmäßig ein günstiges Modell (Anthropic `claude-haiku-5-5`, OpenAI
`gpt-6-luna`), einstellbar unter „Modell für Gespräche" oder „Wie Planer".

## Speichern

Es kann jederzeit gespeichert werden (Autosave nach jeder Aktion). Der
aktuelle Weltzustand lässt sich außerdem als **neue, wiederspielbare
Geschichte** sichern – der rote Faden beginnt dabei von vorn, unentdeckte
Räume entwickeln sich frisch, sodass sich Durchläufe unterscheiden. Jede
Partie liegt als eigene JSON-Datei unter `files/saves/`.

## Technik

Native Android-App (Kotlin, Gradle KTS, minSdk 26 / compileSdk 34, JDK 17,
ViewBinding). Bindet `:common` über `../android-apps-common/android` ein
(Geschwister-Repo). LLM-Zugriff
per OkHttp direkt gegen die Anthropic- (Messages API) bzw. OpenAI-Endpunkte,
mit optionalen Structured Outputs und tolerantem JSON-Parser als Rückfall:
Lehnt ein Modell das Schema ab, steht es ausgeschrieben im Prompt. Der
gleichbleibende Teil jedes System-Prompts (Rolle, Regeln, Katalog, Geschichte)
steht vorn und wird bei Anthropic zum Zwischenspeichern markiert. Die lange
Synthese mit hohem Denkaufwand kommt gestreamt an. Lange KI-Anfragen laufen
unabhängig vom Bildschirm weiter (`StoryWeaver`, Vordergrund-Dienst
`AiService`) – Drehen und Minimieren brechen nichts ab.

### Tests

JVM-Unit-Tests (JUnit 4 + Robolectric + OkHttp MockWebServer) unter
`app/src/test/`. Ausführen über den Play-Button `the-llm-adventure:test` im
Entwicklungs-Cockpit oder direkt:

```
./gradlew :app:testDebugUnitTest
```

Geprüft werden u. a. die isometrische Mathematik, die Pfadfindung, der
Content-Validator (Clamps, Rücktür-Erzwingung, Begehbarkeit), die
Effekt-Whitelist, der kompakte Zustands-Digest, die API-Anbindung (mit
MockWebServer, Streaming, Modellrollen), der rote Faden (Lösbarkeitsprüfung,
Etappen, Schlösser, Platzierung, ein Durchspiel bis zum Ziel), das Crafting,
die Gespräche, das Tagebuch, die Persistenz, die
Klang-Synthese (Stimmung, nahtlose Schleifen, Überblenden) und — mit Androids
echter Grafikbibliothek — dass jede Requisite, Figur, Farbstimmung und jeder
Baustil gezeichnet wird.

## Lizenz

Copyright © 2026 Torsten Klein

Dieses Projekt steht unter der **GNU Affero General Public License v3.0 oder
später** (AGPL-3.0-or-later), siehe [LICENSE](LICENSE): Wer den Code — auch als
Netzwerkdienst — weiterverwendet oder verändert, muss den Quellcode unter
derselben Lizenz offenlegen. Eine kommerzielle Lizenz ist auf Anfrage möglich.
