package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.data.GameSave

/**
 * What the diary shows: the stages done, the goal of the current one as a
 * hint, the knowledge learned with who or what taught it, the secrets
 * uncovered – never a way, a solution or anything of a later stage.
 */
object Diary {

    class Knowledge(val name: String, val text: String, val source: String?)

    class Page(
        val completed: List<String>,
        /** The current stage's goal; null once all stages are done. */
        val currentGoal: String?,
        val allDone: Boolean,
        val knowledge: List<Knowledge>,
        val secrets: List<String>,
    )

    /** The diary page of [save]; null for a world without a plot. */
    fun page(save: GameSave): Page? {
        val plot = save.world.plot ?: return null
        val progress = plot.progress
        return Page(
            completed = progress.completed.mapNotNull { id -> plot.stages.firstOrNull { it.id == id }?.title },
            currentGoal = plot.currentStage()?.goal,
            allDone = plot.allStagesDone,
            knowledge = progress.learned.mapNotNull(plot::element).map {
                Knowledge(it.name, it.description, progress.sources[it.id]?.takeIf { source -> source.isNotBlank() })
            },
            secrets = plot.secrets.filter { it.lockId in progress.opened }.map { it.title },
        )
    }
}
