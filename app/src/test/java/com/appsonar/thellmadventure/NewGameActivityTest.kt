package com.appsonar.thellmadventure

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.background.StoryWeaver
import com.appsonar.thellmadventure.world.DemoWorld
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

/** Rotating, minimising and recreation must not cancel the weaving. */
@RunWith(RobolectricTestRunner::class)
class NewGameActivityTest {

    private val original = StoryWeaver.synthesis
    private val next = CountDownLatch(1)
    private val calls = AtomicInteger()
    private val controller = Robolectric.buildActivity(NewGameActivity::class.java)

    @Before
    fun setup() {
        SaveStore.resetForTest()
        StoryWeaver.acknowledge()
        StoryWeaver.synthesis = { _, _ -> calls.incrementAndGet(); next.await(); DemoWorld.newSave("Gewebt") }
    }

    @After
    fun teardown() {
        next.countDown()
        StoryWeaver.synthesis = original
        // Otherwise this screen still observes the StoryWeaver in the next test.
        controller.pause().stop().destroy()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun options(): ViewGroup = controller.get().findViewById(R.id.optionContainer)

    private fun isLoading(): Boolean =
        controller.get().findViewById<View>(R.id.loadingOverlay).visibility == View.VISIBLE

    /** Picks the first story and answers every question with the first option. */
    private fun letWeave() {
        controller.setup()
        idle()
        while (options().childCount > 0) {
            options().getChildAt(0).performClick()
            idle()
        }
        assertTrue(isLoading())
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
    fun `answered questions survive a recreation`() {
        controller.setup()
        options().getChildAt(0).performClick()
        val question = controller.get().findViewById<android.widget.TextView>(R.id.questionText).text.toString()

        controller.recreate()
        idle()

        assertEquals(question, controller.get().findViewById<android.widget.TextView>(R.id.questionText).text.toString())
    }
}
