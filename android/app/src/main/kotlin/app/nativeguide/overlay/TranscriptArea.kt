package app.nativeguide.overlay

object TranscriptArea {
    /**
     * How tall the card's scrolling transcript may be: a third of the screen, or less if the rest of
     * the card (heading, buttons, padding) and [reservePx] for the system bars need the room, so the
     * buttons stay on screen. Never under one line.
     */
    fun maxHeight(screenHeightPx: Int, restOfCardPx: Int, reservePx: Int, lineHeightPx: Int): Int =
        minOf(screenHeightPx / 3, screenHeightPx - restOfCardPx - reservePx).coerceAtLeast(lineHeightPx)
}
