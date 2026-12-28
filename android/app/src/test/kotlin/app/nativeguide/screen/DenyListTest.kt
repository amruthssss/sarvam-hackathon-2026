package app.nativeguide.screen

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DenyListTest {
    private val list = DenyList.parse("# c\n\nnet.one97.paytm   # Paytm\n a.b \n")

    @Test
    fun parseSkipsCommentsBlankLinesAndInlineComments() {
        assertTrue(list.contains("net.one97.paytm"))
        assertTrue(list.contains("a.b"))
        assertFalse(list.contains("# c"))
        assertFalse(list.contains(""))
    }

    @Test
    fun nullAndUnknownAreNotListed() {
        assertFalse(list.contains(null))
        assertFalse(list.contains("com.android.settings"))
    }

    /** M3: a window whose package cannot be named is treated as listed, so it is never read. */
    @Test
    fun blocksListedAndUnnamedPackagesOnly() {
        assertTrue(list.blocks("net.one97.paytm"))
        assertTrue(list.blocks(null))
        assertTrue(list.blocks(""))
        assertTrue(list.blocks("   "))
        assertFalse(list.blocks("com.android.settings"))
    }
}
