package com.appsonar.thellmadventure.background

import android.content.Context
import com.appsonar.thellmadventure.api.IntakeApi
import com.appsonar.thellmadventure.world.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Asks the AI for the intake questions independently of the screen, so that
 * rotating during the short call neither loses nor repeats it. The screen
 * takes the questions over into its saved state and then acknowledges.
 */
object IntakeDrafter {

    sealed interface State {
        data object Idle : State
        data class Drafting(val baseId: String) : State
        data class Ready(val baseId: String, val questions: List<Frame.IntakeQuestion>) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Overridable for tests. */
    internal var drafting: (Context, Frame.BaseStory) -> List<Frame.IntakeQuestion> =
        { context, base -> IntakeApi.generate(context, base) }

    /** Starts drafting for [base]; a running draft for the same story stays. */
    @Synchronized
    fun start(context: Context, base: Frame.BaseStory) {
        val current = _state.value
        if (current is State.Drafting && current.baseId == base.id) return
        val app = context.applicationContext
        _state.value = State.Drafting(base.id)
        scope.launch {
            // IntakeApi never fails; a broken test hook still must not hang the screen.
            val questions = runCatching { drafting(app, base) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: base.fixedIntake
            finish(base.id, questions)
        }
    }

    @Synchronized
    private fun finish(baseId: String, questions: List<Frame.IntakeQuestion>) {
        val current = _state.value
        if (current is State.Drafting && current.baseId == baseId) _state.value = State.Ready(baseId, questions)
    }

    /** The questions were taken over (or are no longer wanted). */
    @Synchronized
    fun acknowledge() {
        _state.value = State.Idle
    }
}
