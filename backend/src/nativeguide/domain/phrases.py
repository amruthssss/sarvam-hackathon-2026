"""Fixed lines spoken without a model call, pre-synthesised to speech at startup."""

from enum import StrEnum

from nativeguide.domain.models import Language


class PhraseKey(StrEnum):
    REFUSED = "refused"
    USER_INPUT = "user_input"
    CANNOT_SEE = "cannot_see"
    NEED_USER = "need_user"
    WELL_DONE = "well_done"
    TASK_DONE = "task_done"
    GOAL_WITHHELD = "goal_withheld"
    STEP_CAP = "step_cap"
    TRY_ALONE = "try_alone"
    ON_IT = "on_it"
    I_HEARD = "i_heard"
    ONE_MOMENT = "one_moment"
    CANT_SEE_HERE = "cant_see_here"
    TYPE_YOURSELF = "type_yourself"
    TAP_WHEN_READY = "tap_when_ready"
    """Added to the planner's own cannot_see line, said as need_user (review ANS-PAR, m-4)."""
    THANK_YOU = "thank_you"
    """Ends every task_done, after every check of its words (with_closing); never said alone."""


ENGLISH: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "For your safety, I don't guide inside banking or payment apps. "
        "Please ask someone you trust."
    ),
    PhraseKey.USER_INPUT: "Please type it yourself. I will wait.",
    PhraseKey.CANNOT_SEE: ("I can't read this screen yet. Please wait a moment and tap me again."),
    PhraseKey.NEED_USER: ("I'm not sure about the next step. Can you tell me what you see?"),
    PhraseKey.WELL_DONE: "Well done.",
    PhraseKey.TASK_DONE: "All done. Well done!",
    PhraseKey.GOAL_WITHHELD: (
        "For your safety, I did not keep that. Please say only what you want to do."
    ),
    PhraseKey.STEP_CAP: (
        "This is taking many steps. Let's start again: tap me and tell me your task."
    ),
    PhraseKey.TRY_ALONE: "Next time, try it yourself; tap the bubble if you need me.",
    PhraseKey.ON_IT: "Okay. I'm looking at your screen.",
    PhraseKey.I_HEARD: "I heard: {transcript}. Is that right?",
    PhraseKey.ONE_MOMENT: "One moment.",
    PhraseKey.CANT_SEE_HERE: "I'm not sure. I can't identify the correct option on this screen.",
    PhraseKey.TYPE_YOURSELF: "Please type it yourself. I will wait.",
    PhraseKey.TAP_WHEN_READY: "Tap me when it's ready.",
    PhraseKey.THANK_YOU: "Thank you for using NativeGuide!",
}
"""Source texts; every other language's table is translated from these."""

# translation: unreviewed
_KANNADA: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "ನಿಮ್ಮ ಸುರಕ್ಷತೆಗಾಗಿ, ಬ್ಯಾಂಕ್ ಅಥವಾ ಹಣ ಪಾವತಿಯ ಆ್ಯಪ್ ಒಳಗೆ ನಾನು ದಾರಿ ತೋರಿಸುವುದಿಲ್ಲ. ದಯವಿಟ್ಟು ನೀವು ನಂಬುವವರನ್ನು ಕೇಳಿ."
    ),
    PhraseKey.USER_INPUT: "ದಯವಿಟ್ಟು ನೀವೇ ಟೈಪ್ ಮಾಡಿ. ನಾನು ಕಾಯುತ್ತೇನೆ.",
    PhraseKey.CANNOT_SEE: ("ಈ ಸ್ಕ್ರೀನ್ ಅನ್ನು ನನಗೆ ಇನ್ನೂ ಓದಲು ಆಗುತ್ತಿಲ್ಲ. ದಯವಿಟ್ಟು ಸ್ವಲ್ಪ ಕಾದು, ನನ್ನನ್ನು ಮತ್ತೆ ಒತ್ತಿ."),
    PhraseKey.NEED_USER: ("ಮುಂದೆ ಏನು ಮಾಡಬೇಕು ಎಂದು ನನಗೆ ಖಚಿತವಿಲ್ಲ. ನಿಮಗೆ ಏನು ಕಾಣಿಸುತ್ತಿದೆ ಎಂದು ಹೇಳುತ್ತೀರಾ?"),
    PhraseKey.WELL_DONE: "ತುಂಬಾ ಚೆನ್ನಾಗಿ ಮಾಡಿದಿರಿ.",
    PhraseKey.TASK_DONE: "ಎಲ್ಲಾ ಮುಗಿಯಿತು. ತುಂಬಾ ಚೆನ್ನಾಗಿ ಮಾಡಿದಿರಿ!",
    PhraseKey.GOAL_WITHHELD: (
        "ನಿಮ್ಮ ಸುರಕ್ಷತೆಗಾಗಿ ನಾನು ಅದನ್ನು ಇಟ್ಟುಕೊಂಡಿಲ್ಲ. ದಯವಿಟ್ಟು ನೀವು ಏನು ಮಾಡಬೇಕು ಎಂಬುದನ್ನು ಮಾತ್ರ ಹೇಳಿ."
    ),
    PhraseKey.STEP_CAP: ("ಇದಕ್ಕೆ ತುಂಬಾ ಹಂತಗಳು ಆಗುತ್ತಿವೆ. ಮತ್ತೆ ಶುರು ಮಾಡೋಣ: ನನ್ನನ್ನು ಒತ್ತಿ, ನಿಮ್ಮ ಕೆಲಸವನ್ನು ಹೇಳಿ."),
    PhraseKey.TRY_ALONE: "ಮುಂದಿನ ಬಾರಿ ನೀವೇ ಪ್ರಯತ್ನಿಸಿ; ಸಹಾಯ ಬೇಕಾದರೆ ಬಬಲ್ ಮೇಲೆ ಟ್ಯಾಪ್ ಮಾಡಿ.",
    PhraseKey.ON_IT: "ಸರಿ. ನಿಮ್ಮ ಸ್ಕ್ರೀನ್ ನೋಡುತ್ತಿದ್ದೇನೆ.",
    PhraseKey.I_HEARD: "ನನಗೆ ಕೇಳಿಸಿದ್ದು: {transcript}. ಇದು ಸರಿಯೇ?",
    PhraseKey.ONE_MOMENT: "ಒಂದು ಕ್ಷಣ.",
    PhraseKey.CANT_SEE_HERE: "ನನಗೆ ಖಚಿತವಿಲ್ಲ. ಈ ಸ್ಕ್ರೀನ್ ಮೇಲೆ ಸರಿಯಾದ ಆಯ್ಕೆಯನ್ನು ಗುರುತಿಸಲು ಆಗುತ್ತಿಲ್ಲ.",
    PhraseKey.TYPE_YOURSELF: "ದಯವಿಟ್ಟು ನೀವೇ ಟೈಪ್ ಮಾಡಿ. ನಾನು ಕಾಯುತ್ತೇನೆ.",
    PhraseKey.TAP_WHEN_READY: "ಸಿದ್ಧವಾದಾಗ ನನ್ನನ್ನು ಒತ್ತಿ.",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "ನೇಟಿವ್ ಗೈಡ್ ಬಳಸಿದ್ದಕ್ಕೆ ಧನ್ಯವಾದಗಳು!",
}

# translation: unreviewed
# Worded to avoid first-person verb gender, since the speaker voice is configurable.
_HINDI: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "आपकी सुरक्षा के लिए, मुझे बैंक या पेमेंट वाले ऐप के अंदर रास्ता बताने की अनुमति नहीं है। "
        "कृपया किसी भरोसेमंद व्यक्ति से पूछिए।"
    ),
    PhraseKey.USER_INPUT: "कृपया इसे आप खुद टाइप कीजिए। तब तक इंतज़ार रहेगा।",
    PhraseKey.CANNOT_SEE: ("अभी यह स्क्रीन पढ़ी नहीं जा रही है। कृपया थोड़ा रुकिए और मुझे फिर से दबाइए।"),
    PhraseKey.NEED_USER: (
        "अगला कदम क्या है, यह मुझे पक्का नहीं पता। क्या आप बता सकते हैं कि आपको क्या दिख रहा है?"
    ),
    PhraseKey.WELL_DONE: "बहुत बढ़िया।",
    PhraseKey.TASK_DONE: "सब हो गया। बहुत बढ़िया!",
    PhraseKey.GOAL_WITHHELD: (
        "आपकी सुरक्षा के लिए मैंने वह नहीं रखा। कृपया सिर्फ़ बताइए कि आप क्या करना चाहते हैं।"
    ),
    PhraseKey.STEP_CAP: (
        "इसमें बहुत सारे कदम हो रहे हैं। चलिए फिर से शुरू करते हैं: मुझे दबाइए और अपना काम बताइए।"
    ),
    PhraseKey.TRY_ALONE: "अगली बार इसे खुद करके देखें; ज़रूरत हो तो बबल पर टैप करें।",
    PhraseKey.ON_IT: "ठीक है। अब आपकी स्क्रीन देखी जा रही है।",
    PhraseKey.I_HEARD: "सुनाई दिया: {transcript}. क्या यह सही है?",
    PhraseKey.ONE_MOMENT: "एक पल रुकिए।",
    PhraseKey.CANT_SEE_HERE: "मुझे पक्का नहीं पता। इस स्क्रीन पर सही विकल्प पहचान में नहीं आ रहा है।",
    PhraseKey.TYPE_YOURSELF: "कृपया इसे आप खुद टाइप कीजिए। तब तक इंतज़ार रहेगा।",
    PhraseKey.TAP_WHEN_READY: "तैयार होने पर मुझे दबाइए।",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "नेटिवगाइड इस्तेमाल करने के लिए धन्यवाद!",
}

# machine translation, native review pending
_BENGALI: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "আপনার নিরাপত্তার জন্য, আমি ব্যাঙ্কিং বা পেমেন্ট অ্যাপের ভিতরে গাইড করি না। অনুগ্রহ করে "
        "আপনার পরিচিত কাউকে জিজ্ঞাসা করুন।"
    ),
    PhraseKey.USER_INPUT: "অনুগ্রহ করে আপনি নিজেই টাইপ করুন। আমি অপেক্ষা করব।",
    PhraseKey.CANNOT_SEE: (
        "আমি এখনও এই স্ক্রিনটি পড়তে পারছি না। অনুগ্রহ করে কিছুক্ষণ অপেক্ষা করুন এবং আমাকে আবার ট্যাপ করুন।"
    ),
    PhraseKey.NEED_USER: (
        "আমি পরবর্তী পদক্ষেপ সম্পর্কে নিশ্চিত নই। আপনি কি আমাকে বলতে পারেন আপনি কী দেখছেন?"
    ),
    PhraseKey.WELL_DONE: "সাবাশ।",
    PhraseKey.TASK_DONE: "সব কাজ শেষ। খুব ভালো!",
    PhraseKey.GOAL_WITHHELD: ("আপনার নিরাপত্তার জন্য, আমি ওটা রাখিনি। আপনি কী করতে চান, শুধু সেটা বলুন।"),
    PhraseKey.STEP_CAP: ("এটা অনেকগুলো ধাপ নিচ্ছে। চলো আবার শুরু করি: আমাকে ট্যাপ করো এবং তোমার কাজটা বলো।"),
    PhraseKey.TRY_ALONE: "পরের বার নিজে চেষ্টা করে দেখবেন; দরকার হলে বুদবুদটাতে টোকা দেবেন।",
    PhraseKey.ON_IT: "ঠিক আছে। আমি আপনার স্ক্রিনের দিকে তাকিয়ে আছি।",
    PhraseKey.I_HEARD: "আমি শুনেছি: {transcript}। তাই নাকি?",
    PhraseKey.ONE_MOMENT: "একটু দাঁড়ান।",
    PhraseKey.CANT_SEE_HERE: "আমি নিশ্চিত নই। আমি এই স্ক্রিনে সঠিক বিকল্পটি সনাক্ত করতে পারছি না।",
    PhraseKey.TYPE_YOURSELF: "অনুগ্রহ করে আপনি নিজেই টাইপ করুন। আমি অপেক্ষা করব।",
    PhraseKey.TAP_WHEN_READY: "প্রস্তুত হয়ে গেলে আমাকে ট্যাপ করো।",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "নেটিভগাইড ব্যবহার করার জন্য ধন্যবাদ!",
}

# machine translation, native review pending
_GUJARATI: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "તમારી સલામતી માટે, હું બેંકિંગ અથવા પેમેન્ટ એપ્લિકેશન્સમાં માર્ગદર્શન આપતી નથી. કૃપા "
        "કરીને તમે જેના પર વિશ્વાસ કરો છો તેને પૂછો."
    ),
    PhraseKey.USER_INPUT: "કૃપા કરીને તે જાતે જ લખો. હું રાહ જોઈશ.",
    PhraseKey.CANNOT_SEE: (
        "હું હજી આ સ્ક્રીન વાંચી શકતી નથી. કૃપા કરીને થોડીવાર રાહ જુઓ અને મને ફરીથી ટેપ કરો."
    ),
    PhraseKey.NEED_USER: ("મને આગળના પગલા વિશે ખાતરી નથી. શું તમે મને કહી શકો છો કે તમને શું દેખાય છે?"),
    PhraseKey.WELL_DONE: "શાબાશ.",
    PhraseKey.TASK_DONE: "બધું થઈ ગયું. ખૂબ સરસ!",
    PhraseKey.GOAL_WITHHELD: (
        "તમારી સલામતી માટે, મેં તે રાખ્યું નથી. કૃપા કરીને ફક્ત તમે શું કરવા માંગો છો તે જ કહો."
    ),
    PhraseKey.STEP_CAP: ("આ ઘણાં પગલાં લઈ રહી છે. ચાલો ફરીથી શરૂ કરીએ: મને ટેપ કરો અને તમારું કાર્ય કહો."),
    PhraseKey.TRY_ALONE: "આગલી વખતે, જાતે જ પ્રયાસ કરો; જો તમને મારી જરૂર હોય તો પરપોટાને ટેપ કરો.",
    PhraseKey.ON_IT: "ઠીક છે. હું તમારી સ્ક્રીન જોઈ રહી છું.",
    PhraseKey.I_HEARD: "મેં સાંભળ્યું: {transcript}. શું તે સાચું છે?",
    PhraseKey.ONE_MOMENT: "એક ક્ષણ.",
    PhraseKey.CANT_SEE_HERE: "મને ખાતરી નથી. હું આ સ્ક્રીન પર યોગ્ય વિકલ્પને ઓળખી શકતી નથી.",
    PhraseKey.TYPE_YOURSELF: "કૃપા કરીને તે જાતે જ લખો. હું રાહ જોઈશ.",
    PhraseKey.TAP_WHEN_READY: "જ્યારે તે તૈયાર થઈ જાય ત્યારે મને ટેપ કરો.",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "નેટિવગાઇડ વાપરવા બદલ આભાર!",
}

# machine translation, native review pending
_MALAYALAM: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "നിങ്ങളുടെ സുരക്ഷയ്ക്കായി, ഞാൻ ബാങ്കിംഗ് അല്ലെങ്കിൽ പേയ്മെന്റ് ആപ്പുകൾക്കുള്ളിൽ ഗൈഡ് "
        "ചെയ്യുന്നില്ല. ദയവായി നിങ്ങൾക്ക് വിശ്വസ്തയായ ഒരാളോട് ചോദിക്കുക."
    ),
    PhraseKey.USER_INPUT: "ദയവായി ഇത് സ്വയം ടൈപ്പ് ചെയ്യുക. ഞാൻ കാത്തിരിക്കാം.",
    PhraseKey.CANNOT_SEE: ("എനിക്ക് ഈ സ്ക്രീൻ വായിക്കാൻ കഴിയില്ല. ദയവായി ഒന്നു കാത്തിരുന്ന് എന്നെ വീണ്ടും ടാപ്പ് ചെയ്യുക."),
    PhraseKey.NEED_USER: ("അടുത്ത പടിയെക്കുറിച്ച് എനിക്ക് ഉറപ്പില്ല. നിങ്ങൾ എന്താണ് കാണുന്നതെന്ന് പറയാമോ?"),
    PhraseKey.WELL_DONE: "നന്നായി ചെയ്തു.",
    PhraseKey.TASK_DONE: "എല്ലാം പൂർത്തിയായി. നന്നായി ചെയ്തു!",
    PhraseKey.GOAL_WITHHELD: (
        "നിങ്ങളുടെ സുരക്ഷയ്ക്കായി, ഞാൻ അത് സൂക്ഷിച്ചില്ല. നിങ്ങൾ എന്താണ് ചെയ്യാൻ ആഗ്രഹിക്കുന്നതെന്ന് മാത്രം പറയുക."
    ),
    PhraseKey.STEP_CAP: (
        "ഇത് പല സ്റ്റെപ്പുകളും എടുക്കുന്നുണ്ട്. നമുക്ക് വീണ്ടും തുടങ്ങാം: എന്നെ ടാപ്പ് ചെയ്ത് നിങ്ങളുടെ ടാസ്ക് പറയൂ."
    ),
    PhraseKey.TRY_ALONE: (
        "അടുത്ത തവണ, സ്വയം പരീക്ഷിച്ചുനോക്കൂ; ആവശ്യമെങ്കിൽ എന്നെ വിളിക്കാനായി ബബിളിൽ ടാപ്പ് ചെയ്യുക."
    ),
    PhraseKey.ON_IT: "ശരി. ഞാൻ നിങ്ങളുടെ സ്ക്രീനിൽ നോക്കുകയാണ്.",
    PhraseKey.I_HEARD: "ഞാനത് കേട്ടു: {transcript}. ശരിയാണോ?",
    PhraseKey.ONE_MOMENT: "ഒരു നിമിഷം.",
    PhraseKey.CANT_SEE_HERE: ("എനിക്ക് ഉറപ്പില്ല. ഈ സ്ക്രീനിൽ ശരിയായ ഓപ്ഷൻ കണ്ടെത്താൻ എനിക്ക് കഴിയുന്നില്ല."),
    PhraseKey.TYPE_YOURSELF: "ദയവായി ഇത് സ്വയം ടൈപ്പ് ചെയ്യുക. ഞാൻ കാത്തിരിക്കാം.",
    PhraseKey.TAP_WHEN_READY: "തയ്യാറാകുമ്പോൾ എന്നെ ടാപ്പ് ചെയ്യുക.",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "നേറ്റീവ്ഗൈഡ് ഉപയോഗിച്ചതിന് നന്ദി!",
}

# machine translation, native review pending
_MARATHI: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "तुमच्या सुरक्षिततेसाठी, मी बँकिंग किंवा पेमेंट ॲप्समध्ये मार्गदर्शन करत नाही. कृपया "
        "तुम्ही ज्याच्यावर विश्वास ठेवता अशा कोणालातरी विचारा."
    ),
    PhraseKey.USER_INPUT: "कृपया ते स्वतःच टाइप करा. मी वाट पाहीन.",
    PhraseKey.CANNOT_SEE: ("मला हे स्क्रीन अजून वाचता येत नाही. कृपया थोडा वेळ थांबा आणि मला पुन्हा टॅप करा."),
    PhraseKey.NEED_USER: ("मला पुढच्या पायरीबद्दल खात्री नाही. तुला काय दिसत आहे ते तू मला सांगू शकतेस का?"),
    PhraseKey.WELL_DONE: "शाब्बास.",
    PhraseKey.TASK_DONE: "झाले. उत्तम!",
    PhraseKey.GOAL_WITHHELD: ("तुमच्या सुरक्षिततेसाठी, मी ते ठेवले नाही. तुम्हाला काय करायचे आहे ते फक्त सांगा."),
    PhraseKey.STEP_CAP: ("हे अनेक पायऱ्या घेत आहे. आपण पुन्हा सुरुवात करूया: मला टॅप करा आणि तुमचे काम सांगा."),
    PhraseKey.TRY_ALONE: "पुढच्या वेळी, स्वतः प्रयत्न करा; गरज लागल्यास मला टॅप करा.",
    PhraseKey.ON_IT: "ठीक आहे. मी तुमची स्क्रीन बघत आहे.",
    PhraseKey.I_HEARD: "मी ऐकलं: {transcript}. ते बरोबर आहे का?",
    PhraseKey.ONE_MOMENT: "एक क्षण.",
    PhraseKey.CANT_SEE_HERE: "मला नक्की माहीत नाही. मला या स्क्रीनवर योग्य पर्याय ओळखता येत नाही.",
    PhraseKey.TYPE_YOURSELF: "कृपया ते स्वतःच टाइप करा. मी वाट पाहीन.",
    PhraseKey.TAP_WHEN_READY: "तयार झाल्यावर मला टॅप कर.",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "नेटिवगाइड वापरल्याबद्दल धन्यवाद!",
}

# machine translation, native review pending
_ODIA: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "ଆପଣଙ୍କ ସୁରକ୍ଷା ପାଇଁ, ମୁଁ ବ୍ୟାଙ୍କିଙ୍ଗ୍ କିମ୍ବା ପେମେଣ୍ଟ ଆପ୍ ଭିତରେ ଗାଇଡ୍ କରେ ନାହିଁ। ଦୟାକରି ଆପଣ ବିଶ୍ୱାସ କରୁଥିବା କାହାକୁ ପଚାରନ୍ତୁ।"
    ),
    PhraseKey.USER_INPUT: "ଦୟାକରି ଏହାକୁ ନିଜେ ଟାଇପ୍ କରନ୍ତୁ। ମୁଁ ଅପେକ୍ଷା କରିବି।",
    PhraseKey.CANNOT_SEE: (
        "ମୁଁ ଏହି ସ୍କ୍ରିନ୍ ଏପର୍ଯ୍ୟନ୍ତ ପଢ଼ିପାରୁନାହିଁ। ଦୟାକରି କିଛି ସମୟ ଅପେକ୍ଷା କରନ୍ତୁ ଏବଂ ମୋତେ ପୁଣି ଥରେ ଟ୍ୟାପ୍ କରନ୍ତୁ।"
    ),
    PhraseKey.NEED_USER: ("ମୁଁ ପରବର୍ତ୍ତୀ ପଦକ୍ଷେପ ବିଷୟରେ ନିଶ୍ଚିତ ନୁହେଁ। ତୁମେ କ'ଣ ଦେଖୁଛ ମୋତେ କହିପାରିବ କି?"),
    PhraseKey.WELL_DONE: "ବହୁତ ଭଲ କଲ।",
    PhraseKey.TASK_DONE: "ସବୁ ସରିଲା। ବହୁତ ଭଲ!",
    PhraseKey.GOAL_WITHHELD: ("ତୁମର ସୁରକ୍ଷା ପାଇଁ, ମୁଁ ତାହା ରଖି ନାହିଁ। ତୁମେ କ'ଣ କରିବାକୁ ଚାହୁଁଛ କେବଳ ତାହା କୁହ।"),
    PhraseKey.STEP_CAP: ("ଏହା ଅନେକ ପଦକ୍ଷେପ ନେଉଛି । ଆସ ପୁଣି ଆରମ୍ଭ କରିବା: ମୋତେ ଟ୍ୟାପ୍ କର ଏବଂ ତୁମର କାର୍ଯ୍ୟ କ'ଣ କୁହ ।"),
    PhraseKey.TRY_ALONE: ("ପରବର୍ତ୍ତୀ ଥର, ନିଜେ ଚେଷ୍ଟା କର; ଯଦି ତୁମକୁ ମୋର ଆବଶ୍ୟକତା ପଡେ, ତେବେ ବବଲ୍ ଉପରେ ଟ୍ୟାପ୍ କର।"),
    PhraseKey.ON_IT: "ଓକେ। ମୁଁ ତୁମର ସ୍କ୍ରିନ୍ ଦେଖୁଛି।",
    PhraseKey.I_HEARD: "ମୁଁ ଶୁଣିଲି: {transcript}। ତାହା ଠିକ୍ କି?",
    PhraseKey.ONE_MOMENT: "ଏକ ମୁହୂର୍ତ୍ତ।",
    PhraseKey.CANT_SEE_HERE: ("ମୁଁ ନିଶ୍ଚିତ ନୁହେଁ। ମୁଁ ଏହି ସ୍କ୍ରିନରେ ସଠିକ୍ ବିକଳ୍ପ ଚିହ୍ନଟ କରିପାରୁନାହିଁ।"),
    PhraseKey.TYPE_YOURSELF: "ଦୟାକରି ଏହାକୁ ନିଜେ ଟାଇପ୍ କରନ୍ତୁ। ମୁଁ ଅପେକ୍ଷା କରିବି।",
    PhraseKey.TAP_WHEN_READY: "ପ୍ରସ୍ତୁତ ହେବା ପରେ ମୋତେ ଟ୍ୟାପ୍ କରନ୍ତୁ।",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "ନେଟିଭଗାଇଡ୍ ବ୍ୟବହାର କରିଥିବାରୁ ଧନ୍ୟବାଦ!",
}

# machine translation, native review pending
_PUNJABI: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "ਤੁਹਾਡੀ ਸੁਰੱਖਿਆ ਲਈ, ਮੈਂ ਬੈਂਕਿੰਗ ਜਾਂ ਭੁਗਤਾਨ ਐਪਾਂ ਦੇ ਅੰਦਰ ਮਾਰਗਦਰਸ਼ਨ ਨਹੀਂ ਕਰਦੀ। ਕਿਰਪਾ ਕਰਕੇ "
        "ਕਿਸੇ ਅਜਿਹੀ ਔਰਤ ਨੂੰ ਪੁੱਛੋ ਜਿਸ 'ਤੇ ਤੁਸੀਂ ਭਰੋਸਾ ਕਰਦੇ ਹੋ।"
    ),
    PhraseKey.USER_INPUT: "ਕਿਰਪਾ ਕਰਕੇ ਇਸਨੂੰ ਖੁਦ ਟਾਈਪ ਕਰੋ। ਮੈਂ ਉਡੀਕ ਕਰਾਂਗੀ।",
    PhraseKey.CANNOT_SEE: (
        "ਮੈਂ ਅਜੇ ਇਹ ਸਕਰੀਨ ਨਹੀਂ ਪੜ੍ਹ ਸਕਦੀ। ਕਿਰਪਾ ਕਰਕੇ ਥੋੜ੍ਹਾ ਇੰਤਜ਼ਾਰ ਕਰੋ ਅਤੇ ਮੈਨੂੰ ਦੁਬਾਰਾ ਟੈਪ ਕਰੋ।"
    ),
    PhraseKey.NEED_USER: ("ਮੈਨੂੰ ਅਗਲੇ ਕਦਮ ਬਾਰੇ ਪੱਕਾ ਨਹੀਂ ਹੈ। ਕੀ ਤੁਸੀਂ ਮੈਨੂੰ ਦੱਸ ਸਕਦੇ ਹੋ ਕਿ ਤੁਹਾਨੂੰ ਕੀ ਦਿਖਾਈ ਦਿੰਦਾ ਹੈ?"),
    PhraseKey.WELL_DONE: "ਸ਼ਾਬਾਸ਼।",
    PhraseKey.TASK_DONE: "ਸਾਰਾ ਕੰਮ ਹੋ ਗਿਆ। ਬਹੁਤ ਵਧੀਆ!",
    PhraseKey.GOAL_WITHHELD: (
        "ਤੁਹਾਡੀ ਸੁਰੱਖਿਆ ਲਈ, ਮੈਂ ਉਹ ਨਹੀਂ ਰੱਖਿਆ। ਕਿਰਪਾ ਕਰਕੇ ਸਿਰਫ਼ ਉਹੀ ਕਹੋ ਜੋ ਤੁਸੀਂ ਕਰਨਾ ਚਾਹੁੰਦੇ ਹੋ।"
    ),
    PhraseKey.STEP_CAP: ("ਇਹ ਬਹੁਤ ਸਾਰੇ ਕਦਮ ਲੈ ਰਿਹਾ ਹੈ। ਆਓ ਦੁਬਾਰਾ ਸ਼ੁਰੂ ਕਰੀਏ: ਮੈਨੂੰ ਟੈਪ ਕਰੋ ਅਤੇ ਮੈਨੂੰ ਆਪਣਾ ਕੰਮ ਦੱਸੋ।"),
    PhraseKey.TRY_ALONE: ("ਅਗਲੀ ਵਾਰ, ਇਸਨੂੰ ਖੁਦ ਅਜ਼ਮਾਓ; ਜੇ ਤੁਹਾਨੂੰ ਮੇਰੀ ਲੋੜ ਹੋਵੇ ਤਾਂ ਬੁਲਬੁਲੇ 'ਤੇ ਟੈਪ ਕਰੋ।"),
    PhraseKey.ON_IT: "ਠੀਕ ਹੈ। ਮੈਂ ਤੁਹਾਡੀ ਸਕਰੀਨ ਵੇਖ ਰਹੀ ਹਾਂ।",
    PhraseKey.I_HEARD: "ਮੈਂ ਸੁਣਿਆ: {transcript}. ਕੀ ਇਹ ਠੀਕ ਹੈ?",
    PhraseKey.ONE_MOMENT: "ਇੱਕ ਪਲ।",
    PhraseKey.CANT_SEE_HERE: ("ਮੈਨੂੰ ਯਕੀਨ ਨਹੀਂ ਹੈ। ਮੈਂ ਇਸ ਸਕ੍ਰੀਨ 'ਤੇ ਸਹੀ ਵਿਕਲਪ ਦੀ ਪਛਾਣ ਨਹੀਂ ਕਰ ਸਕਦੀ।"),
    PhraseKey.TYPE_YOURSELF: "ਕਿਰਪਾ ਕਰਕੇ ਇਸਨੂੰ ਖੁਦ ਟਾਈਪ ਕਰੋ। ਮੈਂ ਉਡੀਕ ਕਰਾਂਗੀ।",
    PhraseKey.TAP_WHEN_READY: "ਜਦੋਂ ਇਹ ਤਿਆਰ ਹੋ ਜਾਵੇ ਤਾਂ ਮੈਨੂੰ ਟੈਪ ਕਰੋ।",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "ਨੇਟਿਵਗਾਈਡ ਵਰਤਣ ਲਈ ਧੰਨਵਾਦ!",
}

# machine translation, native review pending
_TAMIL: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "உன் பாதுகாப்பிற்காக, நான் வங்கி அல்லது கட்டண பயன்பாடுகளுக்குள் வழிகாட்ட மாட்டேன். "
        "தயவுசெய்து நீ நம்பும் ஒருவரிடம் கேள்."
    ),
    PhraseKey.USER_INPUT: "தயவுசெய்து நீங்களே தட்டச்சு செய்யுங்கள். நான் காத்திருப்பேன்.",
    PhraseKey.CANNOT_SEE: (
        "என்னால் இன்னும் இந்த திரையைப் படிக்க முடியவில்லை. தயவுசெய்து ஒரு நிமிடம் காத்திருந்து என்னை மீண்டும் தட்டவும்."
    ),
    PhraseKey.NEED_USER: (
        "அடுத்த கட்டத்தைப் பற்றி எனக்குத் தெரியவில்லை. நீங்கள் என்ன பார்க்கிறீர்கள் என்று சொல்ல முடியுமா?"
    ),
    PhraseKey.WELL_DONE: "நல்லது.",
    PhraseKey.TASK_DONE: "எல்லாம் முடிந்தது. நன்றாக செய்தாய்!",
    PhraseKey.GOAL_WITHHELD: (
        "உன் பாதுகாப்பிற்காக, நான் அதை வைத்திருக்கவில்லை. நீ என்ன செய்ய விரும்புகிறாயோ அதை மட்டும் சொல்."
    ),
    PhraseKey.STEP_CAP: ("இது நிறைய படிகளை எடுக்கிறது. மீண்டும் ஆரம்பிக்கலாம்: என்னை தட்டி உன் வேலையைச் சொல்."),
    PhraseKey.TRY_ALONE: (
        "அடுத்த முறை நீங்களே முயற்சி செய்து பாருங்கள்; உங்களுக்கு நான் தேவைப்பட்டால் குமிழியைத் தட்டவும்."
    ),
    PhraseKey.ON_IT: "சரி. நான் உங்கள் திரையைப் பார்க்கிறேன்.",
    PhraseKey.I_HEARD: "நான் கேள்விப்பட்டேன்: {transcript}. அது சரியா?",
    PhraseKey.ONE_MOMENT: "ஒரு நிமிடம்.",
    PhraseKey.CANT_SEE_HERE: (
        "எனக்குத் தெரியவில்லை. இந்தத் திரையில் சரியான விருப்பத்தை என்னால் அடையாளம் காண முடியவில்லை."
    ),
    PhraseKey.TYPE_YOURSELF: "தயவுசெய்து நீங்களே தட்டச்சு செய்யுங்கள். நான் காத்திருப்பேன்.",
    PhraseKey.TAP_WHEN_READY: "தயாரானதும் என்னை தட்டுங்கள்.",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "நேட்டிவ்கைடு பயன்படுத்தியதற்கு நன்றி!",
}

# machine translation, native review pending
_TELUGU: dict[PhraseKey, str] = {
    PhraseKey.REFUSED: (
        "మీ భద్రత కోసం, నేను బ్యాంకింగ్ లేదా చెల్లింపు యాప్లలో మార్గనిర్దేశం చేయను. దయచేసి మీరు నమ్మే వ్యక్తిని అడగండి."
    ),
    PhraseKey.USER_INPUT: "దయచేసి మీరే టైప్ చేయండి. నేను వేచి ఉంటాను.",
    PhraseKey.CANNOT_SEE: ("నేను ఇంకా ఈ స్క్రీన్ను చదవలేను. దయచేసి కొంచెం సేపు వేచి ఉండి, నన్ను మళ్ళీ నొక్కండి."),
    PhraseKey.NEED_USER: ("తదుపరి అడుగు గురించి నాకు ఖచ్చితంగా తెలియదు. నీకు ఏమి కనిపిస్తుందో చెప్పగలవా?"),
    PhraseKey.WELL_DONE: "చాలా బాగుంది.",
    PhraseKey.TASK_DONE: "అయిపోయింది. చాలా బాగా చేసావు!",
    PhraseKey.GOAL_WITHHELD: ("మీ భద్రత కోసం, నేను అది ఉంచుకోలేదు. మీరు ఏమి చేయాలనుకుంటున్నారో మాత్రమే చెప్పండి."),
    PhraseKey.STEP_CAP: ("ఇది చాలా దశలు తీసుకుంటోంది. మళ్ళీ ప్రారంభిద్దాం: నన్ను నొక్కి, నీ పని ఏమిటో చెప్పు."),
    PhraseKey.TRY_ALONE: "తదుపరిసారి, మీరే ప్రయత్నించండి; మీకు నేను అవసరమైతే బుడగను నొక్కండి.",
    PhraseKey.ON_IT: "సరే. నేను మీ స్క్రీన్ చూస్తున్నాను.",
    PhraseKey.I_HEARD: "నేను విన్నాను: {transcript}. అది నిజమేనా?",
    PhraseKey.ONE_MOMENT: "ఒక్క నిమిషం.",
    PhraseKey.CANT_SEE_HERE: "నాకు ఖచ్చితంగా తెలియదు. ఈ స్క్రీన్పై సరైన ఎంపికను నేను గుర్తించలేను.",
    PhraseKey.TYPE_YOURSELF: "దయచేసి మీరే టైప్ చేయండి. నేను వేచి ఉంటాను.",
    PhraseKey.TAP_WHEN_READY: "సిద్ధమైనప్పుడు నన్ను నొక్కండి.",
    # machine translation (29 Dec, v2-F), native review pending; the name transliterated
    PhraseKey.THANK_YOU: "నేటివ్ గైడ్ ఉపయోగించినందుకు ధన్యవాదాలు!",
}

# L-BE (29 Dec): the eight tables above were made once with Sarvam's own translation and the
# checks of the former run-time path (differs from English, keeps {transcript}, identified as
# the language), so every language is served from a table as English is.
_FIXED: dict[Language, dict[PhraseKey, str]] = {
    Language.EN: ENGLISH,
    Language.KN: _KANNADA,
    Language.HI: _HINDI,
    Language.BN: _BENGALI,
    Language.GU: _GUJARATI,
    Language.ML: _MALAYALAM,
    Language.MR: _MARATHI,
    Language.OD: _ODIA,
    Language.PA: _PUNJABI,
    Language.TA: _TAMIL,
    Language.TE: _TELUGU,
}


def phrase(key: PhraseKey, language: Language) -> str:
    """Return the fixed line in `language`."""
    return _FIXED[language][key]


def with_closing(text: str, language: Language) -> str:
    """`text` (a task_done's checked words) followed by the THANK_YOU line in `language`."""
    return f"{text} {phrase(PhraseKey.THANK_YOU, language)}"
