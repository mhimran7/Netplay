package com.wistream.app.ui

/**
 * Infinite-loop maths for the Home Featured carousel (v0.7.4).
 *
 * The pager gets a huge virtual page count and starts in the
 * middle, aligned so the start page shows the first card.
 * Every virtual page maps back to a real card with modulo, so
 * swiping past the last card wraps to the first and swiping
 * back from the first wraps to the last — no end, no jump.
 * A single card (or none) does not loop.
 */
object CarouselLogic {

    /** Auto-advance interval for the Featured carousel (v0.7.6). */
    const val AUTO_ADVANCE_MS = 4_000L

    /**
     * Centre card width as a fraction of the screen (v0.7.7,
     * reference-style poster carousel): narrower portrait card
     * in the middle, neighbours peeking in from both sides.
     */
    const val CENTER_WIDTH_FRACTION = 0.62f

    /** Portrait poster ratio 2:3: height = width x this. */
    const val CARD_HEIGHT_RATIO = 1.5f

    /** Gap between neighbouring featured cards, in dp. */
    const val PAGE_SPACING_DP = 12f

    /**
     * Content padding that puts the active card exactly in
     * the screen centre (v0.7.44): half of whatever width
     * the card does not take, the same on both sides, so
     * the peek of each neighbour is equal too.
     */
    fun sidePadding(viewportWidth: Float, cardWidth: Float): Float =
        ((viewportWidth - cardWidth) / 2f).coerceAtLeast(0f)

    /** Visible peek of a neighbour card on one side, in dp. */
    fun peekWidth(viewportWidth: Float, cardWidth: Float): Float =
        (sidePadding(viewportWidth, cardWidth) - PAGE_SPACING_DP)
            .coerceAtLeast(0f)

    /**
     * True when the pager is resting between two pages
     * (v0.7.44): not scrolling, yet offset from the current
     * page. It must then settle onto that page so the card
     * lands dead centre instead of stranded off-centre.
     */
    fun needsSettle(
        offsetFraction: Float,
        isScrollInProgress: Boolean
    ): Boolean =
        !isScrollInProgress &&
            kotlin.math.abs(offsetFraction) > 0.001f

    /**
     * Auto-advance is due only once a full interval has
     * passed since the last page change / touch release.
     */
    fun autoAdvanceDue(
        nowMs: Long,
        lastChangeMs: Long,
        intervalMs: Long = AUTO_ADVANCE_MS
    ): Boolean = nowMs - lastChangeMs >= intervalMs

    /** Side cards shrink as they leave the centre. */
    fun cardScale(offsetPages: Float): Float {
        val distance = kotlin.math.abs(offsetPages)
            .coerceIn(0f, 1f)
        return 1f - 0.12f * distance
    }

    /** Side cards dim slightly (v0.7.48: 0.72 alpha) as they leave centre. */
    fun cardAlpha(offsetPages: Float): Float {
        val distance = kotlin.math.abs(offsetPages)
            .coerceIn(0f, 1f)
        return 1f - 0.28f * distance
    }

    /** Next virtual page; modulo mapping makes it loop. */
    fun nextPage(page: Int): Int = page + 1

    /** Auto-advance only with 2+ cards and no finger on it. */
    fun shouldAutoAdvance(size: Int, touched: Boolean): Boolean =
        size > 1 && !touched

    fun virtualPageCount(size: Int): Int =
        if (size <= 1) size.coerceAtLeast(0) else Int.MAX_VALUE

    /** Middle virtual page, aligned to show real card 0. */
    fun startPage(size: Int): Int {
        if (size <= 1) return 0
        val center = Int.MAX_VALUE / 2
        return center - (center % size)
    }

    /** Real card index for any virtual page. */
    fun realIndex(page: Int, size: Int): Int {
        if (size <= 0) return 0
        val mod = page % size
        return if (mod < 0) mod + size else mod
    }

    /**
     * True when the pager sits so close to a virtual edge that
     * one direction would run out (only possible when the card
     * count grew after the pager started at page 0). The caller
     * recentres onto the same real card, invisibly.
     */
    fun needsRecenter(page: Int, size: Int): Boolean {
        if (size <= 1) return false
        return page < size || page > Int.MAX_VALUE - size
    }

    /** Recentre target showing the same real card as [page]. */
    fun recenteredPage(page: Int, size: Int): Int =
        startPage(size) + realIndex(page, size)
}
