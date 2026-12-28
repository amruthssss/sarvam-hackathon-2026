package app.nativeguide.audio

import java.io.File
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P3-K: recording uses RECORD_AUDIO only; no foreground service exists for it. */
class ManifestPermissionsTest {
    private val manifest: String =
        File(System.getProperty("repo.dir"), "android/app/src/main/AndroidManifest.xml").readText()

    @Test
    fun declaresRecordAudio() {
        assertTrue(manifest.contains("<uses-permission android:name=\"android.permission.RECORD_AUDIO\" />"))
    }

    @Test
    fun declaresNoForegroundServicePermissionOrRecordingService() {
        assertFalse(manifest.contains("FOREGROUND_SERVICE"))
        assertFalse(manifest.contains("foregroundServiceType"))
    }

    @Test
    fun listenActivityIsNotExported() {
        val element = Regex("<activity\\b[^>]*android:name=\"\\.audio\\.ListenActivity\"[^>]*>")
            .find(manifest)?.value
        assertTrue(element != null, "ListenActivity is declared")
        element!!
        assertTrue(element.contains("android:exported=\"false\""))
        assertTrue(element.contains("android:excludeFromRecents=\"true\""))
        assertTrue(element.contains("android:taskAffinity=\"\""))
        assertTrue(element.contains("android:noHistory=\"true\""))
        assertTrue(element.contains("android:theme=\"@style/Theme.NativeGuide.Sheet\""))
    }
}
