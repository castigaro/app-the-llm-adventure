package com.appsonar.thellmadventure.background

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
class AiServiceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `service runs exactly as long as the work`() {
        val service = Robolectric.buildService(AiService::class.java).create()

        val result = AiService.during(context) {
            service.startCommand(0, 1)
            assertNotNull(shadowOf(service.get()).lastForegroundNotification)
            assertFalse(shadowOf(service.get()).isStoppedBySelf)
            "fertig"
        }
        idle()

        assertEquals("fertig", result)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }

    @Test
    fun `if the start arrives only after the work the service stops itself`() {
        AiService.during(context) { }
        idle()
        val service = Robolectric.buildService(AiService::class.java).create().startCommand(0, 1)

        assertNotNull(shadowOf(service.get()).lastForegroundNotification)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }
}
