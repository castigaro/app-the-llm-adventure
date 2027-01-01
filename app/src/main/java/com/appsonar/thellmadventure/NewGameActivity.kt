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
import com.appsonar.thellmadventure.hintergrund.StoryWeber
import com.appsonar.thellmadventure.world.Frame
import kotlinx.coroutines.launch

/**
 * Der Weg in eine neue Welt: Basis-Story wählen → ein paar verdeckte Fragen
 * (als In-Fiction-Momente getarnt) → die KI webt daraus eine Geschichte mit
 * geheimem Ziel. Die Fragen konfigurieren die Story, ohne dass es wie
 * Konfiguration aussieht.
 *
 * Gewebt wird im [StoryWeber], nicht hier: Der Bildschirm zeigt nur dessen
 * Stand und darf jederzeit gedreht, minimiert oder neu erstellt werden.
 */
class NewGameActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNewGameBinding
    private var baseStory: Frame.BaseStory? = null
    private lateinit var speaker: Speaker
    private val tags = mutableListOf<String>()
    private var questionIndex = 0
    private var retryDialog: AlertDialog? = null

    /** Beginn des laufenden Webens (0 = keines) — findet die Welt nach einem Prozess-Neustart wieder. */
    private var webtSeit = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNewGameBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        speaker = Speaker(this)

        // Frisch geöffnet: Ein altes, nicht abgeholtes Ergebnis zählt nicht mehr
        // (die Welt liegt als Spielstand in der Liste).
        if (savedInstanceState == null) StoryWeber.quittieren() else wiederherstellen(savedInstanceState)
        if (StoryWeber.stand.value == StoryWeber.Stand.Ruht) zeigeSchritt()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { StoryWeber.stand.collect(::zeigeStand) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        retryDialog?.dismiss()
        speaker.shutdown()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_BASIS, baseStory?.id)
        outState.putStringArrayList(STATE_TAGS, ArrayList(tags))
        outState.putInt(STATE_FRAGE, questionIndex)
        outState.putLong(STATE_WEBT_SEIT, webtSeit)
    }

    private fun wiederherstellen(state: Bundle) {
        val id = state.getString(STATE_BASIS)
        baseStory = Frame.BASIS_STORYS.firstOrNull { it.id == id }
        tags.addAll(state.getStringArrayList(STATE_TAGS).orEmpty())
        questionIndex = state.getInt(STATE_FRAGE)
        webtSeit = state.getLong(STATE_WEBT_SEIT)
    }

    /** Zeigt den Schritt, an dem der Spieler steht, solange nicht gewebt wird. */
    private fun zeigeSchritt() {
        val story = baseStory
        when {
            story == null -> showStoryPicker()
            questionIndex < story.intake.size -> showNextQuestion()
            else -> {
                // Android hat die App beim Weben beendet. Vielleicht war die Welt schon fertig.
                val fertig = SaveStore.getAll(this)
                    .firstOrNull { webtSeit > 0 && it.createdAt >= webtSeit && it.playtimeMs == 0L }
                if (fertig != null) oeffneSpiel(fertig.id) else showRetry(getString(R.string.newgame_weave_interrupted))
            }
        }
    }

    private fun oeffneSpiel(saveId: String) {
        startActivity(
            android.content.Intent(this, GameActivity::class.java)
                .putExtra(GameActivity.EXTRA_SAVE_ID, saveId)
        )
        finish()
    }

    // ---- Schritt 1: Basis-Story wählen ---------------------------------------

    private fun showStoryPicker() {
        baseStory = null
        questionIndex = 0
        tags.clear()
        webtSeit = 0L
        binding.questionText.text = getString(R.string.newgame_pick_title)
        binding.optionContainer.removeAllViews()
        Frame.BASIS_STORYS.forEach { story ->
            addOption("${story.titel} — ${story.untertitel}") {
                baseStory = story
                showNextQuestion()
            }
        }
        // Eigene, zuvor gesicherte Geschichten als Startvorlagen anbieten.
        // Vorlagen ohne Außenkarte (altes Format) sind nicht mehr startbar.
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
        oeffneSpiel(save.id)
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

    // ---- Schritt 2: verdeckte Intake-Fragen -----------------------------------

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

    // ---- Schritt 3: KI-Synthese (mit Lade-Overlay) ----------------------------

    private fun synthesize() {
        val story = baseStory ?: return showStoryPicker()
        webtSeit = System.currentTimeMillis()
        speaker.speak(this, getString(R.string.newgame_weaving))
        StoryWeber.starten(this, StoryWeber.Auftrag(story, tags.toList()))
    }

    private fun zeigeStand(stand: StoryWeber.Stand) {
        when (stand) {
            StoryWeber.Stand.Ruht -> Unit
            is StoryWeber.Stand.Webt -> {
                uebernehmen(stand.auftrag)
                if (webtSeit == 0L) webtSeit = System.currentTimeMillis()
                binding.questionText.text = getString(R.string.newgame_weaving)
                binding.optionContainer.removeAllViews()
                setLoading(true, getString(R.string.newgame_weaving_flavor))
            }
            is StoryWeber.Stand.Fertig -> {
                setLoading(false, "")
                StoryWeber.quittieren()
                oeffneSpiel(stand.saveId)
            }
            is StoryWeber.Stand.Gescheitert -> {
                setLoading(false, "")
                uebernehmen(stand.auftrag)
                val error = stand.grund
                // Grund ins Logcat — Ursache in der Meldung selbst, weil MIUI
                // den Stacktrace-Anteil von Log.e gelegentlich verschluckt.
                android.util.Log.e(
                    "LlmAdventure",
                    "Story-Synthese fehlgeschlagen: $error / Ursache: ${error.cause}",
                )
                // API-Fehler sprechen für sich; sonst den Grund mitnennen,
                // damit ein Fehlschlag auch ohne Logcat einzuordnen ist.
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

    /** Der Auftrag kann von einem früheren, inzwischen verlassenen Bildschirm stammen. */
    private fun uebernehmen(auftrag: StoryWeber.Auftrag) {
        baseStory = auftrag.basis
        tags.clear()
        tags.addAll(auftrag.tags)
        questionIndex = auftrag.basis.intake.size
    }

    private fun showRetry(message: String) {
        if (retryDialog?.isShowing == true) return
        retryDialog = AlertDialog.Builder(this)
            .setTitle(R.string.newgame_weave_failed_title)
            .setMessage(message)
            .setPositiveButton(R.string.newgame_retry) { _, _ -> synthesize() }
            .setNegativeButton(R.string.cancel) { _, _ ->
                StoryWeber.quittieren()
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
        const val STATE_BASIS = "basis"
        const val STATE_TAGS = "tags"
        const val STATE_FRAGE = "frage"
        const val STATE_WEBT_SEIT = "webtSeit"
    }
}
