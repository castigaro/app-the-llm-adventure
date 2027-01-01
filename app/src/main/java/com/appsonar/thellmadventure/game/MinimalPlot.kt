package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.world.Block
import com.appsonar.thellmadventure.world.ElementKind
import com.appsonar.thellmadventure.world.Finale
import com.appsonar.thellmadventure.world.Hint
import com.appsonar.thellmadventure.world.ItemRole
import com.appsonar.thellmadventure.world.Lock
import com.appsonar.thellmadventure.world.LockKind
import com.appsonar.thellmadventure.world.Plot
import com.appsonar.thellmadventure.world.PlotElement
import com.appsonar.thellmadventure.world.Reward
import com.appsonar.thellmadventure.world.Stage
import com.appsonar.thellmadventure.world.Way

/**
 * The fixed plot for when the model delivers no solvable one even when asked
 * twice: a trace, a key, a hidden place and the goal item behind a lock.
 * Three stages, one way each – it passes the [PlotValidator].
 */
object MinimalPlot {

    const val GOAL_ID = "G1"

    fun build(goalName: String, goalDescription: String = ""): Plot {
        fun other(name: String) =
            if (PlotNames.normalize(name) == PlotNames.normalize(goalName)) "Ein anderer $name" else name

        val note = PlotElement("G2", ElementKind.ITEM, other("Verblasste Notiz"), "Ein paar kaum lesbare Zeilen über ein Versteck.", ItemRole.JUNK)
        val key = PlotElement("G3", ElementKind.ITEM, other("Rostiger Schlüssel"), "Er passt in ein altes Schloss.", ItemRole.KEY)
        val trace = PlotElement("W1", ElementKind.KNOWLEDGE, "Die Spur zum Versteck", "$goalName ruht in einem verschlossenen Versteck.")
        val hideout = PlotElement("O1", ElementKind.PLACE, other("Verborgener Winkel"), "Der Ort, an dem das Versteck liegt.")
        val goal = PlotElement(GOAL_ID, ElementKind.ITEM, goalName, goalDescription, ItemRole.GOAL)
        val lock = Lock("L1", LockKind.CONTAINER, other("Verschlossenes Versteck"), listOf(Block.Use(key.id, "L1")), listOf(goal.id))

        return Plot(
            elements = listOf(goal, note, key, trace, hideout),
            locks = listOf(lock),
            recipes = emptyList(),
            stages = listOf(
                Stage(
                    id = "S1",
                    title = "Eine erste Spur",
                    goal = "Finde eine erste Spur, die zu $goalName führt.",
                    ways = listOf(Way(listOf(Block.Learn(trace.id)))),
                    rewards = listOf(Reward.RevealPlace(hideout.id)),
                    hints = listOf(Hint(trace.id, note.id)),
                ),
                Stage(
                    id = "S2",
                    title = "Der Schlüssel",
                    goal = "Beschaffe, was das Versteck öffnet.",
                    ways = listOf(Way(listOf(Block.Own(key.id)))),
                    rewards = emptyList(),
                    hints = emptyList(),
                ),
                Stage(
                    id = "S3",
                    title = "Das Versteck",
                    goal = "Öffne das Versteck und nimm $goalName an dich.",
                    ways = listOf(Way(listOf(Block.Own(goal.id)))),
                    rewards = emptyList(),
                    hints = emptyList(),
                ),
            ),
            secrets = emptyList(),
            finale = Finale(goal.id, "Nimm $goalName an dich."),
            start = emptyList(),
        )
    }
}
