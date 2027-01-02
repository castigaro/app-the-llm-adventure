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
import com.appsonar.thellmadventure.audio.Floor
import com.appsonar.thellmadventure.audio.MusicDirector
import com.appsonar.thellmadventure.audio.Sfx
import com.appsonar.thellmadventure.audio.Speaker
import com.appsonar.thellmadventure.audio.Ambience
import com.appsonar.thellmadventure.data.AppSettings
import com.appsonar.thellmadventure.data.DialogMessage
import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.data.SaveStore
import com.appsonar.thellmadventure.databinding.ActivityGameBinding
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.GameEngine
import com.appsonar.thellmadventure.game.GoalChecker
import com.appsonar.thellmadventure.game.PlotEngine
import com.appsonar.thellmadventure.background.AiService
import com.appsonar.thellmadventure.render.IsoView
import com.appsonar.thellmadventure.ui.CraftingController
import com.appsonar.thellmadventure.ui.DiaryText
import com.appsonar.thellmadventure.ui.PlotNoticeText
import com.appsonar.thellmadventure.ui.InventoryBarAdapter
import com.appsonar.thellmadventure.ui.InventoryListAdapter
import com.appsonar.thellmadventure.ui.InventoryRow
import com.appsonar.thellmadventure.world.Building
import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.Door
import com.appsonar.thellmadventure.world.Interiors
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.ItemRole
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
 * The game screen: isometric play area with camera, HUD, inventory
 * and in-game menu. Deliberately separate from the app menu (provider/API key
 * settings are NOT reachable here – only via the main screen).
 *
 * Autosave after every state-changing action (Kap-Krakenzahn pattern):
 * room change, pickup, menu actions, onPause.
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

    /** The latest messages of the comment bar, newest last. */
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
        binding.isoView.itemSelected = { activeItemId != null }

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
        Sfx.prepare()
        speaker = Speaker(this) { speaking -> music.duck(speaking) }

        // The back button closes open overlays first.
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

        if (save.roomId == GameSave.PLACE_OUTDOORS) {
            enterOutdoor(save.ptx to save.pty)
        } else {
            enterRoom(save.roomId, save.ptx to save.pty)
        }
        refreshInventory()

        // On the very first start, tell the premise – it stays as a
        // tappable message and is read aloud (if enabled).
        if (save.playtimeMs == 0L) {
            save.world.story?.premise?.takeIf { it.isNotBlank() }?.let { comment(it) }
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
        // While a generation is still running, the play area stays still (see setLoading).
        binding.isoView.animate = !busy
        binding.isoView.simple = AppSettings.isSimpleGraphics(this)
        applyFullscreen(AppSettings.isFullscreen(this))
        playRoomMusic()
    }

    override fun onPause() {
        super.onPause()
        binding.isoView.animate = false
        speaker.stop()
        music.stop()
        save.playtimeMs += System.currentTimeMillis() - resumedAt
        // While the AI is building, the world belongs to the IO thread – it saves it itself afterwards.
        if (!busy) autosave()
    }

    /** Plays the melody of the current place (manifested AI melody or a built-in one). */
    private fun playRoomMusic() {
        if (save.roomId == GameSave.PLACE_OUTDOORS) {
            val parcel = save.world.outdoor?.parcelForTile(save.ptx, save.pty) ?: return
            adjustAmbience(save.ptx, save.pty)
            music.switchTo(parcel.id, parcel.melodyId?.let { save.world.melodies[it] })
            return
        }
        val room = save.world.room(save.roomId) ?: return
        val spec = room.melodyId?.let { save.world.melodies[it] }
        // The sounds render faster than the music – they fill the gap.
        adjustAmbience(save.ptx, save.pty)
        music.switchTo(room.id, spec)
    }

    /** Fire, water, birds …: louder or quieter depending on place and distance. */
    private fun adjustAmbience(tx: Int, ty: Int) {
        val map = save.world.outdoor
        music.ambience(
            if (save.roomId == GameSave.PLACE_OUTDOORS && map != null) Ambience.outdoors(map, tx, ty)
            else save.world.room(save.roomId)?.let { Ambience.inRoom(it, tx, ty) }.orEmpty(),
        )
    }

    override fun onFootstep(tx: Int, ty: Int) {
        val floor = if (save.roomId == GameSave.PLACE_OUTDOORS) {
            Floor.outdoors(save.world.outdoor?.terrainAt(tx, ty))
        } else {
            val room = save.world.room(save.roomId) ?: return
            Floor.inRoom(room.palette, onCarpet = room.propAt(tx, ty)?.type == PropType.TEPPICH)
        }
        Sfx.footstep(this, floor)
        adjustAmbience(tx, ty)
    }

    // ---- Place & movement ---------------------------------------------------

    private fun enterRoom(roomId: String, tile: Pair<Int, Int>) {
        val room = save.world.room(roomId) ?: return
        save.roomId = roomId
        save.ptx = tile.first
        save.pty = tile.second
        binding.isoView.bind(room, tile)
        binding.roomLabel.text = room.name
        playRoomMusic()
    }

    /** Switches to the outdoor map; [tile] is a GLOBAL tile. */
    private fun enterOutdoor(tile: Pair<Int, Int>) {
        val outdoor = save.world.outdoor ?: return
        save.roomId = GameSave.PLACE_OUTDOORS
        save.ptx = tile.first
        save.pty = tile.second
        binding.isoView.bindMap(outdoor, tile)
        binding.roomLabel.text =
            outdoor.parcelForTile(tile.first, tile.second)?.name ?: getString(R.string.app_name)
        playRoomMusic()
    }

    override fun onDoorReached(door: Door) {
        rememberPlayerTile()
        val target = door.targetRoomId
        when {
            door.locked -> tryLock(save.world.doorKey(save.roomId, door), door.lockHint ?: getString(R.string.door_locked))
            target == null -> generateRoom(door)
            target.startsWith(RoomGenApi.WORLD_PREFIX) -> {
                // Door to the outside: step onto the map in front of the building door.
                val building = save.world.outdoor?.buildings
                    ?.get(target.removePrefix(RoomGenApi.WORLD_PREFIX)) ?: return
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
            building.locked -> tryLock(building.id, building.lockHint ?: getString(R.string.building_locked))
            target == null -> generateInterior(building)
            else -> {
                val targetRoom = save.world.room(target) ?: return
                val entry = entryTile(targetRoom, from = "${RoomGenApi.WORLD_PREFIX}${building.id}")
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

    /** Undiscovered door → have the AI generate the room (with loading overlay). */
    private fun generateRoom(door: Door) {
        val origin = save.world.room(save.roomId) ?: return
        create(
            "Raum-Generierung", R.string.room_generating, R.string.door_stuck,
            { RoomGenApi.generate(this, save, origin, door) },
        ) { room -> enterNewRoom(room, from = origin.id) }
    }

    /** Building with an undiscovered interior → have the AI generate the interior. */
    private fun generateInterior(building: Building) {
        create(
            "Innenraum-Generierung", R.string.room_generating, R.string.door_stuck,
            { RoomGenApi.generateInterior(this, save, building) },
        ) { room -> enterNewRoom(room, from = "${RoomGenApi.WORLD_PREFIX}${building.id}") }
    }

    /** Fog edge → have the AI generate the neighboring parcel. */
    private fun generateParcel(gx: Int, gy: Int) {
        if (save.world.outdoor?.parcelAt(gx, gy) != null) return
        create(
            "Parzellen-Generierung", R.string.land_forming, R.string.fog_stays,
            { ParcelGenApi.generate(this, save, gx, gy) },
        ) { parcel ->
            // No change of place: the fog clears, the map keeps growing.
            // The terrain pictures of the neighbors are outdated now (seams).
            binding.isoView.clearMapCache()
            Sfx.play(this, Sfx.FOG)
            binding.roomLabel.text =
                save.world.outdoor?.parcelForTile(save.ptx, save.pty)?.name ?: parcel.name
            commentNewPlace(parcel.name)
        }
    }

    private fun enterNewRoom(room: Room, from: String) {
        Sfx.play(this, Sfx.DOOR)
        enterRoom(room.id, entryTile(room, from))
        commentNewPlace(room.name)
    }

    /**
     * Has the AI create a new place. The call survives minimizing
     * ([AiService]); the new world is saved right away, but it is shown
     * (and given sound) only once the player looks again.
     */
    private fun <T> create(
        where: String,
        loadingText: Int,
        failure: Int,
        build: () -> T,
        show: (T) -> Unit,
    ) {
        if (busy) return
        setLoading(true, getString(loadingText))
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    AiService.during(this@GameActivity) { build() }.also { SaveStore.update(this@GameActivity, save) }
                }
            }
            withResumed {
                setLoading(false, "")
                result.onSuccess {
                    show(it)
                    autosave()
                }.onFailure { error ->
                    // Cause into Logcat – MIUI tends to swallow stack traces from Log.e.
                    android.util.Log.e("LlmAdventure", "$where fehlgeschlagen: $error / Ursache: ${error.cause}")
                    // No offline content: the door "is stuck", the fog "won't clear" – can be retried.
                    comment(getString(failure))
                    (error as? LlmClient.ApiException)?.message?.let {
                        android.widget.Toast.makeText(this@GameActivity, it, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    /** Message after a newly created place – with a one-time growth hint. */
    private fun commentNewPlace(name: String) {
        if (!save.growthHintShown && save.world.placeCount() >= Limits.MAX_PLACES) {
            // No hard cap: point out once per save game
            // that more places make the AI requests grow.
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
        // During generation the play area rests: this saves power and
        // prevents the drawing thread from reading the half-built map
        // that the IO thread is manifesting right now.
        binding.isoView.animate = !loading
    }

    /** Entry tile in the target room: one tile inward from the back door. */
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

        // 1) A locked plot container is the engine's business, with or without an item.
        if (prop.states["verschlossen"] == true && PlotEngine.lockAt(save, prop.id) != null) {
            tryLock(prop.id, getString(R.string.prop_locked, prop.name))
            return
        }
        // 2) "Use [item] with [prop]" → AI referee
        if (active != null && active.holder == Item.HOLDER_INVENTORY) {
            runMutation(prop, active)
            return
        }
        // 3) Nothing selected, but the player carries what a planned use here needs → offer it.
        val offered = PlotEngine.offeredUse(save, prop.id)
        if (offered != null) {
            val put = prop.type in CONTAINERS && prop.states["verschlossen"] != true
            askUse(offered, put, yes = { runMutation(prop, offered) }, no = { touchProp(prop) })
            return
        }
        touchProp(prop)
    }

    /** Tapping a prop without an item: pick up what lies in the open, else use the prop (AI referee). */
    private fun touchProp(prop: Prop) {
        // Item lying in the open → pick it up (disappears from the room)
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
        // Otherwise: use the prop without an item → AI referee
        runMutation(prop, null)
    }

    /** Asks whether to use the carried [item] here; [put] words it as putting the item in. */
    private fun askUse(item: Item, put: Boolean, yes: () -> Unit, no: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(getString(if (put) R.string.use_offer_put else R.string.use_offer, item.name))
            .setPositiveButton(R.string.yes) { _, _ -> yes() }
            .setNegativeButton(R.string.no) { _, _ -> no() }
            .show()
    }

    private fun runMutation(prop: Prop, withItem: Item?) {
        if (busy) return
        Sfx.forProp(prop.type)?.let { Sfx.play(this, it) }
        // Cache hits run immediately and offline (no more effects).
        setLoading(true, getString(R.string.room_generating))
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    MutationApi.interact(this@GameActivity, save, save.roomId, prop, withItem)
                }
            }
            setLoading(false, "")
            result.onSuccess { res ->
                // Cached results carry only observations for the plot, which is idempotent.
                GameEngine.apply(save, res.effects)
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

    /**
     * A locked door, building or container: with an active item the plot
     * engine tries it as the opener; without one it offers a carried opener,
     * otherwise only the [hint] is shown.
     */
    private fun tryLock(worldId: String, hint: String, itemId: String? = activeItemId) {
        if (itemId == null) {
            PlotEngine.offeredUse(save, worldId)?.let { offered ->
                askUse(offered, put = false, yes = { tryLock(worldId, hint, offered.id) }, no = { showLockHint(hint) })
                return
            }
        }
        when (val tap = PlotEngine.tapLock(save, itemId, worldId)) {
            PlotEngine.LockTap.Opened -> {
                Sfx.play(this, Sfx.DOOR)
                activeItemId = null
                refreshInventory()
                autosave()
                checkGoal()
            }
            is PlotEngine.LockTap.StaysShut -> {
                Sfx.play(this, Sfx.LOCKED)
                comment(getString(R.string.lock_stays_shut, tap.itemName))
            }
            PlotEngine.LockTap.ShowHint -> showLockHint(hint)
        }
    }

    private fun showLockHint(hint: String) {
        Sfx.play(this, Sfx.LOCKED)
        comment(hint)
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
        // Outdoors: area name and music follow the current parcel.
        if (save.roomId == GameSave.PLACE_OUTDOORS) {
            save.world.outdoor?.parcelForTile(tx, ty)?.let { parcel ->
                if (binding.roomLabel.text != parcel.name) {
                    binding.roomLabel.text = parcel.name
                    playRoomMusic()
                }
            }
        }
    }

    // ---- Inventory -------------------------------------------------------------

    private fun onInventoryTap(item: Item) {
        activeItemId = if (activeItemId == item.id) null else item.id
        refreshInventory()
        val label = if (PlotEngine.roleOf(save, item.id) == ItemRole.TOOL) getString(R.string.item_tool, item.name) else item.name
        comment(
            if (activeItemId != null) getString(R.string.use_needs_target, label)
            else getString(R.string.item_deselected)
        )
    }

    private fun refreshInventory() {
        // State changes (pickup, effects, crafting) should become visible
        // right away – the tiered animation loop might be resting just now.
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

    /** Shows a message until the player taps it; remembers the last three. */
    private fun comment(text: String, speak: Boolean = true) {
        binding.commentBar.text = text
        binding.commentBar.visibility = View.VISIBLE
        recentComments.addLast(text)
        while (recentComments.size > RECENT_COMMENTS) recentComments.removeFirst()
        if (speak) speaker.speak(this, text)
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

    // ---- In-game menu (separate from the app menu) ---------------------------

    private fun showMenu() {
        val fullscreen = AppSettings.isFullscreen(this)
        // Inside a building only: straight back out to its entrance.
        val exit = Interiors.exitTile(save.world, save.roomId)
        val options = listOfNotNull<Pair<String, () -> Unit>>(
            exit?.let { tile -> getString(R.string.menu_exit_building) to { leaveBuilding(tile) } },
            getString(R.string.menu_diary) to ::showDiary,
            getString(R.string.game_save) to ::saveNamedSlot,
            getString(R.string.game_save_as_story) to ::saveAsStory,
            getString(R.string.game_settings) to {
                startActivity(android.content.Intent(this, GameSettingsActivity::class.java))
            },
            getString(if (fullscreen) R.string.menu_fullscreen_off else R.string.menu_fullscreen_on) to {
                AppSettings.setFullscreen(this, !fullscreen)
                applyFullscreen(!fullscreen)
            },
            getString(R.string.game_quit) to ::confirmQuit,
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.game_menu_title)
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The quick way back: from any room of a building to the map in front of its entrance. */
    private fun leaveBuilding(tile: Pair<Int, Int>) {
        if (busy) return
        rememberPlayerTile()
        Sfx.play(this, Sfx.DOOR)
        enterOutdoor(tile)
        comment(getString(R.string.outdoor_entered))
        autosave()
    }

    /** The diary: stages done, the current goal, what the player learned and from whom. */
    private fun showDiary() {
        AlertDialog.Builder(this)
            .setTitle(R.string.diary_title)
            .setMessage(DiaryText.build(this, save))
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    /** „Als neue Geschichte sichern": snapshot of the world as a starting template. */
    private fun saveAsStory() {
        rememberPlayerTile()
        autosave()
        val input = android.widget.EditText(this).apply {
            setText(save.world.story?.title ?: save.name)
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

    // ---- Dialog (option-based) -----------------------------------------------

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
                // Extend the history: chosen answer + NPC speech
                chosen?.let { save.historyFor(npc.id).add(DialogMessage(DialogMessage.ROLE_PLAYER, it)) }
                save.historyFor(npc.id).add(DialogMessage(DialogMessage.ROLE_NPC, turn.say))
                GameEngine.apply(save, turn.effects)
                showDialogTurn(npc, turn)
                val (pitch, rate) = Speaker.voiceFor(npc.id)
                speaker.speak(this@GameActivity, turn.say, pitch, rate)
                refreshInventory()
                autosave()
                checkGoal()
            }.onFailure {
                // No offline dialog: the character is "busy".
                comment(getString(R.string.dialog_busy, npc.name))
                closeDialog()
                (it as? LlmClient.ApiException)?.message?.let { msg ->
                    android.widget.Toast.makeText(this@GameActivity, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showDialogTurn(npc: Npc, turn: DialogApi.Turn) {
        if (save.finished) return // the ending dialog takes over
        binding.dialogOverlay.dialogSpeech.text = turn.say
        binding.dialogOverlay.dialogOptions.removeAllViews()
        turn.options.forEach { option ->
            val button = com.google.android.material.button.MaterialButton(
                this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = option
                isAllCaps = false
                // On the dark overlay the theme purple would be hard to read.
                setTextColor(0xFFF5F1E6.toInt())
                strokeColor = android.content.res.ColorStateList.valueOf(0x66F5F1E6)
                rippleColor = android.content.res.ColorStateList.valueOf(0x33FFFFFF)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = resources.getDimensionPixelSize(R.dimen.option_gap) }
                setOnClickListener {
                    Sfx.play(this@GameActivity, Sfx.TAP)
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
                if (res.success) {
                    Sfx.play(this@GameActivity, Sfx.CRAFT)
                    crafting.close()
                    comment(res.text)
                }
                crafting.reset()
                // Failure: show the verdict in the overlay – the comment bar
                // would lie behind the open overlay and be invisible.
                if (!res.success) crafting.showResult(res.text)
                refreshInventory()
                crafting.refreshInventory()
                autosave()
                checkGoal()
            }.onFailure {
                crafting.showResult(getString(R.string.craft_slipped))
            }
        }
    }

    // ---- Goal & ending -------------------------------------------------------

    /** Checks after every state change whether the secret goal is reached. */
    private fun checkGoal() {
        announcePlot()
        if (GoalChecker.isReached(save)) {
            GameEngine.apply(save, listOf(Effect.EndGame))
            autosave()
            showEnding()
        }
    }

    /** Tells the player what the plot engine did during the last state change (already saved). */
    private fun announcePlot() {
        val notices = PlotEngine.drainNotices(save)
        PlotNoticeText.rememberHandovers(this, save, notices)
        val lines = PlotNoticeText.lines(this, save, notices)
        if (lines.isEmpty()) return
        val text = lines.joinToString("\n")
        // Silent: speaking would cut off the line that caused it.
        comment(text, speak = false)
        // The comment bar lies under an open dialogue, so the overlay shows it too.
        if (binding.dialogOverlay.dialogRoot.visibility == View.VISIBLE) {
            binding.dialogOverlay.dialogSpeech.append("\n\n$text")
        }
    }

    private fun showEnding() {
        Sfx.play(this, Sfx.SUCCESS)
        val world = save.world
        val goal = world.story?.secretGoal?.paraphrase.orEmpty()
        val minutes = (save.playtimeMs + (System.currentTimeMillis() - resumedAt)) / 60000
        val message = getString(
            R.string.ending_message,
            world.story?.title.orEmpty(),
            goal,
            world.placeCount(),
            minutes,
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

    // ---- Fullscreen ----------------------------------------------------------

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

        /** Props a carried item is put into rather than used on. */
        private val CONTAINERS = setOf(PropType.KISTE, PropType.TRUHE, PropType.FASS, PropType.KESSEL)
    }
}
