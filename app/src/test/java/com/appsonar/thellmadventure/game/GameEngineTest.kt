package com.appsonar.thellmadventure.game

import com.appsonar.thellmadventure.world.DemoWorld
import com.appsonar.thellmadventure.world.IconSpec
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Skill
import com.appsonar.thellmadventure.world.Wall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameEngineTest {

    @Test
    fun `TakeItem moves the item from the room into the inventory`() {
        val save = DemoWorld.newSave("Test")
        val crate = save.world.rooms.values.flatMap { it.props }
            .first { it.itemId != null && it.states["verschlossen"] != true }
        val itemId = crate.itemId!!

        GameEngine.apply(save, listOf(Effect.TakeItem(itemId)))

        assertNull("Requisite darf den Gegenstand nicht mehr tragen", crate.itemId)
        assertEquals(Item.HOLDER_INVENTORY, save.world.items[itemId]!!.holder)
        assertTrue(save.world.inventory().any { it.id == itemId })
        assertTrue(save.world.facts.last().contains("aufgenommen"))
    }

    @Test
    fun `ConsumeItem consumes only inventory items`() {
        val save = DemoWorld.newSave("Test")
        val itemId = save.world.items.keys.first()
        // Still inside a prop → must not be consumed
        GameEngine.apply(save, listOf(Effect.ConsumeItem(itemId)))
        assertTrue(save.world.items[itemId]!!.holder.startsWith("prop:"))

        GameEngine.apply(save, listOf(Effect.TakeItem(itemId), Effect.ConsumeItem(itemId)))
        assertEquals(Item.HOLDER_CONSUMED, save.world.items[itemId]!!.holder)
        assertFalse(save.world.inventory().any { it.id == itemId })
    }

    @Test
    fun `GiveItemToPlayer takes the item from the character`() {
        val save = DemoWorld.newSave("Test")
        val gift = Item(save.world.nextId("i"), "Amulett", holder = Item.holderNpc("n1"))
        save.world.addItem(gift)

        GameEngine.apply(save, listOf(Effect.GiveItemToPlayer(gift.id)))

        assertEquals(Item.HOLDER_INVENTORY, gift.holder)
        assertTrue(save.world.facts.last().contains("n1 gab ${gift.id}"))
    }

    @Test
    fun `SetPropState accepts only catalog keys`() {
        val save = DemoWorld.newSave("Test")
        val prop = save.world.rooms.values.first().props.first()

        GameEngine.apply(save, listOf(Effect.SetPropState(prop.id, "explodiert", true)))
        assertFalse(prop.states.containsKey("explodiert"))

        GameEngine.apply(save, listOf(Effect.SetPropState(prop.id, "kaputt", true)))
        assertEquals(true, prop.states["kaputt"])
    }

    @Test
    fun `UnlockDoor unlocks exactly the one door`() {
        val save = DemoWorld.newSave("Test")
        val room = save.world.rooms.values.first()
        room.doors.add(
            com.appsonar.thellmadventure.world.Door(
                Wall.W, 2, locked = true, lockHint = "Klemmt.", label = "Luke",
            )
        )
        val closed = room.doors.first { it.locked }

        GameEngine.apply(save, listOf(Effect.UnlockDoor(room.id, closed.wall, closed.pos)))
        assertFalse(closed.locked)

        // A second unlock has no effect (no duplicate fact)
        val facts = save.world.facts.size
        GameEngine.apply(save, listOf(Effect.UnlockDoor(room.id, closed.wall, closed.pos)))
        assertEquals(facts, save.world.facts.size)
    }

    @Test
    fun `UnlockDoor ignores unknown doors`() {
        val save = DemoWorld.newSave("Test")
        val facts = save.world.facts.size
        GameEngine.apply(save, listOf(Effect.UnlockDoor("r99", Wall.N, 0)))
        assertEquals(facts, save.world.facts.size)
    }

    @Test
    fun `TeachSkill and AddFact leave facts`() {
        val save = DemoWorld.newSave("Test")
        val skill = Skill(save.world.nextId("s"), "Schlossknacken", icon = IconSpec.derived("Schlossknacken"))
        save.world.skills[skill.id] = skill

        GameEngine.apply(save, listOf(Effect.TeachSkill(skill.id), Effect.AddFact("Der Hebel quietscht")))

        assertTrue(save.world.facts.any { it.contains("Schlossknacken") })
        assertTrue(save.world.facts.last().contains("Der Hebel quietscht"))
    }

    @Test
    fun `EndGame sets finished`() {
        val save = DemoWorld.newSave("Test")
        GameEngine.apply(save, listOf(Effect.EndGame))
        assertTrue(save.finished)
    }
}
