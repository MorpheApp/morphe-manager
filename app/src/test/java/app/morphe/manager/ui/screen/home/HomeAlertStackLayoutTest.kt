/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeAlertStackLayoutTest {
    @Test
    fun `an empty strip keeps only its gap`() {
        val stack = layOut()

        assertEquals(GAP, stack.height)
        assertEquals(0, stack.peekHeight)
    }

    @Test
    fun `a single card sits at the top in full`() {
        val stack = layOut(card(100))

        assertContentEquals(intArrayOf(0), stack.tops)
        assertContentEquals(floatArrayOf(1f), stack.scales)
        assertContentEquals(floatArrayOf(1f), stack.alphas)
        assertEquals(100 + GAP, stack.height)
    }

    @Test
    fun `folded cards peek out a step lower and narrower each`() {
        val stack = layOut(card(100), card(80), card(120))

        // Their bottoms are at 106 and 112, whatever their own heights
        assertContentEquals(intArrayOf(0, 26, -8), stack.tops)
        assertEquals(100, stack.leadBottom)
        assertEquals(2 * STEP, stack.peekHeight)
        assertTrue(stack.scales[0] > stack.scales[1] && stack.scales[1] > stack.scales[2])
    }

    @Test
    fun `a card past the last step is out of sight until the stack unfolds`() {
        val cards = Array(4) { card(100) }

        assertEquals(0f, layOut(*cards).alphas[3])
        assertEquals(1f, layOut(*cards, unfolded = 1f).alphas[3])
        assertEquals(2 * STEP, layOut(*cards).peekHeight)
    }

    @Test
    fun `unfolded cards stand one under another at full width`() {
        val stack = layOut(card(100), card(80), unfolded = 1f)

        assertContentEquals(intArrayOf(0, 100 + GAP), stack.tops)
        assertContentEquals(floatArrayOf(1f, 1f), stack.scales)
        assertEquals(100 + GAP + 80 + GAP, stack.height)
    }

    @Test
    fun `a card that is out takes no room and is not drawn`() {
        val alone = layOut(card(80))
        val behindHidden = layOut(card(100, presence = 0f), card(80))

        assertEquals(0f, behindHidden.alphas[0])
        assertEquals(alone.height, behindHidden.height)
        assertEquals(alone.tops[0], behindHidden.tops[1])
        assertEquals(alone.scales[0], behindHidden.scales[1])
    }

    @Test
    fun `a card swiped aside hands its room to the next one`() {
        val stack = layOut(card(100, swiped = 1f), card(80))

        assertEquals(0, stack.tops[1])
        assertEquals(1f, stack.scales[1])
        assertEquals(80 + GAP, stack.height)
    }

    @Test
    fun `cards leaving together give up their room as one`() {
        val one = layOut(card(100, presence = 0.5f))
        val two = layOut(card(100, presence = 0.5f), card(100, presence = 0.5f))

        assertEquals(one.height, two.height)
    }

    @Test
    fun `the chip hangs half over the edge of the last card`() {
        val stack = layOut(card(100), card(100), controlsHeight = 40, controlsRoom = 1f)

        // The top card ends at 100, and a peek shorter than the gap adds nothing under it
        assertEquals(100 - 20, stack.controlsTop)
        assertEquals(stack.controlsTop + 40 + GAP, stack.height)
    }

    private fun card(height: Int, presence: Float = 1f, swiped: Float = 0f) = StackedCard(WIDTH, height, presence, swiped)

    private fun layOut(
        vararg cards: StackedCard,
        unfolded: Float = 0f,
        controlsHeight: Int = 0,
        controlsRoom: Float = 0f
    ) = layOutAlertStack(
        cards = cards.toList(),
        unfolded = unfolded,
        gap = GAP,
        peekStep = STEP.toFloat(),
        peekInset = 12f,
        sidePadding = 16f,
        controlsHeight = controlsHeight,
        controlsRoom = controlsRoom
    )

    private companion object {
        const val WIDTH = 400
        const val GAP = 8
        const val STEP = 6
    }
}
