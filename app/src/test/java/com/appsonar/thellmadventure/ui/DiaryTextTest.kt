package com.appsonar.thellmadventure.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Diary
import com.appsonar.thellmadventure.world.PlotFixtures
import com.appsonar.thellmadventure.world.WorldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DiaryTextTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Two stages done, the signal learned from the fisher, the bottle's secret uncovered. */
    private fun midGame(): GameSave {
        val world = WorldState()
        world.plot = PlotFixtures.plot().also { plot ->
            with(plot.progress) {
                stageIndex = 2
                completed.addAll(listOf("S1", "S2"))
                learned.add("W1")
                sources["W1"] = "Alte Fischerin"
                learned.add("W2")
                opened.add("L2")
            }
        }
        return GameSave(name = "T", world = world)
    }

    @Test
    fun `the page holds what is done, the current goal and what was learned`() {
        val page = Diary.page(midGame())!!

        assertEquals(listOf("Angespült", "Das Signal"), page.completed)
        assertEquals("Bring das Leuchtfeuer zum Brennen.", page.currentGoal)
        assertEquals("Alte Fischerin", page.knowledge.single { it.name == "Signalfolge" }.source)
        assertNull(page.knowledge.single { it.name == "Die Meuterei" }.source)
        assertEquals(listOf("Die Flaschenpost"), page.secrets)
    }

    @Test
    fun `the diary names sources and keeps later stages and ways secret`() {
        val text = DiaryText.build(context, midGame())

        assertTrue(text, "✓ Angespült" in text && "✓ Das Signal" in text)
        assertTrue(text, "Bring das Leuchtfeuer zum Brennen." in text)
        assertTrue(text, "Signalfolge: Drei kurz, einmal lang. (Alte Fischerin)" in text)
        assertTrue(text, "✦ Die Flaschenpost" in text)
        // Neither the title of a later stage nor anything of a way shows.
        assertFalse(text, "Der Stein" in text || "Licht im Turm" in text)
        assertFalse(text, "Gefüllte Laterne" in text || "Feuerstein" in text)
    }

    @Test
    fun `a world without a plot says so`() {
        assertEquals("Diese Welt folgt keinem roten Faden.", DiaryText.build(context, GameSave(name = "Alt", world = WorldState())))
    }
}
