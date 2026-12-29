package app.nativeguide.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import app.nativeguide.core.contract.Bounds
import app.nativeguide.core.contract.Language
import app.nativeguide.ui.theme.OnPrimary
import app.nativeguide.ui.theme.Red700
import app.nativeguide.ui.theme.Slate600
import app.nativeguide.ui.theme.Slate900
import app.nativeguide.ui.theme.Teal700

private const val TYPE_TEXT_SP = 18f
private const val TYPE_WORDS_SP = 30f
private const val TYPE_BUTTON_SP = 20f
private const val TYPE_TARGET_DP = 60
private const val TYPE_PADDING_DP = 20

/** The typing card's buttons and its refusal line, in the session language (A4). */
data class TypeCardLabels(
    val typeItMyself: String,
    val typeItForMe: String,
    val done: String,
    /** Shown when typing for the person was refused: they type the words themselves. */
    val typeItYourself: String,
)

/** A type step as the typing card shows it. The words are shown and spoken, never logged. */
data class TypeCardContent(
    val instruction: String,
    val words: String,
    val field: Bounds,
    /** The app the step was planned in: "Type it for me" types into no other. */
    val stepPackage: String,
    val labels: TypeCardLabels,
) {
    /** Leaves out the instruction and the words, so no message or log can carry them. */
    override fun toString(): String = "TypeCardContent(field=$field, stepPackage=$stepPackage)"
}

/** The typing card over other apps (A4). All calls are made on the main thread. */
interface TypeCardPort {
    /** The words, large, with "I'll type it" and "Type it for me". Replaces any typing card. */
    fun showTypeOffer(content: TypeCardContent, onTypeMyself: () -> Unit, onTypeForMe: () -> Unit)

    /** The person types the words: [notice] says why when typing for them was refused. Replaces any typing card. */
    fun showTypeDone(content: TypeCardContent, notice: String?, onDone: () -> Unit)

    fun clearTypeCard()

    companion object {
        /** No card: a controller built without one never offers typing help. */
        val NONE: TypeCardPort = object : TypeCardPort {
            override fun showTypeOffer(content: TypeCardContent, onTypeMyself: () -> Unit, onTypeForMe: () -> Unit) = Unit

            override fun showTypeDone(content: TypeCardContent, notice: String?, onDone: () -> Unit) = Unit

            override fun clearTypeCard() = Unit
        }
    }
}

/** Not Android resources: these follow the session language, not the device locale. */
object TypeCardText {
    // Machine drafts (29 Dec 2026) except English: every other language needs a native speaker's
    // check (U9), as ConfirmationText's do. First-person lines avoid gendered verb forms.
    private val english = TypeCardLabels(
        typeItMyself = "I'll type it",
        typeItForMe = "Type it for me",
        done = "Done",
        typeItYourself = "Please type it yourself.",
    )

    private val hindi = TypeCardLabels(
        typeItMyself = "मैं खुद टाइप करूँ",
        typeItForMe = "मेरे लिए टाइप कर दें",
        done = "हो गया",
        typeItYourself = "कृपया इसे खुद टाइप करें।",
    )

    private val kannada = TypeCardLabels(
        typeItMyself = "ನಾನೇ ಟೈಪ್ ಮಾಡುತ್ತೇನೆ",
        typeItForMe = "ನನಗಾಗಿ ಟೈಪ್ ಮಾಡಿ",
        done = "ಆಯಿತು",
        typeItYourself = "ದಯವಿಟ್ಟು ನೀವೇ ಟೈಪ್ ಮಾಡಿ.",
    )

    private val bengali = TypeCardLabels(
        typeItMyself = "আমি নিজেই টাইপ করব",
        typeItForMe = "আমার হয়ে টাইপ করে দিন",
        done = "হয়ে গেছে",
        typeItYourself = "অনুগ্রহ করে নিজেই টাইপ করুন।",
    )

    private val gujarati = TypeCardLabels(
        typeItMyself = "હું જાતે ટાઇપ કરીશ",
        typeItForMe = "મારા માટે ટાઇપ કરો",
        done = "થઈ ગયું",
        typeItYourself = "કૃપા કરીને જાતે ટાઇપ કરો.",
    )

    private val malayalam = TypeCardLabels(
        typeItMyself = "ഞാൻ തന്നെ ടൈപ്പ് ചെയ്യാം",
        typeItForMe = "എനിക്കായി ടൈപ്പ് ചെയ്യൂ",
        done = "കഴിഞ്ഞു",
        typeItYourself = "ദയവായി നിങ്ങൾ തന്നെ ടൈപ്പ് ചെയ്യൂ.",
    )

    private val marathi = TypeCardLabels(
        typeItMyself = "मी स्वतः टाइप करेन",
        typeItForMe = "माझ्यासाठी टाइप करा",
        done = "झाले",
        typeItYourself = "कृपया स्वतः टाइप करा.",
    )

    private val odia = TypeCardLabels(
        typeItMyself = "ମୁଁ ନିଜେ ଟାଇପ୍ କରିବି",
        typeItForMe = "ମୋ ପାଇଁ ଟାଇପ୍ କରନ୍ତୁ",
        done = "ହୋଇଗଲା",
        typeItYourself = "ଦୟାକରି ନିଜେ ଟାଇପ୍ କରନ୍ତୁ।",
    )

    private val punjabi = TypeCardLabels(
        typeItMyself = "ਮੈਂ ਖੁਦ ਟਾਈਪ ਕਰਾਂ",
        typeItForMe = "ਮੇਰੇ ਲਈ ਟਾਈਪ ਕਰ ਦਿਓ",
        done = "ਹੋ ਗਿਆ",
        typeItYourself = "ਕਿਰਪਾ ਕਰਕੇ ਖੁਦ ਟਾਈਪ ਕਰੋ।",
    )

    private val tamil = TypeCardLabels(
        typeItMyself = "நானே டைப் செய்கிறேன்",
        typeItForMe = "எனக்காக டைப் செய்யுங்கள்",
        done = "முடிந்தது",
        typeItYourself = "தயவுசெய்து நீங்களே டைப் செய்யுங்கள்.",
    )

    private val telugu = TypeCardLabels(
        typeItMyself = "నేనే టైప్ చేస్తాను",
        typeItForMe = "నా కోసం టైప్ చేయండి",
        done = "అయిపోయింది",
        typeItYourself = "దయచేసి మీరే టైప్ చేయండి.",
    )

    /** Exhaustive with no `else`: a new [Language] does not compile until it has its own labels. */
    fun forLanguage(language: Language): TypeCardLabels = when (language) {
        Language.KN -> kannada
        Language.HI -> hindi
        Language.EN -> english
        Language.BN -> bengali
        Language.GU -> gujarati
        Language.ML -> malayalam
        Language.MR -> marathi
        Language.OD -> odia
        Language.PA -> punjabi
        Language.TA -> tamil
        Language.TE -> telugu
    }
}

/** Where the typing card goes, as a y in the overlay frame, which starts at screen y [frameTop]. */
internal object TypeCardPlacement {
    /**
     * Just below the field when the field is in the top half of the screen, so the field stays in
     * view and the keyboard, which takes the bottom, stays free; at the top when the field is lower.
     */
    fun y(field: Bounds, frameTop: Int, screenHeight: Int, gapPx: Int): Int {
        val inTopHalf = (field.top + field.bottom) / 2 < screenHeight / 2
        return if (inTopHalf) (field.bottom - frameTop + gapPx).coerceAtLeast(gapPx) else gapPx
    }
}

/** One button of the typing card; [filled] marks the main one. */
internal class TypeCardAction(val label: String, val filled: Boolean, val run: () -> Unit)

/**
 * The typing card (A4): the step's instruction, the words to type in large letters, an optional
 * [notice], and [actions]. Each action runs only from a tap on its own button, at most one of them,
 * once. The words are shown, never logged.
 */
@SuppressLint("ViewConstructor")
internal class TypeCardView(
    context: Context,
    content: TypeCardContent,
    notice: String?,
    actions: List<TypeCardAction>,
) : LinearLayout(context) {
    private val buttons = mutableListOf<Button>()

    init {
        orientation = VERTICAL
        background = context.cardBackground()
        elevation = context.dp(3).toFloat()
        val padding = context.dp(TYPE_PADDING_DP)
        setPadding(padding, padding, padding, padding)
        addView(line(content.instruction, TYPE_TEXT_SP, Slate600.toArgb()))
        addView(line("“${content.words}”", TYPE_WORDS_SP, Slate900.toArgb(), bold = true))
        if (notice != null) addView(line(notice, TYPE_TEXT_SP, Red700.toArgb(), bold = true))
        actions.forEach(::addButton)
    }

    private fun line(value: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, context.dp(4), 0, context.dp(4))
    }

    private fun addButton(action: TypeCardAction) {
        val filled = action.filled
        val button = Button(context).apply {
            text = action.label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TYPE_BUTTON_SP)
            if (filled) typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (filled) OnPrimary.toArgb() else Teal700.toArgb())
            background = GradientDrawable().apply {
                cornerRadius = context.dp(12).toFloat()
                if (filled) setColor(Teal700.toArgb()) else setStroke(context.dp(2), Teal700.toArgb())
            }
            stateListAnimator = null
            val target = context.dp(TYPE_TARGET_DP)
            minHeight = target
            minimumHeight = target
            setOnClickListener {
                // A second tap already queued on any button is ignored.
                if (!it.isEnabled) return@setOnClickListener
                buttons.forEach { other ->
                    other.isEnabled = false
                    other.alpha = 0.5f
                }
                action.run()
            }
        }
        buttons += button
        addView(button, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
    }
}
