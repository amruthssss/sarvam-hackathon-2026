package app.nativeguide.screen

/** The password variations of `android.text.InputType`, as plain numbers so this runs on the JVM. */
object PasswordInputTypes {
    private const val CLASS_MASK = 0x0F
    private const val VARIATION_MASK = 0xFF0

    private const val CLASS_TEXT = 0x1
    private const val CLASS_NUMBER = 0x2

    /** Password, visible password and web password. */
    private val textVariations = setOf(0x80, 0x90, 0xE0)
    private const val NUMBER_VARIATION_PASSWORD = 0x10

    fun isPassword(inputType: Int): Boolean {
        val variation = inputType and VARIATION_MASK
        return when (inputType and CLASS_MASK) {
            CLASS_TEXT -> variation in textVariations
            CLASS_NUMBER -> variation == NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
