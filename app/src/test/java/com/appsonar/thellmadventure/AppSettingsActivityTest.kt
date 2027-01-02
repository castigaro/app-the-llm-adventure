package com.appsonar.thellmadventure

import android.widget.RadioButton
import android.widget.RadioGroup
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.thellmadventure.api.ModelRoles
import com.appsonar.thellmadventure.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppSettingsActivityTest {

    @Test
    fun `the narrator choice lists the provider's models and is kept`() {
        val controller = Robolectric.buildActivity(AppSettingsActivity::class.java).setup()
        val activity = controller.get()
        ProviderSettings.save(
            activity,
            primaryProvider = ProviderSettings.PROVIDER_ANTHROPIC,
            anthropicKey = "sk-a", anthropicModel = "claude-sonnet-5-6", anthropicEnabled = true,
            openaiKey = "", openaiModel = "gpt-6.2-sol", openaiEnabled = false,
        )
        val group = activity.findViewById<RadioGroup>(R.id.narratorChoices)
        val choices = (0 until group.childCount).map { (group.getChildAt(it) as RadioButton).tag as String }

        assertEquals(ModelRoles.narratorChoices(ProviderSettings.PROVIDER_ANTHROPIC), choices)
        assertEquals("the default is checked", "claude-haiku-5-5", group.findViewById<RadioButton>(group.checkedRadioButtonId).tag)

        (group.getChildAt(0) as RadioButton).performClick()

        assertEquals(ModelRoles.SAME_AS_PLANNER, AppSettings.narratorModel(activity, ProviderSettings.PROVIDER_ANTHROPIC))
        controller.pause().stop().destroy()
    }

    @Test
    fun `a retired narrator model checks its successor`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        ProviderSettings.save(
            context,
            primaryProvider = ProviderSettings.PROVIDER_OPENAI,
            anthropicKey = "", anthropicModel = "claude-sonnet-5-6", anthropicEnabled = false,
            openaiKey = "sk-o", openaiModel = "gpt-6.2-sol", openaiEnabled = true,
        )
        AppSettings.setNarratorModel(context, ProviderSettings.PROVIDER_OPENAI, "gpt-4o-mini")
        val controller = Robolectric.buildActivity(AppSettingsActivity::class.java).setup()
        val group = controller.get().findViewById<RadioGroup>(R.id.narratorChoices)

        assertEquals("gpt-6-luna", group.findViewById<RadioButton>(group.checkedRadioButtonId).tag)
        controller.pause().stop().destroy()
    }
}
