package app.nativeguide.settings

import java.io.File
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NetworkSecurityConfigTest {
    private fun read(path: String): String = File(System.getProperty("repo.dir"), path).readText()

    @Test
    fun releaseRefusesCleartext() {
        val xml = read("android/app/src/main/res/xml/network_security_config.xml")
        assertTrue(xml.contains("cleartextTrafficPermitted=\"false\""))
        assertFalse(xml.contains("\"true\""))
    }

    @Test
    fun debugAllowsCleartext() {
        val xml = read("android/app/src/debug/res/xml/network_security_config.xml")
        assertTrue(xml.contains("cleartextTrafficPermitted=\"true\""))
    }

    @Test
    fun manifestUsesTheConfig() {
        val manifest = read("android/app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))
    }
}
