package com.appsonar.thellmadventure.background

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
 * Weaves a story independently of any screen: rotating, minimizing or leaving
 * does not cancel the expensive AI call. The finished world is on disk as a
 * save right away; whoever is watching learns of it via [state].
 */
object StoryWeaver {

    /** What is to be woven – enough to try it again. */
    data class Job(val base: Frame.BaseStory, val answers: List<Frame.IntakeAnswer>)

    sealed interface State {
        data object Idle : State
        data class Weaving(val job: Job) : State
        data class Done(val saveId: String) : State
        data class Failed(val job: Job, val reason: Throwable) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Overridable for tests. */
    internal var synthesis: (Context, Job) -> GameSave =
        { context, job -> StorySynthApi.synthesize(context, job.base, job.answers) }

    /** Starts weaving; if something is already running, that one stays. */
    @Synchronized
    fun start(context: Context, job: Job) {
        if (_state.value is State.Weaving) return
        val app = context.applicationContext
        _state.value = State.Weaving(job)
        scope.launch {
            _state.value = runCatching {
                AiService.during(app) { synthesis(app, job) }.also { SaveStore.add(app, it) }
            }.fold({ State.Done(it.id) }, { State.Failed(job, it) })
        }
    }

    /** The result has arrived (or is no longer needed). A running job stays untouched. */
    @Synchronized
    fun acknowledge() {
        if (_state.value !is State.Weaving) _state.value = State.Idle
    }
}
