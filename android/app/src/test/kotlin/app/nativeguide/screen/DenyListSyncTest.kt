package app.nativeguide.screen

import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Test

/** The phone must refuse to read exactly the apps the backend refuses to guide (P3-B). */
class DenyListSyncTest {
    private fun bytes(path: String): ByteArray = File(System.getProperty("repo.dir"), path).readBytes()

    @Test
    fun assetMatchesBackend() {
        assertArrayEquals(
            bytes("backend/src/nativeguide/domain/denylist.txt"),
            bytes("android/app/src/main/assets/denylist.txt"),
        )
    }
}
