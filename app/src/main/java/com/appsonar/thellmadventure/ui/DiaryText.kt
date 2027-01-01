package com.appsonar.thellmadventure.ui

import android.content.Context
import com.appsonar.thellmadventure.R
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Diary

/** The diary as readable text for the in-game menu. */
object DiaryText {

    fun build(context: Context, save: GameSave): String {
        val page = Diary.page(save) ?: return context.getString(R.string.diary_no_plot)
        val nothing = context.getString(R.string.diary_nothing_yet)
        return buildString {
            appendLine(context.getString(R.string.diary_done))
            if (page.completed.isEmpty()) appendLine("  $nothing") else page.completed.forEach { appendLine("  ✓ $it") }
            appendLine()
            appendLine(context.getString(R.string.diary_now))
            appendLine("  " + (page.currentGoal ?: context.getString(R.string.diary_finale)))
            appendLine()
            appendLine(context.getString(R.string.diary_knowledge))
            if (page.knowledge.isEmpty()) appendLine("  $nothing")
            page.knowledge.forEach { entry ->
                val line = entry.source?.let { context.getString(R.string.diary_knowledge_entry, entry.name, entry.text, it) }
                    ?: context.getString(R.string.diary_knowledge_entry_plain, entry.name, entry.text)
                appendLine("  • $line")
            }
            if (page.secrets.isNotEmpty()) {
                appendLine()
                appendLine(context.getString(R.string.diary_secrets))
                page.secrets.forEach { appendLine("  ✦ $it") }
            }
        }.trimEnd()
    }
}
