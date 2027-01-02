package com.appsonar.thellmadventure.render

import com.appsonar.thellmadventure.world.Npc
import com.appsonar.thellmadventure.world.Prop
import com.appsonar.thellmadventure.world.PropType
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a tap hits where a figure stands in front of an object. */
@RunWith(RobolectricTestRunner::class)
class TapPriorityTest {

    private val barrel = Prop("p1", PropType.FASS, 2, 2, "Schwurfass")
    private val host = Npc("n1", "Wirtin", "r1", 3, 3)

    /** A point on the lower part of the barrel that the figure in front of it covers too. */
    private val wx = IsoMath.tileCenterX(2, 2)
    private val wy = IsoMath.tileCenterY(2, 2) + IsoMath.TILE_H * 0.2f

    @Test
    fun `without an item the figure in front wins`() {
        assertSame(host, IsoView.pickEntity(listOf(host), listOf(barrel), wx, wy, itemSelected = false))
    }

    @Test
    fun `with an item selected the object wins over the figure`() {
        assertSame(barrel, IsoView.pickEntity(listOf(host), listOf(barrel), wx, wy, itemSelected = true))
    }

    @Test
    fun `with an item selected a figure alone is still hit`() {
        assertSame(host, IsoView.pickEntity(listOf(host), emptyList(), wx, wy, itemSelected = true))
    }
}
