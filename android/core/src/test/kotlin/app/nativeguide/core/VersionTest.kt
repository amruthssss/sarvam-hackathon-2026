package app.nativeguide.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VersionTest {
    @Test
    fun coreVersionIsSet() {
        assertEquals("0.1.0", CoreVersion.VALUE)
    }
}
