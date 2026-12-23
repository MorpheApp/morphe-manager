/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.translation

import app.morphe.manager.util.AppLocale
import app.morphe.manager.util.TRADITIONAL_CHINESE_REGIONS
import java.util.Locale

/** Translates into the app language, or into the device one while the app is in English. */
const val AUTOMATIC_TRANSLATION = "auto"

// Asked for with every text on screen, so the tags are parsed once
private val APP_LANGUAGES = AppLocale.translations.mapTo(HashSet()) { Locale.forLanguageTag(it).language }

/** App languages that Google Translate files under a different code. */
private val LANGUAGE_ALIASES = mapOf(
    "fil" to "tl",
    "nb" to "no",
    "kmr" to "ku"
)

/**
 * The Google Translate code of the language to translate into, or null when that is English, which
 * the content is written in.
 *
 * @param chosen A BCP 47 tag, or [AUTOMATIC_TRANSLATION] to go by the locales.
 * @param appLocale The language picked for the app, null while it follows the device.
 * @param deviceLocales The languages of the device in the order the user prefers them.
 */
fun translationLanguage(chosen: String, appLocale: Locale?, deviceLocales: List<Locale>): String? =
    if (chosen == AUTOMATIC_TRANSLATION) {
        (listOfNotNull(appLocale) + deviceLocales).firstNotNullOfOrNull(::translatorCode)
    } else {
        AppLocale.toLocale(chosen)?.let(::translatorCode)
    }

/** What Google Translate calls the language of [locale], or null for English and languages the app is not in. */
private fun translatorCode(locale: Locale): String? {
    if (locale.language !in APP_LANGUAGES) return null

    // The tag carries the current ISO codes, where Locale.language keeps the legacy ones
    val language = locale.toLanguageTag().substringBefore('-').let { LANGUAGE_ALIASES[it] ?: it }
    return when (language) {
        AppLocale.ENGLISH -> null
        // Google Translate tells the two Chinese scripts and the two Portuguese norms apart by region
        "zh" -> if (locale.script == "Hant" || locale.country in TRADITIONAL_CHINESE_REGIONS) "zh-TW" else "zh-CN"
        "pt" -> if (locale.country == "PT") "pt-PT" else "pt"
        else -> language
    }
}
