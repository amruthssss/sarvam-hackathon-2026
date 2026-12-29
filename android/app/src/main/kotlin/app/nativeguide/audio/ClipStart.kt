package app.nativeguide.audio

import java.io.IOException

/**
 * Runs [start] (hand a clip to the player and start it) and returns its result. Any failure to start
 * returns [fail]'s result instead and never reaches the caller: an IOException from prepare(), or the
 * plain RuntimeException the framework throws when the player cannot take the in-memory data source
 * (for example when the media server has died). Errors still propagate. [fail] must release the player and close
 * its data source; AndroidPlayer's failLater does both through stop().
 */
internal fun <T> startOrFail(fail: () -> T, start: () -> T): T = try {
    start()
} catch (e: IOException) {
    fail()
} catch (e: RuntimeException) {
    fail()
}
