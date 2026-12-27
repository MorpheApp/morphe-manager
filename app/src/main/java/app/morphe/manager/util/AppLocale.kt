/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.view.View
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import androidx.core.text.layoutDirection
import app.morphe.manager.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * The language Morphe is shown in, picked in the app or, from Android 13 on, in the system settings.
 *
 * Android 13+ keeps the choice itself and applies it to every context of the app, the application
 * and its services included. Older versions have no notion of a per-app language, so there the
 * choice lives in [SharedPreferences], the only store readable from attachBaseContext before Koin
 * and DataStore exist, and the application resources and each activity are localized by hand.
 */
object AppLocale {
    /** Follows the device language. */
    const val SYSTEM = "system"

    /** Language of the default resources, which has no translation folder of its own. */
    const val ENGLISH = "en"

    /** Every other language Morphe is translated into, as collected from its resource folders. */
    val translations: List<String> = BuildConfig.TRANSLATIONS.asList()

    /** Whether Android applies the language by itself, recreating the activities on a change. */
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    val appliedBySystem = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private const val PREFS_NAME = "morphe_locale"
    private const val KEY_LANGUAGE = "app_language"
    private const val KEY_HANDED_TO_SYSTEM = "handed_to_system"

    private lateinit var prefs: SharedPreferences

    private val _selected = MutableStateFlow(SYSTEM)

    /** The chosen language as a BCP 47 tag, or [SYSTEM]. */
    val selected: StateFlow<String> = _selected.asStateFlow()

    /** The languages of the device in the order the user prefers them, whichever the app is in. */
    @Volatile
    var deviceLocales: List<Locale> = emptyList()
        private set

    /**
     * Loads the choice and, on Android 12 and lower, returns the resources the application should
     * serve, so that strings resolved outside an activity follow the choice too.
     */
    fun attach(base: Context): LocalizedResources? {
        prefs = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        deviceLocales = readDeviceLocales(base)

        if (appliedBySystem) {
            handToSystem(base)
            _selected.value = systemChoice(base)
            return null
        }

        val choice = normalize(prefs.getString(KEY_LANGUAGE, null))
        _selected.value = choice
        applyDefaultLocale(choice)
        return LocalizedResources(base)
    }

    /** Switches every context of the app to [code], a BCP 47 tag or [SYSTEM]. */
    fun select(context: Context, code: String) {
        val choice = normalize(code)
        if (appliedBySystem) {
            localeManager(context).applicationLocales = localeListOf(choice)
        } else {
            prefs.edit { putString(KEY_LANGUAGE, choice) }
            applyDefaultLocale(choice)
        }
        _selected.value = choice
    }

    /**
     * Picks up a change made while the process runs: a language set in the system settings on
     * Android 13+, or the default locale Android 12 and lower reset to the device language.
     */
    fun onConfigurationChanged(context: Context) {
        deviceLocales = readDeviceLocales(context)
        if (appliedBySystem) _selected.value = systemChoice(context) else applyDefaultLocale(_selected.value)
    }

    /** Adds the chosen language to [overrides], a configuration delta for a base context. */
    fun applyTo(overrides: Configuration) {
        if (appliedBySystem) return
        toLocale(_selected.value)?.let(overrides::setLocale)
    }

    /**
     * Adds to [overrides] the right-to-left layout that a right-to-left locale of [base] is missing.
     * Android 13+ resets the app language to the device one with the locale switched but the
     * layout direction of the language before left in place, until the process restarts. Only a
     * missing right-to-left direction is put back, so forcing it in developer options still works.
     */
    fun restoreLayoutDirection(base: Configuration, overrides: Configuration) {
        val locale = base.locales[0] ?: return
        if (base.layoutDirection == View.LAYOUT_DIRECTION_LTR &&
            locale.layoutDirection == View.LAYOUT_DIRECTION_RTL
        ) {
            overrides.setLayoutDirection(locale)
        }
    }

    /** The locale of [code], or null for [SYSTEM] and anything that does not name a language. */
    fun toLocale(code: String): Locale? =
        Locale.forLanguageTag(code).takeIf { code != SYSTEM && it.language.isNotEmpty() }

    // Android 13+ puts the language of the app into every configuration it hands the app
    private fun readDeviceLocales(context: Context): List<Locale> {
        val locales = if (appliedBySystem) localeManager(context).systemLocales else Resources.getSystem().configuration.locales
        return List(locales.size()) { locales[it] }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun localeManager(context: Context): LocaleManager =
        context.getSystemService(LocaleManager::class.java)

    /**
     * Earlier versions kept their own copy of the choice on every Android version. On the first
     * launch on Android 13+ that copy is handed to the system, which may not have it yet after a
     * restored backup or an update from Android 12, and dropped so that only one store is left.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun handToSystem(context: Context) {
        if (prefs.getBoolean(KEY_HANDED_TO_SYSTEM, false)) return

        val stored = normalize(prefs.getString(KEY_LANGUAGE, null))
        val manager = localeManager(context)
        if (stored != SYSTEM && manager.applicationLocales.isEmpty) {
            manager.applicationLocales = localeListOf(stored)
        }
        prefs.edit {
            remove(KEY_LANGUAGE)
            putBoolean(KEY_HANDED_TO_SYSTEM, true)
        }
    }

    /**
     * The language set for the app on Android 13+, matched to a supported code. The system
     * settings offer the default resources as "en-US", while the picker names them [ENGLISH].
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun systemChoice(context: Context): String {
        val locale = localeManager(context).applicationLocales.takeUnless { it.isEmpty }?.get(0) ?: return SYSTEM
        val supported = listOf(ENGLISH) + translations
        val tag = locale.toLanguageTag()
        return supported.find { it == tag }
            ?: supported.find { toLocale(it)?.language == locale.language }
            ?: tag
    }

    /**
     * Android 12 and lower set the default locale from the device language on start and on each
     * configuration change, so it is set again for formatting to follow the choice.
     */
    private fun applyDefaultLocale(code: String) {
        LocaleList.setDefault(toLocale(code)?.let { LocaleList(it) } ?: Resources.getSystem().configuration.locales)
    }

    private fun localeListOf(code: String): LocaleList =
        toLocale(code)?.let { LocaleList(it) } ?: LocaleList.getEmptyLocaleList()

    private fun normalize(code: String?): String = code?.trim()?.takeIf { toLocale(it) != null } ?: SYSTEM

    /**
     * Resources of the application on Android 12 and lower, following [selected] as it changes.
     * They are served from getResources instead of a wrapped base context, since these versions
     * cast the application base context to ContextImpl to deliver a broadcast to a receiver.
     */
    class LocalizedResources internal constructor(private val base: Context) {
        private class Localized(val code: String, val resources: Resources)

        @Volatile
        private var localized: Localized? = null

        fun get(): Resources {
            val code = selected.value
            val current = localized?.takeIf { it.code == code }
                ?: Localized(code, localize(code)).also { localized = it }
            return current.resources
        }

        /** Overrides the locale alone, so the rest of the configuration keeps following the device. */
        private fun localize(code: String): Resources {
            val locale = toLocale(code) ?: return base.resources
            return base.createConfigurationContext(Configuration().apply { setLocale(locale) }).resources
        }
    }
}
