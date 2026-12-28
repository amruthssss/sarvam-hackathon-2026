package app.nativeguide.audio

/** How long to wait for a clip's `onEnded` before treating playback as over. */
object PlaybackWatchdog {
    const val GRACE_MS = 3_000L
    const val UNKNOWN_DURATION_MS = 30_000L

    /** A null or non-positive duration counts as unknown. */
    fun timeoutMs(durationMs: Int?): Long =
        if (durationMs == null || durationMs <= 0) UNKNOWN_DURATION_MS + GRACE_MS else durationMs + GRACE_MS
}
