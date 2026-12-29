package app.nativeguide.privacy

import app.nativeguide.core.contract.Language
import app.nativeguide.settings.KeyValueStore

/**
 * P-AN: the person's agreement to the privacy notice, stored on this phone only, with the version of
 * the notice agreed to. A new [PrivacyNotice.VERSION] asks again. Nothing is pre-agreed.
 */
class PrivacyConsent(private val store: KeyValueStore) {
    fun agreed(): Boolean = store.get(NAME) == PrivacyNotice.VERSION.toString()

    fun agree() {
        store.put(NAME, PrivacyNotice.VERSION.toString())
    }

    fun withdraw() {
        store.remove(NAME)
    }

    internal companion object {
        const val NAME = "privacy_consent_version"
    }
}

/**
 * The consent step's words and the bubble's line before consent, in the session language. English,
 * and every other language its own words: machine drafts added on 29 Dec 2026, native review pending
 * (U9). They never describe how the key is protected, only that it is (rule 3).
 */
data class ConsentLabels(
    val title: String,
    val bullets: List<String>,
    val agree: String,
    val readFull: String,
    val fullInEnglish: String,
    /** What a bubble tap says before the person has agreed; nothing else happens. */
    val bubbleLine: String,
)

/**
 * The language the consent step is shown in, before the person can choose one: the phone's own
 * language when it is one of the 11 ([deviceLanguage] is a locale language code; Odia's is "or"),
 * otherwise the [stored] choice.
 */
fun consentLanguage(deviceLanguage: String, stored: Language): Language = when (deviceLanguage.lowercase()) {
    "kn" -> Language.KN
    "hi" -> Language.HI
    "en" -> Language.EN
    "bn" -> Language.BN
    "gu" -> Language.GU
    "ml" -> Language.ML
    "mr" -> Language.MR
    "or", "od" -> Language.OD
    "pa" -> Language.PA
    "ta" -> Language.TA
    "te" -> Language.TE
    else -> stored
}

object ConsentText {
    private val english = ConsentLabels(
        title = "Before you start: your privacy",
        bullets = listOf(
            "NativeGuide works only after you tap its bubble. Then it reads the words and buttons on your screen and hears your voice or typed request.",
            "It never reads passwords, OTPs, PINs, banking or payment apps, the lock screen or notifications. It takes no screenshots and never taps for you.",
            "To answer you, this goes to the NativeGuide server (Render, Singapore) and Sarvam AI (India). Nothing is kept after your request.",
            "Your Sarvam key is stored encrypted on this phone and is never saved on the server or in any log.",
            "Only if you turn on \"Your apps\": the names of the apps on this phone, leaving out known banking and payment apps, are kept on this phone and sent with your requests to plan the steps. \"Forget my apps\" deletes the list.",
            "No ads, no tracking, no selling of data. You can withdraw your consent at any time under Privacy.",
        ),
        agree = "I agree",
        readFull = "Read the full privacy notice",
        fullInEnglish = "Full notice in English",
        bubbleLine = "Open NativeGuide and agree to the privacy notice first.",
    )

    private val hindi = ConsentLabels(
        title = "शुरू करने से पहले: आपकी निजता",
        bullets = listOf(
            "NativeGuide तभी काम करता है जब आप उसके बबल पर टैप करते हैं। तब वह आपकी स्क्रीन के शब्द और बटन पढ़ता है और आपकी आवाज़ या टाइप किया अनुरोध सुनता है।",
            "यह कभी पासवर्ड, OTP, PIN, बैंकिंग या भुगतान ऐप, लॉक स्क्रीन या सूचनाएँ नहीं पढ़ता। यह कोई स्क्रीनशॉट नहीं लेता और आपकी जगह कभी टैप नहीं करता।",
            "आपको जवाब देने के लिए यह जानकारी NativeGuide सर्वर (Render, सिंगापुर) और Sarvam AI (भारत) को जाती है। आपके अनुरोध के बाद कुछ भी नहीं रखा जाता।",
            "आपकी Sarvam कुंजी इस फ़ोन पर एन्क्रिप्ट करके रखी जाती है और सर्वर पर या किसी लॉग में कभी सेव नहीं होती।",
            "केवल तभी जब आप \"Your apps\" चालू करें: इस फ़ोन के ऐप्स के नाम, जाने-माने बैंकिंग और भुगतान ऐप्स को छोड़कर, इसी फ़ोन पर रखे जाते हैं और चरण तय करने के लिए आपके अनुरोधों के साथ भेजे जाते हैं। \"Forget my apps\" सूची मिटा देता है।",
            "कोई विज्ञापन नहीं, कोई ट्रैकिंग नहीं, डेटा की कोई बिक्री नहीं। आप कभी भी निजता वाले हिस्से में अपनी सहमति वापस ले सकते हैं।",
        ),
        agree = "मैं सहमत हूँ",
        readFull = "पूरी निजता सूचना पढ़ें",
        fullInEnglish = "पूरी सूचना अंग्रेज़ी में है",
        bubbleLine = "पहले NativeGuide खोलें और निजता सूचना से सहमति दें।",
    )

    private val kannada = ConsentLabels(
        title = "ಪ್ರಾರಂಭಿಸುವ ಮೊದಲು: ನಿಮ್ಮ ಗೌಪ್ಯತೆ",
        bullets = listOf(
            "ನೀವು ಬಬಲ್ ಅನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿದ ನಂತರವೇ NativeGuide ಕೆಲಸ ಮಾಡುತ್ತದೆ. ಆಗ ಅದು ನಿಮ್ಮ ಸ್ಕ್ರೀನ್‌ನ ಪದಗಳು ಮತ್ತು ಬಟನ್‌ಗಳನ್ನು ಓದುತ್ತದೆ ಮತ್ತು ನಿಮ್ಮ ಧ್ವನಿ ಅಥವಾ ಟೈಪ್ ಮಾಡಿದ ವಿನಂತಿಯನ್ನು ಕೇಳುತ್ತದೆ.",
            "ಇದು ಪಾಸ್‌ವರ್ಡ್, OTP, PIN, ಬ್ಯಾಂಕಿಂಗ್ ಅಥವಾ ಪಾವತಿ ಆ್ಯಪ್‌ಗಳು, ಲಾಕ್ ಸ್ಕ್ರೀನ್ ಅಥವಾ ಅಧಿಸೂಚನೆಗಳನ್ನು ಎಂದಿಗೂ ಓದುವುದಿಲ್ಲ. ಸ್ಕ್ರೀನ್‌ಶಾಟ್ ತೆಗೆಯುವುದಿಲ್ಲ ಮತ್ತು ನಿಮ್ಮ ಪರವಾಗಿ ಎಂದಿಗೂ ಟ್ಯಾಪ್ ಮಾಡುವುದಿಲ್ಲ.",
            "ನಿಮಗೆ ಉತ್ತರಿಸಲು ಈ ಮಾಹಿತಿ NativeGuide ಸರ್ವರ್ (Render, ಸಿಂಗಾಪುರ) ಮತ್ತು Sarvam AI (ಭಾರತ) ಗೆ ಹೋಗುತ್ತದೆ. ನಿಮ್ಮ ವಿನಂತಿಯ ನಂತರ ಏನನ್ನೂ ಇಟ್ಟುಕೊಳ್ಳುವುದಿಲ್ಲ.",
            "ನಿಮ್ಮ Sarvam ಕೀ ಈ ಫೋನ್‌ನಲ್ಲಿ ಎನ್‌ಕ್ರಿಪ್ಟ್ ಮಾಡಿ ಇಡಲಾಗುತ್ತದೆ ಮತ್ತು ಸರ್ವರ್‌ನಲ್ಲಿ ಅಥವಾ ಯಾವುದೇ ಲಾಗ್‌ನಲ್ಲಿ ಎಂದಿಗೂ ಉಳಿಸಲಾಗುವುದಿಲ್ಲ.",
            "ನೀವು \"Your apps\" ಆನ್ ಮಾಡಿದರೆ ಮಾತ್ರ: ಈ ಫೋನ್‌ನಲ್ಲಿರುವ ಆ್ಯಪ್‌ಗಳ ಹೆಸರುಗಳನ್ನು, ತಿಳಿದಿರುವ ಬ್ಯಾಂಕಿಂಗ್ ಮತ್ತು ಪಾವತಿ ಆ್ಯಪ್‌ಗಳನ್ನು ಬಿಟ್ಟು, ಈ ಫೋನ್‌ನಲ್ಲೇ ಇಡಲಾಗುತ್ತದೆ ಮತ್ತು ಹಂತಗಳನ್ನು ಯೋಜಿಸಲು ನಿಮ್ಮ ವಿನಂತಿಗಳ ಜೊತೆ ಕಳುಹಿಸಲಾಗುತ್ತದೆ. \"Forget my apps\" ಪಟ್ಟಿಯನ್ನು ಅಳಿಸುತ್ತದೆ.",
            "ಜಾಹೀರಾತುಗಳಿಲ್ಲ, ಟ್ರ್ಯಾಕಿಂಗ್ ಇಲ್ಲ, ಡೇಟಾ ಮಾರಾಟವಿಲ್ಲ. ಗೌಪ್ಯತೆ ವಿಭಾಗದಲ್ಲಿ ನೀವು ಯಾವಾಗ ಬೇಕಾದರೂ ನಿಮ್ಮ ಒಪ್ಪಿಗೆಯನ್ನು ಹಿಂಪಡೆಯಬಹುದು.",
        ),
        agree = "ನಾನು ಒಪ್ಪುತ್ತೇನೆ",
        readFull = "ಪೂರ್ಣ ಗೌಪ್ಯತಾ ಸೂಚನೆ ಓದಿ",
        fullInEnglish = "ಪೂರ್ಣ ಸೂಚನೆ ಇಂಗ್ಲಿಷ್‌ನಲ್ಲಿದೆ",
        bubbleLine = "ಮೊದಲು NativeGuide ತೆರೆಯಿರಿ ಮತ್ತು ಗೌಪ್ಯತಾ ಸೂಚನೆಗೆ ಒಪ್ಪಿಗೆ ನೀಡಿ.",
    )

    private val bengali = ConsentLabels(
        title = "শুরু করার আগে: আপনার গোপনীয়তা",
        bullets = listOf(
            "আপনি বাবলে ট্যাপ করলে তবেই NativeGuide কাজ করে। তখন এটি আপনার স্ক্রিনের লেখা ও বোতাম পড়ে এবং আপনার কণ্ঠস্বর বা টাইপ করা অনুরোধ শোনে।",
            "এটি কখনও পাসওয়ার্ড, OTP, PIN, ব্যাংকিং বা পেমেন্ট অ্যাপ, লক স্ক্রিন বা বিজ্ঞপ্তি পড়ে না। এটি কোনো স্ক্রিনশট নেয় না এবং আপনার হয়ে কখনও ট্যাপ করে না।",
            "আপনাকে উত্তর দিতে এই তথ্য NativeGuide সার্ভার (Render, সিঙ্গাপুর) এবং Sarvam AI (ভারত)-এ যায়। আপনার অনুরোধের পরে কিছুই রাখা হয় না।",
            "আপনার Sarvam কী এই ফোনে এনক্রিপ্ট করে রাখা হয় এবং সার্ভারে বা কোনো লগে কখনও সংরক্ষণ করা হয় না।",
            "শুধু আপনি \"Your apps\" চালু করলে: এই ফোনের অ্যাপগুলোর নাম, পরিচিত ব্যাংকিং ও পেমেন্ট অ্যাপ বাদ দিয়ে, এই ফোনেই রাখা হয় এবং ধাপগুলো ঠিক করতে আপনার অনুরোধের সঙ্গে পাঠানো হয়। \"Forget my apps\" তালিকাটি মুছে দেয়।",
            "কোনো বিজ্ঞাপন নেই, ট্র্যাকিং নেই, ডেটা বিক্রি নেই। গোপনীয়তা অংশে যেকোনো সময় আপনি সম্মতি প্রত্যাহার করতে পারেন।",
        ),
        agree = "আমি সম্মত",
        readFull = "পুরো গোপনীয়তা নোটিস পড়ুন",
        fullInEnglish = "পুরো নোটিস ইংরেজিতে",
        bubbleLine = "আগে NativeGuide খুলুন এবং গোপনীয়তা নোটিসে সম্মতি দিন।",
    )

    private val gujarati = ConsentLabels(
        title = "શરૂ કરતાં પહેલાં: તમારી ગોપનીયતા",
        bullets = listOf(
            "તમે બબલ પર ટૅપ કરો ત્યારે જ NativeGuide કામ કરે છે. ત્યારે તે તમારી સ્ક્રીન પરના શબ્દો અને બટન વાંચે છે અને તમારો અવાજ અથવા ટાઇપ કરેલી વિનંતી સાંભળે છે.",
            "તે ક્યારેય પાસવર્ડ, OTP, PIN, બૅન્કિંગ કે ચુકવણી ઍપ, લૉક સ્ક્રીન કે સૂચનાઓ વાંચતું નથી. તે કોઈ સ્ક્રીનશૉટ લેતું નથી અને તમારા બદલે ક્યારેય ટૅપ કરતું નથી.",
            "તમને જવાબ આપવા આ માહિતી NativeGuide સર્વર (Render, સિંગાપોર) અને Sarvam AI (ભારત) પાસે જાય છે. તમારી વિનંતી પછી કંઈ રાખવામાં આવતું નથી.",
            "તમારી Sarvam કી આ ફોન પર એન્ક્રિપ્ટ કરીને રાખવામાં આવે છે અને સર્વર પર કે કોઈ લૉગમાં ક્યારેય સાચવવામાં આવતી નથી.",
            "ફક્ત તમે \"Your apps\" ચાલુ કરો તો જ: આ ફોન પરની ઍપનાં નામ, જાણીતી બૅન્કિંગ અને ચુકવણી ઍપ સિવાય, આ ફોન પર જ રાખવામાં આવે છે અને પગલાં નક્કી કરવા તમારી વિનંતીઓ સાથે મોકલવામાં આવે છે. \"Forget my apps\" યાદી કાઢી નાખે છે.",
            "કોઈ જાહેરાત નહીં, કોઈ ટ્રૅકિંગ નહીં, ડેટાનું વેચાણ નહીં. ગોપનીયતા વિભાગમાં તમે ગમે ત્યારે તમારી સંમતિ પાછી ખેંચી શકો છો.",
        ),
        agree = "હું સંમત છું",
        readFull = "સંપૂર્ણ ગોપનીયતા સૂચના વાંચો",
        fullInEnglish = "સંપૂર્ણ સૂચના અંગ્રેજીમાં છે",
        bubbleLine = "પહેલાં NativeGuide ખોલો અને ગોપનીયતા સૂચનાને સંમતિ આપો.",
    )

    private val malayalam = ConsentLabels(
        title = "തുടങ്ങുന്നതിന് മുമ്പ്: നിങ്ങളുടെ സ്വകാര്യത",
        bullets = listOf(
            "നിങ്ങൾ ബബിളിൽ ടാപ്പ് ചെയ്യുമ്പോൾ മാത്രമേ NativeGuide പ്രവർത്തിക്കൂ. അപ്പോൾ അത് നിങ്ങളുടെ സ്ക്രീനിലെ വാക്കുകളും ബട്ടണുകളും വായിക്കുകയും നിങ്ങളുടെ ശബ്ദമോ ടൈപ്പ് ചെയ്ത അഭ്യർത്ഥനയോ കേൾക്കുകയും ചെയ്യുന്നു.",
            "ഇത് ഒരിക്കലും പാസ്‌വേഡുകൾ, OTP, PIN, ബാങ്കിംഗ് അല്ലെങ്കിൽ പേയ്‌മെന്റ് ആപ്പുകൾ, ലോക്ക് സ്ക്രീൻ, അറിയിപ്പുകൾ എന്നിവ വായിക്കില്ല. സ്ക്രീൻഷോട്ട് എടുക്കില്ല, നിങ്ങൾക്കുവേണ്ടി ഒരിക്കലും ടാപ്പ് ചെയ്യില്ല.",
            "നിങ്ങൾക്ക് മറുപടി നൽകാൻ ഈ വിവരങ്ങൾ NativeGuide സെർവറിലേക്കും (Render, സിംഗപ്പൂർ) Sarvam AI-യിലേക്കും (ഇന്ത്യ) പോകുന്നു. നിങ്ങളുടെ അഭ്യർത്ഥനയ്ക്ക് ശേഷം ഒന്നും സൂക്ഷിക്കില്ല.",
            "നിങ്ങളുടെ Sarvam കീ ഈ ഫോണിൽ എൻക്രിപ്റ്റ് ചെയ്ത് സൂക്ഷിക്കുന്നു, സെർവറിലോ ഒരു ലോഗിലോ ഒരിക്കലും സേവ് ചെയ്യില്ല.",
            "നിങ്ങൾ \"Your apps\" ഓണാക്കിയാൽ മാത്രം: ഈ ഫോണിലെ ആപ്പുകളുടെ പേരുകൾ, അറിയപ്പെടുന്ന ബാങ്കിംഗ്, പേയ്‌മെന്റ് ആപ്പുകൾ ഒഴികെ, ഈ ഫോണിൽത്തന്നെ സൂക്ഷിക്കുകയും ഘട്ടങ്ങൾ തീരുമാനിക്കാൻ നിങ്ങളുടെ അഭ്യർത്ഥനകൾക്കൊപ്പം അയയ്ക്കുകയും ചെയ്യുന്നു. \"Forget my apps\" പട്ടിക മായ്ക്കുന്നു.",
            "പരസ്യങ്ങളില്ല, ട്രാക്കിംഗില്ല, ഡാറ്റ വിൽപ്പനയില്ല. സ്വകാര്യത വിഭാഗത്തിൽ എപ്പോൾ വേണമെങ്കിലും നിങ്ങൾക്ക് സമ്മതം പിൻവലിക്കാം.",
        ),
        agree = "ഞാൻ സമ്മതിക്കുന്നു",
        readFull = "മുഴുവൻ സ്വകാര്യതാ അറിയിപ്പ് വായിക്കുക",
        fullInEnglish = "മുഴുവൻ അറിയിപ്പ് ഇംഗ്ലീഷിൽ",
        bubbleLine = "ആദ്യം NativeGuide തുറന്ന് സ്വകാര്യതാ അറിയിപ്പിന് സമ്മതം നൽകുക.",
    )

    private val marathi = ConsentLabels(
        title = "सुरू करण्यापूर्वी: तुमची गोपनीयता",
        bullets = listOf(
            "तुम्ही बबलवर टॅप केल्यावरच NativeGuide काम करते. तेव्हा ते तुमच्या स्क्रीनवरचे शब्द आणि बटणे वाचते आणि तुमचा आवाज किंवा टाइप केलेली विनंती ऐकते.",
            "ते कधीही पासवर्ड, OTP, PIN, बँकिंग किंवा पेमेंट ॲप, लॉक स्क्रीन किंवा सूचना वाचत नाही. ते स्क्रीनशॉट घेत नाही आणि तुमच्या वतीने कधीही टॅप करत नाही.",
            "तुम्हाला उत्तर देण्यासाठी ही माहिती NativeGuide सर्व्हर (Render, सिंगापूर) आणि Sarvam AI (भारत) कडे जाते. तुमच्या विनंतीनंतर काहीही ठेवले जात नाही.",
            "तुमची Sarvam की या फोनवर एन्क्रिप्ट करून ठेवली जाते आणि सर्व्हरवर किंवा कोणत्याही लॉगमध्ये कधीही जतन केली जात नाही.",
            "तुम्ही \"Your apps\" सुरू केले तरच: या फोनवरील ॲप्सची नावे, ओळखीची बँकिंग आणि पेमेंट ॲप्स वगळून, याच फोनवर ठेवली जातात आणि पायऱ्या ठरवण्यासाठी तुमच्या विनंत्यांसोबत पाठवली जातात. \"Forget my apps\" यादी हटवते.",
            "जाहिराती नाहीत, ट्रॅकिंग नाही, डेटा विक्री नाही. गोपनीयता विभागात तुम्ही कधीही तुमची संमती मागे घेऊ शकता.",
        ),
        agree = "मी सहमत आहे",
        readFull = "संपूर्ण गोपनीयता सूचना वाचा",
        fullInEnglish = "संपूर्ण सूचना इंग्रजीत आहे",
        bubbleLine = "आधी NativeGuide उघडा आणि गोपनीयता सूचनेला संमती द्या.",
    )

    private val odia = ConsentLabels(
        title = "ଆରମ୍ଭ କରିବା ପୂର୍ବରୁ: ଆପଣଙ୍କ ଗୋପନୀୟତା",
        bullets = listOf(
            "ଆପଣ ବବଲରେ ଟ୍ୟାପ୍ କଲେ ହିଁ NativeGuide କାମ କରେ। ସେତେବେଳେ ଏହା ଆପଣଙ୍କ ସ୍କ୍ରିନର ଶବ୍ଦ ଓ ବଟନ୍ ପଢ଼େ ଏବଂ ଆପଣଙ୍କ ସ୍ୱର କିମ୍ବା ଟାଇପ୍ କରାଯାଇଥିବା ଅନୁରୋଧ ଶୁଣେ।",
            "ଏହା କେବେ ବି ପାସୱାର୍ଡ, OTP, PIN, ବ୍ୟାଙ୍କିଂ କିମ୍ବା ପେମେଣ୍ଟ ଆପ୍, ଲକ୍ ସ୍କ୍ରିନ କିମ୍ବା ବିଜ୍ଞପ୍ତି ପଢ଼େ ନାହିଁ। ଏହା କୌଣସି ସ୍କ୍ରିନସଟ୍ ନିଏ ନାହିଁ ଏବଂ ଆପଣଙ୍କ ପାଇଁ କେବେ ବି ଟ୍ୟାପ୍ କରେ ନାହିଁ।",
            "ଆପଣଙ୍କୁ ଉତ୍ତର ଦେବା ପାଇଁ ଏହି ତଥ୍ୟ NativeGuide ସର୍ଭର (Render, ସିଙ୍ଗାପୁର) ଏବଂ Sarvam AI (ଭାରତ)କୁ ଯାଏ। ଆପଣଙ୍କ ଅନୁରୋଧ ପରେ କିଛି ରଖାଯାଏ ନାହିଁ।",
            "ଆପଣଙ୍କ Sarvam କି ଏହି ଫୋନରେ ଏନକ୍ରିପ୍ଟ କରି ରଖାଯାଏ ଏବଂ ସର୍ଭରରେ କିମ୍ବା କୌଣସି ଲଗରେ କେବେ ବି ସଞ୍ଚୟ କରାଯାଏ ନାହିଁ।",
            "ଆପଣ \"Your apps\" ଚାଲୁ କଲେ ହିଁ: ଏହି ଫୋନର ଆପ୍‌ଗୁଡ଼ିକର ନାମ, ଜଣାଶୁଣା ବ୍ୟାଙ୍କିଂ ଓ ପେମେଣ୍ଟ ଆପ୍ ଛାଡ଼ି, ଏହି ଫୋନରେ ହିଁ ରଖାଯାଏ ଏବଂ ପଦକ୍ଷେପ ସ୍ଥିର କରିବା ପାଇଁ ଆପଣଙ୍କ ଅନୁରୋଧ ସହିତ ପଠାଯାଏ। \"Forget my apps\" ତାଲିକାକୁ ବିଲୋପ କରେ।",
            "କୌଣସି ବିଜ୍ଞାପନ ନାହିଁ, ଟ୍ରାକିଂ ନାହିଁ, ଡାଟା ବିକ୍ରି ନାହିଁ। ଗୋପନୀୟତା ବିଭାଗରେ ଆପଣ ଯେକୌଣସି ସମୟରେ ସମ୍ମତି ପ୍ରତ୍ୟାହାର କରିପାରିବେ।",
        ),
        agree = "ମୁଁ ସହମତ",
        readFull = "ସମ୍ପୂର୍ଣ୍ଣ ଗୋପନୀୟତା ସୂଚନା ପଢ଼ନ୍ତୁ",
        fullInEnglish = "ସମ୍ପୂର୍ଣ୍ଣ ସୂଚନା ଇଂରାଜୀରେ",
        bubbleLine = "ପ୍ରଥମେ NativeGuide ଖୋଲନ୍ତୁ ଏବଂ ଗୋପନୀୟତା ସୂଚନାରେ ସମ୍ମତି ଦିଅନ୍ତୁ।",
    )

    private val punjabi = ConsentLabels(
        title = "ਸ਼ੁਰੂ ਕਰਨ ਤੋਂ ਪਹਿਲਾਂ: ਤੁਹਾਡੀ ਨਿੱਜਤਾ",
        bullets = listOf(
            "ਤੁਸੀਂ ਬਬਲ 'ਤੇ ਟੈਪ ਕਰੋ ਤਾਂ ਹੀ NativeGuide ਕੰਮ ਕਰਦਾ ਹੈ। ਫਿਰ ਇਹ ਤੁਹਾਡੀ ਸਕ੍ਰੀਨ ਦੇ ਸ਼ਬਦ ਅਤੇ ਬਟਨ ਪੜ੍ਹਦਾ ਹੈ ਅਤੇ ਤੁਹਾਡੀ ਆਵਾਜ਼ ਜਾਂ ਟਾਈਪ ਕੀਤੀ ਬੇਨਤੀ ਸੁਣਦਾ ਹੈ।",
            "ਇਹ ਕਦੇ ਵੀ ਪਾਸਵਰਡ, OTP, PIN, ਬੈਂਕਿੰਗ ਜਾਂ ਭੁਗਤਾਨ ਐਪ, ਲੌਕ ਸਕ੍ਰੀਨ ਜਾਂ ਸੂਚਨਾਵਾਂ ਨਹੀਂ ਪੜ੍ਹਦਾ। ਇਹ ਕੋਈ ਸਕ੍ਰੀਨਸ਼ਾਟ ਨਹੀਂ ਲੈਂਦਾ ਅਤੇ ਤੁਹਾਡੀ ਥਾਂ ਕਦੇ ਟੈਪ ਨਹੀਂ ਕਰਦਾ।",
            "ਤੁਹਾਨੂੰ ਜਵਾਬ ਦੇਣ ਲਈ ਇਹ ਜਾਣਕਾਰੀ NativeGuide ਸਰਵਰ (Render, ਸਿੰਗਾਪੁਰ) ਅਤੇ Sarvam AI (ਭਾਰਤ) ਨੂੰ ਜਾਂਦੀ ਹੈ। ਤੁਹਾਡੀ ਬੇਨਤੀ ਤੋਂ ਬਾਅਦ ਕੁਝ ਵੀ ਨਹੀਂ ਰੱਖਿਆ ਜਾਂਦਾ।",
            "ਤੁਹਾਡੀ Sarvam ਕੁੰਜੀ ਇਸ ਫ਼ੋਨ 'ਤੇ ਇਨਕ੍ਰਿਪਟ ਕਰਕੇ ਰੱਖੀ ਜਾਂਦੀ ਹੈ ਅਤੇ ਸਰਵਰ 'ਤੇ ਜਾਂ ਕਿਸੇ ਲੌਗ ਵਿੱਚ ਕਦੇ ਸੇਵ ਨਹੀਂ ਹੁੰਦੀ।",
            "ਸਿਰਫ਼ ਤਾਂ ਹੀ ਜੇ ਤੁਸੀਂ \"Your apps\" ਚਾਲੂ ਕਰੋ: ਇਸ ਫ਼ੋਨ ਦੀਆਂ ਐਪਾਂ ਦੇ ਨਾਮ, ਜਾਣੀਆਂ-ਪਛਾਣੀਆਂ ਬੈਂਕਿੰਗ ਅਤੇ ਭੁਗਤਾਨ ਐਪਾਂ ਨੂੰ ਛੱਡ ਕੇ, ਇਸੇ ਫ਼ੋਨ 'ਤੇ ਰੱਖੇ ਜਾਂਦੇ ਹਨ ਅਤੇ ਕਦਮ ਤੈਅ ਕਰਨ ਲਈ ਤੁਹਾਡੀਆਂ ਬੇਨਤੀਆਂ ਨਾਲ ਭੇਜੇ ਜਾਂਦੇ ਹਨ। \"Forget my apps\" ਸੂਚੀ ਮਿਟਾ ਦਿੰਦਾ ਹੈ।",
            "ਕੋਈ ਇਸ਼ਤਿਹਾਰ ਨਹੀਂ, ਕੋਈ ਟਰੈਕਿੰਗ ਨਹੀਂ, ਡਾਟਾ ਦੀ ਕੋਈ ਵਿਕਰੀ ਨਹੀਂ। ਨਿੱਜਤਾ ਭਾਗ ਵਿੱਚ ਤੁਸੀਂ ਕਦੇ ਵੀ ਆਪਣੀ ਸਹਿਮਤੀ ਵਾਪਸ ਲੈ ਸਕਦੇ ਹੋ।",
        ),
        agree = "ਮੈਂ ਸਹਿਮਤ ਹਾਂ",
        readFull = "ਪੂਰਾ ਨਿੱਜਤਾ ਨੋਟਿਸ ਪੜ੍ਹੋ",
        fullInEnglish = "ਪੂਰਾ ਨੋਟਿਸ ਅੰਗਰੇਜ਼ੀ ਵਿੱਚ ਹੈ",
        bubbleLine = "ਪਹਿਲਾਂ NativeGuide ਖੋਲ੍ਹੋ ਅਤੇ ਨਿੱਜਤਾ ਨੋਟਿਸ ਨਾਲ ਸਹਿਮਤੀ ਦਿਓ।",
    )

    private val tamil = ConsentLabels(
        title = "தொடங்கும் முன்: உங்கள் தனியுரிமை",
        bullets = listOf(
            "நீங்கள் குமிழியைத் தட்டினால் மட்டுமே NativeGuide வேலை செய்யும். அப்போது அது உங்கள் திரையில் உள்ள சொற்களையும் பொத்தான்களையும் படித்து, உங்கள் குரலையோ தட்டச்சு செய்த கோரிக்கையையோ கேட்கும்.",
            "இது கடவுச்சொற்கள், OTP, PIN, வங்கி அல்லது பணம் செலுத்தும் ஆப்கள், பூட்டுத் திரை, அறிவிப்புகள் எதையும் ஒருபோதும் படிக்காது. திரைப்பிடிப்பு எடுக்காது, உங்களுக்காக ஒருபோதும் தட்டாது.",
            "உங்களுக்குப் பதில் சொல்ல இந்தத் தகவல் NativeGuide சர்வருக்கும் (Render, சிங்கப்பூர்) Sarvam AI-க்கும் (இந்தியா) செல்லும். உங்கள் கோரிக்கைக்குப் பிறகு எதுவும் வைக்கப்படாது.",
            "உங்கள் Sarvam சாவி இந்த ஃபோனில் குறியாக்கம் செய்து வைக்கப்படுகிறது; சர்வரிலோ எந்தப் பதிவிலோ ஒருபோதும் சேமிக்கப்படாது.",
            "நீங்கள் \"Your apps\"-ஐ இயக்கினால் மட்டும்: இந்த ஃபோனில் உள்ள ஆப்களின் பெயர்கள், அறியப்பட்ட வங்கி மற்றும் பணம் செலுத்தும் ஆப்கள் தவிர, இந்த ஃபோனிலேயே வைக்கப்பட்டு, படிகளைத் திட்டமிட உங்கள் கோரிக்கைகளுடன் அனுப்பப்படும். \"Forget my apps\" பட்டியலை நீக்கும்.",
            "விளம்பரங்கள் இல்லை, கண்காணிப்பு இல்லை, தரவு விற்பனை இல்லை. தனியுரிமைப் பகுதியில் எப்போது வேண்டுமானாலும் உங்கள் ஒப்புதலைத் திரும்பப் பெறலாம்.",
        ),
        agree = "நான் ஒப்புக்கொள்கிறேன்",
        readFull = "முழு தனியுரிமை அறிவிப்பைப் படிக்கவும்",
        fullInEnglish = "முழு அறிவிப்பு ஆங்கிலத்தில்",
        bubbleLine = "முதலில் NativeGuide-ஐத் திறந்து தனியுரிமை அறிவிப்புக்கு ஒப்புதல் தாருங்கள்.",
    )

    private val telugu = ConsentLabels(
        title = "ప్రారంభించే ముందు: మీ గోప్యత",
        bullets = listOf(
            "మీరు బబుల్‌ను ట్యాప్ చేసినప్పుడు మాత్రమే NativeGuide పని చేస్తుంది. అప్పుడు అది మీ స్క్రీన్‌పై ఉన్న పదాలు, బటన్‌లను చదివి, మీ గొంతును లేదా టైప్ చేసిన అభ్యర్థనను వింటుంది.",
            "ఇది పాస్‌వర్డ్‌లు, OTP, PIN, బ్యాంకింగ్ లేదా చెల్లింపు యాప్‌లు, లాక్ స్క్రీన్ లేదా నోటిఫికేషన్‌లను ఎప్పుడూ చదవదు. స్క్రీన్‌షాట్ తీయదు, మీ తరపున ఎప్పుడూ ట్యాప్ చేయదు.",
            "మీకు జవాబు ఇవ్వడానికి ఈ సమాచారం NativeGuide సర్వర్ (Render, సింగపూర్) మరియు Sarvam AI (భారతదేశం)కు వెళ్తుంది. మీ అభ్యర్థన తర్వాత ఏదీ ఉంచబడదు.",
            "మీ Sarvam కీ ఈ ఫోన్‌లో ఎన్‌క్రిప్ట్ చేసి ఉంచబడుతుంది, సర్వర్‌లో లేదా ఏ లాగ్‌లోనూ ఎప్పుడూ సేవ్ చేయబడదు.",
            "మీరు \"Your apps\" ఆన్ చేస్తేనే: ఈ ఫోన్‌లోని యాప్‌ల పేర్లు, తెలిసిన బ్యాంకింగ్ మరియు చెల్లింపు యాప్‌లు మినహా, ఈ ఫోన్‌లోనే ఉంచబడతాయి మరియు దశలను ప్లాన్ చేయడానికి మీ అభ్యర్థనలతో పంపబడతాయి. \"Forget my apps\" జాబితాను తొలగిస్తుంది.",
            "ప్రకటనలు లేవు, ట్రాకింగ్ లేదు, డేటా అమ్మకం లేదు. గోప్యత విభాగంలో మీరు ఎప్పుడైనా మీ సమ్మతిని ఉపసంహరించుకోవచ్చు.",
        ),
        agree = "నేను అంగీకరిస్తున్నాను",
        readFull = "పూర్తి గోప్యతా నోటీసు చదవండి",
        fullInEnglish = "పూర్తి నోటీసు ఆంగ్లంలో ఉంది",
        bubbleLine = "ముందుగా NativeGuide తెరిచి గోప్యతా నోటీసుకు అంగీకరించండి.",
    )

    fun forLanguage(language: Language): ConsentLabels = when (language) {
        Language.EN -> english
        Language.HI -> hindi
        Language.KN -> kannada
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

/**
 * The full privacy notice, in English (the consent summary is in every language). Plain words, no
 * description of how anything is protected beyond that it is (rule 3). A change here that changes
 * what the person agrees to must raise [VERSION], so the app asks again.
 *
 * Ruling v2-C (29 Dec 2026): "Your apps" was added without raising [VERSION]. It changes nothing for a
 * person who does not turn it on, and turning it on is its own explicit opt-in on the home screen, after
 * the same words; asking every existing user to agree again would add nothing.
 */
object PrivacyNotice {
    const val VERSION = 1

    const val GITHUB = "https://github.com/amruthssss/sarvam-hackathon-2026"

    val sections: List<Pair<String, List<String>>> = listOf(
        "Who we are" to listOf(
            "NativeGuide guides you through apps on your phone, one step at a time, in your language.",
            "Contact: open an issue on the project's GitHub page, $GITHUB. There is no email address.",
        ),
        "What NativeGuide processes, and when" to listOf(
            "Only while you are getting help, after you tap the NativeGuide bubble:",
            "Your voice recording, which is never saved to disk, or your typed request.",
            "The text and positions of the buttons and labels on the screen of the app you are getting help with.",
            "Your chosen language.",
            "If you turned on \"Your apps\": the names of the apps on this phone (see \"Your apps\" below).",
            "A random install id, used only for a daily limit. The counts reset every day and hold nothing personal.",
            "After the last step, the same app's screen is looked at for a few more seconds, only to take the answer off the screen.",
            "Nothing is kept after your request ends.",
        ),
        "What NativeGuide never processes" to listOf(
            "Passwords, OTPs, PINs, or the text you type into other apps' fields.",
            "Banking, UPI and payment apps.",
            "The lock screen and your notifications.",
            "It takes no screenshots and makes no screen recording.",
            "It never taps, scrolls or swipes for you.",
        ),
        "Your Sarvam key" to listOf(
            "Your key is stored encrypted on this phone and is shown only as a mask.",
            "It is sent over a secure connection (HTTPS) to the NativeGuide server with each request, used only to call Sarvam for that request, and never saved on the server or written to any log.",
        ),
        "Your apps (only if you turn it on)" to listOf(
            "On the home screen, \"Let NativeGuide know my apps\" lets NativeGuide read the names of the apps you can open on this phone, so it can tell you which app to open. Nothing is read before you tap it.",
            "Only the names are used. Known banking and payment apps, and NativeGuide itself, are left out.",
            "The list is kept on this phone. It is sent with each request to the NativeGuide server and Sarvam AI, only to plan the steps. Like the rest of your request, it is not kept after your request ends.",
            "\"Forget my apps\" deletes the list from this phone, and so does \"Withdraw consent\".",
        ),
        "Where your data goes" to listOf(
            "The NativeGuide server is hosted by Render in Singapore.",
            "Sarvam AI (India) does the speech-to-text, the translation, the guide's reasoning and the text-to-speech.",
            "Your data goes only to these two, only to answer your request.",
        ),
        "Why we may process it" to listOf(
            "Your consent (GDPR Article 6(1)(a)). You give it with \"I agree\", and you can withdraw it at any time on the Privacy screen.",
        ),
        "Your rights" to listOf(
            "You have the right of access, the right to erasure, the right to object, and the right to withdraw your consent.",
            "Nothing is stored on the server. Removing your key and your app list (\"Forget my apps\"), or uninstalling the app, removes everything NativeGuide keeps; turning off the NativeGuide service stops it reading anything.",
            "You can complain to a data protection authority.",
            "India's Digital Personal Data Protection Act 2023 (DPDP Act) gives you the same rights, and the same applies.",
        ),
        "What we never do" to listOf(
            "No automated decisions with a legal or similarly significant effect on you.",
            "No ads, no selling of data, no tracking or analytics.",
        ),
        "Children" to listOf(
            "NativeGuide is not meant for children under 16 without a parent's help.",
        ),
        "Changes" to listOf(
            "If this notice changes in a way that matters, the app asks for your agreement again. Notice version $VERSION.",
        ),
    )
}
