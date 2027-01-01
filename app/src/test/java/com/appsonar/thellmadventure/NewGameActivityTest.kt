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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** Drehen, Minimieren und Neuerstellung dürfen das Weben nicht abbrechen. */
@RunWith(RobolectricTestRunner::class)
class NewGameActivityTest {

    private val original = StoryWeber.synthese
    private val weiter = CountDownLatch(1)
    private val aufrufe = AtomicInteger()
    private val controller = Robolectric.buildActivity(NewGameActivity::class.java)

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
        // Sonst beobachtet dieser Bildschirm den StoryWeber noch im nächsten Test.
        controller.pause().stop().destroy()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun optionen(): ViewGroup = controller.get().findViewById(R.id.optionContainer)

    private fun laedt(): Boolean =
        controller.get().findViewById<View>(R.id.loadingOverlay).visibility == View.VISIBLE

    /** Erste Geschichte wählen und jede Frage mit der ersten Option beantworten. */
    private fun webenLassen() {
        controller.setup()
        idle()
        while (optionen().childCount > 0) {
            optionen().getChildAt(0).performClick()
            idle()
        }
        assertTrue(laedt())
    }

    private fun fertigWeben() {
        weiter.countDown()
        val ende = System.currentTimeMillis() + 5_000
        while (StoryWeber.stand.value is StoryWeber.Stand.Webt && System.currentTimeMillis() < ende) Thread.sleep(10)
        idle()
    }

    private fun naechsterBildschirm(): String? {
        idle()
        return shadowOf(controller.get()).nextStartedActivity?.component?.className
    }

    @Test
    fun `Neuerstellung waehrend des Webens fuehrt trotzdem ins Spiel`() {
        webenLassen()
        controller.recreate()
        idle()
        assertTrue(laedt())

        fertigWeben()

        assertEquals(GameActivity::class.java.name, naechsterBildschirm())
        assertEquals(1, aufrufe.get())
    }

    @Test
    fun `minimiert fertig gewebt oeffnet das Spiel bei der Rueckkehr`() {
        webenLassen()
        controller.pause().stop()

        fertigWeben()
        assertTrue(StoryWeber.stand.value is StoryWeber.Stand.Fertig)
        assertNull(naechsterBildschirm())
        controller.restart().resume()

        assertEquals(GameActivity::class.java.name, naechsterBildschirm())
    }

    @Test
    fun `beantwortete Fragen ueberleben eine Neuerstellung`() {
        controller.setup()
        optionen().getChildAt(0).performClick()
        val frage = controller.get().findViewById<android.widget.TextView>(R.id.questionText).text.toString()

        controller.recreate()
        idle()

        assertEquals(frage, controller.get().findViewById<android.widget.TextView>(R.id.questionText).text.toString())
    }
}
