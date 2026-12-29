package app.nativeguide.audio

import app.nativeguide.core.contract.Language

/** The listening sheet's words (follow-up 2). */
data class SheetLabels(
    val title: String,
    /** The title when "Type" is offered too (spec 14.1). */
    val titleTyping: String,
    val tapToSpeak: String,
    val listening: String,
    val done: String,
    val cancel: String,
    val type: String,
    val hint: String,
    val send: String,
    /** Feature B: the title of the sheet the bubble opens during a task, until Speak or Type is chosen. */
    val newTaskTitle: String,
    /** Feature B: that sheet's Cancel, which leaves the task running. */
    val keepGoing: String,
)

/**
 * Not Android resources: like the guide's own lines, the sheet follows the session language, not the
 * device locale. English, and every other language its own words (L-AN): machine drafts added on
 * 29 Dec 2026, native review pending (U9). The new-task words (Feature B) too.
 */
object SheetText {
    private val english = SheetLabels(
        title = "Speak your request",
        titleTyping = "Speak or type your request",
        tapToSpeak = "Tap to speak",
        listening = "Listening\u2026",
        done = "Done",
        cancel = "Cancel",
        type = "Type",
        hint = "What do you want to do?",
        send = "Send",
        newTaskTitle = "Start a new task?",
        keepGoing = "Keep going",
    )

    private val drafts = mapOf(
        Language.HI to SheetLabels(
            title = "अपना अनुरोध बोलिए",
            titleTyping = "अपना अनुरोध बोलिए या टाइप कीजिए",
            tapToSpeak = "बोलने के लिए टैप करें",
            listening = "सुन रहे हैं\u2026",
            done = "हो गया",
            cancel = "रद्द करें",
            type = "टाइप करें",
            hint = "आप क्या करना चाहते हैं?",
            send = "भेजें",
            newTaskTitle = "नया काम शुरू करें?",
            keepGoing = "जारी रखें",
        ),
        Language.KN to SheetLabels(
            title = "ನಿಮ್ಮ ವಿನಂತಿಯನ್ನು ಹೇಳಿ",
            titleTyping = "ನಿಮ್ಮ ವಿನಂತಿಯನ್ನು ಹೇಳಿ ಅಥವಾ ಟೈಪ್ ಮಾಡಿ",
            tapToSpeak = "ಮಾತನಾಡಲು ಟ್ಯಾಪ್ ಮಾಡಿ",
            listening = "ಕೇಳುತ್ತಿದ್ದೇನೆ\u2026",
            done = "ಆಯಿತು",
            cancel = "ರದ್ದುಮಾಡಿ",
            type = "ಟೈಪ್ ಮಾಡಿ",
            hint = "ನೀವು ಏನು ಮಾಡಲು ಬಯಸುತ್ತೀರಿ?",
            send = "ಕಳುಹಿಸಿ",
            newTaskTitle = "ಹೊಸ ಕೆಲಸ ಆರಂಭಿಸಬೇಕೇ?",
            keepGoing = "ಮುಂದುವರಿಸಿ",
        ),
        Language.BN to SheetLabels(
            title = "আপনার অনুরোধ বলুন",
            titleTyping = "আপনার অনুরোধ বলুন বা টাইপ করুন",
            tapToSpeak = "বলতে ট্যাপ করুন",
            listening = "শুনছি\u2026",
            done = "হয়ে গেছে",
            cancel = "বাতিল করুন",
            type = "টাইপ করুন",
            hint = "আপনি কী করতে চান?",
            send = "পাঠান",
            newTaskTitle = "নতুন কাজ শুরু করবেন?",
            keepGoing = "চালিয়ে যান",
        ),
        Language.GU to SheetLabels(
            title = "તમારી વિનંતી બોલો",
            titleTyping = "તમારી વિનંતી બોલો અથવા ટાઇપ કરો",
            tapToSpeak = "બોલવા માટે ટૅપ કરો",
            listening = "સાંભળી રહ્યા છીએ\u2026",
            done = "થઈ ગયું",
            cancel = "રદ કરો",
            type = "ટાઇપ કરો",
            hint = "તમે શું કરવા માંગો છો?",
            send = "મોકલો",
            newTaskTitle = "નવું કામ શરૂ કરવું છે?",
            keepGoing = "ચાલુ રાખો",
        ),
        Language.ML to SheetLabels(
            title = "നിങ്ങളുടെ അഭ്യർത്ഥന പറയൂ",
            titleTyping = "നിങ്ങളുടെ അഭ്യർത്ഥന പറയൂ അല്ലെങ്കിൽ ടൈപ്പ് ചെയ്യൂ",
            tapToSpeak = "സംസാരിക്കാൻ ടാപ്പ് ചെയ്യൂ",
            listening = "കേൾക്കുന്നു\u2026",
            done = "കഴിഞ്ഞു",
            cancel = "റദ്ദാക്കൂ",
            type = "ടൈപ്പ് ചെയ്യൂ",
            hint = "നിങ്ങൾക്ക് എന്താണ് ചെയ്യേണ്ടത്?",
            send = "അയയ്ക്കൂ",
            newTaskTitle = "പുതിയ ജോലി ആരംഭിക്കണോ?",
            keepGoing = "തുടരുക",
        ),
        Language.MR to SheetLabels(
            title = "तुमची विनंती बोला",
            titleTyping = "तुमची विनंती बोला किंवा टाइप करा",
            tapToSpeak = "बोलण्यासाठी टॅप करा",
            listening = "ऐकत आहोत\u2026",
            done = "झाले",
            cancel = "रद्द करा",
            type = "टाइप करा",
            hint = "तुम्हाला काय करायचे आहे?",
            send = "पाठवा",
            newTaskTitle = "नवीन काम सुरू करायचे?",
            keepGoing = "सुरू ठेवा",
        ),
        Language.OD to SheetLabels(
            title = "ଆପଣଙ୍କ ଅନୁରୋଧ କୁହନ୍ତୁ",
            titleTyping = "ଆପଣଙ୍କ ଅନୁରୋଧ କୁହନ୍ତୁ କିମ୍ବା ଟାଇପ୍ କରନ୍ତୁ",
            tapToSpeak = "କହିବାକୁ ଟ୍ୟାପ୍ କରନ୍ତୁ",
            listening = "ଶୁଣୁଛି\u2026",
            done = "ହୋଇଗଲା",
            cancel = "ବାତିଲ୍ କରନ୍ତୁ",
            type = "ଟାଇପ୍ କରନ୍ତୁ",
            hint = "ଆପଣ କ'ଣ କରିବାକୁ ଚାହାଁନ୍ତି?",
            send = "ପଠାନ୍ତୁ",
            newTaskTitle = "ନୂଆ କାମ ଆରମ୍ଭ କରିବେ?",
            keepGoing = "ଜାରି ରଖନ୍ତୁ",
        ),
        Language.PA to SheetLabels(
            title = "ਆਪਣੀ ਬੇਨਤੀ ਬੋਲੋ",
            titleTyping = "ਆਪਣੀ ਬੇਨਤੀ ਬੋਲੋ ਜਾਂ ਟਾਈਪ ਕਰੋ",
            tapToSpeak = "ਬੋਲਣ ਲਈ ਟੈਪ ਕਰੋ",
            listening = "ਸੁਣ ਰਹੇ ਹਾਂ\u2026",
            done = "ਹੋ ਗਿਆ",
            cancel = "ਰੱਦ ਕਰੋ",
            type = "ਟਾਈਪ ਕਰੋ",
            hint = "ਤੁਸੀਂ ਕੀ ਕਰਨਾ ਚਾਹੁੰਦੇ ਹੋ?",
            send = "ਭੇਜੋ",
            newTaskTitle = "ਨਵਾਂ ਕੰਮ ਸ਼ੁਰੂ ਕਰਨਾ ਹੈ?",
            keepGoing = "ਜਾਰੀ ਰੱਖੋ",
        ),
        Language.TA to SheetLabels(
            title = "உங்கள் கோரிக்கையைச் சொல்லுங்கள்",
            titleTyping = "உங்கள் கோரிக்கையைச் சொல்லுங்கள் அல்லது தட்டச்சு செய்யுங்கள்",
            tapToSpeak = "பேச தட்டவும்",
            listening = "கேட்கிறேன்\u2026",
            done = "முடிந்தது",
            cancel = "ரத்துசெய்",
            type = "தட்டச்சு செய்",
            hint = "நீங்கள் என்ன செய்ய விரும்புகிறீர்கள்?",
            send = "அனுப்பு",
            newTaskTitle = "புதிய பணியைத் தொடங்கவா?",
            keepGoing = "தொடரவும்",
        ),
        Language.TE to SheetLabels(
            title = "మీ అభ్యర్థనను చెప్పండి",
            titleTyping = "మీ అభ్యర్థనను చెప్పండి లేదా టైప్ చేయండి",
            tapToSpeak = "మాట్లాడటానికి ట్యాప్ చేయండి",
            listening = "వింటున్నాను\u2026",
            done = "అయిపోయింది",
            cancel = "రద్దు చేయండి",
            type = "టైప్ చేయండి",
            hint = "మీరు ఏమి చేయాలనుకుంటున్నారు?",
            send = "పంపండి",
            newTaskTitle = "కొత్త పని ప్రారంభించాలా?",
            keepGoing = "కొనసాగించండి",
        ),
    )

    fun forLanguage(language: Language): SheetLabels = drafts[language] ?: english
}
