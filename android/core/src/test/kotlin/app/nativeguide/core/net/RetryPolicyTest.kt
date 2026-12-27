package app.nativeguide.core.net

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class RetryPolicyTest {

    @ParameterizedTest
    @CsvSource(
        value = [
            "null, RETRY",
            "408, RETRY",
            "500, RETRY",
            "503, RETRY",
            "599, RETRY",
            "200, SUCCESS",
            "204, SUCCESS",
            "299, SUCCESS",
            "404, NEW_SESSION",
            "400, FATAL",
            "401, FATAL",
            "413, FATAL",
            "422, FATAL",
            "429, FATAL",
            "199, FATAL",
            "300, FATAL",
            "499, FATAL",
            "600, FATAL",
        ],
        nullValues = ["null"],
    )
    fun classifiesStatus(status: Int?, expected: Outcome) {
        assertEquals(expected, RetryPolicy.classify(status))
    }

    @ParameterizedTest
    @CsvSource("1, 0", "2, 1000", "3, 2000")
    fun delaysBeforeEachAttempt(attempt: Int, expectedMs: Long) {
        assertEquals(expectedMs, RetryPolicy.delayBeforeAttemptMs(attempt))
    }

    @ParameterizedTest
    @ValueSource(ints = [4, 5, Int.MAX_VALUE])
    fun givesUpAfterTheLastAttempt(attempt: Int) {
        assertNull(RetryPolicy.delayBeforeAttemptMs(attempt))
    }

    @ParameterizedTest
    @ValueSource(ints = [0, -1, Int.MIN_VALUE])
    fun rejectsAttemptBelowOne(attempt: Int) {
        assertThrows(IllegalArgumentException::class.java) {
            RetryPolicy.delayBeforeAttemptMs(attempt)
        }
    }

    @Test
    fun allowsThreeAttempts() {
        assertEquals(3, RetryPolicy.MAX_ATTEMPTS)
    }
}
