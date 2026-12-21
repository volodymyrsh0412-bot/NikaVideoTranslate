package ua.nika.vidtrans;

/** Мови: код і назва. */
final class Langs {
    private Langs() { }

    static final String[] CODES = {"en", "uk", "ru", "pl", "de", "fr", "es", "it", "pt", "tr", "cs", "be", "ro", "nl",
            "sv", "ar", "he", "hi", "zh", "ja", "ko"};
    static final String[] NAMES = {"англійська", "українська", "російська", "польська", "німецька", "французька",
            "іспанська", "італійська", "португальська", "турецька", "чеська", "білоруська", "румунська", "нідерландська",
            "шведська", "арабська", "іврит", "гінді", "китайська", "японська", "корейська"};

    static String name(String code) {
        if ("auto".equals(code)) return "визначати самій (лише через інтернет)";
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(code)) return NAMES[i];
        return code;
    }

    /** Мова для розпізнавача Android (en-US тощо). */
    static String bcp(String code) {
        switch (code) {
            case "en": return "en-US";
            case "uk": return "uk-UA";
            case "ru": return "ru-RU";
            case "pl": return "pl-PL";
            case "de": return "de-DE";
            case "fr": return "fr-FR";
            case "es": return "es-ES";
            case "it": return "it-IT";
            case "pt": return "pt-BR";
            case "tr": return "tr-TR";
            case "zh": return "zh-CN";
            case "ja": return "ja-JP";
            case "ko": return "ko-KR";
            default: return code;
        }
    }
}
