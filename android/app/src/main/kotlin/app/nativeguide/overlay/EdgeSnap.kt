package app.nativeguide.overlay

object EdgeSnap {
    /** The bubble's left edge after release: the screen edge on the same half as its centre. */
    fun snapX(centerX: Int, screenWidth: Int, bubbleWidth: Int): Int =
        if (centerX < screenWidth / 2) 0 else screenWidth - bubbleWidth
}
