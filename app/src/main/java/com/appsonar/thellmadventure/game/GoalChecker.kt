package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.world.GoalType
import com.appsonar.thellmadventure.world.Item

/**
 * Checks after every state change whether the secret goal is reached –
 * mechanically and deterministically, without any AI judgement. Called by
 * the activity after every [GameEngine.apply].
 */
object GoalChecker {

    /** true if the secret goal is fulfilled now (and the game is still running). */
    fun isReached(save: GameSave): Boolean {
        if (save.finished) return false
        val goal = save.world.story?.secretGoal ?: return false
        return when (goal.type) {
            GoalType.BESITZE_ITEM ->
                save.world.items[goal.goalId]?.holder == Item.HOLDER_INVENTORY
            GoalType.ERREICHE_RAUM ->
                save.roomId == goal.goalId ||
                    (save.roomId == GameSave.PLACE_OUTDOORS &&
                        save.world.outdoor?.parcelForTile(save.ptx, save.pty)?.id == goal.goalId)
            GoalType.ZUSTAND_GESETZT -> {
                val key = goal.stateKey ?: return false
                save.world.allProps()
                    .firstOrNull { it.id == goal.goalId }
                    ?.states?.get(key) == true
            }
        }
    }
}
