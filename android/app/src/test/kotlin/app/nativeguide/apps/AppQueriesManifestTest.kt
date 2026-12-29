package app.nativeguide.apps

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * v2-C: the app list is read through the launcher intent only. The manifest declares that one intent in
 * `<queries>` and asks for no new permission (no QUERY_ALL_PACKAGES).
 */
class AppQueriesManifestTest {
    private val manifest: String =
        File(System.getProperty("repo.dir"), "android/app/src/main/AndroidManifest.xml").readText()

    @Test
    fun queriesDeclareOnlyTheLauncherIntent() {
        val queries = Regex("<queries>(.*?)</queries>", RegexOption.DOT_MATCHES_ALL).findAll(manifest).toList()
        assertEquals(1, queries.size, "one <queries> block")
        val body = queries.single().groupValues[1]
        assertEquals(1, Regex("<intent>").findAll(body).count(), body)
        assertTrue("<action android:name=\"android.intent.action.MAIN\" />" in body, body)
        assertTrue("<category android:name=\"android.intent.category.LAUNCHER\" />" in body, body)
        assertFalse("<package" in body || "<provider" in body, body)
    }

    @Test
    fun noNewPermission() {
        assertFalse("QUERY_ALL_PACKAGES" in manifest)
        val permissions = Regex("<uses-permission android:name=\"([^\"]+)\"").findAll(manifest).map { it.groupValues[1] }.toList()
        assertEquals(listOf("android.permission.INTERNET", "android.permission.RECORD_AUDIO"), permissions)
    }
}
