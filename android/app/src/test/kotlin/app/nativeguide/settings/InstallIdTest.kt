package app.nativeguide.settings

import java.util.Collections
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** In-memory [KeyValueStore] for the JVM tests. Synchronized, like SharedPreferences. */
internal class MapStore : KeyValueStore {
    val map: MutableMap<String, String> = Collections.synchronizedMap(LinkedHashMap())

    override fun get(name: String): String? = map[name]

    override fun put(name: String, value: String) {
        map[name] = value
    }

    override fun remove(name: String) {
        map.remove(name)
    }
}

class InstallIdTest {
    private val v4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    @Test
    fun installIdStableAcrossReads() {
        val store = MapStore()
        var made = 0
        val first = InstallId(store) { made++; UUID.randomUUID().toString() }

        val id = first.get()

        assertTrue(v4.matches(id), id)
        assertEquals(id, first.get())
        // A later launch builds a new InstallId over the same storage and reads the same id.
        assertEquals(id, InstallId(store).get())
        assertEquals(1, made)
    }

    @Test
    fun eachInstallGetsItsOwnRandomUuidV4() {
        val one = InstallId(MapStore()).get()
        val two = InstallId(MapStore()).get()

        assertTrue(v4.matches(one), one)
        assertTrue(v4.matches(two), two)
        assertNotEquals(one, two)
    }

    @Test
    fun concurrentFirstUseMakesOneId() {
        val store = MapStore()
        val made = AtomicInteger()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val calls = List(8) {
                pool.submit(
                    Callable {
                        start.await()
                        // Each caller has its own InstallId, as the app screen and the guide service do.
                        val id = InstallId(store) {
                            made.incrementAndGet()
                            Thread.sleep(20) // widens the window between reading "none" and storing
                            UUID.randomUUID().toString()
                        }
                        id.get()
                    },
                )
            }
            start.countDown()

            val ids = calls.map { it.get(10, TimeUnit.SECONDS) }.toSet()

            assertEquals(1, ids.size)
            assertEquals(1, made.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun storedValueThatIsNotAUuidV4IsReplaced() {
        val store = MapStore()
        store.put(InstallId.NAME, "not-an-id")

        val id = InstallId(store).get()

        assertTrue(v4.matches(id), id)
        assertEquals(id, store.get(InstallId.NAME))
    }
}
