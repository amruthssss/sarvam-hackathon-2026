package app.nativeguide.overlay

import app.nativeguide.core.contract.Language
import app.nativeguide.net.ApiError

/**
 * The line a person reads when the hosted backend refuses a request for a key, credit or rate reason
 * (A6 follow-up), in the session language. Like [ConfirmationText] these are not Android resources:
 * they follow the session language, not the device locale. English is [ApiError.message], except
 * [ApiError.UNAUTHORIZED]: the person is never shown deployment jargon such as "demo token" (review
 * minor 5).
 */
object ApiErrorText {
    private val english = mapOf(
        ApiError.UNAUTHORIZED to "This app's access code was not accepted. Please check the app settings.",
    )

    // Machine drafts added on 29 Dec 2026, native review pending (U9). Every language has its own
    // line (L-AN); English is only for English.
    private val hindi = mapOf(
        ApiError.KEY_REQUIRED to "कृपया NativeGuide ऐप में अपनी Sarvam कुंजी जोड़ें।",
        ApiError.KEY_INVALID to "आपकी Sarvam कुंजी काम नहीं कर रही। कृपया NativeGuide ऐप में उसे जाँचें।",
        ApiError.NO_CREDITS to "आपकी Sarvam कुंजी में क्रेडिट नहीं बचे हैं। कृपया क्रेडिट जोड़ें, फिर से कोशिश करें।",
        ApiError.RATE_LIMITED to "बहुत ज़्यादा अनुरोध हुए। कृपया एक मिनट रुकें, फिर से कोशिश करें।",
        ApiError.UNAUTHORIZED to "इस ऐप का एक्सेस कोड स्वीकार नहीं हुआ। कृपया ऐप की सेटिंग जाँचें।",
    )

    private val kannada = mapOf(
        ApiError.KEY_REQUIRED to "ದಯವಿಟ್ಟು NativeGuide ಆ್ಯಪ್‌ನಲ್ಲಿ ನಿಮ್ಮ Sarvam ಕೀ ಸೇರಿಸಿ.",
        ApiError.KEY_INVALID to "ನಿಮ್ಮ Sarvam ಕೀ ಕೆಲಸ ಮಾಡಲಿಲ್ಲ. ದಯವಿಟ್ಟು NativeGuide ಆ್ಯಪ್‌ನಲ್ಲಿ ಅದನ್ನು ಪರಿಶೀಲಿಸಿ.",
        ApiError.NO_CREDITS to "ನಿಮ್ಮ Sarvam ಕೀಯಲ್ಲಿ ಕ್ರೆಡಿಟ್ ಉಳಿದಿಲ್ಲ. ದಯವಿಟ್ಟು ಕ್ರೆಡಿಟ್ ಸೇರಿಸಿ, ನಂತರ ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ.",
        ApiError.RATE_LIMITED to "ತುಂಬಾ ವಿನಂತಿಗಳು ಬಂದಿವೆ. ದಯವಿಟ್ಟು ಒಂದು ನಿಮಿಷ ಕಾಯಿರಿ, ನಂತರ ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ.",
        ApiError.UNAUTHORIZED to "ಈ ಆ್ಯಪ್‌ನ ಪ್ರವೇಶ ಕೋಡ್ ಸ್ವೀಕರಿಸಲಾಗಿಲ್ಲ. ದಯವಿಟ್ಟು ಆ್ಯಪ್ ಸೆಟ್ಟಿಂಗ್‌ಗಳನ್ನು ಪರಿಶೀಲಿಸಿ.",
    )

    private val bengali = mapOf(
        ApiError.KEY_REQUIRED to "অনুগ্রহ করে NativeGuide অ্যাপে আপনার Sarvam কী যোগ করুন।",
        ApiError.KEY_INVALID to "আপনার Sarvam কী কাজ করছে না। অনুগ্রহ করে NativeGuide অ্যাপে সেটি দেখে নিন।",
        ApiError.NO_CREDITS to "আপনার Sarvam কী-তে আর কোনো ক্রেডিট নেই। অনুগ্রহ করে ক্রেডিট যোগ করে আবার চেষ্টা করুন।",
        ApiError.RATE_LIMITED to "অনেক বেশি অনুরোধ হয়েছে। অনুগ্রহ করে এক মিনিট অপেক্ষা করে আবার চেষ্টা করুন।",
        ApiError.UNAUTHORIZED to "এই অ্যাপের অ্যাক্সেস কোড গ্রহণ করা হয়নি। অনুগ্রহ করে অ্যাপের সেটিংস দেখে নিন।",
    )

    private val gujarati = mapOf(
        ApiError.KEY_REQUIRED to "કૃપા કરીને NativeGuide ઍપમાં તમારી Sarvam કી ઉમેરો.",
        ApiError.KEY_INVALID to "તમારી Sarvam કી કામ કરતી નથી. કૃપા કરીને NativeGuide ઍપમાં તે તપાસો.",
        ApiError.NO_CREDITS to "તમારી Sarvam કીમાં કોઈ ક્રેડિટ બાકી નથી. કૃપા કરીને ક્રેડિટ ઉમેરો, પછી ફરી પ્રયાસ કરો.",
        ApiError.RATE_LIMITED to "ઘણી બધી વિનંતીઓ આવી છે. કૃપા કરીને એક મિનિટ રાહ જુઓ, પછી ફરી પ્રયાસ કરો.",
        ApiError.UNAUTHORIZED to "આ ઍપનો ઍક્સેસ કોડ સ્વીકારાયો નથી. કૃપા કરીને ઍપ સેટિંગ્સ તપાસો.",
    )

    private val malayalam = mapOf(
        ApiError.KEY_REQUIRED to "ദയവായി NativeGuide ആപ്പിൽ നിങ്ങളുടെ Sarvam കീ ചേർക്കുക.",
        ApiError.KEY_INVALID to "നിങ്ങളുടെ Sarvam കീ പ്രവർത്തിക്കുന്നില്ല. ദയവായി NativeGuide ആപ്പിൽ അത് പരിശോധിക്കുക.",
        ApiError.NO_CREDITS to "നിങ്ങളുടെ Sarvam കീയിൽ ക്രെഡിറ്റുകൾ ബാക്കിയില്ല. ദയവായി ക്രെഡിറ്റ് ചേർത്ത് വീണ്ടും ശ്രമിക്കുക.",
        ApiError.RATE_LIMITED to "വളരെയധികം അഭ്യർത്ഥനകൾ വന്നു. ദയവായി ഒരു മിനിറ്റ് കാത്തിരുന്ന് വീണ്ടും ശ്രമിക്കുക.",
        ApiError.UNAUTHORIZED to "ഈ ആപ്പിന്റെ ആക്സസ് കോഡ് സ്വീകരിച്ചില്ല. ദയവായി ആപ്പ് ക്രമീകരണങ്ങൾ പരിശോധിക്കുക.",
    )

    private val marathi = mapOf(
        ApiError.KEY_REQUIRED to "कृपया NativeGuide ॲपमध्ये तुमची Sarvam की जोडा.",
        ApiError.KEY_INVALID to "तुमची Sarvam की काम करत नाही. कृपया NativeGuide ॲपमध्ये ती तपासा.",
        ApiError.NO_CREDITS to "तुमच्या Sarvam कीमध्ये क्रेडिट शिल्लक नाहीत. कृपया क्रेडिट जोडा, मग पुन्हा प्रयत्न करा.",
        ApiError.RATE_LIMITED to "खूप जास्त विनंत्या आल्या. कृपया एक मिनिट थांबा, मग पुन्हा प्रयत्न करा.",
        ApiError.UNAUTHORIZED to "या ॲपचा ॲक्सेस कोड स्वीकारला गेला नाही. कृपया ॲपची सेटिंग्ज तपासा.",
    )

    private val odia = mapOf(
        ApiError.KEY_REQUIRED to "ଦୟାକରି NativeGuide ଆପରେ ଆପଣଙ୍କ Sarvam କି ଯୋଡ଼ନ୍ତୁ।",
        ApiError.KEY_INVALID to "ଆପଣଙ୍କ Sarvam କି କାମ କରୁନାହିଁ। ଦୟାକରି NativeGuide ଆପରେ ଏହାକୁ ଯାଞ୍ଚ କରନ୍ତୁ।",
        ApiError.NO_CREDITS to "ଆପଣଙ୍କ Sarvam କିରେ କୌଣସି କ୍ରେଡିଟ୍ ବାକି ନାହିଁ। ଦୟାକରି କ୍ରେଡିଟ୍ ଯୋଡ଼ନ୍ତୁ, ତାପରେ ପୁଣି ଚେଷ୍ଟା କରନ୍ତୁ।",
        ApiError.RATE_LIMITED to "ବହୁତ ଅଧିକ ଅନୁରୋଧ ଆସିଛି। ଦୟାକରି ଏକ ମିନିଟ୍ ଅପେକ୍ଷା କରନ୍ତୁ, ତାପରେ ପୁଣି ଚେଷ୍ଟା କରନ୍ତୁ।",
        ApiError.UNAUTHORIZED to "ଏହି ଆପର ଆକ୍ସେସ୍ କୋଡ୍ ଗ୍ରହଣ କରାଯାଇନାହିଁ। ଦୟାକରି ଆପ୍ ସେଟିଂସ୍ ଯାଞ୍ଚ କରନ୍ତୁ।",
    )

    private val punjabi = mapOf(
        ApiError.KEY_REQUIRED to "ਕਿਰਪਾ ਕਰਕੇ NativeGuide ਐਪ ਵਿੱਚ ਆਪਣੀ Sarvam ਕੁੰਜੀ ਜੋੜੋ।",
        ApiError.KEY_INVALID to "ਤੁਹਾਡੀ Sarvam ਕੁੰਜੀ ਕੰਮ ਨਹੀਂ ਕਰ ਰਹੀ। ਕਿਰਪਾ ਕਰਕੇ NativeGuide ਐਪ ਵਿੱਚ ਇਸ ਦੀ ਜਾਂਚ ਕਰੋ।",
        ApiError.NO_CREDITS to "ਤੁਹਾਡੀ Sarvam ਕੁੰਜੀ ਵਿੱਚ ਕੋਈ ਕ੍ਰੈਡਿਟ ਬਾਕੀ ਨਹੀਂ। ਕਿਰਪਾ ਕਰਕੇ ਕ੍ਰੈਡਿਟ ਜੋੜੋ, ਫਿਰ ਦੁਬਾਰਾ ਕੋਸ਼ਿਸ਼ ਕਰੋ।",
        ApiError.RATE_LIMITED to "ਬਹੁਤ ਜ਼ਿਆਦਾ ਬੇਨਤੀਆਂ ਆਈਆਂ ਹਨ। ਕਿਰਪਾ ਕਰਕੇ ਇੱਕ ਮਿੰਟ ਉਡੀਕ ਕਰੋ, ਫਿਰ ਦੁਬਾਰਾ ਕੋਸ਼ਿਸ਼ ਕਰੋ।",
        ApiError.UNAUTHORIZED to "ਇਸ ਐਪ ਦਾ ਐਕਸੈਸ ਕੋਡ ਸਵੀਕਾਰ ਨਹੀਂ ਹੋਇਆ। ਕਿਰਪਾ ਕਰਕੇ ਐਪ ਦੀਆਂ ਸੈਟਿੰਗਾਂ ਜਾਂਚੋ।",
    )

    private val tamil = mapOf(
        ApiError.KEY_REQUIRED to "தயவுசெய்து NativeGuide ஆப்பில் உங்கள் Sarvam சாவியைச் சேர்க்கவும்.",
        ApiError.KEY_INVALID to "உங்கள் Sarvam சாவி வேலை செய்யவில்லை. தயவுசெய்து NativeGuide ஆப்பில் அதைச் சரிபார்க்கவும்.",
        ApiError.NO_CREDITS to "உங்கள் Sarvam சாவியில் கிரெடிட் எதுவும் மீதமில்லை. தயவுசெய்து கிரெடிட் சேர்த்து மீண்டும் முயலவும்.",
        ApiError.RATE_LIMITED to "அதிகமான கோரிக்கைகள் வந்துள்ளன. தயவுசெய்து ஒரு நிமிடம் காத்திருந்து மீண்டும் முயலவும்.",
        ApiError.UNAUTHORIZED to "இந்த ஆப்பின் அணுகல் குறியீடு ஏற்கப்படவில்லை. தயவுசெய்து ஆப் அமைப்புகளைச் சரிபார்க்கவும்.",
    )

    private val telugu = mapOf(
        ApiError.KEY_REQUIRED to "దయచేసి NativeGuide యాప్‌లో మీ Sarvam కీని జోడించండి.",
        ApiError.KEY_INVALID to "మీ Sarvam కీ పని చేయడం లేదు. దయచేసి NativeGuide యాప్‌లో దాన్ని తనిఖీ చేయండి.",
        ApiError.NO_CREDITS to "మీ Sarvam కీలో క్రెడిట్‌లు ఏవీ మిగలలేదు. దయచేసి క్రెడిట్‌లు జోడించి, మళ్లీ ప్రయత్నించండి.",
        ApiError.RATE_LIMITED to "చాలా ఎక్కువ అభ్యర్థనలు వచ్చాయి. దయచేసి ఒక నిమిషం ఆగి, మళ్లీ ప్రయత్నించండి.",
        ApiError.UNAUTHORIZED to "ఈ యాప్ యాక్సెస్ కోడ్ అంగీకరించబడలేదు. దయచేసి యాప్ సెట్టింగ్‌లను తనిఖీ చేయండి.",
    )

    fun forLanguage(language: Language, error: ApiError): String = when (language) {
        Language.HI -> hindi[error]
        Language.KN -> kannada[error]
        Language.BN -> bengali[error]
        Language.GU -> gujarati[error]
        Language.ML -> malayalam[error]
        Language.MR -> marathi[error]
        Language.OD -> odia[error]
        Language.PA -> punjabi[error]
        Language.TA -> tamil[error]
        Language.TE -> telugu[error]
        Language.EN -> null
    } ?: english[error] ?: error.message
}
