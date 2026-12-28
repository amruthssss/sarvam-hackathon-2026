package app.nativeguide.settings

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The demo token must not leave the phone through backup or device-to-device transfer. */
class ManifestBackupTest {
    private fun read(path: String): String = File(System.getProperty("repo.dir"), path).readText()

    @Test
    fun manifestDisablesBackupAndNamesTheExtractionRules() {
        val manifest = read("android/app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:allowBackup=\"false\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"false\""))
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
    }

    @Test
    fun extractionRulesExcludeEverythingFromBackupAndTransfer() {
        val xml = read("android/app/src/main/res/xml/data_extraction_rules.xml")
        val domains = listOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = xml.substringAfter("<$section>", "").substringBefore("</$section>", "")
            assertTrue(!body.contains("<include"), "$section must not include anything")
            val excluded = Regex("<exclude domain=\"([a-z_]+)\" path=\"\\.\" />")
                .findAll(body).map { it.groupValues[1] }.toList()
            assertEquals(domains, excluded, section)
        }
    }
}
