package app.nativeguide.core.net

/** What the HTTP client should do after one attempt at a step request. */
enum class Outcome { SUCCESS, RETRY, NEW_SESSION, FATAL }

/**
 * Retry rules for step requests. A retry re-sends the same `step_id`, so the backend replays the
 * finished response instead of planning the step again.
 */
object RetryPolicy {
    const val MAX_ATTEMPTS = 3

    private const val RETRY_DELAY_STEP_MS = 1000L

    /** [httpStatus] is null for a network error or client timeout. */
    fun classify(httpStatus: Int?): Outcome = when (httpStatus) {
        null, 408, in 500..599 -> Outcome.RETRY
        in 200..299 -> Outcome.SUCCESS
        404 -> Outcome.NEW_SESSION // the session is unknown or expired
        else -> Outcome.FATAL
    }

    /** Wait before [attempt] (the first attempt is 1), or null to give up. */
    fun delayBeforeAttemptMs(attempt: Int): Long? {
        require(attempt >= 1) { "attempt numbers start at 1" }
        return if (attempt > MAX_ATTEMPTS) null else (attempt - 1) * RETRY_DELAY_STEP_MS
    }
}
