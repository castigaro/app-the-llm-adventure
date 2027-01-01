package com.appsonar.thellmadventure.hintergrund

import android.content.Context
import com.appsonar.thellmadventure.api.StorySynthApi
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.world.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Webt eine Geschichte unabhängig von jedem Bildschirm: Drehen, Minimieren oder
 * Verlassen brechen den teuren KI-Aufruf nicht ab. Die fertige Welt liegt sofort
 * als Spielstand auf der Platte; wer gerade zusieht, erfährt es über [stand].
 */
object StoryWeber {

    /** Was gewebt werden soll — genug, um es erneut zu versuchen. */
    data class Auftrag(val basis: Frame.BaseStory, val tags: List<String>)

    sealed interface Stand {
        data object Ruht : Stand
        data class Webt(val auftrag: Auftrag) : Stand
        data class Fertig(val saveId: String) : Stand
        data class Gescheitert(val auftrag: Auftrag, val grund: Throwable) : Stand
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _stand = MutableStateFlow<Stand>(Stand.Ruht)
    val stand: StateFlow<Stand> = _stand.asStateFlow()

    /** Für Tests überschreibbar. */
    internal var synthese: (Context, Auftrag) -> GameSave =
        { context, auftrag -> StorySynthApi.synthesize(context, auftrag.basis, auftrag.tags) }

    /** Beginnt zu weben; läuft schon etwas, bleibt es dabei. */
    @Synchronized
    fun starten(context: Context, auftrag: Auftrag) {
        if (_stand.value is Stand.Webt) return
        val app = context.applicationContext
        _stand.value = Stand.Webt(auftrag)
        scope.launch {
            _stand.value = runCatching {
                KiDienst.waehrend(app) { synthese(app, auftrag) }.also { SaveStore.add(app, it) }
            }.fold({ Stand.Fertig(it.id) }, { Stand.Gescheitert(auftrag, it) })
        }
    }

    /** Das Ergebnis ist angekommen (oder wird nicht mehr gebraucht). Laufendes bleibt unberührt. */
    @Synchronized
    fun quittieren() {
        if (_stand.value !is Stand.Webt) _stand.value = Stand.Ruht
    }
}
