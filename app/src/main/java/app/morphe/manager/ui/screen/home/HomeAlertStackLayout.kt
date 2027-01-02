/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/** Cards that peek out under the top one while the stack is folded, like a deck seen side on. */
internal const val StackPeekCount = 2

/**
 * One card as the stack measures it.
 *
 * @param presence How far it has come in, from 0 while out of the stack to 1 once it is in place.
 * @param swiped Share of its width it is swiped aside by.
 */
internal class StackedCard(val width: Int, val height: Int, val presence: Float, val swiped: Float = 0f)

/**
 * Where the stack puts everything, in pixels, with the cards in the order they were given.
 *
 * @param leadBottom Where the card leading the folded stack ends, under which the others peek out.
 * @param peekHeight How far they peek out under it.
 * @param height Room the whole strip takes, the gap under its last card included.
 */
internal class AlertStackLayout(
    val tops: IntArray,
    val scales: FloatArray,
    val alphas: FloatArray,
    val leadBottom: Int,
    val peekHeight: Int,
    val controlsTop: Int,
    val height: Int
)

/**
 * Lays [cards] out, the most pressing first: stacked behind it while folded, one under another once
 * [unfolded] reaches 1, and anywhere between as they come, go and are swiped aside.
 *
 * @param gap Room under each card, which comes and goes with it.
 * @param peekStep How much lower each card behind the top one sits while folded.
 * @param peekInset How much narrower it is on each side.
 * @param sidePadding Room each side of a card that its width includes.
 * @param controlsRoom Share of [controlsHeight] the strip makes room for.
 */
internal fun layOutAlertStack(
    cards: List<StackedCard>,
    unfolded: Float,
    gap: Int,
    peekStep: Float,
    peekInset: Float,
    sidePadding: Float,
    controlsHeight: Int = 0,
    controlsRoom: Float = 0f
): AlertStackLayout {
    val depths = FloatArray(cards.size)
    val unfoldedTops = FloatArray(cards.size)
    // How far the cards before this one have cleared off it while folded, all of it for the top
    var clear = 1f
    // How many cards are held over this one, which sets how far down the folded stack it sits
    var depth = 0f
    var foldedHeight = 0f
    var foldedShare = 0f
    var mostHeld = 0f
    var unfoldedHeight = 0f
    cards.forEachIndexed { index, card ->
        val height = card.height + gap
        // A card swiped aside hands its room over to the next one as it goes
        val held = card.presence * (1f - card.swiped)
        depths[index] = depth
        unfoldedTops[index] = unfoldedHeight
        foldedHeight += clear * held * height
        foldedShare += clear * held
        mostHeld = maxOf(mostHeld, held)
        unfoldedHeight += held * height
        clear *= 1f - held
        depth += held
    }
    // Cards leaving together would each hand their room to the next one, which is leaving too,
    // and so hold the room until the last of them is nearly out. The room goes with them instead
    if (foldedShare > mostHeld) foldedHeight *= mostHeld / foldedShare

    // Folded, the cards behind the top one peek out under it, each a step lower and narrower,
    // and those past the last step wait out of sight behind it
    val leadBottom = foldedHeight - gap
    val peekHeight = (peekStep * (depth - 1f).coerceIn(0f, StackPeekCount.toFloat()) * (1f - unfolded)).roundToInt()
    val tops = IntArray(cards.size)
    val scales = FloatArray(cards.size)
    val alphas = FloatArray(cards.size)
    cards.forEachIndexed { index, card ->
        val level = depths[index].coerceAtMost(StackPeekCount.toFloat())
        // The top card keeps to the top, swiped aside or not, while those under it hang off the
        // bottom of whatever leads the stack
        val foldedTop = if (depths[index] == 0f) 0f else leadBottom + level * peekStep - card.height
        // Coming in and going out it slides from and to behind whatever is above it
        val shift = -(1f - card.presence) * (card.height + gap)
        tops[index] = (lerp(foldedTop, unfoldedTops[index], unfolded) + shift).roundToInt()
        val narrowed = 1f - 2f * peekInset * level / (card.width - 2f * sidePadding).coerceAtLeast(1f)
        scales[index] = lerp(narrowed, 1f, unfolded)
        val folded = (StackPeekCount + 1f - depths[index]).coerceIn(0f, 1f)
        alphas[index] = card.presence * lerp(folded, 1f, unfolded)
    }

    // Hung half over the edge of the last card, so the chip covers as little as possible of
    // the screen under the strip, and rides that edge up as the last card leaves
    val cardsHeight = lerp(foldedHeight, unfoldedHeight, unfolded).roundToInt()
    val controlsBase = cardsHeight + (peekHeight - gap).coerceAtLeast(0)
    val heldControls = (controlsHeight * controlsRoom).roundToInt()
    return AlertStackLayout(
        tops = tops,
        scales = scales,
        alphas = alphas,
        leadBottom = leadBottom.roundToInt(),
        peekHeight = peekHeight,
        controlsTop = (controlsBase - controlsHeight / 2 - gap).coerceAtLeast(0),
        height = (controlsBase - heldControls / 2 - gap).coerceAtLeast(0) + heldControls + gap
    )
}
