package com.iway1231.novoyavorivskplus

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import java.util.Locale

/** Languages of the app. Ukrainian texts are the default resources. */
internal enum class AppLanguage(val tag: String, val nativeName: String) {
    UKRAINIAN("uk", "Українська"),
    ENGLISH("en", "English"),
    POLISH("pl", "Polski");

    companion object {
        fun fromTag(tag: String?): AppLanguage? = entries.firstOrNull { it.tag == tag }

        /** The first phone language that the app has, otherwise Ukrainian. */
        fun forPhone(phoneLanguages: List<String>): AppLanguage =
            phoneLanguages.firstNotNullOfOrNull(::fromTag) ?: UKRAINIAN
    }
}

private const val PREF_LANGUAGE = "language"

/** The language chosen in the menu, or null when the app follows the phone. */
internal fun chosenLanguage(preferences: SharedPreferences): AppLanguage? =
    AppLanguage.fromTag(preferences.getString(PREF_LANGUAGE, null))

internal fun saveLanguage(preferences: SharedPreferences, language: AppLanguage?) {
    preferences.edit().putString(PREF_LANGUAGE, language?.tag).apply()
}

private fun currentLanguage(context: Context): AppLanguage {
    chosenLanguage(context.getSharedPreferences("settings", Context.MODE_PRIVATE))?.let { return it }
    val phone = Resources.getSystem().configuration.locales
    return AppLanguage.forPhone(List(phone.size()) { phone[it].language })
}

/** Changes only the language: the other fields stay as the phone sets them. */
internal fun languageConfiguration(language: AppLanguage): Configuration = Configuration().apply {
    fontScale = 0f // 0 means "not set", while the default of 1 would undo the font size of the phone
    setLocale(Locale.forLanguageTag(language.tag))
}

internal fun languageConfiguration(context: Context): Configuration = languageConfiguration(currentLanguage(context))

/** For receivers: they get a context in the phone language, not in the one chosen in the app. */
internal fun Context.inAppLanguage(): Context = createConfigurationContext(languageConfiguration(this))

/** Gives the texts to code that has no Android context, so that it can be tested on its own. */
internal fun interface Strings {
    fun get(@StringRes id: Int, vararg args: Any): String
}

internal val Context.strings: Strings
    get() = Strings { id, args -> resources.getString(id, *args) }

private val BUILDING_IN_ADDRESS = Regex("буд\\. ([^\\s,]+)")

/**
 * Addresses are saved and compared in Ukrainian, exactly as the API gives them.
 * Only the word for "building" is adapted, and only on the screen.
 */
internal fun Strings.displayAddress(address: String): String =
    BUILDING_IN_ADDRESS.replace(address) { get(R.string.building_number, it.groupValues[1]) }

private val API_TEXTS = mapOf(
    "Тимчасове припинення водопостачання" to R.string.water_outage,
    "Актуальних повідомлень про відключення води немає" to R.string.water_no_notices,
    "Очікується оновлення даних водоканалу" to R.string.water_waiting
)

/** Translates the fixed messages of the API; a message the app does not know stays as it is. */
internal fun Strings.apiText(message: String): String = API_TEXTS[message]?.let { get(it) } ?: message
