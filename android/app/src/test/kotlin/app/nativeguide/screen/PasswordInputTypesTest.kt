package app.nativeguide.screen

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PasswordInputTypesTest {
    @Test
    fun textPasswordVariantsArePasswords() {
        for (type in listOf(0x81, 0x91, 0xE1)) assertTrue(PasswordInputTypes.isPassword(type), "$type")
    }

    @Test
    fun numberPasswordIsPassword() {
        assertTrue(PasswordInputTypes.isPassword(0x12))
    }

    @Test
    fun ordinaryTypesAreNot() {
        for (type in listOf(0x1, 0x21, 0x2, 0x3, 0)) assertFalse(PasswordInputTypes.isPassword(type), "$type")
    }
}
