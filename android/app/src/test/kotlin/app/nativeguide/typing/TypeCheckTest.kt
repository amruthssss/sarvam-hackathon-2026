package app.nativeguide.typing

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.screen.RawRect
import app.nativeguide.core.screen.UiNode
import app.nativeguide.core.screen.WindowFacts
import app.nativeguide.core.screen.WindowKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A4: the checks "Type it for me" runs on the field it finds at the step's bounds, just before it
 * fills it. JVM only, with fake nodes: device behaviour is not verified here.
 */
class TypeCheckTest {
    /**
     * A node whose typed content must never be read: [text] fails the test when touched on a field.
     * A static label (not a field) has [staticText], which a label node may show.
     */
    private class Node(
        override val hintText: String? = null,
        override val contentDescription: String? = null,
        override val isPassword: Boolean = false,
        override val isEditable: Boolean = false,
        override val isVisibleToUser: Boolean = true,
        override val rect: RawRect = RawRect(0, 0, 1080, 2400),
        private val kids: List<UiNode> = emptyList(),
        private val staticText: String? = null,
    ) : UiNode {
        override val text: String?
            get() = if (isEditable || isPassword) throw AssertionError("a field's text must never be read") else staticText
        override val isClickable = false
        override val isCheckable = false
        override val isChecked = false
        override val isSelected = false
        override val isFocused = false
        override val isCollectionItem = false

        /** As on the device: an editable node's description may be what was typed. */
        override val contentDescriptionIsTypedText: Boolean get() = isEditable
        override val isScrollable = false
        override val canScrollForward = false
        override val hasScrollDownAction = false
        override val collectionRows: Int? = null
        override val collectionColumns: Int? = null
        override val className: String? = null

        override fun children(): List<UiNode> = kids
    }

    /** Where the step's search field was when the step was planned. */
    private val field = Bounds(40, 120, 1040, 240)
    private val fieldRect = RawRect(40, 120, 1040, 240)
    private val lowerRect = RawRect(40, 900, 1040, 1020)

    private fun edit(hint: String?, rect: RawRect = fieldRect, password: Boolean = false) =
        Node(hintText = hint, isEditable = true, isPassword = password, rect = rect)

    private fun root(vararg kids: UiNode) = Node(kids = listOf(Node(kids = kids.toList())))

    private fun check(node: UiNode?) = TypeCheck.refusal(node, windowAllowed = true, packageDenied = false)

    @Test
    fun refusesPasswordField() {
        assertEquals(Refusal.PASSWORD, check(edit("Search", password = true)))
        // A password field that does not say it is editable is refused as a password all the same.
        assertEquals(Refusal.PASSWORD, check(Node(hintText = "Search", isPassword = true, rect = fieldRect)))
    }

    @Test
    fun refusesSensitiveHint() {
        assertEquals(Refusal.SENSITIVE_LABEL, check(edit("Enter UPI PIN")))
        for (hint in listOf(
            "Password", "New passcode", "Enter OTP", "One-time password", "PIN", "Enter MPIN", "CVV", "CVC",
            "Card number", "Debit cards", "UPI ID", "Enter VPA", "Amount", "Account number", "IFSC code",
            "Aadhaar number", "Aadhar", "PAN", "SSN",
            // Fix round 1: OTP and card boxes that name no keyword of the first list.
            "Enter code", "Verification code", "Security code", "Cardholder name", "Expiry (MM/YY)", "Expiration date",
            // Fix round 2 (Minor 3): a card expiry written with spaces, or as "valid thru".
            "MM / YY", "mm / yyyy", "Valid thru", "VALID THROUGH",
            "पासवर्ड डालें", "ओटीपी", "अपना पिन", "ಪಾಸ್\u200Cವರ್ಡ್", "ಒಟಿಪಿ ನಮೂದಿಸಿ", "ಪಿನ್",
        )) {
            assertEquals(Refusal.SENSITIVE_LABEL, check(edit(hint)), hint)
        }
        // A description is read only when it cannot be the typed content (never on the device).
        val described = Node(contentDescription = "Card number", isEditable = true, rect = fieldRect)
        assertNull(check(described))
    }

    /**
     * Fix round 2 (Minor 2): the Hindi and Kannada words for a card, an account, an amount, Aadhaar,
     * UPI, an expiry and a verification. Each word alone is a secret's label; none of them contains an
     * earlier keyword, so each one is checked on its own.
     */
    @Test
    fun refusesHindiAndKannadaSecretWords() {
        for (word in listOf(
            "कार्ड", "ಕಾರ್ಡ್", // card
            "खाता", "ಖಾತೆ", // account
            "राशि", "ರಕಂ", "ಮೊತ್ತ", // amount
            "आधार", "ಆಧಾರ್", // Aadhaar
            "यूपीआई", "ಯುಪಿಐ", // UPI
            "समाप्ति", "ಮುಕ್ತಾಯ", // expiry
            "सत्यापन", "ಪರಿಶೀಲನೆ", // verification
        )) {
            assertEquals(Refusal.SENSITIVE_LABEL, check(edit(word)), word)
        }
        // As apps write them.
        for (hint in listOf(
            "कार्ड नंबर", "ಕಾರ್ಡ್ ಸಂಖ್ಯೆ", "खाता संख्या", "ಖಾತೆ ಸಂಖ್ಯೆ", "राशि दर्ज करें", "ಮೊತ್ತ ನಮೂದಿಸಿ", "आधार संख्या",
            "ಆಧಾರ್ ಸಂಖ್ಯೆ", "यूपीआई आईडी", "ಯುಪಿಐ ಐಡಿ", "समाप्ति तिथि", "ಮುಕ್ತಾಯ ದಿನಾಂಕ", "ಪರಿಶೀಲನಾ ಸಂಖ್ಯೆ",
        )) {
            assertEquals(Refusal.SENSITIVE_LABEL, check(edit(hint)), hint)
        }
    }

    /**
     * Fix round 2 (Minor 2): OTP spelled with dots, spaces or hyphens between its letters. Only the OTP
     * spellings are read with those removed: other words joined across a space stay what they are.
     */
    @Test
    fun refusesOtpSpelledWithDotsOrSpaces() {
        for (hint in listOf(
            "ओ.टी.पी", "ओ टी पी", "O.T.P", "o t p",
            "ओ-टी-पी", "ओ॰टी॰पी॰", "Enter O.T.P.", "O - T - P", "ಒ.ಟಿ.ಪಿ", "ಓ ಟಿ ಪಿ ನಮೂದಿಸಿ",
            // Fix round 3 (I1): followed by another word.
            "O.T.P number", "Enter O T P here", "Enter O.T.P. sent to your phone", "O-T-P received on SMS",
            "ओ.टी.पी नंबर", "6 digit O T P",
        )) {
            assertEquals(Refusal.SENSITIVE_LABEL, check(edit(hint)), hint)
        }
        // "stop in" is no PIN, "hot pot" no OTP, and "को डाउनलोड" (to download) no कोड (code).
        for (hint in listOf("Stop in", "Hot pot recipes", "Top picks", "ऐप को डाउनलोड करें")) {
            assertNull(check(edit(hint)), hint)
        }
    }

    /**
     * Review Focus 4: between the step and the person's tap the screen changed, so a password field,
     * or a different, sensitive field, now sits at the step's bounds. The plain search field still
     * on screen elsewhere is not used instead.
     */
    @Test
    fun refusesWhenFieldAtBoundsIsNowPassword() {
        val password = edit("Search", password = true)
        val elsewhere = edit("Search", rect = lowerRect)
        val nowPassword = root(elsewhere, password)
        assertSame(password, TypeCheck.fieldAt(nowPassword, field))
        assertEquals(Refusal.PASSWORD, check(TypeCheck.fieldAt(nowPassword, field)))

        val amount = edit("Amount")
        assertEquals(Refusal.SENSITIVE_LABEL, check(TypeCheck.fieldAt(root(elsewhere, amount), field)))

        // The field left the bounds altogether: nothing there is typed into.
        assertNull(TypeCheck.fieldAt(root(elsewhere), field))
        assertEquals(Refusal.NO_FIELD, check(TypeCheck.fieldAt(root(elsewhere), field)))
        // A label that is not a field is not typed into either.
        assertEquals(Refusal.NOT_EDITABLE, check(Node(hintText = "Search", rect = fieldRect)))
    }

    @Test
    fun refusesDeniedApp() {
        val search = edit("Search")
        assertEquals(Refusal.APP_DENIED, TypeCheck.refusal(search, windowAllowed = true, packageDenied = true))
        assertEquals(Refusal.APP_DENIED, TypeCheck.refusal(null, windowAllowed = true, packageDenied = true))
        // A keyboard, system or NativeGuide window, or a locked phone (the window policy says no).
        assertEquals(Refusal.WINDOW_BLOCKED, TypeCheck.refusal(search, windowAllowed = false, packageDenied = false))
    }

    @Test
    fun allowsPlainSearchField() {
        val search = edit("Search YouTube")
        val tree = root(Node(hintText = "Search", rect = RawRect(0, 0, 1080, 100)), search)
        assertSame(search, TypeCheck.fieldAt(tree, field))
        assertNull(check(TypeCheck.fieldAt(tree, field)))
        // Keywords count as words: "pin" inside "shopping" or "typing" is no PIN.
        for (hint in listOf(
            "Search", "Search shopping", "Start typing", "Company name", "Search or type web address",
            "खोजें", "YouTube पर खोजें", "ಹುಡುಕಿ",
        )) {
            assertNull(check(edit(hint)), hint)
        }
        assertNull(check(edit(null)))
    }

    /** Fix round 1: the static label node an app ties to the field counts as its label. */
    @Test
    fun refusesSensitiveLabelNode() {
        val search = edit("Enter")
        fun atTap(label: UiNode?) = TypeCheck.refusalAtTap(search, true, false, showingHint = true, labels = listOfNotNull(label))
        assertEquals(Refusal.SENSITIVE_LABEL, atTap(Node(staticText = "Card number")))
        assertEquals(Refusal.SENSITIVE_LABEL, atTap(Node(contentDescription = "One-time password")))
        assertNull(atTap(Node(staticText = "Search")))
        assertNull(atTap(null))
        // A "label" that is itself a field holds typed content: it is not read, and typing is refused.
        assertEquals(Refusal.SENSITIVE_LABEL, atTap(edit("Search", rect = lowerRect)))
        assertEquals(Refusal.SENSITIVE_LABEL, atTap(Node(isPassword = true)))
    }

    /**
     * Fix round 3 (M2): CVV, CVC, PIN and UPI spelled out letter by letter, as OTP is. A spelled
     * word starts where no Latin letter comes before it and ends where none comes after it.
     */
    @Test
    fun refusesCvvPinAndUpiSpelledOut() {
        for (hint in listOf(
            "C V V", "C.V.V", "P.I.N", "U.P.I", "Enter C V V", "c.v.v. number", "U.P.I ID", "Your P I N please",
            "C-V-C", "सी वी वी", "ಯು.ಪಿ.ಐ ಐಡಿ",
        )) {
            assertEquals(Refusal.SENSITIVE_LABEL, check(edit(hint)), hint)
        }
        // Letters of ordinary words, also across a space, are not spelled-out secrets.
        for (hint in listOf(
            "Stop in", "Sign up in seconds", "Spinach recipes", "Opinion polls", "Group items", "Hot pot recipes",
        )) {
            assertNull(check(edit(hint)), hint)
        }
    }

    /**
     * Fix round 3 (M1): a Kannada word whose stem ends in a virama loses it when inflected
     * ("ಕಾರ್ಡ್" → "ಕಾರ್ಡಿನ"), so the stem is matched without it; ರಕಂ becomes ರಕಮ- and खाता becomes
     * खाते/खातों. One inflected form per word.
     */
    @Test
    fun refusesInflectedHindiAndKannadaWords() {
        for (hint in listOf(
            "ಕಾರ್ಡಿನ ಸಂಖ್ಯೆ", "ಆಧಾರನ್ನು ನಮೂದಿಸಿ", "ಪಿನನ್ನು ನಮೂದಿಸಿ", "ಕೋಡನ್ನು ನಮೂದಿಸಿ", "ಪಾಸ್ವರ್ಡನ್ನು ನಮೂದಿಸಿ",
            "ಪಾಸ್ಕೋಡನ್ನು ನಮೂದಿಸಿ", "ರಕಮನ್ನು ನಮೂದಿಸಿ", "खाते का नंबर", "खातों की सूची",
            // Already matched, kept as evidence: the stem is inside the inflected form.
            "ಖಾತೆಯ ಸಂಖ್ಯೆ", "ಮೊತ್ತವನ್ನು ನಮೂದಿಸಿ", "ಮುಕ್ತಾಯದ ದಿನಾಂಕ", "ಯುಪಿಐನ ಐಡಿ", "ಪರಿಶೀಲನೆಗಾಗಿ",
            "कार्डों", "राशियाँ", "आधार के अंक", "यूपीआई से", "समाप्ति की तिथि", "सत्यापन के लिए",
        )) {
            assertEquals(Refusal.SENSITIVE_LABEL, check(edit(hint)), hint)
        }
    }

    /**
     * Fix round 3 addendum: the backend verifier's keywords, so both sides refuse the same labels.
     * "dob" counts only as a whole word (also spelled "D.O.B").
     */
    @Test
    fun refusesTheBackendVerifiersWords() {
        for (hint in listOf(
            "Bank name", "Net banking user ID", "Secret question", "Passphrase", "Passport number",
            "Date of birth", "DOB", "D.O.B", "Customer ID", "customer-id",
        )) {
            assertEquals(Refusal.SENSITIVE_LABEL, check(edit(hint)), hint)
        }
        for (hint in listOf("Adobe apps", "Doberman puppies", "Customer reviews", "Birthday cakes")) {
            assertNull(check(edit(hint)), hint)
        }
    }

    /** Fix round 2 (Minor 7): a field may have several label nodes (Android 16); any secret one refuses. */
    @Test
    fun anySensitiveLabelNodeRefuses() {
        val search = edit("Enter")
        fun atTap(vararg labels: UiNode) = TypeCheck.refusalAtTap(search, true, false, showingHint = true, labels = labels.toList())
        assertEquals(Refusal.SENSITIVE_LABEL, atTap(Node(staticText = "Name"), Node(staticText = "Verification code")))
        assertEquals(Refusal.SENSITIVE_LABEL, atTap(Node(staticText = "Name"), Node(staticText = "Notes"), Node(staticText = "ಆಧಾರ್")))
        assertEquals(Refusal.SENSITIVE_LABEL, atTap(Node(staticText = "Name"), edit("Search", rect = lowerRect)))
        assertNull(atTap(Node(staticText = "Name"), Node(staticText = "Full name")))
        assertNull(atTap())
    }

    /** Fix round 1: a field that is not showing its hint holds text, and a draft is never wiped. */
    @Test
    fun refusesWhenFieldAlreadyHasText() {
        val search = edit("Search")
        assertEquals(Refusal.HAS_TEXT, TypeCheck.refusalAtTap(search, true, false, showingHint = false, labels = emptyList()))
        assertNull(TypeCheck.refusalAtTap(search, true, false, showingHint = true, labels = emptyList()))
        // The field's own checks come first.
        val password = edit("Search", password = true)
        assertEquals(Refusal.PASSWORD, TypeCheck.refusalAtTap(password, true, false, showingHint = false, labels = emptyList()))
    }

    /** Fix round 1 (Minor 1): the step's app must still be the one in front. */
    @Test
    fun refusesWhenAnotherAppIsInFront() {
        val youtube = "com.google.android.youtube"
        fun facts(pkg: String?, kind: WindowKind = WindowKind.APPLICATION, locked: Boolean = false) =
            WindowFacts(pkg, kind, locked, ownPackage = "in.nativeguide.app")
        assertTrue(TypeCheck.windowAllowed(facts(youtube), youtube))
        assertFalse(TypeCheck.windowAllowed(facts("com.whatsapp"), youtube))
        assertFalse(TypeCheck.windowAllowed(facts(null), youtube))
        // The window policy still applies to the step's own app.
        assertFalse(TypeCheck.windowAllowed(facts(youtube, WindowKind.INPUT_METHOD), youtube))
        assertFalse(TypeCheck.windowAllowed(facts(youtube, locked = true), youtube))
        val search = edit("Search")
        assertEquals(
            Refusal.WINDOW_BLOCKED,
            TypeCheck.refusal(search, TypeCheck.windowAllowed(facts("com.whatsapp"), youtube), packageDenied = false),
        )
    }

    /** Fix round 1 (Important 2): a line break or control character could press Send or Search. */
    @Test
    fun wordsWithALineBreakOrControlCharacterAreRefused() {
        assertTrue(TypeCheck.wordsAllowed("cooking videos"))
        assertTrue(TypeCheck.wordsAllowed("ಅಡುಗೆ ವೀಡಿಯೊ"))
        for (words in listOf("news\n", "news\r", "a\tb", "x\u2028", "y\u2029", "\u0000", "\u0085z", "", "a".repeat(101))) {
            assertFalse(TypeCheck.wordsAllowed(words), words)
        }
    }

    /**
     * Fix round 2 (Minor 4): invisible formatting characters (Unicode category Cf) are refused, so
     * the card shows exactly what is typed: zero-width space, word joiner, soft hyphen, byte order
     * mark, bidi controls, the Arabic letter mark and tag characters. The two joiners are the
     * exception (ruling after round 2): they only shape Indic letters, so the card shows the same.
     */
    @Test
    fun wordsWithInvisibleFormattingAreRefused() {
        for (words in listOf(
            "cooking\u200Bvideos", "ಅಡುಗೆ\u200Bವೀಡಿಯೊ", "news\u2060", "soft\u00ADhyphen", "\uFEFFnews",
            "\u202Esoediv gnikooc", "news\u202C", "\u2066news\u2069", "\u200Enews", "\u061Cnews",
            "news\uDB40\uDC41\uDB40\uDC7F", // the tag characters U+E0041 and U+E007F
        )) {
            assertFalse(TypeCheck.wordsAllowed(words), words.codePoints().toArray().joinToString { "U+%04X".format(it) })
        }
        // Visible words in any script still pass, with their marks and spaces.
        for (words in listOf(
            "cooking videos", "ಅಡುಗೆ ವೀಡಿಯೊ", "खाना बनाने के वीडियो", "café", "😀 songs",
            "എന്\u200Dറെ പാട്ടുകൾ", "ಕನ್\u200Cನಡ ಹಾಡುಗಳು", // a joiner between two Indic letters
        )) {
            assertTrue(TypeCheck.wordsAllowed(words), words)
        }
    }

    @Test
    fun fieldAtPicksTheFieldCoveringTheBoundsMost() {
        val half = edit("Search", rect = RawRect(40, 180, 1040, 300)) // half inside the bounds
        val most = edit("Search", rect = RawRect(40, 130, 1040, 250))
        assertSame(most, TypeCheck.fieldAt(root(half, most), field))
        // A field that only grazes the bounds is not the step's field.
        assertNull(TypeCheck.fieldAt(root(edit("Search", rect = RawRect(40, 230, 1040, 350))), field))
        // An invisible field is never chosen.
        val hidden = Node(hintText = "Search", isEditable = true, isVisibleToUser = false, rect = fieldRect)
        assertNull(TypeCheck.fieldAt(root(hidden), field))
    }

    @Test
    fun isSensitiveIgnoresCaseAndJoiners() {
        assertTrue(TypeCheck.isSensitive("ENTER upi pin"))
        assertTrue(TypeCheck.isSensitive("ಪಾಸ್\u200Dವರ್ಡ್"))
        assertFalse(TypeCheck.isSensitive(""))
        assertFalse(TypeCheck.isSensitive(null))
    }

    /**
     * Fix round 3 (M4): a joiner is allowed only between two Indic letters (U+0900 to U+0DFF), where
     * it shapes them; anywhere else nothing shows it, so the words are refused.
     */
    @Test
    fun joinerOutsideIndicLettersIsRefused() {
        for (words in listOf(
            "news\u200C", "\u200Dnews", "ab\u200Dcd", "ಕನ್\u200D", "\u200Cಕನ್ನಡ", "ಕನ್\u200D news", "news \u200Cಕನ್ನಡ",
            "അവന്\u200D പാട്ടുകൾ", "ಕ\u200C\u200Dನ", "😀\u200D😀",
        )) {
            assertFalse(TypeCheck.wordsAllowed(words), words.codePoints().toArray().joinToString { "U+%04X".format(it) })
        }
        for (words in listOf("ಕನ್\u200Dನಡ", "ಕನ್\u200Cನಡ ಹಾಡುಗಳು", "എന്\u200Dറെ പാട്ടുകൾ", "क्\u200Dष")) {
            assertTrue(TypeCheck.wordsAllowed(words), words.codePoints().toArray().joinToString { "U+%04X".format(it) })
        }
    }

    /** Fix round 2 (Minor 4): every invisible formatting character (Cf) is removed from a label before matching. */
    @Test
    fun labelsAreReadWithoutInvisibleFormatting() {
        for (label in listOf(
            "O\u200BTP", "Pass\u00ADword", "P\u2060IN", "C\uFEFFVV", "Ca\u200Erd number", "A\u2066ccount",
            "O\uDB40\uDC41TP", "ओटी\u200Bपी", "ಕಾ\u00ADರ್ಡ್",
        )) {
            assertTrue(TypeCheck.isSensitive(label), label.codePoints().toArray().joinToString { "U+%04X".format(it) })
        }
        assertFalse(TypeCheck.isSensitive("Sea\u200Brch"))
    }
}
