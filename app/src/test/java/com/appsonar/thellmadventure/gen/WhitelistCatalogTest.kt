package com.appsonar.thellmadventure.gen

import com.appsonar.thellmadventure.data.GameSave
import com.appsonar.thellmadventure.game.Effect
import com.appsonar.thellmadventure.game.GameEngine
import com.appsonar.thellmadventure.world.Item
import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import com.appsonar.thellmadventure.world.Room
import com.appsonar.thellmadventure.world.WorldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhitelistCatalogTest {

    private fun save(): GameSave {
        val world = WorldState()
        val room = Room("r1", "Halle", 8, 6)
        room.props.add(Prop("p1", PropType.TERMINAL, 2, 1, "Terminal"))
        room.doors.add(com.appsonar.thellmadventure.world.Door(
            com.appsonar.thellmadventure.world.Wall.O, 3, locked = true, label = "Luke",
        ))
        world.addRoom(room)
        return GameSave(name = "T", world = world, roomId = "r1")
    }

    @Test
    fun `non-whitelisted effects are discarded`() {
        val save = save()
        val prop = save.world.room("r1")!!.props.first()
        val allowed = WhitelistCatalog.forMutation(save, "r1", prop, null).toSet()

        val reported = listOf(
            "zustand:p1.an=an",       // allowed
            "zustand:p99.an=an",      // prop does not exist here → not whitelisted
            "ende",                    // not whitelisted
            "loesche_alles",           // nonsense
        )
        val effects = WhitelistCatalog.resolve(save, reported, allowed)

        assertEquals(1, effects.size)
        assertTrue(effects.first() is Effect.SetPropState)
    }

    @Test
    fun `fakt is always allowed, even without a whitelist entry`() {
        val save = save()
        val effects = WhitelistCatalog.resolve(save, listOf("fakt:Der Boden knarrt"), emptySet())
        assertEquals(1, effects.size)
        assertTrue(effects.first() is Effect.AddFact)
    }

    @Test
    fun `the AI can neither unlock a door nor lock or unlock a prop`() {
        val save = save()
        val room = save.world.room("r1")!!
        val npc = Npc("n1", "Jorin", "r1", 4, 3)
        save.world.addNpc(npc)
        val allowed = WhitelistCatalog.forMutation(save, room.id, room.props.first(), null) + WhitelistCatalog.forDialog(save, npc)

        assertTrue(allowed.none { it.startsWith("oeffne:") || "verschlossen" in it })
        val effects = WhitelistCatalog.resolve(save, listOf("oeffne:r1.O.3", "zustand:p1.verschlossen=aus"), allowed.toSet())
        assertTrue(effects.isEmpty())
    }

    @Test
    fun `an interaction may only change states, and only a plot figure may reveal knowledge`() {
        val save = save()
        val room = save.world.room("r1")!!
        val coin = Item("i3", "Münze", holder = Item.holderProp("p1"))
        save.world.addItem(coin)
        room.props.first().itemId = coin.id
        val fisher = Npc("n1", "Mira", "r1", 4, 3)
        val stranger = Npc("n2", "Olek", "r1", 5, 3)
        save.world.addNpc(fisher)
        save.world.addNpc(stranger)
        save.world.plot = com.appsonar.thellmadventure.world.PlotFixtures.plot().also { it.bindings["F1"] = "n1" }

        val mutation = WhitelistCatalog.forMutation(save, "r1", room.props.first(), coin)
        assertTrue(mutation.all { it.startsWith("zustand:") || it == "fakt" })
        assertTrue(WhitelistCatalog.forDialog(save, fisher).contains("wissen:W1"))
        assertTrue(WhitelistCatalog.forDialog(save, stranger).none { it.startsWith("wissen:") })
    }

    @Test
    fun `dialog whitelist allows handing over the items the character holds`() {
        val save = save()
        val npc = Npc("n1", "Jorin", "r1", 4, 3, role = "Mechaniker")
        save.world.addNpc(npc)
        save.world.room("r1")!!.npcIds.add("n1")
        val item = Item("i1", "Ring", holder = Item.holderNpc("n1"))
        save.world.addItem(item)

        val allowed = WhitelistCatalog.forDialog(save, npc)
        assertTrue(allowed.contains("gib:i1"))

        val effects = WhitelistCatalog.resolve(save, listOf("gib:i1"), allowed.toSet())
        assertEquals(1, effects.size)
        assertTrue(effects.first() is Effect.GiveItemToPlayer)
    }

    @Test
    fun `erhalte accepts only the separately validated new item`() {
        val save = save()
        val npc = Npc("n1", "Krämer", "r1", 4, 3, role = "Händler")
        save.world.addNpc(npc)
        val real = Item("i5", "Frisch geschmiedeter Haken", holder = Item.holderNpc("n1"))
        save.world.addItem(real)

        // erhalte:i5 is valid only when i5 is passed as newItemId
        val without = WhitelistCatalog.resolve(save, listOf("erhalte:i5"), emptySet(), newItemId = null)
        assertTrue(without.isEmpty())

        val withItem = WhitelistCatalog.resolve(save, listOf("erhalte:i5"), emptySet(), newItemId = "i5")
        assertEquals(1, withItem.size)
        assertTrue(withItem.first() is Effect.GiveItemToPlayer)
    }

    @Test
    fun `a figure lets a planned use happen only while it is open, carried and in its place`() {
        val world = WorldState()
        val tower = Room("r1", "Turm", 8, 6).also(world::addRoom)
        val fire = Prop("p1", PropType.KAMIN, 2, 1, "Leuchtfeuer").also(tower.props::add)
        world.addRoom(Room("r2", "Keller", 6, 4))
        val keeper = Npc("n1", "Wärter", "r1", 4, 3).also(world::addNpc)
        val cellarChild = Npc("n2", "Kellerkind", "r2", 2, 2).also(world::addNpc)
        world.plot = com.appsonar.thellmadventure.world.PlotFixtures.plot().also { it.bindings["X1"] = fire.id }
        val save = GameSave(name = "T", world = world, roomId = "r1")

        assertTrue("nothing carried", WhitelistCatalog.forDialog(save, keeper).none { it.startsWith("benutze:") })
        Item("i5", "Gefüllte Laterne", holder = Item.HOLDER_INVENTORY).also(world::addItem)
        val allowed = WhitelistCatalog.forDialog(save, keeper).toSet()
        assertTrue("benutze:i5@p1" in allowed)
        assertTrue("not from another place", WhitelistCatalog.forDialog(save, cellarChild).none { it.startsWith("benutze:") })

        val effects = WhitelistCatalog.resolve(save, listOf("benutze:i5@p1", "benutze:i9@p1"), allowed)
        val use = effects.single() as Effect.UseItemOn
        assertEquals("i5", use.itemId)
        assertEquals("p1", use.targetId)
        GameEngine.apply(save, effects)
        assertTrue("done is no longer offered", WhitelistCatalog.forDialog(save, keeper).none { it.startsWith("benutze:") })
    }
}
