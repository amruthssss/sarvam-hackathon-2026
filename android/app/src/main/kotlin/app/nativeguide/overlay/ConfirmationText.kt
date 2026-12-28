package app.nativeguide.overlay

import app.nativeguide.core.contract.Language

/**
 * The goal confirmation and its outcome messages, in the session language (P3-L), and the captions
 * shown while a protected window covers the step (P0-1a) or NativeGuide's own screen holds a request.
 */
data class ConfirmationLabels(
    val heard: String,
    val confirm: String,
    val reject: String,
    val tryAgain: String,
    val sayOnlyTheTask: String,
    val connectionProblem: String,
    val closePanel: String,
    val unlockPhone: String,
    /** Shown only while a step request is held because NativeGuide's own screen is in front. */
    val openTheApp: String,
)

/** Not Android resources: these follow the session language, not the device locale. */
object ConfirmationText {
    // Drafts: the Hindi and Kannada strings need a native speaker's check (U9). So does every
    // non-English `openTheApp`: machine drafts added on 28 Dec 2026 (final review F4).
    private val english = ConfirmationLabels(
        heard = "I heard:",
        confirm = "Yes, that's right",
        reject = "No, try again",
        tryAgain = "Tap the bubble and say it again.",
        sayOnlyTheTask = "Please say only what you want to do. Never say a code or password.",
        connectionProblem = "Connection problem. Tap the bubble to try again.",
        closePanel = "Close the notification panel to continue.",
        unlockPhone = "Unlock the phone to continue.",
        openTheApp = "Open the app you need help with.",
    )

    private val hindi = ConfirmationLabels(
        heard = "मैंने सुना:",
        confirm = "हाँ, सही है",
        reject = "नहीं, फिर से बोलें",
        tryAgain = "बबल पर टैप करें और फिर से बोलें।",
        sayOnlyTheTask = "सिर्फ़ बताइए कि आप क्या करना चाहते हैं। कोई कोड या पासवर्ड कभी न बोलें।",
        connectionProblem = "कनेक्शन में समस्या है। फिर से कोशिश करने के लिए बबल पर टैप करें।",
        closePanel = "आगे बढ़ने के लिए सूचना पैनल बंद करें।",
        unlockPhone = "आगे बढ़ने के लिए फ़ोन अनलॉक करें।",
        openTheApp = "जिस ऐप में मदद चाहिए, उसे खोलें।",
    )

    private val kannada = ConfirmationLabels(
        heard = "ನಾನು ಕೇಳಿದ್ದು:",
        confirm = "ಹೌದು, ಸರಿ",
        reject = "ಇಲ್ಲ, ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ",
        tryAgain = "ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ ಮತ್ತೆ ಹೇಳಿ.",
        sayOnlyTheTask = "ನೀವು ಏನು ಮಾಡಬೇಕೆಂದಿದ್ದೀರಿ ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ. ಯಾವುದೇ ಕೋಡ್ ಅಥವಾ ಪಾಸ್‌ವರ್ಡ್ ಹೇಳಬೇಡಿ.",
        connectionProblem = "ಸಂಪರ್ಕ ಸಮಸ್ಯೆ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
        closePanel = "ಮುಂದುವರಿಯಲು ಅಧಿಸೂಚನೆ ಫಲಕವನ್ನು ಮುಚ್ಚಿ.",
        unlockPhone = "ಮುಂದುವರಿಯಲು ಫೋನ್ ಅನ್‌ಲಾಕ್ ಮಾಡಿ.",
        openTheApp = "ನಿಮಗೆ ಸಹಾಯ ಬೇಕಾದ ಆ್ಯಪ್ ತೆರೆಯಿರಿ.",
    )

    // Machine drafts, not yet read by a native speaker: the eight sets below must be checked by one
    // before any of these languages is claimed (U9). Language.tested is unrelated; it records live runs.
    private val bengali = ConfirmationLabels(
        heard = "আমি শুনেছি:",
        confirm = "হ্যাঁ, ঠিক আছে",
        reject = "না, আবার বলুন",
        tryAgain = "বাবলে ট্যাপ করে আবার বলুন।",
        sayOnlyTheTask = "শুধু বলুন আপনি কী করতে চান। কখনও কোনো কোড বা পাসওয়ার্ড বলবেন না।",
        connectionProblem = "সংযোগে সমস্যা হয়েছে। আবার চেষ্টা করতে বাবলে ট্যাপ করুন।",
        closePanel = "চালিয়ে যেতে বিজ্ঞপ্তি প্যানেল বন্ধ করুন।",
        unlockPhone = "চালিয়ে যেতে ফোন আনলক করুন।",
        openTheApp = "যে অ্যাপে সাহায্য দরকার সেটি খুলুন।",
    )

    private val gujarati = ConfirmationLabels(
        heard = "મેં સાંભળ્યું:",
        confirm = "હા, બરાબર છે",
        reject = "ના, ફરીથી બોલો",
        tryAgain = "બબલ પર ટૅપ કરો અને ફરીથી બોલો.",
        sayOnlyTheTask = "ફક્ત એટલું કહો કે તમે શું કરવા માંગો છો. ક્યારેય કોઈ કોડ કે પાસવર્ડ ન બોલો.",
        connectionProblem = "કનેક્શનમાં સમસ્યા છે. ફરી પ્રયાસ કરવા માટે બબલ પર ટૅપ કરો.",
        closePanel = "આગળ વધવા માટે સૂચના પેનલ બંધ કરો.",
        unlockPhone = "આગળ વધવા માટે ફોન અનલૉક કરો.",
        openTheApp = "જે ઍપમાં મદદ જોઈએ છે તે ખોલો.",
    )

    private val malayalam = ConfirmationLabels(
        heard = "ഞാൻ കേട്ടത്:",
        confirm = "അതെ, ശരിയാണ്",
        reject = "അല്ല, വീണ്ടും പറയൂ",
        tryAgain = "ബബിളിൽ ടാപ്പ് ചെയ്ത് വീണ്ടും പറയൂ.",
        sayOnlyTheTask = "നിങ്ങൾക്ക് എന്താണ് ചെയ്യേണ്ടത് എന്ന് മാത്രം പറയൂ. ഒരിക്കലും കോഡോ പാസ്‌വേഡോ പറയരുത്.",
        connectionProblem = "കണക്ഷൻ പ്രശ്നം. വീണ്ടും ശ്രമിക്കാൻ ബബിളിൽ ടാപ്പ് ചെയ്യൂ.",
        closePanel = "തുടരാൻ അറിയിപ്പ് പാനൽ അടയ്ക്കൂ.",
        unlockPhone = "തുടരാൻ ഫോൺ അൺലോക്ക് ചെയ്യൂ.",
        openTheApp = "സഹായം വേണ്ട ആപ്പ് തുറക്കൂ.",
    )

    private val marathi = ConfirmationLabels(
        heard = "मी ऐकले:",
        confirm = "हो, बरोबर आहे",
        reject = "नाही, पुन्हा बोला",
        tryAgain = "बबलवर टॅप करा आणि पुन्हा बोला.",
        sayOnlyTheTask = "तुम्हाला काय करायचे आहे ते फक्त सांगा. कधीही कोणताही कोड किंवा पासवर्ड सांगू नका.",
        connectionProblem = "कनेक्शनमध्ये समस्या आहे. पुन्हा प्रयत्न करण्यासाठी बबलवर टॅप करा.",
        closePanel = "पुढे जाण्यासाठी सूचना पॅनल बंद करा.",
        unlockPhone = "पुढे जाण्यासाठी फोन अनलॉक करा.",
        openTheApp = "ज्या ॲपमध्ये मदत हवी आहे ते उघडा.",
    )

    private val odia = ConfirmationLabels(
        heard = "ମୁଁ ଶୁଣିଲି:",
        confirm = "ହଁ, ଠିକ୍ ଅଛି",
        reject = "ନା, ପୁଣି କୁହନ୍ତୁ",
        tryAgain = "ବବଲରେ ଟାପ୍ କରି ପୁଣି କୁହନ୍ତୁ।",
        sayOnlyTheTask = "ଆପଣ କ'ଣ କରିବାକୁ ଚାହାଁନ୍ତି, କେବଳ ତାହା କୁହନ୍ତୁ। କେବେ ବି କୌଣସି କୋଡ୍ କିମ୍ବା ପାସୱାର୍ଡ କୁହନ୍ତୁ ନାହିଁ।",
        connectionProblem = "ସଂଯୋଗରେ ସମସ୍ୟା ଅଛି। ପୁଣି ଚେଷ୍ଟା କରିବାକୁ ବବଲରେ ଟାପ୍ କରନ୍ତୁ।",
        closePanel = "ଆଗକୁ ବଢ଼ିବା ପାଇଁ ବିଜ୍ଞପ୍ତି ପ୍ୟାନେଲ୍ ବନ୍ଦ କରନ୍ତୁ।",
        unlockPhone = "ଆଗକୁ ବଢ଼ିବା ପାଇଁ ଫୋନ୍ ଅନଲକ୍ କରନ୍ତୁ।",
        openTheApp = "ଯେଉଁ ଆପରେ ସାହାଯ୍ୟ ଦରକାର ତାହା ଖୋଲନ୍ତୁ।",
    )

    private val punjabi = ConfirmationLabels(
        heard = "ਮੈਂ ਸੁਣਿਆ:",
        confirm = "ਹਾਂ, ਸਹੀ ਹੈ",
        reject = "ਨਹੀਂ, ਦੁਬਾਰਾ ਬੋਲੋ",
        tryAgain = "ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ ਅਤੇ ਦੁਬਾਰਾ ਬੋਲੋ।",
        sayOnlyTheTask = "ਸਿਰਫ਼ ਦੱਸੋ ਕਿ ਤੁਸੀਂ ਕੀ ਕਰਨਾ ਚਾਹੁੰਦੇ ਹੋ। ਕਦੇ ਵੀ ਕੋਈ ਕੋਡ ਜਾਂ ਪਾਸਵਰਡ ਨਾ ਬੋਲੋ।",
        connectionProblem = "ਕਨੈਕਸ਼ਨ ਵਿੱਚ ਸਮੱਸਿਆ ਹੈ। ਦੁਬਾਰਾ ਕੋਸ਼ਿਸ਼ ਕਰਨ ਲਈ ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ।",
        closePanel = "ਅੱਗੇ ਵਧਣ ਲਈ ਸੂਚਨਾ ਪੈਨਲ ਬੰਦ ਕਰੋ।",
        unlockPhone = "ਅੱਗੇ ਵਧਣ ਲਈ ਫ਼ੋਨ ਅਨਲੌਕ ਕਰੋ।",
        openTheApp = "ਜਿਸ ਐਪ ਵਿੱਚ ਮਦਦ ਚਾਹੀਦੀ ਹੈ ਉਸਨੂੰ ਖੋਲ੍ਹੋ।",
    )

    private val tamil = ConfirmationLabels(
        heard = "நான் கேட்டது:",
        confirm = "ஆமாம், சரிதான்",
        reject = "இல்லை, மீண்டும் சொல்லுங்கள்",
        tryAgain = "பபிளைத் தட்டி மீண்டும் சொல்லுங்கள்.",
        sayOnlyTheTask = "நீங்கள் என்ன செய்ய விரும்புகிறீர்கள் என்பதை மட்டும் சொல்லுங்கள். எந்தக் குறியீட்டையும் கடவுச்சொல்லையும் ஒருபோதும் சொல்லாதீர்கள்.",
        connectionProblem = "இணைப்பில் சிக்கல். மீண்டும் முயற்சிக்க பபிளைத் தட்டுங்கள்.",
        closePanel = "தொடர, அறிவிப்புப் பேனலை மூடுங்கள்.",
        unlockPhone = "தொடர, ஃபோனை அன்லாக் செய்யுங்கள்.",
        openTheApp = "உதவி தேவைப்படும் ஆப்பைத் திறங்கள்.",
    )

    private val telugu = ConfirmationLabels(
        heard = "నేను విన్నది:",
        confirm = "అవును, సరైనదే",
        reject = "కాదు, మళ్ళీ చెప్పండి",
        tryAgain = "బబుల్‌ను ట్యాప్ చేసి మళ్ళీ చెప్పండి.",
        sayOnlyTheTask = "మీరు ఏమి చేయాలనుకుంటున్నారో అది మాత్రమే చెప్పండి. ఎప్పుడూ ఏ కోడ్ లేదా పాస్‌వర్డ్ చెప్పకండి.",
        connectionProblem = "కనెక్షన్ సమస్య. మళ్ళీ ప్రయత్నించడానికి బబుల్‌ను ట్యాప్ చేయండి.",
        closePanel = "కొనసాగడానికి నోటిఫికేషన్ ప్యానెల్‌ను మూసివేయండి.",
        unlockPhone = "కొనసాగడానికి ఫోన్‌ను అన్‌లాక్ చేయండి.",
        openTheApp = "మీకు సహాయం కావలసిన యాప్‌ను తెరవండి.",
    )

    /** Exhaustive with no `else`: a new [Language] does not compile until it has its own labels. */
    fun forLanguage(language: Language): ConfirmationLabels = when (language) {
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
