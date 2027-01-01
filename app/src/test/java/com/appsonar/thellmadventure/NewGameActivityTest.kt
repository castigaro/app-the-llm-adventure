package com.appsonar.thellmadventure

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.appsonar.thellmadventure.background.IntakeDrafter
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.background.StoryWeaver
import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.Frame
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** Rotating, minimising and recreation must cancel neither the questions nor the weaving. */
@RunWith(RobolectricTestRunner::class)
class NewGameActivityTest {

    private val originalSynthesis = StoryWeaver.synthesis
    private val originalDrafting = IntakeDrafter.drafting
    private val next = CountDownLatch(1)
    private val calls = AtomicInteger()
    private val drafts = AtomicInteger()
    private val woven = mutableListOf<StoryWeaver.Job>()
    private val controller = Robolectric.buildActivity(NewGameActivity::class.java)

    /** Questions the AI "wrote" – different from the fixed ones. */
    private val drafted = listOf(
        question("Der Sand ist warm. Was tust du?"),
        question("Ein Schiff am Horizont. Du …"),
        question("Die Nacht bricht an. Du …"),
    )

    private fun question(text: String) = Frame.IntakeQuestion(
        text,
        listOf(
            Frame.IntakeOption("$text A", "Richtung A"),
            Frame.IntakeOption("$text B", "Richtung B"),
            Frame.IntakeOption("$text C", "Richtung C"),
        ),
    )

    @Before
    fun setup() {
        SaveStore.resetForTest()
        StoryWeaver.acknowledge()
        IntakeDrafter.acknowledge()
        IntakeDrafter.drafting = { _, _ -> drafts.incrementAndGet(); drafted }
        StoryWeaver.synthesis = { _, job ->
            calls.incrementAndGet(); synchronized(woven) { woven.add(job) }; next.await(); DemoWorld.newSave("Gewebt")
        }
    }

    @After
    fun teardown() {
        next.countDown()
        // A weaving still running would finish during the next test and open its game there.
        val end = System.currentTimeMillis() + 5_000
        while (StoryWeaver.state.value is StoryWeaver.State.Weaving && System.currentTimeMillis() < end) Thread.sleep(10)
        StoryWeaver.acknowledge()
        StoryWeaver.synthesis = originalSynthesis
        IntakeDrafter.drafting = originalDrafting
        // Otherwise this screen still observes the StoryWeaver in the next test.
        controller.pause().stop().destroy()
        IntakeDrafter.acknowledge()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Lets the drafter finish and the screen take the questions over. */
    private fun settle() {
        idle()
        val end = System.currentTimeMillis() + 5_000
        while (IntakeDrafter.state.value is IntakeDrafter.State.Drafting && System.currentTimeMillis() < end) Thread.sleep(10)
        idle()
    }

    private fun options(): ViewGroup = controller.get().findViewById(R.id.optionContainer)

    private fun questionText(): String = controller.get().findViewById<TextView>(R.id.questionText).text.toString()

    private fun isLoading(): Boolean =
        controller.get().findViewById<View>(R.id.loadingOverlay).visibility == View.VISIBLE

    private fun pick(index: Int) {
        options().getChildAt(index).performClick()
        settle()
    }

    /** Picks the first story and answers every question with the first option. */
    private fun letWeave() {
        controller.setup()
        settle()
        while (options().childCount > 0) pick(0)
        assertTrue(isLoading())
        // The weaving runs on a background thread; wait until the synthesis has really started.
        val end = System.currentTimeMillis() + 5_000
        while (calls.get() == 0 && System.currentTimeMillis() < end) Thread.sleep(10)
    }

    private fun finishWeaving() {
        next.countDown()
        val end = System.currentTimeMillis() + 5_000
        while (StoryWeaver.state.value is StoryWeaver.State.Weaving && System.currentTimeMillis() < end) Thread.sleep(10)
        idle()
    }

    private fun nextScreen(): String? {
        idle()
        return shadowOf(controller.get()).nextStartedActivity?.component?.className
    }

    @Test
    fun `recreation during weaving still leads into the game`() {
        letWeave()
        controller.recreate()
        idle()
        assertTrue(isLoading())

        finishWeaving()

        assertEquals(GameActivity::class.java.name, nextScreen())
        assertEquals(1, calls.get())
    }

    @Test
    fun `weaving finished while minimised opens the game on return`() {
        letWeave()
        controller.pause().stop()

        finishWeaving()
        assertTrue(StoryWeaver.state.value is StoryWeaver.State.Done)
        assertNull(nextScreen())
        controller.restart().resume()

        assertEquals(GameActivity::class.java.name, nextScreen())
    }

    @Test
    fun `the AI questions are asked and handed over with answer and direction`() {
        letWeave()

        assertEquals(1, drafts.get())
        val job = synchronized(woven) { woven.single() }
        assertEquals(drafted.size, job.answers.size)
        assertEquals(
            Frame.IntakeAnswer("Der Sand ist warm. Was tust du?", "Der Sand ist warm. Was tust du? A", "Richtung A"),
            job.answers.first(),
        )
    }

    @Test
    fun `answered questions survive a recreation without asking the AI again`() {
        controller.setup()
        settle()
        pick(0)
        assertEquals(drafted[0].text, questionText())
        pick(1)
        assertEquals(drafted[1].text, questionText())

        controller.recreate()
        settle()

        assertEquals(drafted[1].text, questionText())
        assertEquals(1, drafts.get())
    }

    @Test
    fun `questions still being written survive a recreation`() {
        val release = CountDownLatch(1)
        IntakeDrafter.drafting = { _, _ -> drafts.incrementAndGet(); release.await(); drafted }
        controller.setup()
        idle()
        options().getChildAt(0).performClick()
        idle()
        assertTrue(isLoading())

        controller.recreate()
        idle()
        assertTrue(isLoading())
        release.countDown()
        settle()

        assertEquals(drafted[0].text, questionText())
        assertEquals(1, drafts.get())
    }
}
