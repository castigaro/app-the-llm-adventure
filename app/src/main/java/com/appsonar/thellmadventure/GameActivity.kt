package com.appsonar.thellmadventure

import android.os.Bundle
import android.view.View
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.recyclerview.widget.LinearLayoutManager
import com.appsonar.thellmadventure.api.CraftApi
import com.appsonar.thellmadventure.api.DialogApi
import com.appsonar.thellmadventure.api.LlmClient
import com.appsonar.thellmadventure.api.MutationApi
import com.appsonar.thellmadventure.api.ParcelGenApi
import com.appsonar.thellmadventure.api.RoomGenApi
import com.appsonar.thellmadventure.audio.Boden
import com.appsonar.thellmadventure.audio.MusicDirector
import com.appsonar.thellmadventure.audio.Sfx
import com.appsonar.thellmadventure.audio.Speaker
import com.appsonar.thellmadventure.audio.Umgebung
import com.appsonar.thellmadventure.data.AppSettings
import com.appsonar.thellmadventure.data.DialogMessage
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.databinding.ActivityGameBinding
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.GameEngine
import com.appsonar.thellmadventure.game.GoalChecker
import com.appsonar.thellmadventure.hintergrund.KiDienst
import com.appsonar.thellmadventure.render.IsoView
import com.appsonar.thellmadventure.ui.CraftingController
import com.appsonar.thellmadventure.ui.InventoryBarAdapter
import com.appsonar.thellmadventure.ui.InventoryListAdapter
import com.appsonar.thellmadventure.ui.InventoryRow
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Limits
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.Wall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Der Spielbildschirm: isometrische Spielfläche mit Kamera, HUD, Inventar
 * und In-Game-Menü. Bewusst getrennt vom App-Menü (Provider-/API-Key-
 * Einstellungen sind hier NICHT erreichbar — nur über den Hauptbildschirm).
 *
 * Autosave nach jeder zustandsändernden Aktion (Kap-Krakenzahn-Muster):
 * Raumwechsel, Aufnehmen, Menü-Aktionen, onPause.
 */
class GameActivity : AppCompatActivity(), IsoView.Listener {

    private lateinit var binding: ActivityGameBinding
    private lateinit var save: GameSave

    private var activeItemId: String? = null
    private var resumedAt = 0L
    private var busy = false
    private var dialogNpc: Npc? = null

    private lateinit var barAdapter: InventoryBarAdapter
    private lateinit var listAdapter: InventoryListAdapter
    private lateinit var crafting: CraftingController
    private lateinit var music: MusicDirector
    private lateinit var speaker: Speaker

    /** Die letzten Meldungen der Kommentarzeile, neueste zuletzt. */
    private val recentComments = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGameBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val saveId = intent.getStringExtra(EXTRA_SAVE_ID)
        save = saveId?.let { SaveStore.get(this, it) } ?: DemoWorld.newSave(
            getString(R.string.save_default_name)
        ).also { SaveStore.add(this, it) }

        binding.isoView.listener = this
        binding.isoView.playerLook = save.playerLook
        binding.isoView.npcProvider = { npcId -> save.world.npcs[npcId] }

        barAdapter = InventoryBarAdapter(::onInventoryTap)
        binding.inventoryBar.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.inventoryBar.adapter = barAdapter

        listAdapter = InventoryListAdapter(::onInventoryTap)
        binding.inventoryList.layoutManager = LinearLayoutManager(this)
        binding.inventoryList.adapter = listAdapter

        binding.buttonMenu.setOnClickListener { showMenu() }
        binding.buttonRecenter.setOnClickListener { binding.isoView.recenterCamera() }
        binding.buttonInventoryToggle.setOnClickListener { toggleInventoryPanel() }
        binding.buttonHistory.setOnClickListener { showRecentComments() }
        binding.buttonCraft.setOnClickListener { crafting.open() }
        binding.commentBar.setOnClickListener { binding.commentBar.visibility = View.GONE }
        binding.dialogOverlay.dialogClose.setOnClickListener { closeDialog() }

        crafting = CraftingController(
            binding = binding.craftOverlay,
            inventory = { save.world.inventory() },
            onCombine = ::onCraftCombine,
        )
        music = MusicDirector(this)
        Sfx.vorbereiten()
        speaker = Speaker(this) { speaking -> music.duck(speaking) }

        // Zurück-Taste schließt zuerst offene Overlays.
        onBackPressedDispatcher.addCallback(this) {
            when {
                binding.craftOverlay.root.visibility == View.VISIBLE -> crafting.close()
                binding.dialogOverlay.dialogRoot.visibility == View.VISIBLE -> closeDialog()
                binding.inventoryPanel.visibility == View.VISIBLE -> toggleInventoryPanel()
                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }

        if (save.roomId == GameSave.ORT_DRAUSSEN) {
            enterOutdoor(save.ptx to save.pty)
        } else {
            enterRoom(save.roomId, save.ptx to save.pty)
        }
        refreshInventory()

        // Beim allerersten Start die Prämisse erzählen — sie bleibt als
        // antippbare Meldung stehen und wird (falls aktiv) vorgelesen.
        if (save.playtimeMs == 0L) {
            save.world.story?.praemisse?.takeIf { it.isNotBlank() }?.let { comment(it) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        speaker.shutdown()
        music.release()
    }

    override fun onResume() {
        super.onResume()
        resumedAt = System.currentTimeMillis()
        // Läuft noch eine Generierung, bleibt die Spielfläche ruhig (siehe setLoading).
        binding.isoView.animate = !busy
        binding.isoView.einfach = AppSettings.isSimpleGraphics(this)
        applyFullscreen(AppSettings.isFullscreen(this))
        playRoomMusic()
    }

    override fun onPause() {
        super.onPause()
        binding.isoView.animate = false
        speaker.stop()
        music.stop()
        save.playtimeMs += System.currentTimeMillis() - resumedAt
        // Während die KI baut, gehört die Welt dem IO-Thread — er sichert sie danach selbst.
        if (!busy) autosave()
    }

    /** Spielt die Melodie des aktuellen Orts (manifestierte KI-Melodie oder eingebaute). */
    private fun playRoomMusic() {
        if (save.roomId == GameSave.ORT_DRAUSSEN) {
            val parcel = save.world.outdoor?.parcelForTile(save.ptx, save.pty) ?: return
            umgebungAnpassen(save.ptx, save.pty)
            music.switchTo(parcel.id, parcel.melodyId?.let { save.world.melodies[it] })
            return
        }
        val room = save.world.room(save.roomId) ?: return
        val spec = room.melodyId?.let { save.world.melodies[it] }
        // Die Geräusche sind schneller gerechnet als die Musik — sie füllen die Pause.
        umgebungAnpassen(save.ptx, save.pty)
        music.switchTo(room.id, spec)
    }

    /** Feuer, Wasser, Vögel …: je nach Ort und Abstand lauter oder leiser. */
    private fun umgebungAnpassen(tx: Int, ty: Int) {
        val map = save.world.outdoor
        music.umgebung(
            if (save.roomId == GameSave.ORT_DRAUSSEN && map != null) Umgebung.draussen(map, tx, ty)
            else save.world.room(save.roomId)?.let { Umgebung.imRaum(it, tx, ty) }.orEmpty(),
        )
    }

    override fun onSchritt(tx: Int, ty: Int) {
        val boden = if (save.roomId == GameSave.ORT_DRAUSSEN) {
            Boden.draussen(save.world.outdoor?.terrainAt(tx, ty))
        } else {
            val room = save.world.room(save.roomId) ?: return
            Boden.imRaum(room.palette, aufTeppich = room.propAt(tx, ty)?.type == PropType.TEPPICH)
        }
        Sfx.schritt(this, boden)
        umgebungAnpassen(tx, ty)
    }

    // ---- Ort & Bewegung -----------------------------------------------------

    private fun enterRoom(roomId: String, tile: Pair<Int, Int>) {
        val room = save.world.room(roomId) ?: return
        save.roomId = roomId
        save.ptx = tile.first
        save.pty = tile.second
        binding.isoView.bind(room, tile)
        binding.roomLabel.text = room.name
        playRoomMusic()
    }

    /** Auf die Außenkarte wechseln; [tile] ist eine GLOBALE Kachel. */
    private fun enterOutdoor(tile: Pair<Int, Int>) {
        val outdoor = save.world.outdoor ?: return
        save.roomId = GameSave.ORT_DRAUSSEN
        save.ptx = tile.first
        save.pty = tile.second
        binding.isoView.bindKarte(outdoor, tile)
        binding.roomLabel.text =
            outdoor.parcelForTile(tile.first, tile.second)?.name ?: getString(R.string.app_name)
        playRoomMusic()
    }

    override fun onDoorReached(door: Door) {
        rememberPlayerTile()
        val target = door.targetRoomId
        when {
            door.locked -> {
                Sfx.play(this, Sfx.VERSCHLOSSEN)
                comment(door.lockHint ?: getString(R.string.door_locked))
            }
            target == null -> generateRoom(door)
            target.startsWith(RoomGenApi.WELT_PREFIX) -> {
                // Tür nach draußen: vor die Gebäudetür auf die Karte treten.
                val building = save.world.outdoor?.buildings
                    ?.get(target.removePrefix(RoomGenApi.WELT_PREFIX)) ?: return
                Sfx.play(this, Sfx.DOOR)
                enterOutdoor(building.doorTile())
                comment(getString(R.string.outdoor_entered))
                autosave()
            }
            else -> {
                val targetRoom = save.world.room(target) ?: return
                val entry = entryTile(targetRoom, from = save.roomId)
                Sfx.play(this, Sfx.DOOR)
                enterRoom(target, entry)
                comment(getString(R.string.room_entered, targetRoom.name))
                autosave()
            }
        }
    }

    override fun onBuildingReached(building: Building) {
        rememberPlayerTile()
        val target = building.targetRoomId
        when {
            building.locked -> {
                Sfx.play(this, Sfx.VERSCHLOSSEN)
                comment(building.lockHint ?: getString(R.string.building_locked))
            }
            target == null -> generateInterior(building)
            else -> {
                val targetRoom = save.world.room(target) ?: return
                val entry = entryTile(targetRoom, from = "${RoomGenApi.WELT_PREFIX}${building.id}")
                Sfx.play(this, Sfx.DOOR)
                enterRoom(target, entry)
                comment(getString(R.string.room_entered, targetRoom.name))
                autosave()
            }
        }
    }

    override fun onFrontierReached(gx: Int, gy: Int) {
        generateParcel(gx, gy)
    }

    /** Unentdeckte Tür → Raum von der KI erzeugen lassen (mit Lade-Overlay). */
    private fun generateRoom(door: Door) {
        val origin = save.world.room(save.roomId) ?: return
        erschaffen(
            "Raum-Generierung", R.string.room_generating, R.string.door_stuck,
            { RoomGenApi.generate(this, save, origin, door) },
        ) { room -> betreteNeuenRaum(room, from = origin.id) }
    }

    /** Gebäude mit unentdecktem Inneren → Innenraum von der KI erzeugen lassen. */
    private fun generateInterior(building: Building) {
        erschaffen(
            "Innenraum-Generierung", R.string.room_generating, R.string.door_stuck,
            { RoomGenApi.generateInterior(this, save, building) },
        ) { room -> betreteNeuenRaum(room, from = "${RoomGenApi.WELT_PREFIX}${building.id}") }
    }

    /** Nebelrand → Nachbarparzelle von der KI erzeugen lassen. */
    private fun generateParcel(gx: Int, gy: Int) {
        if (save.world.outdoor?.parcelAt(gx, gy) != null) return
        erschaffen(
            "Parzellen-Generierung", R.string.land_forming, R.string.fog_stays,
            { ParcelGenApi.generate(this, save, gx, gy) },
        ) { parcel ->
            // Kein Ortswechsel: der Nebel weicht, die Karte wächst weiter.
            // Die Terrain-Pictures der Nachbarn sind jetzt veraltet (Säume).
            binding.isoView.kartenCacheLeeren()
            Sfx.play(this, Sfx.NEBEL)
            binding.roomLabel.text =
                save.world.outdoor?.parcelForTile(save.ptx, save.pty)?.name ?: parcel.name
            commentNewPlace(parcel.name)
        }
    }

    private fun betreteNeuenRaum(room: Room, from: String) {
        Sfx.play(this, Sfx.DOOR)
        enterRoom(room.id, entryTile(room, from))
        commentNewPlace(room.name)
    }

    /**
     * Lässt die KI einen neuen Ort erschaffen. Der Aufruf übersteht das
     * Minimieren ([KiDienst]); die neue Welt wird sofort gesichert, gezeigt
     * (und vertont) wird sie erst, wenn der Spieler wieder hinsieht.
     */
    private fun <T> erschaffen(
        wo: String,
        ladetext: Int,
        misserfolg: Int,
        bauen: () -> T,
        zeigen: (T) -> Unit,
    ) {
        if (busy) return
        setLoading(true, getString(ladetext))
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    KiDienst.waehrend(this@GameActivity) { bauen() }.also { SaveStore.update(this@GameActivity, save) }
                }
            }
            withResumed {
                setLoading(false, "")
                result.onSuccess {
                    zeigen(it)
                    autosave()
                }.onFailure { error ->
                    // Ursache ins Logcat — MIUI verschluckt Stacktraces von Log.e gern.
                    android.util.Log.e("LlmAdventure", "$wo fehlgeschlagen: $error / Ursache: ${error.cause}")
                    // Kein Offline-Inhalt: Tür „klemmt", Nebel „weicht nicht" — erneut versuchbar.
                    comment(getString(misserfolg))
                    (error as? LlmClient.ApiException)?.message?.let {
                        android.widget.Toast.makeText(this@GameActivity, it, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    /** Meldung nach neu erschaffenem Ort — mit einmaligem Wachstums-Hinweis. */
    private fun commentNewPlace(name: String) {
        if (!save.growthHintShown && save.world.orteCount() >= Limits.MAX_ORTE) {
            // Kein Hard-Cap: einmal pro Spielstand darauf hinweisen,
            // dass weitere Orte die KI-Anfragen wachsen lassen.
            save.growthHintShown = true
            comment(getString(R.string.world_growth_hint))
        } else {
            comment(getString(R.string.room_entered, name))
        }
    }

    private fun setLoading(loading: Boolean, text: String) {
        busy = loading
        binding.loadingOverlay.root.visibility = if (loading) View.VISIBLE else View.GONE
        binding.loadingOverlay.loadingText.text = text
        // Während der Generierung ruht die Spielfläche: spart Strom und
        // verhindert, dass der Zeichen-Thread die halb gebaute Karte liest,
        // die der IO-Thread gerade manifestiert.
        binding.isoView.animate = !loading
    }

    /** Eintrittskachel im Zielraum: eine Kachel einwärts der Rücktür. */
    private fun entryTile(targetRoom: Room, from: String): Pair<Int, Int> {
        val backDoor = targetRoom.doors.firstOrNull { it.targetRoomId == from }
            ?: return targetRoom.w / 2 to targetRoom.h / 2
        val (tx, ty) = backDoor.tile(targetRoom.w, targetRoom.h)
        val inward = when (backDoor.wall) {
            Wall.N -> tx to ty + 1
            Wall.S -> tx to ty - 1
            Wall.W -> tx + 1 to ty
            Wall.O -> tx - 1 to ty
        }
        return if (targetRoom.walkable(inward.first, inward.second)) inward else tx to ty
    }

    override fun onPropReached(prop: Prop) {
        rememberPlayerTile()
        val active = activeItemId?.let { save.world.items[it] }

        // 1) „Benutze [Gegenstand] mit [Requisite]" → KI-Schiedsrichter
        if (active != null && active.holder == Item.HOLDER_INVENTORY) {
            runMutation(prop, active)
            return
        }
        // 2) Offen liegender Gegenstand → aufnehmen (verschwindet aus dem Raum)
        val itemId = prop.itemId
        if (itemId != null && prop.states["verschlossen"] != true) {
            val item = save.world.items[itemId]
            GameEngine.apply(save, listOf(Effect.TakeItem(itemId)))
            Sfx.play(this, Sfx.PICKUP)
            comment(getString(R.string.item_taken, item?.name ?: itemId))
            refreshInventory()
            autosave()
            checkGoal()
            return
        }
        // 3) Sonst: die Requisite ohne Gegenstand benutzen → KI-Schiedsrichter
        runMutation(prop, null)
    }

    private fun runMutation(prop: Prop, withItem: Item?) {
        if (busy) return
        Sfx.fuer(prop.type)?.let { Sfx.play(this, it) }
        // Cache-Treffer laufen sofort und offline (keine Effekte mehr).
        setLoading(true, getString(R.string.room_generating))
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    MutationApi.interact(this@GameActivity, save, save.roomId, prop, withItem)
                }
            }
            setLoading(false, "")
            result.onSuccess { res ->
                if (!res.gecacht) GameEngine.apply(save, res.effekte)
                comment(res.text)
                activeItemId = null
                refreshInventory()
                autosave()
                checkGoal()
            }.onFailure {
                comment(getString(R.string.use_nothing_happens))
            }
        }
    }

    override fun onNpcReached(npc: Npc) {
        rememberPlayerTile()
        openDialog(npc)
    }

    override fun onWalkOnly() {
        rememberPlayerTile()
    }

    override fun onBlockedTarget() {
        Sfx.play(this, Sfx.ERROR)
        comment(getString(R.string.walk_blocked))
    }

    override fun onPanModeChanged(panning: Boolean) {
        binding.buttonRecenter.visibility = if (panning) View.VISIBLE else View.GONE
    }

    private fun rememberPlayerTile() {
        val (tx, ty) = binding.isoView.playerTile()
        save.ptx = tx
        save.pty = ty
        // Draußen: Gebietsname und Musik folgen der aktuellen Parzelle.
        if (save.roomId == GameSave.ORT_DRAUSSEN) {
            save.world.outdoor?.parcelForTile(tx, ty)?.let { parcel ->
                if (binding.roomLabel.text != parcel.name) {
                    binding.roomLabel.text = parcel.name
                    playRoomMusic()
                }
            }
        }
    }

    // ---- Inventar --------------------------------------------------------------

    private fun onInventoryTap(item: Item) {
        activeItemId = if (activeItemId == item.id) null else item.id
        refreshInventory()
        comment(
            if (activeItemId != null) getString(R.string.use_needs_target, item.name)
            else getString(R.string.item_deselected)
        )
    }

    private fun refreshInventory() {
        // Zustandsänderungen (Aufnehmen, Effekte, Craften) sollen sofort
        // sichtbar werden — die gestufte Animationsschleife könnte gerade ruhen.
        binding.isoView.invalidate()
        val inventory = save.world.inventory()
        barAdapter.submit(inventory, activeItemId)
        binding.buttonCraft.isEnabled = inventory.size >= 2

        val rows = mutableListOf<InventoryRow>()
        rows.add(
            InventoryRow.Header(
                if (inventory.isEmpty()) getString(R.string.inventory_empty)
                else getString(R.string.inventory_items)
            )
        )
        inventory.forEach { rows.add(InventoryRow.ItemRow(it)) }
        if (save.world.skills.isNotEmpty()) {
            rows.add(InventoryRow.Header(getString(R.string.inventory_skills)))
            save.world.skills.values.forEach { rows.add(InventoryRow.SkillRow(it)) }
        }
        listAdapter.submit(rows, activeItemId)
    }

    private fun toggleInventoryPanel() {
        val open = binding.inventoryPanel.visibility == View.VISIBLE
        binding.inventoryPanel.visibility = if (open) View.GONE else View.VISIBLE
        binding.buttonInventoryToggle.text =
            getString(if (open) R.string.inventory_expand else R.string.inventory_collapse)
    }

    // ---- HUD ---------------------------------------------------------------

    /** Zeigt eine Meldung an, bis der Spieler sie antippt; merkt die letzten drei. */
    private fun comment(text: String) {
        binding.commentBar.text = text
        binding.commentBar.visibility = View.VISIBLE
        recentComments.addLast(text)
        while (recentComments.size > RECENT_COMMENTS) recentComments.removeFirst()
        speaker.speak(this, text)
    }

    private fun showRecentComments() {
        val message =
            if (recentComments.isEmpty()) getString(R.string.history_empty)
            else recentComments.reversed().joinToString("\n\n") { "• $it" }
        AlertDialog.Builder(this)
            .setTitle(R.string.history_title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    // ---- In-Game-Menü (getrennt vom App-Menü) --------------------------------

    private fun showMenu() {
        val fullscreen = AppSettings.isFullscreen(this)
        val optionen = arrayOf(
            getString(R.string.game_save),
            getString(R.string.game_save_as_story),
            getString(R.string.game_settings),
            getString(if (fullscreen) R.string.menu_fullscreen_off else R.string.menu_fullscreen_on),
            getString(R.string.game_quit),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.game_menu_title)
            .setItems(optionen) { _, which ->
                when (which) {
                    0 -> saveNamedSlot()
                    1 -> saveAsStory()
                    2 -> startActivity(android.content.Intent(this, GameSettingsActivity::class.java))
                    3 -> {
                        AppSettings.setFullscreen(this, !fullscreen)
                        applyFullscreen(!fullscreen)
                    }
                    4 -> confirmQuit()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** „Als neue Geschichte sichern": Schnappschuss der Welt als Startvorlage. */
    private fun saveAsStory() {
        rememberPlayerTile()
        autosave()
        val input = android.widget.EditText(this).apply {
            setText(save.world.story?.titel ?: save.name)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.game_save_as_story_title)
            .setMessage(R.string.game_save_as_story_message)
            .setView(input)
            .setPositiveButton(R.string.game_save_as_story_confirm) { _, _ ->
                val name = input.text.toString().ifBlank { save.name }
                com.appsonar.thellmadventure.data.StoryTemplates.saveFrom(this, save, name)
                comment(getString(R.string.game_saved_as_story))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun saveNamedSlot() {
        rememberPlayerTile()
        autosave()
        val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())
        val clone = save.cloneAs(getString(R.string.save_clone_name, stamp))
        SaveStore.add(this, clone)
        comment(getString(R.string.game_saved))
    }

    private fun confirmQuit() {
        AlertDialog.Builder(this)
            .setTitle(R.string.game_quit_title)
            .setMessage(R.string.game_quit_message)
            .setPositiveButton(R.string.game_quit) { _, _ -> finish() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun autosave() {
        rememberPlayerTile()
        SaveStore.update(this, save)
    }

    // ---- Dialog (Optionen-basiert) -------------------------------------------

    private fun openDialog(npc: Npc) {
        if (busy) return
        dialogNpc = npc
        Sfx.play(this, Sfx.DIALOG)
        activeItemId = null
        binding.dialogOverlay.dialogRoot.visibility = View.VISIBLE
        binding.dialogOverlay.dialogNpcName.text = npc.name
        binding.dialogOverlay.dialogSpeech.text = ""
        binding.dialogOverlay.dialogOptions.removeAllViews()
        requestDialogTurn(npc, chosen = null)
    }

    private fun requestDialogTurn(npc: Npc, chosen: String?) {
        setDialogLoading(true)
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { DialogApi.turn(this@GameActivity, save, npc, chosen) }
            }
            setDialogLoading(false)
            result.onSuccess { turn ->
                // Verlauf fortschreiben: gewählte Antwort + NPC-Rede
                chosen?.let { save.historyFor(npc.id).add(DialogMessage(DialogMessage.ROLE_PLAYER, it)) }
                save.historyFor(npc.id).add(DialogMessage(DialogMessage.ROLE_NPC, turn.sag))
                GameEngine.apply(save, turn.effekte)
                showDialogTurn(npc, turn)
                val (pitch, rate) = Speaker.voiceFor(npc.id)
                speaker.speak(this@GameActivity, turn.sag, pitch, rate)
                refreshInventory()
                autosave()
                checkGoal()
            }.onFailure {
                // Kein Offline-Dialog: die Figur ist „beschäftigt".
                comment(getString(R.string.dialog_busy, npc.name))
                closeDialog()
                (it as? LlmClient.ApiException)?.message?.let { msg ->
                    android.widget.Toast.makeText(this@GameActivity, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showDialogTurn(npc: Npc, turn: DialogApi.Turn) {
        if (save.finished) return // Ende-Dialog übernimmt
        binding.dialogOverlay.dialogSpeech.text = turn.sag
        binding.dialogOverlay.dialogOptions.removeAllViews()
        turn.optionen.forEach { option ->
            val button = com.google.android.material.button.MaterialButton(
                this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = option
                isAllCaps = false
                // Auf dem dunklen Overlay wäre das Theme-Lila kaum lesbar.
                setTextColor(0xFFF5F1E6.toInt())
                strokeColor = android.content.res.ColorStateList.valueOf(0x66F5F1E6)
                rippleColor = android.content.res.ColorStateList.valueOf(0x33FFFFFF)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = resources.getDimensionPixelSize(R.dimen.option_gap) }
                setOnClickListener {
                    Sfx.play(this@GameActivity, Sfx.TIPP)
                    requestDialogTurn(npc, option)
                }
            }
            binding.dialogOverlay.dialogOptions.addView(button)
        }
    }

    private fun setDialogLoading(loading: Boolean) {
        binding.dialogOverlay.dialogSpinner.visibility = if (loading) View.VISIBLE else View.GONE
        for (i in 0 until binding.dialogOverlay.dialogOptions.childCount) {
            binding.dialogOverlay.dialogOptions.getChildAt(i).isEnabled = !loading
        }
    }

    private fun closeDialog() {
        dialogNpc = null
        speaker.stop()
        binding.dialogOverlay.dialogRoot.visibility = View.GONE
    }

    // ---- Crafting ------------------------------------------------------------

    private fun onCraftCombine(inputIds: List<String>) {
        if (busy) return
        setLoading(true, getString(R.string.room_generating))
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { CraftApi.craft(this@GameActivity, save, inputIds) }
            }
            setLoading(false, "")
            result.onSuccess { res ->
                if (res.erfolg) {
                    Sfx.play(this@GameActivity, Sfx.CRAFT)
                    crafting.close()
                    comment(res.text)
                }
                crafting.reset()
                // Fehlschlag: Urteil im Overlay zeigen — die Kommentarzeile
                // läge hinter dem offenen Overlay und wäre unsichtbar.
                if (!res.erfolg) crafting.showResult(res.text)
                refreshInventory()
                crafting.refreshInventory()
                autosave()
                checkGoal()
            }.onFailure {
                crafting.showResult(getString(R.string.craft_slipped))
            }
        }
    }

    // ---- Ziel & Ende ---------------------------------------------------------

    /** Prüft nach jeder Zustandsänderung, ob das geheime Ziel erreicht ist. */
    private fun checkGoal() {
        if (GoalChecker.isReached(save)) {
            GameEngine.apply(save, listOf(Effect.EndGame))
            autosave()
            showEnding()
        }
    }

    private fun showEnding() {
        Sfx.play(this, Sfx.SUCCESS)
        val world = save.world
        val ziel = world.story?.geheimesZiel?.umschreibung.orEmpty()
        val minuten = (save.playtimeMs + (System.currentTimeMillis() - resumedAt)) / 60000
        val message = getString(
            R.string.ending_message,
            world.story?.titel.orEmpty(),
            ziel,
            world.orteCount(),
            minuten,
        )
        speaker.speak(this, getString(R.string.ending_title))
        AlertDialog.Builder(this)
            .setTitle(R.string.ending_title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(R.string.ending_continue, null)
            .setNegativeButton(R.string.ending_back) { _, _ -> finish() }
            .show()
    }

    // ---- Vollbild ------------------------------------------------------------

    private fun applyFullscreen(enabled: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (enabled) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        const val EXTRA_SAVE_ID = "saveId"
        private const val RECENT_COMMENTS = 3
    }
}
