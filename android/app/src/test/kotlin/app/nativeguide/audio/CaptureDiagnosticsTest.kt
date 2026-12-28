package app.nativeguide.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The one capture log line carries only the four diagnostic fields, never audio. */
class CaptureDiagnosticsTest {
    @Test
    fun logLineHasOnlyTheFourDiagnosticFields() {
        assertEquals(
            "capture path=A silenced=na nonZero=false callback=false",
            CaptureDiagnostics(pathB = false, silenced = null, nonZero = false, callback = false).logLine(),
        )
        assertEquals(
            "capture path=B silenced=true nonZero=true callback=true",
            CaptureDiagnostics(pathB = true, silenced = true, nonZero = true, callback = true).logLine(),
        )
        assertEquals(
            "capture path=A silenced=false nonZero=true callback=false",
            CaptureDiagnostics(pathB = false, silenced = false, nonZero = true, callback = false).logLine(),
        )
    }
}
