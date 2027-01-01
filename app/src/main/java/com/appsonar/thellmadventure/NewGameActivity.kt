package com.appsonar.thellmadventure

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.appsonar.thellmadventure.api.LlmClient
import com.appsonar.thellmadventure.audio.Speaker
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.data.StoryTemplates
import com.appsonar.thellmadventure.databinding.ActivityNewGameBinding
import com.appsonar.thellmadventure.background.StoryWeaver
import com.appsonar.thellmadventure.world.Frame
import kotlinx.coroutines.launch

/**
 * The way into a new world: pick a base story → a few hidden questions
 * (disguised as in-fiction moments) → from them the AI weaves a story with a
 * secret goal. The questions configure the story without it looking like
 * configuration.
 *
 * The weaving happens in [StoryWeaver], not here: the screen only shows its
 * state and may be rotated, minimized or recreated at any time.
 */
class NewGameActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNewGameBinding
    private var baseStory: Frame.BaseStory? = null
    private lateinit var speaker: Speaker
    private val tags = mutableListOf<String>()
    private var questionIndex = 0
    private var retryDialog: AlertDialog? = null

    /** Start of the running weaving (0 = none) – finds the world again after a process restart. */
    private var weavingSince = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNewGameBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        speaker = Speaker(this)

        // Freshly opened: an old result that was never picked up no longer counts
        // (the world is in the list as a save).
        if (savedInstanceState == null) StoryWeaver.acknowledge() else restore(savedInstanceState)
        if (StoryWeaver.state.value == StoryWeaver.State.Idle) showStep()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { StoryWeaver.state.collect(::showState) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        retryDialog?.dismiss()
        speaker.shutdown()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_BASE, baseStory?.id)
        outState.putStringArrayList(STATE_TAGS, ArrayList(tags))
        outState.putInt(STATE_QUESTION, questionIndex)
        outState.putLong(STATE_WEAVING_SINCE, weavingSince)
    }

    private fun restore(state: Bundle) {
        val id = state.getString(STATE_BASE)
        baseStory = Frame.BASE_STORIES.firstOrNull { it.id == id }
        tags.addAll(state.getStringArrayList(STATE_TAGS).orEmpty())
        questionIndex = state.getInt(STATE_QUESTION)
        weavingSince = state.getLong(STATE_WEAVING_SINCE)
    }

    /** Shows the step the player is at, as long as no weaving is running. */
    private fun showStep() {
        val story = baseStory
        when {
            story == null -> showStoryPicker()
            questionIndex < story.intake.size -> showNextQuestion()
            else -> {
                // Android killed the app while weaving. Maybe the world was already done.
                val done = SaveStore.getAll(this)
                    .firstOrNull { weavingSince > 0 && it.createdAt >= weavingSince && it.playtimeMs == 0L }
                if (done != null) openGame(done.id) else showRetry(getString(R.string.newgame_weave_interrupted))
            }
        }
    }

    private fun openGame(saveId: String) {
        startActivity(
            android.content.Intent(this, GameActivity::class.java)
                .putExtra(GameActivity.EXTRA_SAVE_ID, saveId)
        )
        finish()
    }

    // ---- Step 1: pick a base story -------------------------------------------

    private fun showStoryPicker() {
        baseStory = null
        questionIndex = 0
        tags.clear()
        weavingSince = 0L
        binding.questionText.text = getString(R.string.newgame_pick_title)
        binding.optionContainer.removeAllViews()
        Frame.BASE_STORIES.forEach { story ->
            addOption("${story.title} — ${story.subtitle}") {
                baseStory = story
                showNextQuestion()
            }
        }
        // Offer the player's own, previously saved stories as starting templates.
        // Templates without an outdoor map (old format) can no longer be started.
        val templates = StoryTemplates.getAll(this).filter { template ->
            template.snapshot.optJSONObject("world")?.optJSONObject("outdoor") != null
        }
        if (templates.isNotEmpty()) {
            addSectionLabel(getString(R.string.newgame_your_stories))
            templates.forEach { template ->
                addOption(getString(R.string.newgame_template_option, template.name)) {
                    startFromTemplate(template)
                }
            }
        }
    }

    private fun startFromTemplate(template: StoryTemplates.Template) {
        val save = StoryTemplates.newSaveFrom(template, template.name)
        SaveStore.add(this, save)
        openGame(save.id)
    }

    private fun addSectionLabel(text: String) {
        val label = android.widget.TextView(this).apply {
            this.text = text
            setTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Subtitle2)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = resources.getDimensionPixelSize(R.dimen.option_gap) * 2 }
        }
        binding.optionContainer.addView(label)
    }

    // ---- Step 2: hidden intake questions --------------------------------------

    private fun showNextQuestion() {
        val story = baseStory ?: return showStoryPicker()
        if (questionIndex >= story.intake.size) {
            synthesize()
            return
        }
        val question = story.intake[questionIndex]
        binding.questionText.text = question.text
        speaker.speak(this, question.text)
        binding.optionContainer.removeAllViews()
        question.options.forEach { option ->
            addOption(option.label) {
                tags.add(option.tag)
                questionIndex++
                showNextQuestion()
            }
        }
    }

    private fun addOption(label: String, onClick: () -> Unit) {
        val button = com.google.android.material.button.MaterialButton(
            this, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = label
            isAllCaps = false
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = resources.getDimensionPixelSize(R.dimen.option_gap) }
            setOnClickListener { onClick() }
        }
        binding.optionContainer.addView(button)
    }

    // ---- Step 3: AI synthesis (with loading overlay) --------------------------

    private fun synthesize() {
        val story = baseStory ?: return showStoryPicker()
        weavingSince = System.currentTimeMillis()
        speaker.speak(this, getString(R.string.newgame_weaving))
        StoryWeaver.start(this, StoryWeaver.Job(story, tags.toList()))
    }

    private fun showState(state: StoryWeaver.State) {
        when (state) {
            StoryWeaver.State.Idle -> Unit
            is StoryWeaver.State.Weaving -> {
                adopt(state.job)
                if (weavingSince == 0L) weavingSince = System.currentTimeMillis()
                binding.questionText.text = getString(R.string.newgame_weaving)
                binding.optionContainer.removeAllViews()
                setLoading(true, getString(R.string.newgame_weaving_flavor))
            }
            is StoryWeaver.State.Done -> {
                setLoading(false, "")
                StoryWeaver.acknowledge()
                openGame(state.saveId)
            }
            is StoryWeaver.State.Failed -> {
                setLoading(false, "")
                adopt(state.job)
                val error = state.reason
                // Reason into Logcat – the cause inside the message itself, because MIUI
                // now and then swallows the stack trace part of Log.e.
                android.util.Log.e(
                    "LlmAdventure",
                    "Story-Synthese fehlgeschlagen: $error / Ursache: ${error.cause}",
                )
                // API errors speak for themselves; otherwise name the reason too,
                // so that a failure can be understood even without Logcat.
                showRetry(
                    (error as? LlmClient.ApiException)?.message
                        ?: getString(
                            R.string.newgame_weave_failed_reason,
                            (error.message ?: error.javaClass.simpleName).take(320),
                        )
                )
            }
        }
    }

    /** The job may come from an earlier screen that has since been left. */
    private fun adopt(job: StoryWeaver.Job) {
        baseStory = job.base
        tags.clear()
        tags.addAll(job.tags)
        questionIndex = job.base.intake.size
    }

    private fun showRetry(message: String) {
        if (retryDialog?.isShowing == true) return
        retryDialog = AlertDialog.Builder(this)
            .setTitle(R.string.newgame_weave_failed_title)
            .setMessage(message)
            .setPositiveButton(R.string.newgame_retry) { _, _ -> synthesize() }
            .setNegativeButton(R.string.cancel) { _, _ ->
                StoryWeaver.acknowledge()
                showStoryPicker()
            }
            .setCancelable(false)
            .show()
    }

    private fun setLoading(loading: Boolean, text: String) {
        binding.loadingOverlay.root.visibility = if (loading) View.VISIBLE else View.GONE
        binding.loadingOverlay.loadingText.text = text
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private companion object {
        const val STATE_BASE = "basis"
        const val STATE_TAGS = "tags"
        const val STATE_QUESTION = "frage"
        const val STATE_WEAVING_SINCE = "webtSeit"
    }
}
