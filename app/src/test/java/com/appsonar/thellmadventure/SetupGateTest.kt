package com.appsonar.thellmadventure

import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.appsonar.common.llm.ProviderSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Key gate: this game depends on AI generation – without a stored API key
 * every game start must lead to the setup screen.
 */
@RunWith(RobolectricTestRunner::class)
class SetupGateTest {

    private fun tapNewGame(): android.content.Intent? {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.findViewById<View>(R.id.buttonNewGame).performClick()
        return Shadows.shadowOf(activity).nextStartedActivity
    }

    @Test
    fun `without a configured provider New Game leads to setup`() {
        val next = tapNewGame()
        assertEquals(SetupActivity::class.java.name, next?.component?.className)
    }

    @Test
    fun `with a configured provider the story selection starts`() {
        ProviderSettings.save(
            ApplicationProvider.getApplicationContext(),
            primaryProvider = ProviderSettings.PROVIDER_ANTHROPIC,
            anthropicKey = "sk-test", anthropicModel = "claude-sonnet-5", anthropicEnabled = true,
            openaiKey = "", openaiModel = "gpt-4o-mini", openaiEnabled = false,
        )
        val next = tapNewGame()
        assertEquals(NewGameActivity::class.java.name, next?.component?.className)
    }
}
