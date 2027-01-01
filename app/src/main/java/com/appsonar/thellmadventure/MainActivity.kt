package com.appsonar.thellmadventure

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.appsonar.common.llm.ProviderSettings
import com.appsonar.common.update.UpdateChecker
import com.appsonar.common.update.UpdateUi
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.data.SaveExport
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.databinding.ActivityMainBinding
import com.appsonar.thellmadventure.background.StoryWeaver
import kotlinx.coroutines.launch

/**
 * The main screen: title, save list, „Weiterspielen" and „Neues
 * Spiel". Carries the app menu (app settings with provider/API key,
 * update check, help) – strictly separate from the in-game menu.
 *
 * Key gate: without a stored API key every game start leads to the
 * setup screen – this game lives on AI generation.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: SaveAdapter
    private val updateChecker = UpdateChecker(VERSION_URL, BuildConfig.VERSION_CODE)

    /** Save whose export waits for the file picker; survives rotation via the instance state. */
    private var pendingExportId: String? = null
    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val save = SaveStore.getAll(this).firstOrNull { it.id == pendingExportId }
        pendingExportId = null
        if (uri == null || save == null) return@registerForActivityResult
        val written = runCatching {
            val out = contentResolver.openOutputStream(uri) ?: error("no output stream")
            out.use { it.write(SaveExport.json(save).toByteArray()) }
        }.isSuccess
        Toast.makeText(this, if (written) R.string.main_export_done else R.string.main_export_failed, Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingExportId = savedInstanceState?.getString(STATE_PENDING_EXPORT)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        adapter = SaveAdapter(onTap = ::openSave, onLongPress = ::showSaveActions)
        binding.saveList.layoutManager = LinearLayoutManager(this)
        binding.saveList.adapter = adapter

        binding.buttonContinue.setOnClickListener {
            // „Weiterspielen" takes the newest LOADABLE save (current format).
            SaveStore.getAll(this)
                .filter { it.version >= GameSave.VERSION }
                .maxByOrNull { it.updatedAt }
                ?.let(::openSave)
        }
        binding.buttonNewGame.setOnClickListener { startNewGame() }

        UpdateUi.checkSilently(this, binding.root, updateChecker)

        // An abandoned story keeps weaving in the background – once done, it shows up here.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                StoryWeaver.state.collect { if (it is StoryWeaver.State.Done) refreshSaves() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSaves()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_EXPORT, pendingExportId)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_settings -> {
            startActivity(Intent(this, AppSettingsActivity::class.java)); true
        }
        R.id.action_check_update -> {
            UpdateUi.checkManually(this, binding.root, updateChecker); true
        }
        R.id.action_help -> {
            startActivity(Intent(this, HelpActivity::class.java)); true
        }
        else -> super.onOptionsItemSelected(item)
    }

    private fun refreshSaves() {
        val saves = SaveStore.getAll(this)
        adapter.submit(saves)
        binding.buttonContinue.isEnabled = saves.any { it.version >= GameSave.VERSION }
        binding.noSavesHint.visibility = if (saves.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun startNewGame() {
        if (!ProviderSettings.isConfigured(this)) {
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        startActivity(Intent(this, NewGameActivity::class.java))
    }

    private fun openSave(save: GameSave) {
        if (save.version < GameSave.VERSION) {
            // Saves from the time before the outdoor map can no longer be loaded.
            AlertDialog.Builder(this)
                .setTitle(R.string.save_old_format_title)
                .setMessage(getString(R.string.save_old_format_message, save.name))
                .setPositiveButton(R.string.delete) { _, _ ->
                    SaveStore.delete(this, save)
                    refreshSaves()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }
        startActivity(
            Intent(this, GameActivity::class.java).putExtra(GameActivity.EXTRA_SAVE_ID, save.id)
        )
    }

    private fun showSaveActions(save: GameSave) {
        AlertDialog.Builder(this)
            .setTitle(save.name)
            .setItems(arrayOf(getString(R.string.main_export_save), getString(R.string.delete))) { _, which ->
                if (which == 0) exportSave(save) else confirmDelete(save)
            }
            .show()
    }

    private fun exportSave(save: GameSave) {
        pendingExportId = save.id
        exportLauncher.launch(SaveExport.fileName(save.name, System.currentTimeMillis()))
    }

    private fun confirmDelete(save: GameSave) {
        AlertDialog.Builder(this)
            .setTitle(R.string.main_delete_save_title)
            .setMessage(getString(R.string.main_delete_save_message, save.name))
            .setPositiveButton(R.string.delete) { _, _ ->
                SaveStore.delete(this, save)
                refreshSaves()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    companion object {
        private const val VERSION_URL =
            "https://github.com/castigaro/app-the-llm-adventure/releases/download/latest/the-llm-adventure-version.json"
        private const val STATE_PENDING_EXPORT = "pendingExport"
    }
}
