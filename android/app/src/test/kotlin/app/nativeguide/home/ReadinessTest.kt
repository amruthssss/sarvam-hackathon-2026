package app.nativeguide.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReadinessTest {
    private fun row(kind: ReadinessKind, serviceOn: Boolean, micAllowed: Boolean, server: ServerStatus) =
        readinessRows(serviceOn, micAllowed, server, devSettings = true).single { it.kind == kind }

    private fun serverRow(server: ServerStatus) = row(ReadinessKind.SERVER, true, true, server)

    @Test
    fun rowsComeInServiceMicrophoneServerOrder() {
        val order = listOf(ReadinessKind.GUIDE_SERVICE, ReadinessKind.MICROPHONE, ReadinessKind.SERVER)
        for (server in ServerStatus.entries) {
            for (serviceOn in listOf(true, false)) {
                for (micAllowed in listOf(true, false)) {
                    assertEquals(order, readinessRows(serviceOn, micAllowed, server, devSettings = true).map { it.kind })
                }
            }
        }
    }

    @Test
    fun guideServiceRowIsOnOrOffWithTurnOn() {
        assertEquals(
            ReadinessRow(ReadinessKind.GUIDE_SERVICE, ready = true, status = "On", actionLabel = null),
            row(ReadinessKind.GUIDE_SERVICE, serviceOn = true, micAllowed = false, server = ServerStatus.NOT_SET),
        )
        assertEquals(
            ReadinessRow(ReadinessKind.GUIDE_SERVICE, ready = false, status = "Off", actionLabel = "Turn on"),
            row(ReadinessKind.GUIDE_SERVICE, serviceOn = false, micAllowed = true, server = ServerStatus.LIVE),
        )
    }

    @Test
    fun microphoneRowIsAllowedOrNotAllowedWithTurnOn() {
        assertEquals(
            ReadinessRow(ReadinessKind.MICROPHONE, ready = true, status = "Allowed", actionLabel = null),
            row(ReadinessKind.MICROPHONE, serviceOn = false, micAllowed = true, server = ServerStatus.NOT_SET),
        )
        assertEquals(
            ReadinessRow(ReadinessKind.MICROPHONE, ready = false, status = "Not allowed", actionLabel = "Turn on"),
            row(ReadinessKind.MICROPHONE, serviceOn = true, micAllowed = false, server = ServerStatus.LIVE),
        )
    }

    @Test
    fun serverRowForEveryStatus() {
        val expected = mapOf(
            ServerStatus.LIVE to ReadinessRow(ReadinessKind.SERVER, true, "Live", null),
            ServerStatus.DEMO to ReadinessRow(ReadinessKind.SERVER, true, "Demo mode", null),
            ServerStatus.UNREACHABLE to ReadinessRow(ReadinessKind.SERVER, false, "Can't reach", "Retry"),
            ServerStatus.NOT_SET to ReadinessRow(ReadinessKind.SERVER, false, "Not set up", "Set up"),
            ServerStatus.CHECKING to ReadinessRow(ReadinessKind.SERVER, false, "Checking\u2026", null),
        )
        assertEquals(ServerStatus.entries.toSet(), expected.keys)
        expected.forEach { (status, row) -> assertEquals(row, serverRow(status), status.name) }
    }

    @Test
    fun readyOnlyForOnAllowedLiveAndDemo() {
        val readyStatuses = setOf("On", "Allowed", "Live", "Demo mode")
        for (server in ServerStatus.entries) {
            for (serviceOn in listOf(true, false)) {
                for (micAllowed in listOf(true, false)) {
                    readinessRows(serviceOn, micAllowed, server, devSettings = true).forEach { row ->
                        assertEquals(row.status in readyStatuses, row.ready, row.toString())
                    }
                }
            }
        }
    }

    @Test
    fun readyRowsHaveNoAction() {
        readinessRows(serviceOn = true, micAllowed = true, server = ServerStatus.LIVE, devSettings = true).forEach { row ->
            assertEquals(null, row.actionLabel, row.toString())
        }
        assertEquals(null, serverRow(ServerStatus.DEMO).actionLabel)
    }

    // --- isServiceEnabled -------------------------------------------------------------------------

    private val pkg = "in.nativeguide.app"
    private val cls = "app.nativeguide.service.GuideAccessibilityService"

    @Test
    fun fullFormEntryMatches() {
        assertTrue(isServiceEnabled("$pkg/$cls", pkg, cls))
    }

    @Test
    fun entryIsFoundInAColonSeparatedList() {
        val list = "com.other.reader/com.other.reader.ReaderService:$pkg/$cls:com.third/.Svc"
        assertTrue(isServiceEnabled(list, pkg, cls))
    }

    @Test
    fun shortFormEntryExpandsAgainstItsPackage() {
        assertTrue(
            isServiceEnabled(
                "app.nativeguide/.service.GuideAccessibilityService",
                "app.nativeguide",
                "app.nativeguide.service.GuideAccessibilityService",
            ),
        )
        // ".service.X" under in.nativeguide.app names in.nativeguide.app.service.X, a different class.
        assertFalse(isServiceEnabled("$pkg/.service.GuideAccessibilityService", pkg, cls))
    }

    @Test
    fun matchIsCaseInsensitive() {
        assertTrue(isServiceEnabled("$pkg/$cls".uppercase(), pkg, cls))
        assertTrue(isServiceEnabled("APP.NATIVEGUIDE/.SERVICE.GUIDEACCESSIBILITYSERVICE", "app.nativeguide", cls))
    }

    @Test
    fun nullEmptyOrOtherPackagesAreNotEnabled() {
        assertFalse(isServiceEnabled(null, pkg, cls))
        assertFalse(isServiceEnabled("", pkg, cls))
        assertFalse(isServiceEnabled("com.other.reader/com.other.reader.ReaderService", pkg, cls))
        // The same class name under another package is another app's service.
        assertFalse(isServiceEnabled("com.other.reader/$cls", pkg, cls))
    }

    @Test
    fun aLongerClassNameIsNotAMatch() {
        assertFalse(isServiceEnabled("$pkg/${cls}Extra", pkg, cls))
        assertFalse(isServiceEnabled("$pkg/", pkg, cls))
        assertFalse(isServiceEnabled(pkg, pkg, cls))
    }
}
