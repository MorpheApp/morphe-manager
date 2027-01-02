/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.settings.appearance.*
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import app.morphe.manager.util.AppLocale
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/**
 * The appearance section of the settings: how the manager looks, with what depends on one another
 * picked on a page together, then its language and size, and the home screen.
 *
 * @param onOpen Opens the page a row leads to.
 */
@Composable
fun AppearanceSettings(
    onOpen: (Screen) -> Unit,
    themeViewModel: ThemeSettingsViewModel = koinViewModel()
) {
    SettingsColumn {
        LookSection(themeViewModel, onOpen)
        DisplaySection(themeViewModel, onOpen)
        HomeScreenSection(themeViewModel, onOpen)
    }
}

/** The pages a look is picked on, each row naming the pick. */
@Composable
private fun LookSection(viewModel: ThemeSettingsViewModel, onOpen: (Screen) -> Unit) {
    val theme by viewModel.prefs.theme.getAsState()
    val themeStyle by viewModel.prefs.themeStyle.getAsState()
    val glassStyle by viewModel.prefs.glassStyle.getAsState()
    val outlines by viewModel.prefs.outlines.getAsState()
    val background by viewModel.prefs.backgroundType.getAsState()
    val randomInterval by viewModel.prefs.randomBackgroundInterval.getAsState()

    SettingsGroup {
        SubpageItem(
            subpage = SettingsSubpage.THEME,
            onOpen = onOpen,
            subtitle = "${stringResource(theme.displayName)} · ${stringResource(shownThemeStyle(themeStyle).displayName)}"
        )
        SubpageItem(
            subpage = SettingsSubpage.EFFECTS,
            onOpen = onOpen,
            subtitle = listOfNotNull(
                stringResource(glassStyle.supportedOn().titleRes),
                stringResource(R.string.settings_appearance_outlines).takeIf { outlines }
            ).joinToString(" · ")
        )
        BackgroundSettingsItem(
            selectedBackground = background,
            selectedInterval = randomInterval,
            onClick = { onOpen(Screen.Backgrounds) }
        )
    }
}

/** The language the app speaks, the scale it is drawn at, and how it shows on the launcher. */
@Composable
private fun DisplaySection(viewModel: ThemeSettingsViewModel, onOpen: (Screen) -> Unit) {
    val context = LocalContext.current
    val languageCode by AppLocale.selected.collectAsStateWithLifecycle()
    val language = remember(languageCode, context) { LanguageRepository.getLanguage(languageCode, context) }
    val translationCode by viewModel.prefs.translationLanguage.getAsState()
    val translationLanguages = remember(context) { LanguageRepository.getTranslationLanguages(context) }
    val uiScale by viewModel.prefs.uiScale.getAsState()

    SettingsSection(
        title = stringResource(R.string.settings_appearance_display),
        icon = MaterialSymbols.Rounded.Language
    ) {
        SettingsGroup {
            LanguageSettingsItem(
                title = stringResource(R.string.settings_appearance_app_language),
                language = language,
                onClick = { onOpen(Screen.AppLanguage) }
            )
            LanguageSettingsItem(
                title = stringResource(R.string.settings_appearance_translation_language),
                language = translationLanguages.find { it.code == translationCode } ?: translationLanguages.first(),
                onClick = { onOpen(Screen.TranslationLanguage) }
            )
            UiScaleSettingsItem(scale = uiScale, onClick = { onOpen(Screen.UiScale) })
            LauncherIconSettingsItem(currentIcon = viewModel.appIcon, onClick = { onOpen(Screen.LauncherIcon) })
        }
    }
}

/** A setting that picks a language, led by the flag of [language] in place of an icon. */
@Composable
private fun LanguageSettingsItem(title: String, language: LanguageOption, onClick: () -> Unit) {
    SettingsItem(
        onClick = onClick,
        title = title,
        subtitle = language.displayName,
        leadingContent = {
            Box(
                modifier = Modifier.size(Defaults.IconSize),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = language.flag,
                    fontSize = 20.sp,
                    lineHeight = 20.sp
                )
            }
        }
    )
}

/** What the home screen shows besides the apps, and what swiping their cards does. */
@Composable
private fun HomeScreenSection(viewModel: ThemeSettingsViewModel, onOpen: (Screen) -> Unit) {
    val showGreetingPhrases by viewModel.prefs.showGreetingPhrases.getAsState()
    val showRepatchNotice by viewModel.prefs.showRepatchNotice.getAsState()
    val swipeTowardStart by viewModel.prefs.swipeTowardStart.getAsState()
    val swipeTowardEnd by viewModel.prefs.swipeTowardEnd.getAsState()
    val showMoreAppsCard by viewModel.prefs.showMoreAppsCard.getAsState()

    SettingsSection(
        title = stringResource(R.string.settings_appearance_home_screen),
        icon = MaterialSymbols.Rounded.Dashboard
    ) {
        SettingsGroup {
            SettingsSwitchItem(
                title = stringResource(R.string.settings_appearance_greeting_phrases),
                subtitle = stringResource(R.string.settings_appearance_greeting_phrases_subtitle),
                icon = MaterialSymbols.Rounded.Chat_bubble,
                checked = showGreetingPhrases,
                onToggle = { viewModel.toggleShowGreetingPhrases(showGreetingPhrases) }
            )
            SettingsSwitchItem(
                title = stringResource(R.string.settings_appearance_repatch_notice),
                subtitle = stringResource(R.string.settings_appearance_repatch_notice_description),
                icon = MaterialSymbols.Rounded.Auto_fix_high,
                checked = showRepatchNotice,
                onToggle = { viewModel.toggleShowRepatchNotice(showRepatchNotice) }
            )
            SwipesSettingsItem(
                towardStart = swipeTowardStart,
                towardEnd = swipeTowardEnd,
                onClick = { onOpen(Screen.CardSwipes) }
            )
            SettingsSwitchItem(
                title = stringResource(R.string.settings_appearance_more_apps_card),
                subtitle = stringResource(R.string.settings_appearance_more_apps_card_description),
                icon = MaterialSymbols.Rounded.Apps,
                checked = showMoreAppsCard,
                onToggle = { viewModel.toggleShowMoreAppsCard(showMoreAppsCard) }
            )
        }
    }
}
