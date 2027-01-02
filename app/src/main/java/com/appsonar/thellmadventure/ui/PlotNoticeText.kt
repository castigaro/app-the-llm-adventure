package com.appsonar.thellmadventure.ui

import android.content.Context
import com.appsonar.thellmadventure.R
import com.appsonar.thellmadventure.data.DialogMessage
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.PlotNotice
import com.appsonar.thellmadventure.world.RewardSource

/**
 * Turns what the plot engine did into player lines. A stage reward names
 * where it comes from: the figure hands it over, the object yields it, or
 * the stage itself. [rememberHandovers] puts what a figure hands over into
 * that figure's dialogue history, so its later turns know about it.
 */
object PlotNoticeText {

    fun lines(context: Context, save: GameSave, notices: List<PlotNotice>): List<String> =
        notices.map { line(context, save, it) }

    /** Appends each figure's handover to its dialogue history as a narrative line. */
    fun rememberHandovers(context: Context, save: GameSave, notices: List<PlotNotice>) {
        notices.forEach { notice ->
            val source = when (notice) {
                is PlotNotice.ItemGranted -> notice.source
                is PlotNotice.KnowledgeLearned -> notice.source
                is PlotNotice.PlaceRevealed -> notice.source
                else -> null
            }
            if (source is RewardSource.Figure) remember(save, source, line(context, save, notice))
        }
    }

    private fun line(context: Context, save: GameSave, notice: PlotNotice): String = when (notice) {
        is PlotNotice.StageCompleted -> context.getString(R.string.plot_stage_done, notice.title)
        is PlotNotice.LockOpened -> context.getString(R.string.plot_lock_opened, notice.name)
        is PlotNotice.ItemGranted -> {
            val name = save.world.items[notice.itemId]?.name ?: notice.itemId
            when (val source = notice.source) {
                null -> context.getString(R.string.plot_item_granted, name)
                else -> reward(context, source, name, R.string.reward_item_figure, R.string.reward_item_thing, R.string.reward_item_stage)
            }
        }
        is PlotNotice.KnowledgeLearned -> when (val source = notice.source) {
            null -> context.getString(R.string.plot_knowledge_learned, notice.name)
            else -> reward(context, source, notice.name, R.string.reward_knowledge_figure, R.string.reward_knowledge_thing, R.string.reward_knowledge_stage)
        }
        is PlotNotice.PlaceRevealed ->
            reward(context, notice.source, notice.name, R.string.reward_place_figure, R.string.reward_place_thing, R.string.reward_place_stage)
    }

    private fun reward(context: Context, source: RewardSource, what: String, figure: Int, thing: Int, stage: Int): String =
        when (source) {
            is RewardSource.Figure -> context.getString(figure, source.name, what)
            is RewardSource.Thing -> context.getString(thing, source.name, what)
            is RewardSource.Stage -> context.getString(stage, source.title, what)
        }

    /** A figure's handover becomes part of its side of the conversation, as a narrative line. */
    private fun remember(save: GameSave, source: RewardSource.Figure, line: String) {
        val history = save.historyFor(source.npcId)
        val narration = "($line)"
        val last = history.lastOrNull()
        if (last?.role == DialogMessage.ROLE_NPC) {
            history[history.size - 1] = DialogMessage(DialogMessage.ROLE_NPC, "${last.text} $narration")
        } else {
            history.add(DialogMessage(DialogMessage.ROLE_NPC, narration))
        }
    }
}
