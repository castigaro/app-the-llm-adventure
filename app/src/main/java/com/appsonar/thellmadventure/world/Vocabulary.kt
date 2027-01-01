package com.appsonar.thellmadventure.world

/**
 * The FIXED vocabulary of the game – the catalog the AI may choose from.
 * Anything outside these enums is discarded by the ContentValidator. This is
 * one half of the security model (the other is the effect whitelist):
 * the AI can CREATE content, but only from known building blocks.
 */

/** Wall sides of a room (north/east/south/west). */
enum class Wall { N, O, S, W }

/**
 * Color mood of a room. Each palette supplies all tones the renderer
 * needs – the AI only chooses the name.
 */
enum class Palette(
    val bgTop: Int, val bgBottom: Int,
    val floorA: Int, val floorB: Int,
    val wallLight: Int, val wallDark: Int,
    val accent: Int,
) {
    ROST(0xFF3A2A22.toInt(), 0xFF1E1512.toInt(), 0xFF8A5A34.toInt(), 0xFF7A4C2A.toInt(), 0xFF9C6B42.toInt(), 0xFF5E3B21.toInt(), 0xFFE0A73C.toInt()),
    STAHL(0xFF2A3440.toInt(), 0xFF161C24.toInt(), 0xFF6E7B8A.toInt(), 0xFF5E6A78.toInt(), 0xFF8494A6.toInt(), 0xFF46525E.toInt(), 0xFF7FC7E8.toInt()),
    SAND(0xFF4A3E2A.toInt(), 0xFF2A2318.toInt(), 0xFFE8D2A0.toInt(), 0xFFD8BE88.toInt(), 0xFFF0E0B8.toInt(), 0xFFB89A64.toInt(), 0xFF1C6E8C.toInt()),
    MOOS(0xFF22321E.toInt(), 0xFF121A10.toInt(), 0xFF2F7D46.toInt(), 0xFF286B3C.toInt(), 0xFF4A9A5E.toInt(), 0xFF1E5730.toInt(), 0xFFE0A73C.toInt()),
    NACHT(0xFF141A2E.toInt(), 0xFF0A0E1A.toInt(), 0xFF2E3550.toInt(), 0xFF272D44.toInt(), 0xFF3E4668.toInt(), 0xFF1E2338.toInt(), 0xFF7FC7E8.toInt()),
    KORALLE(0xFF3E2226.toInt(), 0xFF221214.toInt(), 0xFFB05A50.toInt(), 0xFF9C4C44.toInt(), 0xFFC87468.toInt(), 0xFF7A3A34.toInt(), 0xFFF0E0B8.toInt()),
    EIS(0xFF2A3E46.toInt(), 0xFF16222A.toInt(), 0xFFB8D8E0.toInt(), 0xFFA0C4D0.toInt(), 0xFFD0E8F0.toInt(), 0xFF7AA0B0.toInt(), 0xFF2E4A7A.toInt()),
    PURPUR(0xFF2E1E3A.toInt(), 0xFF180F20.toInt(), 0xFF6E4A8A.toInt(), 0xFF5E3E78.toInt(), 0xFF8A64A8.toInt(), 0xFF44285A.toInt(), 0xFFE0A73C.toInt()),
}

/**
 * Prop types. The PropPainter knows a separate procedural silhouette
 * for each type – there are no image assets.
 */
enum class PropType {
    KISTE, TRUHE, FASS, REGAL, TISCH, STUHL, BETT, OFEN, KAMIN,
    TERMINAL, KONSOLE, HEBEL, ROHR, LAMPE, STATUE, BRUNNEN, KESSEL,
    PFLANZE, KAKTUS, PILZ, KRISTALL, STEIN, TEPPICH, SCHILD, SPIEGEL,
    ALTAR, ANKER, SEIL, LEITER, UHR,
}

/** Allowed state keys on props. */
val PROP_STATES = setOf("offen", "an", "kaputt", "verschlossen")

/**
 * Terrain types of the outdoor world. [symbol] is the code in the row format
 * of the AI responses (12 rows of 12 characters); [colorA]/[colorB] are the
 * two ground tones of the renderer (checkerboard variation as with room floors).
 */
enum class Terrain(val symbol: Char, val walkable: Boolean, val colorA: Int, val colorB: Int) {
    GRAS('g', true, 0xFF3E8E4A.toInt(), 0xFF35803F.toInt()),
    WEG('w', true, 0xFFB89A64.toInt(), 0xFFAA8C58.toInt()),
    SAND('s', true, 0xFFE8D2A0.toInt(), 0xFFD8BE88.toInt()),
    ERDE('e', true, 0xFF8A5A34.toInt(), 0xFF7A4C2A.toInt()),
    BLUMEN('b', true, 0xFF4A9A56.toInt(), 0xFF3E8E4A.toInt()),
    WASSER('~', false, 0xFF2E5A8C.toInt(), 0xFF28507C.toInt()),
    FELS('f', false, 0xFF6E7B8A.toInt(), 0xFF5E6A78.toInt()),
    ;

    companion object {
        fun fromSymbol(symbol: Char?): Terrain? = values().firstOrNull { it.symbol == symbol }
    }
}

/** Building styles for buildings on the outdoor map. */
enum class BuildingStyle { HUETTE, HAUS, TURM, SCHEUNE }

/**
 * Icon silhouettes for items and skills.
 * Legacy vocabulary: new icons choose an [IconArchetype]; the shape is only
 * kept so that saved games stay readable.
 */
enum class IconShape {
    KREIS, RAUTE, FLASCHE, SCHLUESSEL, ZAHNRAD, ROLLE,
    STERN, TROPFEN, SCHILD, WUERFEL, BLITZ, HERZ,
}

/**
 * Detail motifs for item and skill icons. The IconPainter knows a separate,
 * elaborate vector drawing for each motif (style model: Kap Krakenzahn's
 * ItemIconPainter) – the AI only chooses the best-fitting motif.
 */
enum class IconArchetype {
    SCHLUESSEL, FLASCHE, BUCH, SCHRIFTROLLE, WERKZEUG, KLINGE, FACKEL,
    LATERNE, SEIL, HAKEN, ZAHNRAD, KRISTALL, MUENZE, AMULETT, RING,
    KARTE, KOMPASS, HORN, FEDER, KRAUT, PILZ, KNOCHEN, BEUTEL, KRUG,
    SPIEGEL, GLOCKE, STEIN, WUERFEL,
}

/** Material of an icon – determines the base color ramp of the motif. */
enum class IconMaterial(val base: Int) {
    HOLZ(0xFF8A5A34.toInt()),
    EISEN(0xFF6E7B8A.toInt()),
    MESSING(0xFFC9973C.toInt()),
    STEIN(0xFF8E8E96.toInt()),
    GLAS(0xFF9CC8DC.toInt()),
    KRISTALL(0xFF9C7CD8.toInt()),
    STOFF(0xFFB05A50.toInt()),
    KNOCHEN(0xFFE8E0CC.toInt()),
}

/** Body shapes for figures (player and NPCs). */
enum class BodyShape { TRAPEZ, ROBE, BREIT, SCHLANK, RUND, KANTIG }

/** Headgear for figures. */
enum class Headgear { KEINE, HUT, KAPUZE, HELM, KRONE, ANTENNE }

/** Timbres for generated melodies. */
enum class Timbre { WEICH, GLOCKE, ZUPF, ORGEL }

/** Chords with fixed frequencies (pattern from Kap-Krakenzahn's Music.kt). */
enum class Chord(val freqs: DoubleArray) {
    C(doubleArrayOf(261.63, 329.63, 392.00)),
    DM(doubleArrayOf(293.66, 349.23, 440.00)),
    EM(doubleArrayOf(329.63, 392.00, 493.88)),
    F(doubleArrayOf(349.23, 440.00, 523.25)),
    G(doubleArrayOf(392.00, 493.88, 587.33)),
    AM(doubleArrayOf(220.00, 261.63, 329.63)),
}

/** Machine-checkable types of the secret goal. */
enum class GoalType { BESITZE_ITEM, ERREICHE_RAUM, ZUSTAND_GESETZT }

/** Fixed color palette for figures and icons (index = "color slot"). */
val SLOT_COLORS = intArrayOf(
    0xFF9C2B2B.toInt(), // Red
    0xFF2E5A9C.toInt(), // Blue
    0xFF2F7D46.toInt(), // Green
    0xFFE0A73C.toInt(), // Gold
    0xFF6E4A8A.toInt(), // Violet
    0xFF1C6E8C.toInt(), // Teal
    0xFF8A5A34.toInt(), // Brown
    0xFF6E7B8A.toInt(), // Gray
)

/** Basic rules of the frame – the maximum of what is possible. */
object Limits {
    /** Soft cap across parcels AND interiors (growth hint, not a stop). */
    const val MAX_PLACES = 24
    /** The goal object may be hidden only once at least this many places exist. */
    const val GOAL_MIN_PLACES = 6
    const val MIN_ROOM_W = 6
    const val MAX_ROOM_W = 16
    const val MIN_ROOM_H = 4
    const val MAX_ROOM_H = 12
    const val MAX_PROPS = 12
    const val MAX_NPCS = 2
    const val MIN_DOORS = 1
    const val MAX_DOORS = 4
    const val MAX_INVENTORY = 12
    const val MAX_FACTS_DIGEST = 20

    // Outdoor world
    /** Edge length of a parcel in tiles. */
    const val PARCEL = 12
    const val MAX_BUILDINGS = 3
    const val MAX_PROPS_PARCEL = 14
    const val MAX_NPCS_PARCEL = 2
    /** Minimum share of walkable tiles per parcel (no water maze). */
    const val MIN_WALKABLE_SHARE = 0.55f
}
