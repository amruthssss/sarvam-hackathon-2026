package app.nativeguide.audio

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The binding rule "never store audio on disk" (A5 fix): speech plays from memory. This scans source
 * text, like AutomationScanTest; it is not device verification.
 */
class NoAudioOnDiskScanTest {
    private fun file(path: String) = File(System.getProperty("repo.dir"), path)

    private val audioDir = "android/app/src/main/kotlin/app/nativeguide/audio"
    private val playerFile = "$audioDir/AndroidPlayer.kt"

    /**
     * The code that handles clip bytes: they arrive in `net/`, are held in `guide/` and play in
     * `audio/`; core's `contract/` carries them as base64. Nothing else in the app sees them.
     */
    private val clipDirs = listOf(
        audioDir,
        "android/app/src/main/kotlin/app/nativeguide/guide",
        "android/app/src/main/kotlin/app/nativeguide/net",
        "android/core/src/main/kotlin/app/nativeguide/core/contract",
    )

    /** Any way to write a file. */
    private val writes = Regex(
        """\b(writeBytes|writeText|appendBytes|appendText|FileOutputStream|FileWriter|outputStream|bufferedWriter|""" +
            """printWriter|createTempFile|RandomAccessFile|Files\.write|Files\.copy|copyTo|openFileOutput|""" +
            """newOutputStream|setOutputFile|FileChannel)\b|\bsink\(""",
    )

    /** A media player reads only from the in-memory clip, never from a path, a file or a stream. */
    private val otherSource = Regex("""\bsetDataSource\((?!\s*ByteArrayMediaDataSource\()""")

    /** The player must not name a file at all, nor the cache it used to write speech into. */
    private val anyFile = Regex("""\bjava\.io\.File\b|\bFile\(|\bcacheDir\b""")

    private fun clipSources(): Map<String, String> = clipDirs.flatMap { dir ->
        file(dir).walkTopDown().filter { it.isFile && it.extension == "kt" }.map { "$dir/${it.relativeTo(file(dir)).invariantSeparatorsPath}" to it.readText() }.toList()
    }.toMap()

    /** The rule's violations in [sources], one line each; empty when the rule holds. */
    private fun violations(sources: Map<String, String>): List<String> = buildList {
        for ((path, text) in sources) {
            writes.findAll(text).forEach { add("$path: ${it.value}") }
            otherSource.findAll(text).forEach { add("$path: ${it.value}") }
            if (path == playerFile) anyFile.findAll(text).forEach { add("$path: ${it.value}") }
        }
    }

    @Test
    fun theClipPathNeverWritesAFile() {
        val sources = clipSources()
        assertTrue(sources.containsKey(playerFile), "the scan found AndroidPlayer.kt (${sources.size} files)")
        assertTrue(sources.keys.any { "/guide/" in it } && sources.keys.any { "/net/" in it }, "the scan covers guide/ and net/")
        assertEquals(emptyList<String>(), violations(sources))
        assertTrue(
            Regex("""setDataSource\(\s*ByteArrayMediaDataSource\(""").containsMatchIn(sources.getValue(playerFile)),
            "AndroidPlayer plays from an in-memory data source",
        )
    }

    /** The scan itself catches each kind of break, so a passing scan means something. */
    @Test
    fun scanCatchesEveryWrite() {
        val other = "$audioDir/X.kt"
        for (write in listOf(
            "clip.writeBytes(mp3)", "File(dir, name).writeText(s)", "FileOutputStream(f).use { }", "f.outputStream()",
            "File.createTempFile(\"a\", \".mp3\")", "RandomAccessFile(f, \"rw\")", "Files.write(p, b)", "input.copyTo(out)",
            // Fix round 1 (M1).
            "appContext.openFileOutput(\"a.mp3\", 0).use { it.write(mp3) }", "Files.newOutputStream(path)",
            "recorder.setOutputFile(path)", "file.sink().buffer().write(mp3)", "FileChannel.open(path, WRITE)",
        )) {
            assertTrue(violations(mapOf(other to write)).isNotEmpty(), write)
            assertTrue(violations(mapOf("android/app/src/main/kotlin/app/nativeguide/guide/X.kt" to write)).isNotEmpty(), "guide/: $write")
        }
        assertTrue(violations(mapOf("android/app/src/main/kotlin/app/nativeguide/net/X.kt" to "player.setDataSource(path)")).isNotEmpty())
        for (named in listOf(
            "import java.io.File", "val f = File(appContext.cacheDir, \"tts\")", "appContext.cacheDir",
            "mediaPlayer.setDataSource(clip.absolutePath)", "mediaPlayer.setDataSource(path)",
        )) {
            assertTrue(violations(mapOf(playerFile to named)).isNotEmpty(), named)
        }
        assertEquals(emptyList<String>(), violations(mapOf(playerFile to "mediaPlayer.setDataSource(ByteArrayMediaDataSource(mp3))")))
        // Fix round 1 (M2): a wrapped call is still the in-memory clip.
        assertEquals(
            emptyList<String>(),
            violations(mapOf(playerFile to "mediaPlayer.setDataSource(\n                ByteArrayMediaDataSource(mp3).also { source = it },\n            )")),
        )
    }
}
