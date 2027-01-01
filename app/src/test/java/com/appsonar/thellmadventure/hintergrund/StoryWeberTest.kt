package com.appsonar.thellmadventure.hintergrund

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.hintergrund.StoryWeber.Stand
import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.Frame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class StoryWeberTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val auftrag = StoryWeber.Auftrag(Frame.baseStory("mondstation"), listOf("still"))
    private val original = StoryWeber.synthese

    @Before
    fun setup() {
        SaveStore.resetForTest()
        StoryWeber.quittieren()
    }

    @After
    fun teardown() {
        StoryWeber.synthese = original
        StoryWeber.quittieren()
    }

    private fun warte(passt: (Stand) -> Boolean): Stand =
        runBlocking { withTimeout(5_000) { StoryWeber.stand.first(passt) } }

    @Test
    fun `fertige Welt liegt schon als Spielstand bereit`() {
        StoryWeber.synthese = { _, a -> DemoWorld.newSave(a.tags.single()) }

        StoryWeber.starten(context, auftrag)
        val fertig = warte { it is Stand.Fertig } as Stand.Fertig

        SaveStore.resetForTest() // von der Platte, nicht aus dem Speicher
        assertEquals("still", SaveStore.get(context, fertig.saveId)?.name)
    }

    @Test
    fun `waehrend des Webens startet kein zweiter Aufruf`() {
        val weiter = CountDownLatch(1)
        val aufrufe = AtomicInteger()
        StoryWeber.synthese = { _, _ -> aufrufe.incrementAndGet(); weiter.await(); DemoWorld.newSave("A") }

        StoryWeber.starten(context, auftrag)
        StoryWeber.starten(context, auftrag)
        StoryWeber.quittieren() // verwirft nichts Laufendes
        assertTrue(StoryWeber.stand.value is Stand.Webt)
        weiter.countDown()
        warte { it is Stand.Fertig }

        assertEquals(1, aufrufe.get())
    }

    @Test
    fun `Fehlschlag behaelt den Auftrag und laesst sich wiederholen`() {
        StoryWeber.synthese = { _, _ -> error("Netz weg") }
        StoryWeber.starten(context, auftrag)
        val gescheitert = warte { it is Stand.Gescheitert } as Stand.Gescheitert
        assertEquals("Netz weg", gescheitert.grund.message)

        StoryWeber.synthese = { _, _ -> DemoWorld.newSave("B") }
        StoryWeber.starten(context, gescheitert.auftrag)
        assertNotNull(warte { it is Stand.Fertig })
    }
}
