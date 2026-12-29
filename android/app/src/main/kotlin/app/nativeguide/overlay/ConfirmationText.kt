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
    /**
     * Spec 14.1: the typed variant of [sayOnlyTheTask], for a typed request the server withheld. Every
     * language's text is a machine draft added on 29 Dec 2026, English aside: a native speaker must
     * check it (U9).
     */
    val typeOnlyTheTask: String,
    /**
     * T2: the app has no usable server address at all. It never names the address. Every language's
     * text is a machine draft added on 29 Dec 2026, English aside: a native speaker must check it (U9).
     */
    val noServer: String,
    /**
     * Follow-up 3: the typed variant of [tryAgain], for a typed turn, and the line shown when the
     * listening sheet with "Type" never appeared (not the microphone's fault). Every language's text is
     * a machine draft added on 29 Dec 2026, English aside: a native speaker must check it (U9).
     */
    val typeAgain: String,
    val boxDidNotOpen: String,
    val connectionProblem: String,
    val closePanel: String,
    val unlockPhone: String,
    /** Shown only while a step request is held because NativeGuide's own screen is in front. */
    val openTheApp: String,
    /**
     * A3 follow-up: the step could not be matched to the screen twice in a row. Every language's
     * text is a machine draft added on 29 Dec 2026, English aside: a native speaker must check it (U9).
     */
    val cannotSee: String,
    /**
     * Review minor 4: the replay buttons' screen-reader label. Every language's text is a machine
     * draft added on 29 Dec 2026, English aside: a native speaker must check it (U9).
     */
    val replay: String,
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
        typeOnlyTheTask = "Please type only what you want to do. Never type a code or password.",
        noServer = "This app has no server set up yet.",
        typeAgain = "Tap the bubble and type it again.",
        boxDidNotOpen = "The request box did not open. Tap the bubble to try again.",
        connectionProblem = "Connection problem. Tap the bubble to try again.",
        closePanel = "Close the notification panel to continue.",
        unlockPhone = "Unlock the phone to continue.",
        openTheApp = "Open the app you need help with.",
        cannotSee = "I can't see that on this screen. Tap the bubble to try again.",
        replay = "Play again",
    )

    private val hindi = ConfirmationLabels(
        heard = "मैंने सुना:",
        confirm = "हाँ, सही है",
        reject = "नहीं, फिर से बोलें",
        tryAgain = "बबल पर टैप करें और फिर से बोलें।",
        sayOnlyTheTask = "सिर्फ़ बताइए कि आप क्या करना चाहते हैं। कोई कोड या पासवर्ड कभी न बोलें।",
        typeOnlyTheTask = "सिर्फ़ लिखिए कि आप क्या करना चाहते हैं। कोई कोड या पासवर्ड कभी न लिखें।",
        noServer = "इस ऐप में अभी कोई सर्वर सेट नहीं है।",
        typeAgain = "बबल पर टैप करें और फिर से लिखें।",
        boxDidNotOpen = "अनुरोध बॉक्स नहीं खुला। फिर से कोशिश करने के लिए बबल पर टैप करें।",
        connectionProblem = "कनेक्शन में समस्या है। फिर से कोशिश करने के लिए बबल पर टैप करें।",
        closePanel = "आगे बढ़ने के लिए सूचना पैनल बंद करें।",
        unlockPhone = "आगे बढ़ने के लिए फ़ोन अनलॉक करें।",
        openTheApp = "जिस ऐप में मदद चाहिए, उसे खोलें।",
        cannotSee = "मुझे यह इस स्क्रीन पर नहीं दिख रहा। फिर से कोशिश करने के लिए बबल पर टैप करें।",
        replay = "फिर से सुनें",
    )

    private val kannada = ConfirmationLabels(
        heard = "ನಾನು ಕೇಳಿದ್ದು:",
        confirm = "ಹೌದು, ಸರಿ",
        reject = "ಇಲ್ಲ, ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ",
        tryAgain = "ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ ಮತ್ತೆ ಹೇಳಿ.",
        sayOnlyTheTask = "ನೀವು ಏನು ಮಾಡಬೇಕೆಂದಿದ್ದೀರಿ ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ. ಯಾವುದೇ ಕೋಡ್ ಅಥವಾ ಪಾಸ್‌ವರ್ಡ್ ಹೇಳಬೇಡಿ.",
        typeOnlyTheTask = "ನೀವು ಏನು ಮಾಡಬೇಕೆಂದಿದ್ದೀರಿ ಎಂಬುದನ್ನು ಮಾತ್ರ ಟೈಪ್ ಮಾಡಿ. ಯಾವುದೇ ಕೋಡ್ ಅಥವಾ ಪಾಸ್‌ವರ್ಡ್ ಟೈಪ್ ಮಾಡಬೇಡಿ.",
        noServer = "ಈ ಆ್ಯಪ್‌ನಲ್ಲಿ ಇನ್ನೂ ಯಾವುದೇ ಸರ್ವರ್ ಹೊಂದಿಸಿಲ್ಲ.",
        typeAgain = "ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ ಮತ್ತೆ ಟೈಪ್ ಮಾಡಿ.",
        boxDidNotOpen = "ವಿನಂತಿ ಬಾಕ್ಸ್ ತೆರೆಯಲಿಲ್ಲ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
        connectionProblem = "ಸಂಪರ್ಕ ಸಮಸ್ಯೆ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
        closePanel = "ಮುಂದುವರಿಯಲು ಅಧಿಸೂಚನೆ ಫಲಕವನ್ನು ಮುಚ್ಚಿ.",
        unlockPhone = "ಮುಂದುವರಿಯಲು ಫೋನ್ ಅನ್‌ಲಾಕ್ ಮಾಡಿ.",
        openTheApp = "ನಿಮಗೆ ಸಹಾಯ ಬೇಕಾದ ಆ್ಯಪ್ ತೆರೆಯಿರಿ.",
        cannotSee = "ಇದು ಈ ಸ್ಕ್ರೀನ್‌ನಲ್ಲಿ ನನಗೆ ಕಾಣುತ್ತಿಲ್ಲ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
        replay = "ಮತ್ತೆ ಕೇಳಿ",
    )

    // The eight sets below: machine drafts, native review pending (U9). Every language is offered the
    // same way as English (L-AN).
    private val bengali = ConfirmationLabels(
        heard = "আমি শুনেছি:",
        confirm = "হ্যাঁ, ঠিক আছে",
        reject = "না, আবার বলুন",
        tryAgain = "বাবলে ট্যাপ করে আবার বলুন।",
        sayOnlyTheTask = "শুধু বলুন আপনি কী করতে চান। কখনও কোনো কোড বা পাসওয়ার্ড বলবেন না।",
        typeOnlyTheTask = "শুধু লিখুন আপনি কী করতে চান। কখনও কোনো কোড বা পাসওয়ার্ড লিখবেন না।",
        noServer = "এই অ্যাপে এখনও কোনো সার্ভার সেট আপ করা হয়নি।",
        typeAgain = "বাবলে ট্যাপ করে আবার লিখুন।",
        boxDidNotOpen = "অনুরোধের বাক্স খোলেনি। আবার চেষ্টা করতে বাবলে ট্যাপ করুন।",
        connectionProblem = "সংযোগে সমস্যা হয়েছে। আবার চেষ্টা করতে বাবলে ট্যাপ করুন।",
        closePanel = "চালিয়ে যেতে বিজ্ঞপ্তি প্যানেল বন্ধ করুন।",
        unlockPhone = "চালিয়ে যেতে ফোন আনলক করুন।",
        openTheApp = "যে অ্যাপে সাহায্য দরকার সেটি খুলুন।",
        cannotSee = "এই স্ক্রিনে আমি এটা দেখতে পাচ্ছি না। আবার চেষ্টা করতে বাবলে ট্যাপ করুন।",
        replay = "আবার শুনুন",
    )

    private val gujarati = ConfirmationLabels(
        heard = "મેં સાંભળ્યું:",
        confirm = "હા, બરાબર છે",
        reject = "ના, ફરીથી બોલો",
        tryAgain = "બબલ પર ટૅપ કરો અને ફરીથી બોલો.",
        sayOnlyTheTask = "ફક્ત એટલું કહો કે તમે શું કરવા માંગો છો. ક્યારેય કોઈ કોડ કે પાસવર્ડ ન બોલો.",
        typeOnlyTheTask = "ફક્ત એટલું લખો કે તમે શું કરવા માંગો છો. ક્યારેય કોઈ કોડ કે પાસવર્ડ ન લખો.",
        noServer = "આ ઍપમાં હજી કોઈ સર્વર સેટ કરેલું નથી.",
        typeAgain = "બબલ પર ટૅપ કરો અને ફરીથી લખો.",
        boxDidNotOpen = "વિનંતી બૉક્સ ખૂલ્યું નહીં. ફરી પ્રયાસ કરવા માટે બબલ પર ટૅપ કરો.",
        connectionProblem = "કનેક્શનમાં સમસ્યા છે. ફરી પ્રયાસ કરવા માટે બબલ પર ટૅપ કરો.",
        closePanel = "આગળ વધવા માટે સૂચના પેનલ બંધ કરો.",
        unlockPhone = "આગળ વધવા માટે ફોન અનલૉક કરો.",
        openTheApp = "જે ઍપમાં મદદ જોઈએ છે તે ખોલો.",
        cannotSee = "મને આ સ્ક્રીન પર તે દેખાતું નથી. ફરી પ્રયાસ કરવા માટે બબલ પર ટૅપ કરો.",
        replay = "ફરી સાંભળો",
    )

    private val malayalam = ConfirmationLabels(
        heard = "ഞാൻ കേട്ടത്:",
        confirm = "അതെ, ശരിയാണ്",
        reject = "അല്ല, വീണ്ടും പറയൂ",
        tryAgain = "ബബിളിൽ ടാപ്പ് ചെയ്ത് വീണ്ടും പറയൂ.",
        sayOnlyTheTask = "നിങ്ങൾക്ക് എന്താണ് ചെയ്യേണ്ടത് എന്ന് മാത്രം പറയൂ. ഒരിക്കലും കോഡോ പാസ്‌വേഡോ പറയരുത്.",
        typeOnlyTheTask = "നിങ്ങൾക്ക് എന്താണ് ചെയ്യേണ്ടത് എന്ന് മാത്രം ടൈപ്പ് ചെയ്യൂ. ഒരിക്കലും കോഡോ പാസ്‌വേഡോ ടൈപ്പ് ചെയ്യരുത്.",
        noServer = "ഈ ആപ്പിൽ ഇതുവരെ സെർവർ സജ്ജമാക്കിയിട്ടില്ല.",
        typeAgain = "ബബിളിൽ ടാപ്പ് ചെയ്ത് വീണ്ടും ടൈപ്പ് ചെയ്യൂ.",
        boxDidNotOpen = "അഭ്യർത്ഥന ബോക്സ് തുറന്നില്ല. വീണ്ടും ശ്രമിക്കാൻ ബബിളിൽ ടാപ്പ് ചെയ്യൂ.",
        connectionProblem = "കണക്ഷൻ പ്രശ്നം. വീണ്ടും ശ്രമിക്കാൻ ബബിളിൽ ടാപ്പ് ചെയ്യൂ.",
        closePanel = "തുടരാൻ അറിയിപ്പ് പാനൽ അടയ്ക്കൂ.",
        unlockPhone = "തുടരാൻ ഫോൺ അൺലോക്ക് ചെയ്യൂ.",
        openTheApp = "സഹായം വേണ്ട ആപ്പ് തുറക്കൂ.",
        cannotSee = "ഈ സ്ക്രീനിൽ എനിക്ക് അത് കാണാൻ കഴിയുന്നില്ല. വീണ്ടും ശ്രമിക്കാൻ ബബിളിൽ ടാപ്പ് ചെയ്യൂ.",
        replay = "വീണ്ടും കേൾക്കുക",
    )

    private val marathi = ConfirmationLabels(
        heard = "मी ऐकले:",
        confirm = "हो, बरोबर आहे",
        reject = "नाही, पुन्हा बोला",
        tryAgain = "बबलवर टॅप करा आणि पुन्हा बोला.",
        sayOnlyTheTask = "तुम्हाला काय करायचे आहे ते फक्त सांगा. कधीही कोणताही कोड किंवा पासवर्ड सांगू नका.",
        typeOnlyTheTask = "तुम्हाला काय करायचे आहे ते फक्त लिहा. कधीही कोणताही कोड किंवा पासवर्ड लिहू नका.",
        noServer = "या ॲपमध्ये अजून कोणताही सर्व्हर सेट केलेला नाही.",
        typeAgain = "बबलवर टॅप करा आणि पुन्हा लिहा.",
        boxDidNotOpen = "विनंती बॉक्स उघडला नाही. पुन्हा प्रयत्न करण्यासाठी बबलवर टॅप करा.",
        connectionProblem = "कनेक्शनमध्ये समस्या आहे. पुन्हा प्रयत्न करण्यासाठी बबलवर टॅप करा.",
        closePanel = "पुढे जाण्यासाठी सूचना पॅनल बंद करा.",
        unlockPhone = "पुढे जाण्यासाठी फोन अनलॉक करा.",
        openTheApp = "ज्या ॲपमध्ये मदत हवी आहे ते उघडा.",
        cannotSee = "मला हे या स्क्रीनवर दिसत नाही. पुन्हा प्रयत्न करण्यासाठी बबलवर टॅप करा.",
        replay = "पुन्हा ऐका",
    )

    private val odia = ConfirmationLabels(
        heard = "ମୁଁ ଶୁଣିଲି:",
        confirm = "ହଁ, ଠିକ୍ ଅଛି",
        reject = "ନା, ପୁଣି କୁହନ୍ତୁ",
        tryAgain = "ବବଲରେ ଟାପ୍ କରି ପୁଣି କୁହନ୍ତୁ।",
        sayOnlyTheTask = "ଆପଣ କ'ଣ କରିବାକୁ ଚାହାଁନ୍ତି, କେବଳ ତାହା କୁହନ୍ତୁ। କେବେ ବି କୌଣସି କୋଡ୍ କିମ୍ବା ପାସୱାର୍ଡ କୁହନ୍ତୁ ନାହିଁ।",
        typeOnlyTheTask = "ଆପଣ କ'ଣ କରିବାକୁ ଚାହାଁନ୍ତି, କେବଳ ତାହା ଲେଖନ୍ତୁ। କେବେ ବି କୌଣସି କୋଡ୍ କିମ୍ବା ପାସୱାର୍ଡ ଲେଖନ୍ତୁ ନାହିଁ।",
        noServer = "ଏହି ଆପ୍‌ରେ ଏପର୍ଯ୍ୟନ୍ତ କୌଣସି ସର୍ଭର ସେଟ୍ ହୋଇନାହିଁ।",
        typeAgain = "ବବଲରେ ଟାପ୍ କରି ପୁଣି ଲେଖନ୍ତୁ।",
        boxDidNotOpen = "ଅନୁରୋଧ ବାକ୍ସ ଖୋଲିଲା ନାହିଁ। ପୁଣି ଚେଷ୍ଟା କରିବାକୁ ବବଲରେ ଟାପ୍ କରନ୍ତୁ।",
        connectionProblem = "ସଂଯୋଗରେ ସମସ୍ୟା ଅଛି। ପୁଣି ଚେଷ୍ଟା କରିବାକୁ ବବଲରେ ଟାପ୍ କରନ୍ତୁ।",
        closePanel = "ଆଗକୁ ବଢ଼ିବା ପାଇଁ ବିଜ୍ଞପ୍ତି ପ୍ୟାନେଲ୍ ବନ୍ଦ କରନ୍ତୁ।",
        unlockPhone = "ଆଗକୁ ବଢ଼ିବା ପାଇଁ ଫୋନ୍ ଅନଲକ୍ କରନ୍ତୁ।",
        openTheApp = "ଯେଉଁ ଆପରେ ସାହାଯ୍ୟ ଦରକାର ତାହା ଖୋଲନ୍ତୁ।",
        cannotSee = "ମୁଁ ଏହି ସ୍କ୍ରିନରେ ତାହା ଦେଖିପାରୁନାହିଁ। ପୁଣି ଚେଷ୍ଟା କରିବାକୁ ବବଲରେ ଟାପ୍ କରନ୍ତୁ।",
        replay = "ପୁଣି ଶୁଣନ୍ତୁ",
    )

    private val punjabi = ConfirmationLabels(
        heard = "ਮੈਂ ਸੁਣਿਆ:",
        confirm = "ਹਾਂ, ਸਹੀ ਹੈ",
        reject = "ਨਹੀਂ, ਦੁਬਾਰਾ ਬੋਲੋ",
        tryAgain = "ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ ਅਤੇ ਦੁਬਾਰਾ ਬੋਲੋ।",
        sayOnlyTheTask = "ਸਿਰਫ਼ ਦੱਸੋ ਕਿ ਤੁਸੀਂ ਕੀ ਕਰਨਾ ਚਾਹੁੰਦੇ ਹੋ। ਕਦੇ ਵੀ ਕੋਈ ਕੋਡ ਜਾਂ ਪਾਸਵਰਡ ਨਾ ਬੋਲੋ।",
        typeOnlyTheTask = "ਸਿਰਫ਼ ਲਿਖੋ ਕਿ ਤੁਸੀਂ ਕੀ ਕਰਨਾ ਚਾਹੁੰਦੇ ਹੋ। ਕਦੇ ਵੀ ਕੋਈ ਕੋਡ ਜਾਂ ਪਾਸਵਰਡ ਨਾ ਲਿਖੋ।",
        noServer = "ਇਸ ਐਪ ਵਿੱਚ ਹਾਲੇ ਕੋਈ ਸਰਵਰ ਸੈੱਟ ਨਹੀਂ ਕੀਤਾ ਗਿਆ।",
        typeAgain = "ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ ਅਤੇ ਦੁਬਾਰਾ ਲਿਖੋ।",
        boxDidNotOpen = "ਬੇਨਤੀ ਬਾਕਸ ਨਹੀਂ ਖੁੱਲ੍ਹਿਆ। ਦੁਬਾਰਾ ਕੋਸ਼ਿਸ਼ ਕਰਨ ਲਈ ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ।",
        connectionProblem = "ਕਨੈਕਸ਼ਨ ਵਿੱਚ ਸਮੱਸਿਆ ਹੈ। ਦੁਬਾਰਾ ਕੋਸ਼ਿਸ਼ ਕਰਨ ਲਈ ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ।",
        closePanel = "ਅੱਗੇ ਵਧਣ ਲਈ ਸੂਚਨਾ ਪੈਨਲ ਬੰਦ ਕਰੋ।",
        unlockPhone = "ਅੱਗੇ ਵਧਣ ਲਈ ਫ਼ੋਨ ਅਨਲੌਕ ਕਰੋ।",
        openTheApp = "ਜਿਸ ਐਪ ਵਿੱਚ ਮਦਦ ਚਾਹੀਦੀ ਹੈ ਉਸਨੂੰ ਖੋਲ੍ਹੋ।",
        cannotSee = "ਮੈਨੂੰ ਇਸ ਸਕ੍ਰੀਨ 'ਤੇ ਇਹ ਨਹੀਂ ਦਿਸ ਰਿਹਾ। ਦੁਬਾਰਾ ਕੋਸ਼ਿਸ਼ ਕਰਨ ਲਈ ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ।",
        replay = "ਦੁਬਾਰਾ ਸੁਣੋ",
    )

    private val tamil = ConfirmationLabels(
        heard = "நான் கேட்டது:",
        confirm = "ஆமாம், சரிதான்",
        reject = "இல்லை, மீண்டும் சொல்லுங்கள்",
        tryAgain = "பபிளைத் தட்டி மீண்டும் சொல்லுங்கள்.",
        sayOnlyTheTask = "நீங்கள் என்ன செய்ய விரும்புகிறீர்கள் என்பதை மட்டும் சொல்லுங்கள். எந்தக் குறியீட்டையும் கடவுச்சொல்லையும் ஒருபோதும் சொல்லாதீர்கள்.",
        typeOnlyTheTask = "நீங்கள் என்ன செய்ய விரும்புகிறீர்கள் என்பதை மட்டும் தட்டச்சு செய்யுங்கள். எந்தக் குறியீட்டையும் கடவுச்சொல்லையும் ஒருபோதும் தட்டச்சு செய்யாதீர்கள்.",
        noServer = "இந்த ஆப்பில் இன்னும் சர்வர் அமைக்கப்படவில்லை.",
        typeAgain = "பபிளைத் தட்டி மீண்டும் தட்டச்சு செய்யுங்கள்.",
        boxDidNotOpen = "கோரிக்கைப் பெட்டி திறக்கவில்லை. மீண்டும் முயற்சிக்க பபிளைத் தட்டுங்கள்.",
        connectionProblem = "இணைப்பில் சிக்கல். மீண்டும் முயற்சிக்க பபிளைத் தட்டுங்கள்.",
        closePanel = "தொடர, அறிவிப்புப் பேனலை மூடுங்கள்.",
        unlockPhone = "தொடர, ஃபோனை அன்லாக் செய்யுங்கள்.",
        openTheApp = "உதவி தேவைப்படும் ஆப்பைத் திறங்கள்.",
        cannotSee = "இந்தத் திரையில் அது எனக்குத் தெரியவில்லை. மீண்டும் முயற்சிக்க பபிளைத் தட்டுங்கள்.",
        replay = "மீண்டும் கேளுங்கள்",
    )

    private val telugu = ConfirmationLabels(
        heard = "నేను విన్నది:",
        confirm = "అవును, సరైనదే",
        reject = "కాదు, మళ్ళీ చెప్పండి",
        tryAgain = "బబుల్‌ను ట్యాప్ చేసి మళ్ళీ చెప్పండి.",
        sayOnlyTheTask = "మీరు ఏమి చేయాలనుకుంటున్నారో అది మాత్రమే చెప్పండి. ఎప్పుడూ ఏ కోడ్ లేదా పాస్‌వర్డ్ చెప్పకండి.",
        typeOnlyTheTask = "మీరు ఏమి చేయాలనుకుంటున్నారో అది మాత్రమే టైప్ చేయండి. ఎప్పుడూ ఏ కోడ్ లేదా పాస్‌వర్డ్ టైప్ చేయకండి.",
        noServer = "ఈ యాప్‌లో ఇంకా సర్వర్ సెటప్ చేయలేదు.",
        typeAgain = "బబుల్‌ను ట్యాప్ చేసి మళ్ళీ టైప్ చేయండి.",
        boxDidNotOpen = "అభ్యర్థన బాక్స్ తెరుచుకోలేదు. మళ్ళీ ప్రయత్నించడానికి బబుల్‌ను ట్యాప్ చేయండి.",
        connectionProblem = "కనెక్షన్ సమస్య. మళ్ళీ ప్రయత్నించడానికి బబుల్‌ను ట్యాప్ చేయండి.",
        closePanel = "కొనసాగడానికి నోటిఫికేషన్ ప్యానెల్‌ను మూసివేయండి.",
        unlockPhone = "కొనసాగడానికి ఫోన్‌ను అన్‌లాక్ చేయండి.",
        openTheApp = "మీకు సహాయం కావలసిన యాప్‌ను తెరవండి.",
        cannotSee = "ఈ స్క్రీన్‌లో అది నాకు కనిపించడం లేదు. మళ్ళీ ప్రయత్నించడానికి బబుల్‌ను ట్యాప్ చేయండి.",
        replay = "మళ్ళీ వినండి",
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
