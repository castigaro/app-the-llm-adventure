package com.appsonar.thellmadventure

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.hintergrund.StoryWeber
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
import org.robolectric.android.controller.ActivityController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** Drehen, Minimieren und Neuerstellung dürfen das Weben nicht abbrechen. */
@RunWith(RobolectricTestRunner::class)
class NewGameActivityTest {

    private val original = StoryWeber.synthese
    private val weiter = CountDownLatch(1)
    private val aufrufe = AtomicInteger()

    @Before
    fun setup() {
        SaveStore.resetForTest()
        StoryWeber.quittieren()
        StoryWeber.synthese = { _, _ -> aufrufe.incrementAndGet(); weiter.await(); DemoWorld.newSave("Gewebt") }
    }

    @After
    fun teardown() {
        weiter.countDown()
        StoryWeber.synthese = original
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun ActivityController<NewGameActivity>.optionen(): ViewGroup = get().findViewById(R.id.optionContainer)

    private fun ActivityController<NewGameActivity>.laedt(): Boolean =
        get().findViewById<View>(R.id.loadingOverlay).visibility == View.VISIBLE

    /** Erste Geschichte wählen und jede Frage mit der ersten Option beantworten. */
    private fun webend(): ActivityController<NewGameActivity> {
        val controller = Robolectric.buildActivity(NewGameActivity::class.java).setup()
        idle()
        while (controller.optionen().childCount > 0) {
            controller.optionen().getChildAt(0).performClick()
            idle()
        }
        assertTrue(controller.laedt())
        return controller
    }

    private fun fertigWeben() {
        weiter.countDown()
        val ende = System.currentTimeMillis() + 5_000
        while (StoryWeber.stand.value is StoryWeber.Stand.Webt && System.currentTimeMillis() < ende) Thread.sleep(10)
        idle()
    }

    private fun ActivityController<NewGameActivity>.naechsterBildschirm(): String? {
        idle()
        return shadowOf(get()).nextStartedActivity?.component?.className
    }

    @Test
    fun `Neuerstellung waehrend des Webens fuehrt trotzdem ins Spiel`() {
        val controller = webend()
        controller.recreate()
        idle()
        assertTrue(controller.laedt())

        fertigWeben()

        assertEquals(GameActivity::class.java.name, controller.naechsterBildschirm())
        assertEquals(1, aufrufe.get())
    }

    @Test
    fun `minimiert fertig gewebt oeffnet das Spiel bei der Rueckkehr`() {
        val controller = webend()
        controller.pause().stop()

        fertigWeben()
        assertNull(controller.naechsterBildschirm())
        controller.restart().start().resume()

        assertEquals(GameActivity::class.java.name, controller.naechsterBildschirm())
    }

    @Test
    fun `beantwortete Fragen ueberleben eine Neuerstellung`() {
        val controller = Robolectric.buildActivity(NewGameActivity::class.java).setup()
        controller.optionen().getChildAt(0).performClick()
        val frage = controller.get().findViewById<android.widget.TextView>(R.id.questionText).text.toString()

        controller.recreate()
        idle()

        assertEquals(frage, controller.get().findViewById<android.widget.TextView>(R.id.questionText).text.toString())
    }
}
