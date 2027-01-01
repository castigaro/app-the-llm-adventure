package com.appsonar.thellmadventure.audio

/**
 * Mischt Musik und Dauerklänge zu einem fortlaufenden Stereostrom: Neues
 * blendet ein, Altes blendet aus, nichts reißt ab. Reine Rechnung ohne
 * Android; abgespielt wird das Ergebnis vom [MusicDirector].
 */
class Mischer {

    private class Spur(val id: String, val pcm: ShortArray, val musik: Boolean, var ziel: Float, var laut: Float = 0f) {
        var pos = 0
        val frames get() = pcm.size / 2
    }

    private val spuren = ArrayList<Spur>()
    private var gesamt = 0f
    private var daempfung = 1f

    /** Zielwerte; der Mischer fährt sie weich an. */
    @Volatile var musikLautstaerke = 0f
    @Volatile var umgebungLautstaerke = 0f
    @Volatile var gedaempft = false
    @Volatile var ausblenden = false

    /** true, wenn nach [ausblenden] nichts mehr zu hören ist. */
    val verstummt: Boolean @Synchronized get() = ausblenden && gesamt <= 0f

    val musikId: String? @Synchronized get() = spuren.lastOrNull { it.musik && it.ziel > 0f }?.id

    /** Wechselt zur Musik [id]; [pcm] null beendet sie nur. */
    @Synchronized
    fun musik(id: String?, pcm: ShortArray?) {
        if (id != null && id == musikId) return
        spuren.forEach { if (it.musik) it.ziel = 0f }
        if (id == null || pcm == null || pcm.size < 2) return
        // Läuft das Stück noch aus, holen wir es zurück, statt es doppelt zu spielen.
        spuren.firstOrNull { it.musik && it.id == id }?.let { it.ziel = 1f; spuren.remove(it); spuren.add(it); return }
        spuren.add(Spur(id, pcm, musik = true, ziel = 1f))
    }

    /** Stellt einen Dauerklang auf [laut] (0 = aus); [pcm] wird nur beim ersten Mal gebraucht. */
    @Synchronized
    fun umgebung(klang: Dauerklang, laut: Float, pcm: ShortArray?) {
        val da = spuren.firstOrNull { !it.musik && it.id == klang.name }
        if (da != null) da.ziel = laut
        else if (laut > 0f && pcm != null && pcm.size >= 2) spuren.add(Spur(klang.name, pcm, musik = false, ziel = laut))
    }

    /** Alle Dauerklänge, die nicht in [behalten] stehen, klingen aus. */
    @Synchronized
    fun umgebungNur(behalten: Set<Dauerklang>) {
        spuren.forEach { s -> if (!s.musik && behalten.none { it.name == s.id }) s.ziel = 0f }
    }

    /** Füllt [out] (verschränkt links/rechts) mit den nächsten Samples. */
    @Synchronized
    fun fuellen(out: ShortArray) {
        val frames = out.size / 2
        val mix = FloatArray(out.size)
        val musikLaut = musikLautstaerke
        val umgebungLaut = umgebungLautstaerke
        for (s in spuren) {
            val tempo = 1f / (Klang.RATE * if (s.musik) MUSIK_BLENDE else UMGEBUNG_BLENDE)
            val stufe = if (s.musik) musikLaut else umgebungLaut
            for (i in 0 until frames) {
                s.laut = if (s.laut < s.ziel) minOf(s.ziel, s.laut + tempo) else maxOf(s.ziel, s.laut - tempo)
                // Sinuskurve: beim Überblenden bleibt die Summe gleich laut.
                val g = Klang.sin1(s.laut * 0.25f) * stufe / 32768f
                mix[i * 2] += s.pcm[s.pos * 2] * g
                mix[i * 2 + 1] += s.pcm[s.pos * 2 + 1] * g
                if (++s.pos >= s.frames) s.pos = 0
            }
        }
        spuren.removeAll { it.ziel <= 0f && it.laut <= 0f }

        val dampfZiel = if (gedaempft) DUCK_FACTOR else 1f
        val gesamtZiel = if (ausblenden) 0f else 1f
        for (i in 0 until frames) {
            daempfung += (dampfZiel - daempfung).coerceIn(-DAEMPF_TEMPO, DAEMPF_TEMPO)
            gesamt += (gesamtZiel - gesamt).coerceIn(-GESAMT_TEMPO, GESAMT_TEMPO)
            val g = daempfung * gesamt * 32767f
            out[i * 2] = (mix[i * 2] * g).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (mix[i * 2 + 1] * g).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    companion object {
        /** So weit tritt alles zurück, solange die Sprachausgabe spricht. */
        const val DUCK_FACTOR = 0.3f
        const val MUSIK_BLENDE = 2.4f
        const val UMGEBUNG_BLENDE = 1.2f
        private const val DAEMPF_TEMPO = 1f / (Klang.RATE * 0.25f)
        private const val GESAMT_TEMPO = 1f / (Klang.RATE * 0.18f)
    }
}
