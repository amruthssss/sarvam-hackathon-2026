package app.nativeguide.typing

import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.screen.RawRect
import app.nativeguide.core.screen.UiNode
import app.nativeguide.core.screen.WindowFacts
import app.nativeguide.core.screen.WindowPolicy
import java.text.Normalizer
import java.util.Locale

/** Why "Type it for me" was refused for the field at the step's bounds. */
enum class Refusal { NO_FIELD, NOT_EDITABLE, PASSWORD, SENSITIVE_LABEL, WINDOW_BLOCKED, APP_DENIED, HAS_TEXT }

/**
 * The checks "Type it for me" runs just before it fills a field (A4, rule 6 as changed). Pure, so
 * the JVM tests pin them. Only flags, bounds, the hint and a description that cannot be typed content
 * are read: never [UiNode.text], which for a field is what the person typed.
 */
object TypeCheck {
    /** A tree larger than this is not searched further; a field past it is not found, so nothing is typed. */
    const val MAX_VISITED = 5_000

    /**
     * Null when the field may be filled. The window and the app are judged first, from facts the
     * caller has before reading any content; then the field: present and visible, not a password
     * field, editable, and neither its hint nor its description names a secret (Global Constraints).
     */
    fun refusal(node: UiNode?, windowAllowed: Boolean, packageDenied: Boolean): Refusal? = when {
        packageDenied -> Refusal.APP_DENIED
        !windowAllowed -> Refusal.WINDOW_BLOCKED
        node == null || !node.isVisibleToUser -> Refusal.NO_FIELD
        node.isPassword -> Refusal.PASSWORD
        !node.isEditable -> Refusal.NOT_EDITABLE
        isSensitive(node.hintText) -> Refusal.SENSITIVE_LABEL
        // As in the snapshot's field labels: a description that may be typed content is never read.
        !node.contentDescriptionIsTypedText && isSensitive(node.contentDescription) -> Refusal.SENSITIVE_LABEL
        else -> null
    }

    /**
     * Everything checked at the tap: [refusal] first, then two facts only the tap reads. A field that
     * is not showing its hint holds text (read as a flag, never the text): a draft is never wiped, and
     * a field without a hint is refused too. No static label node the app ties to the field
     * ([labels]: one before Android 16, any number from it) may name a secret; a "label" that is itself
     * a field holds typed content, so it is not read and refuses.
     */
    fun refusalAtTap(
        node: UiNode?,
        windowAllowed: Boolean,
        packageDenied: Boolean,
        showingHint: Boolean,
        labels: List<UiNode>,
    ): Refusal? = refusal(node, windowAllowed, packageDenied) ?: when {
        !showingHint -> Refusal.HAS_TEXT
        labels.any(::labelIsSensitive) -> Refusal.SENSITIVE_LABEL
        else -> null
    }

    /** Only a label node that is not a field is read: its text is static, not typed. */
    private fun labelIsSensitive(label: UiNode): Boolean =
        label.isEditable || label.isPassword || isSensitive(label.text) || isSensitive(label.contentDescription)

    /**
     * The window may be typed into: the fail-closed window policy allows it (another app's ordinary
     * window, phone unlocked), and it is still the app the step was planned in, [stepPackage].
     */
    fun windowAllowed(facts: WindowFacts, stepPackage: String): Boolean =
        WindowPolicy.classify(facts) == null && facts.packageName == stepPackage

    /**
     * Words that may be offered and typed: 1 to [MAX_WORDS_CODE_POINTS] code points, with no line
     * break, tab or other control character (some apps send or search on a line break), no line or
     * paragraph separator, and no invisible formatting character (Unicode category Cf: zero-width
     * space, soft hyphen, bidi controls, byte order mark, tag characters), so the card shows exactly
     * what is typed. The one exception: a zero-width non-joiner or joiner between two Indic letters
     * (U+0900 to U+0DFF), where Indic spellings need it and it only shapes the letters the card shows.
     */
    fun wordsAllowed(words: String): Boolean {
        val points = words.codePoints().toArray()
        return points.size in 1..MAX_WORDS_CODE_POINTS && points.indices.all { allowedAt(points, it) }
    }

    private fun allowedAt(points: IntArray, index: Int): Boolean {
        val point = points[index]
        if (Character.isISOControl(point) || point == LINE_SEPARATOR || point == PARAGRAPH_SEPARATOR) return false
        if (Character.getType(point) != Character.FORMAT.toInt()) return true
        return (point == ZWNJ || point == ZWJ) && isIndic(points.getOrNull(index - 1)) && isIndic(points.getOrNull(index + 1))
    }

    private fun isIndic(point: Int?): Boolean = point != null && point in INDIC_FIRST..INDIC_LAST

    /** The contract's limit for `text_to_type`; longer words are never offered or typed. */
    const val MAX_WORDS_CODE_POINTS = 100
    private const val LINE_SEPARATOR = 0x2028
    private const val PARAGRAPH_SEPARATOR = 0x2029
    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D

    /** Devanagari to Sinhala: the Indic letters a joiner may sit between. */
    private const val INDIC_FIRST = 0x0900
    private const val INDIC_LAST = 0x0DFF

    /**
     * The visible field (editable or password) whose bounds overlap [stepBounds] most, or null when
     * none covers at least half of the smaller of the two rectangles. A password field wins a tie,
     * so the check refuses rather than picking its neighbour. Fields are not descended into.
     */
    fun fieldAt(root: UiNode, stepBounds: Bounds): UiNode? {
        var best: UiNode? = null
        var bestArea = 0L
        var visited = 0
        val stack = ArrayDeque<UiNode>()
        stack.addLast(root)
        while (stack.isNotEmpty() && visited < MAX_VISITED) {
            val node = stack.removeLast()
            visited++
            if (!node.isVisibleToUser) continue
            if (node.isEditable || node.isPassword) {
                val area = overlap(node.rect, stepBounds)
                val wins = area > bestArea || (area == bestArea && area > 0 && node.isPassword && best?.isPassword == false)
                if (wins && coversHalf(node.rect, stepBounds, area)) {
                    best = node
                    bestArea = area
                }
                continue
            }
            val children = node.children()
            for (i in children.indices.reversed()) stack.addLast(children[i])
        }
        return best
    }

    /**
     * Whether [label] names a secret: a Global Constraints keyword (plus the fix round 1 OTP and card
     * words and the fix round 2 expiry words), in any case, or a Hindi or Kannada term. OTP, CVV, CVC,
     * PIN and UPI also count when spelled out with dots, spaces or hyphens between their letters
     * ("O.T.P number", "C V V", "ओ टी पी"). The label is never joined up: only the letters of those
     * words may have separators between them, so "stop in" and "hot pot" stay ordinary words.
     */
    fun isSensitive(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val text = normalise(label)
        return LATIN.containsMatchIn(text) || LATIN_SPELLED.containsMatchIn(text) ||
            INDIC.any { it in text } || INDIC_SPELLED.containsMatchIn(text)
    }

    /** Invisible formatting characters (Cf) go first, so "O\u200BTP" is read as "otp"; then NFKC and case. */
    private fun normalise(text: String): String =
        Normalizer.normalize(text.replace(FORMAT, ""), Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    // Long keywords match anywhere ("newpassword", "accounts", "cardholder", "verification",
    // "expiry (mm/yy)"). Short ones match at the end of a word, with an optional plural: "mpin",
    // "pins" and "pincode" count, "shopping" and "company" do not. Only ASCII letters join a word,
    // so "PINಸಂಖ್ಯೆ" still matches. Fix round 1 added verif, security, card (anywhere), expiry,
    // expiration and mm/yy, and code (so "Enter code" and "Security code" OTP boxes are refused;
    // a promo or PIN code field only means "please type it yourself"). Fix round 2 allows spaces
    // around the slash of "mm / yy" and adds "valid thru" and "valid through". Fix round 3 adds the
    // backend verifier's bank (and banking), secret, passphrase, passport, date of birth and
    // customer id; "dob" is in LATIN_SPELLED, as a whole word.
    private val LATIN = Regex(
        "password|passcode|one-time|account|amount|aadhaar|aadhar|verif|security|card|expiry|expiration|" +
            "mm\\s*/\\s*yy|valid\\s*thr(?:u|ough)|" +
            "bank|secret|passphrase|passport|date\\s*of\\s*birth|customer[\\s_-]*id|" +
            "(?:otp|pin|cvv|cvc|upi|vpa|ifsc|pan|ssn|code)s?(?![a-z])",
    )

    /**
     * OTP, CVV, CVC, PIN, UPI and DOB as whole words, also spelled out: [SEP] may sit between the
     * letters, and an optional plural "s" may follow. No Latin letter may come just before or just
     * after, so the next word ("O.T.P number") never hides it, and letters of ordinary words ("stop
     * in", "adobe") never form one.
     */
    private val LATIN_SPELLED = Regex(
        "(?<![a-z])(?:o${SEP}t${SEP}p|c${SEP}v${SEP}v|c${SEP}v${SEP}c|p${SEP}i${SEP}n|u${SEP}p${SEP}i|d${SEP}o${SEP}b)" +
            "(?:${SEP}s)?(?![a-z])",
    )

    /** The same for the Devanagari and Kannada spellings of OTP, CVV and UPI, letter by letter, anywhere in the label. */
    private val INDIC_SPELLED by lazy {
        Regex(
            listOf(
                listOf("ओ", "टी", "पी"), listOf("ಒ", "ಟಿ", "ಪಿ"), listOf("ಓ", "ಟಿ", "ಪಿ"),
                listOf("सी", "वी", "वी"), listOf("ಸಿ", "ವಿ", "ವಿ"),
                listOf("यू", "पी", "आई"), listOf("ಯು", "ಪಿ", "ಐ"),
            ).joinToString("|") { letters -> letters.joinToString(SEP) { Regex.escape(normalise(it)) } },
        )
    }

    /**
     * Devanagari and Kannada secret terms, matched anywhere in the label: those of the backend's goal
     * filter (guards.py); from fix round 2 card (कार्ड, ಕಾರ್ಡ್), account (खाता, ಖಾತೆ), amount
     * (राशि, ರಕಂ, ಮೊತ್ತ), Aadhaar (आधार, ಆಧಾರ್), UPI (यूपीआई, ಯುಪಿಐ), expiry (समाप्ति, ಮುಕ್ತಾಯ) and
     * verification (सत्यापन, and ಪರಿಶೀಲನ, the stem of ಪರಿಶೀಲನೆ and ಪರಿಶೀಲನಾ); and from fix round 3 the
     * inflected stems ರಕಮ (ರಕಮನ್ನು) and खाते, खातों. A final virama or halant is dropped from every
     * term, because inflection replaces it with a vowel sign ("ಕಾರ್ಡ್" → "ಕಾರ್ಡಿನ"): "ಕಾರ್ಡ" matches
     * both. Some terms also have harmless senses (आधार and ಆಧಾರ also mean "basis", राशि is a zodiac
     * sign, खाता/खाते also mean "eats"): such a field is refused, and the person types.
     */
    private val INDIC by lazy {
        listOf(
            "पासवर्ड", "ಪಾಸ್ವರ್ಡ್", "ओटीपी", "ಒಟಿಪಿ", "ಓಟಿಪಿ", "सीवीवी", "ಸಿವಿವಿ", "पासकोड", "ಪಾಸ್ಕೋಡ್",
            "पिन", "ಪಿನ್", "कोड", "ಕೋಡ್",
            "कार्ड", "ಕಾರ್ಡ್", "खाता", "खाते", "खातों", "ಖಾತೆ", "राशि", "ರಕಂ", "ರಕಮ", "ಮೊತ್ತ", "आधार", "ಆಧಾರ್",
            "यूपीआई", "ಯುಪಿಐ", "समाप्ति", "ಮುಕ್ತಾಯ", "सत्यापन", "ಪರಿಶೀಲನ",
        ).map { normalise(it).trimEnd(KANNADA_VIRAMA, DEVANAGARI_HALANT) }
    }

    private const val KANNADA_VIRAMA = '\u0CCD'
    private const val DEVANAGARI_HALANT = '\u094D'

    /** What may separate spelled-out letters: spaces, dashes, a dot, a middle dot, the Devanagari abbreviation sign. */
    private const val SEP = "[\\s\\p{Z}\\p{Pd}.\u00B7\u0970]*"

    /** Every invisible formatting character (Unicode category Cf), joiners included. */
    private val FORMAT = Regex("\\p{Cf}")

    private fun overlap(rect: RawRect, bounds: Bounds): Long {
        val width = minOf(rect.right, bounds.right) - maxOf(rect.left, bounds.left)
        val height = minOf(rect.bottom, bounds.bottom) - maxOf(rect.top, bounds.top)
        return if (width > 0 && height > 0) width.toLong() * height else 0L
    }

    private fun coversHalf(rect: RawRect, bounds: Bounds, area: Long): Boolean {
        val fieldArea = (rect.right - rect.left).toLong() * (rect.bottom - rect.top)
        val stepArea = (bounds.right - bounds.left).toLong() * (bounds.bottom - bounds.top)
        return area > 0 && area * 2 >= minOf(fieldArea, stepArea)
    }
}
