package app.nativeguide.apps

import app.nativeguide.settings.KeyValueStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** v2-C: the remembered app list and its opt-in, in the app's own settings file. */
class AppMemoryTest {
    private class MapStore : KeyValueStore {
        val map = linkedMapOf<String, String>()

        override fun get(name: String): String? = map[name]

        override fun put(name: String, value: String) {
            map[name] = value
        }

        override fun remove(name: String) {
            map.remove(name)
        }
    }

    @Test
    fun nothingIsKnownBeforeTheOptIn() {
        val memory = AppMemory(MapStore())

        assertFalse(memory.optedIn())
        assertEquals(emptyList<String>(), memory.apps())
    }

    @Test
    fun rememberStoresTheCleanListAndTheOptInAndReadsItBack() {
        val store = MapStore()
        val memory = AppMemory(store)

        memory.remember(listOf("Ola", "YouTube", "Google Maps", "\u0CAE\u0CC6\u0CB8\u0CC7\u0C9C\u0CCD"))

        assertTrue(memory.optedIn())
        assertEquals(listOf("Google Maps", "Ola", "YouTube", "\u0CAE\u0CC6\u0CB8\u0CC7\u0C9C\u0CCD"), memory.apps())
        // A second reader over the same file (the guide service has its own) sees the same list.
        assertEquals(memory.apps(), AppMemory(store).apps())
        assertTrue(AppMemory(store).optedIn())
    }

    @Test
    fun anOptInWithNoAppsFoundIsStillAnOptIn() {
        val memory = AppMemory(MapStore())

        memory.remember(emptyList())

        assertTrue(memory.optedIn())
        assertEquals(emptyList<String>(), memory.apps())
    }

    @Test
    fun refreshReplacesTheList() {
        val memory = AppMemory(MapStore())
        memory.remember(listOf("Ola", "Chrome"))

        memory.remember(listOf("Uber"))

        assertEquals(listOf("Uber"), memory.apps())
    }

    @Test
    fun forgetDeletesTheListAndTheOptIn() {
        val store = MapStore()
        store.map["unrelated"] = "kept"
        val memory = AppMemory(store)
        memory.remember(listOf("Ola", "Chrome"))

        memory.forget()

        assertFalse(memory.optedIn())
        assertEquals(emptyList<String>(), memory.apps())
        assertEquals(mapOf("unrelated" to "kept"), store.map) // nothing of the list is left behind
    }

    @Test
    fun aListLeftWithoutItsOptInIsNotUsed() {
        val store = MapStore()
        AppMemory(store).remember(listOf("Ola"))
        store.map.remove(store.map.keys.single { it != AppMemory.LIST })

        assertEquals(emptyList<String>(), AppMemory(store).apps())
    }

    @Test
    fun aDamagedStoredListIsCleanedOnRead() {
        val store = MapStore()
        val memory = AppMemory(store)
        memory.remember(listOf("Ola"))
        store.map[AppMemory.LIST] = "Ola\n\n ola \nMaps\u0000\n" + "A".repeat(60)

        assertEquals(listOf("A".repeat(AppList.MAX_NAME_LENGTH), "Maps", "Ola"), memory.apps())
    }

    @Test
    fun toStringNamesNoApp() {
        val memory = AppMemory(MapStore())
        memory.remember(listOf("SecretApp"))

        assertFalse("SecretApp" in memory.toString())
    }
}
