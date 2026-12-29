package app.nativeguide.overlay

import app.nativeguide.core.contract.Language

/**
 * Feature B: the caption's Stop button ([stop]) and what it shows after ([stopped]). Feature E: the
 * quiet caption while an app is still opening ([waitingForApp]), never spoken. Feature G: the short
 * notice when the bubble is dragged onto the close target ([hidden]).
 */
data class TaskControlLabels(
    val stop: String,
    val stopped: String,
    val waitingForApp: String,
    val hidden: String,
)

/**
 * Not Android resources: like the guide's other lines these follow the session language, not the
 * device locale. English is the owner's wording; every other language is a machine draft added on
 * 29 Dec 2026, which a native speaker must check (U9). The app's name stays in Latin letters, as in
 * the privacy notice.
 */
object TaskControlText {
    private val english = TaskControlLabels(
        stop = "Stop",
        stopped = "Stopped. Tap the bubble to ask something new.",
        waitingForApp = "Waiting for the app to open\u2026",
        hidden = "NativeGuide is hidden. Open the NativeGuide app to bring it back.",
    )

    private val drafts = mapOf(
        Language.HI to TaskControlLabels(
            stop = "रोकें",
            stopped = "रोक दिया। कुछ नया पूछने के लिए बबल पर टैप करें।",
            waitingForApp = "ऐप खुलने का इंतज़ार कर रहे हैं\u2026",
            hidden = "NativeGuide छिपा दिया गया है। इसे वापस लाने के लिए NativeGuide ऐप खोलें।",
        ),
        Language.KN to TaskControlLabels(
            stop = "ನಿಲ್ಲಿಸಿ",
            stopped = "ನಿಲ್ಲಿಸಲಾಗಿದೆ. ಹೊಸದನ್ನು ಕೇಳಲು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ.",
            waitingForApp = "ಆ್ಯಪ್ ತೆರೆಯುವವರೆಗೆ ಕಾಯುತ್ತಿದ್ದೇನೆ\u2026",
            hidden = "NativeGuide ಮರೆಮಾಡಲಾಗಿದೆ. ಅದನ್ನು ಮರಳಿ ತರಲು NativeGuide ಆ್ಯಪ್ ತೆರೆಯಿರಿ.",
        ),
        Language.BN to TaskControlLabels(
            stop = "থামান",
            stopped = "থামানো হয়েছে। নতুন কিছু জিজ্ঞাসা করতে বাবলে ট্যাপ করুন।",
            waitingForApp = "অ্যাপ খোলার অপেক্ষা করছি\u2026",
            hidden = "NativeGuide লুকানো হয়েছে। এটি ফিরিয়ে আনতে NativeGuide অ্যাপ খুলুন।",
        ),
        Language.GU to TaskControlLabels(
            stop = "રોકો",
            stopped = "રોકી દીધું. કંઈક નવું પૂછવા માટે બબલ પર ટૅપ કરો.",
            waitingForApp = "ઍપ ખૂલવાની રાહ જોઈ રહ્યા છીએ\u2026",
            hidden = "NativeGuide છુપાવ્યું છે. તેને પાછું લાવવા NativeGuide ઍપ ખોલો.",
        ),
        Language.ML to TaskControlLabels(
            stop = "നിർത്തുക",
            stopped = "നിർത്തി. പുതിയതെന്തെങ്കിലും ചോദിക്കാൻ ബബിളിൽ ടാപ്പ് ചെയ്യുക.",
            waitingForApp = "ആപ്പ് തുറക്കുന്നതിനായി കാത്തിരിക്കുന്നു\u2026",
            hidden = "NativeGuide മറച്ചിരിക്കുന്നു. അത് തിരികെ കൊണ്ടുവരാൻ NativeGuide ആപ്പ് തുറക്കുക.",
        ),
        Language.MR to TaskControlLabels(
            stop = "थांबवा",
            stopped = "थांबवले. काहीतरी नवीन विचारण्यासाठी बबलवर टॅप करा.",
            waitingForApp = "ॲप उघडण्याची वाट पाहत आहोत\u2026",
            hidden = "NativeGuide लपवले आहे. ते परत आणण्यासाठी NativeGuide ॲप उघडा.",
        ),
        Language.OD to TaskControlLabels(
            stop = "ବନ୍ଦ କରନ୍ତୁ",
            stopped = "ବନ୍ଦ କରାଗଲା। କିଛି ନୂଆ ପଚାରିବାକୁ ବବଲ୍ ଉପରେ ଟ୍ୟାପ୍ କରନ୍ତୁ।",
            waitingForApp = "ଆପ୍ ଖୋଲିବା ପାଇଁ ଅପେକ୍ଷା କରୁଛି\u2026",
            hidden = "NativeGuide ଲୁଚାଯାଇଛି। ଏହାକୁ ଫେରାଇ ଆଣିବାକୁ NativeGuide ଆପ୍ ଖୋଲନ୍ତୁ।",
        ),
        Language.PA to TaskControlLabels(
            stop = "ਰੋਕੋ",
            stopped = "ਰੋਕ ਦਿੱਤਾ। ਕੁਝ ਨਵਾਂ ਪੁੱਛਣ ਲਈ ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ।",
            waitingForApp = "ਐਪ ਖੁੱਲ੍ਹਣ ਦੀ ਉਡੀਕ ਕਰ ਰਹੇ ਹਾਂ\u2026",
            hidden = "NativeGuide ਲੁਕਾਇਆ ਗਿਆ ਹੈ। ਇਸਨੂੰ ਵਾਪਸ ਲਿਆਉਣ ਲਈ NativeGuide ਐਪ ਖੋਲ੍ਹੋ।",
        ),
        Language.TA to TaskControlLabels(
            stop = "நிறுத்து",
            stopped = "நிறுத்தப்பட்டது. புதிதாக ஏதாவது கேட்க குமிழியைத் தட்டவும்.",
            waitingForApp = "ஆப் திறக்கும் வரை காத்திருக்கிறேன்\u2026",
            hidden = "NativeGuide மறைக்கப்பட்டது. அதைத் திரும்பக் கொண்டுவர NativeGuide ஆப்பைத் திறக்கவும்.",
        ),
        Language.TE to TaskControlLabels(
            stop = "ఆపండి",
            stopped = "ఆపివేయబడింది. కొత్తది అడగడానికి బబుల్‌ను నొక్కండి.",
            waitingForApp = "యాప్ తెరుచుకునే వరకు వేచి ఉన్నాను\u2026",
            hidden = "NativeGuide దాచబడింది. దాన్ని తిరిగి తీసుకురావడానికి NativeGuide యాప్‌ను తెరవండి.",
        ),
    )

    fun forLanguage(language: Language): TaskControlLabels = drafts[language] ?: english
}
