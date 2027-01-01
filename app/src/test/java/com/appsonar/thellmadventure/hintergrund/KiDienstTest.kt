package com.appsonar.thellmadventure.hintergrund

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class KiDienstTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `Dienst laeuft genau so lange wie die Arbeit`() {
        val dienst = Robolectric.buildService(KiDienst::class.java).create()

        val ergebnis = KiDienst.waehrend(context) {
            dienst.startCommand(0, 1)
            assertNotNull(shadowOf(dienst.get()).lastForegroundNotification)
            assertFalse(shadowOf(dienst.get()).isStoppedBySelf)
            "fertig"
        }
        idle()

        assertEquals("fertig", ergebnis)
        assertTrue(shadowOf(dienst.get()).isStoppedBySelf)
        dienst.destroy()
    }

    @Test
    fun `kommt der Start erst nach der Arbeit an beendet sich der Dienst selbst`() {
        KiDienst.waehrend(context) { }
        idle()
        val dienst = Robolectric.buildService(KiDienst::class.java).create().startCommand(0, 1)

        assertNotNull(shadowOf(dienst.get()).lastForegroundNotification)
        assertTrue(shadowOf(dienst.get()).isStoppedBySelf)
        dienst.destroy()
    }
}
