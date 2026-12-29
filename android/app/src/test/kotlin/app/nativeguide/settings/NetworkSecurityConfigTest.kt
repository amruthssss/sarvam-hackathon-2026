package app.nativeguide.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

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

    /**
     * A6 fix round 1: a debug build sends the Sarvam key, so plain http is allowed only to the emulator
     * host and this phone itself (the owner's phone test uses `adb reverse` to 127.0.0.1).
     */
    @Test
    fun debugAllowsCleartextOnlyToLocalHosts() {
        val file = File(System.getProperty("repo.dir"), "android/app/src/debug/res/xml/network_security_config.xml")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement

        val base = root.getElementsByTagName("base-config")
        assertEquals(1, base.length)
        assertEquals("false", (base.item(0) as Element).getAttribute("cleartextTrafficPermitted"))

        val configs = root.getElementsByTagName("domain-config")
        assertEquals(1, configs.length)
        val config = configs.item(0) as Element
        assertEquals("true", config.getAttribute("cleartextTrafficPermitted"))
        val domains = config.getElementsByTagName("domain")
        val hosts = (0 until domains.length).map { domains.item(it) as Element }
        assertEquals(setOf("10.0.2.2", "localhost", "127.0.0.1"), hosts.map { it.textContent.trim() }.toSet())
        assertEquals(3, hosts.size)
        hosts.forEach { assertEquals("false", it.getAttribute("includeSubdomains"), it.textContent) }
    }

    @Test
    fun manifestUsesTheConfig() {
        val manifest = read("android/app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))
    }
}
