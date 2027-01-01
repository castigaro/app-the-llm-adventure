package com.appsonar.thellmadventure.ui

import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import com.appsonar.thellmadventure.databinding.ViewCraftingOverlayBinding
import com.appsonar.thellmadventure.world.Item

/**
 * Controls the workbench: two input slots, one result slot and below them
 * the inventory for filling them. Tap a slot, then an item from the
 * inventory; a filled slot is emptied by tapping it again. „Verbinden" is
 * active once both slots are occupied.
 */
class CraftingController(
    private val binding: ViewCraftingOverlayBinding,
    private val inventory: () -> List<Item>,
    private val onCombine: (List<String>) -> Unit,
) {

    private val slots = arrayOfNulls<Item>(SLOTS)
    private var selectedSlot = 0
    private val slotViews = listOf(binding.craftSlot0, binding.craftSlot1)

    private val invAdapter = InventoryBarAdapter(::placeInSlot)

    init {
        binding.craftInventory.layoutManager =
            LinearLayoutManager(binding.root.context, LinearLayoutManager.HORIZONTAL, false)
        binding.craftInventory.adapter = invAdapter

        slotViews.forEachIndexed { index, view ->
            view.setOnClickListener { onSlotTap(index) }
        }
        binding.craftCombine.setOnClickListener {
            onCombine(slots.filterNotNull().map { it.id })
        }
        binding.craftCancel.setOnClickListener { close() }
        // A tap beside the panel closes the workbench.
        binding.craftRoot.setOnClickListener { close() }
    }

    fun open() {
        reset()
        refreshInventory()
        binding.root.visibility = View.VISIBLE
    }

    fun close() {
        binding.root.visibility = View.GONE
    }

    fun refreshInventory() {
        // Do not offer items that already lie in slots a second time.
        val used = slots.filterNotNull().map { it.id }.toSet()
        invAdapter.submit(inventory().filter { it.id !in used }, selectedId = null)
    }

    fun reset() {
        slots.fill(null)
        selectedSlot = 0
        renderSlots()
        binding.craftResult.spec = null
        binding.craftCombine.isEnabled = false
        binding.craftFeedback.visibility = View.GONE
    }

    /**
     * Shows the verdict on the last combination in the overlay – the
     * comment line would lie behind the full-screen overlay and be invisible.
     */
    fun showResult(text: String) {
        binding.craftFeedback.text = text
        binding.craftFeedback.visibility = View.VISIBLE
    }

    private fun onSlotTap(index: Int) {
        if (slots[index] != null) {
            // Empty the filled slot
            slots[index] = null
            selectedSlot = index
        } else {
            selectedSlot = index
        }
        renderSlots()
        refreshInventory()
        updateCombineState()
    }

    private fun placeInSlot(item: Item) {
        // Place it in the selected (or first free) slot.
        val target = if (slots[selectedSlot] == null) selectedSlot
        else slots.indexOfFirst { it == null }
        if (target < 0) return
        slots[target] = item
        selectedSlot = (target + 1).coerceAtMost(SLOTS - 1)
        renderSlots()
        refreshInventory()
        updateCombineState()
    }

    private fun renderSlots() {
        slotViews.forEachIndexed { index, view ->
            view.bind(slots[index]?.icon, slots[index]?.name ?: "")
            view.highlight = index == selectedSlot
        }
        renderSlotNames()
    }

    /** Writes out the inserted items („Handspiegel + …"). */
    private fun renderSlotNames() {
        val text = slotNamesText(slots.toList())
        if (text == null) {
            binding.craftSlotNames.visibility = View.GONE
        } else {
            binding.craftSlotNames.text = text
            binding.craftSlotNames.visibility = View.VISIBLE
        }
    }

    private fun updateCombineState() {
        binding.craftCombine.isEnabled = slots.all { it != null }
    }

    companion object {
        /** The workbench joins exactly two items. */
        const val SLOTS = 2

        /**
         * Builds the name line of the slots: occupied ones joined with „ + ", an
         * appended „ + …" while a slot is still free; null for an empty bench.
         */
        fun slotNamesText(slots: List<Item?>): String? {
            val filled = slots.filterNotNull()
            if (filled.isEmpty()) return null
            val names = filled.joinToString(" + ") { it.name }
            val ellipsis = if (slots.any { it == null }) " + …" else ""
            return names + ellipsis
        }
    }
}
