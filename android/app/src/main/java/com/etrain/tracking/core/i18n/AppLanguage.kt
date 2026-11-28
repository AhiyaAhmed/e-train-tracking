package com.etrain.tracking.core.i18n

import java.util.Locale

enum class AppLanguage(
    val tag: String,
    val nativeName: String,
    val englishName: String,
    val rtl: Boolean
) {
    ENGLISH("en", "English", "English", false),
    BENGALI("bn", "বাংলা", "Bengali", false),
    HINDI("hi", "हिन्दी", "Hindi", false),
    URDU("ur", "اردو", "Urdu", true),
    ARABIC("ar", "العربية", "Arabic", true),
    CHINESE("zh", "中文", "Chinese", false),
    JAPANESE("ja", "日本語", "Japanese", false),
    KOREAN("ko", "한국어", "Korean", false),
    FRENCH("fr", "Français", "French", false),
    GERMAN("de", "Deutsch", "German", false),
    SPANISH("es", "Español", "Spanish", false),
    PORTUGUESE("pt", "Português", "Portuguese", false),
    RUSSIAN("ru", "Русский", "Russian", false),
    ITALIAN("it", "Italiano", "Italian", false),
    TURKISH("tr", "Türkçe", "Turkish", false),
    INDONESIAN("id", "Bahasa Indonesia", "Indonesian", false),
    MALAY("ms", "Bahasa Melayu", "Malay", false),
    THAI("th", "ไทย", "Thai", false),
    VIETNAMESE("vi", "Tiếng Việt", "Vietnamese", false),
    NEPALI("ne", "नेपाली", "Nepali", false),
    SINHALA("si", "සිංහල", "Sinhala", false),
    TAMIL("ta", "தமிழ்", "Tamil", false),
    TELUGU("te", "తెలుగు", "Telugu", false),
    MARATHI("mr", "मराठी", "Marathi", false),
    PUNJABI("pa", "ਪੰਜਾਬੀ", "Punjabi", false),
    DUTCH("nl", "Nederlands", "Dutch", false),
    SWEDISH("sv", "Svenska", "Swedish", false),
    NORWEGIAN("no", "Norsk", "Norwegian", false),
    FINNISH("fi", "Suomi", "Finnish", false),
    DANISH("da", "Dansk", "Danish", false),
    POLISH("pl", "Polski", "Polish", false),
    GREEK("el", "Ελληνικά", "Greek", false),
    HEBREW("he", "עברית", "Hebrew", true),
    PERSIAN("fa", "فارسی", "Persian", true),
    SWAHILI("sw", "Kiswahili", "Swahili", false),
    HAUSA("ha", "Hausa", "Hausa", false),
    YORUBA("yo", "Yorùbá", "Yoruba", false),
    AMHARIC("am", "አማርኛ", "Amharic", false);

    val locale: Locale get() = Locale.forLanguageTag(tag)

    companion object {
        /** Best match for a device locale, falling back to English. */
        fun fromDevice(tag: String?): AppLanguage {
            if (tag.isNullOrBlank()) return ENGLISH
            val lang = tag.substringBefore('-').lowercase()
            return entries.firstOrNull { it.tag == lang } ?: ENGLISH
        }

        fun fromTag(tag: String?): AppLanguage? =
            entries.firstOrNull { it.tag == tag }
    }
}
