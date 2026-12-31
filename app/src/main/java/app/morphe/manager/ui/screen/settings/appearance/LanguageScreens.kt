/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import app.morphe.manager.util.AppLocale
import app.morphe.manager.util.MORPHE_WEBSITE_URL
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/** The languages the app can be shown in. A pick leaves the screen. */
@Composable
fun AppLanguageScreen(onBack: () -> Unit, viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val context = LocalContext.current
    val selected by AppLocale.selected.collectAsStateWithLifecycle()

    LanguageList(
        title = stringResource(R.string.settings_appearance_app_language),
        languages = remember(context) { LanguageRepository.getSupportedLanguages(context) },
        current = remember(selected, context) { LanguageRepository.getLanguage(selected, context) },
        offersTranslating = true,
        onPick = { code ->
            viewModel.setAppLanguage(code)
            onBack()
        },
        onBack = onBack
    )
}

/** The languages what sources write in English can be translated into. A pick leaves the screen. */
@Composable
fun TranslationLanguageScreen(onBack: () -> Unit, viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val selected by viewModel.prefs.translationLanguage.getAsState()
    val languages = remember(context) { LanguageRepository.getTranslationLanguages(context) }

    LanguageList(
        title = stringResource(R.string.settings_appearance_translation_language),
        languages = languages,
        current = languages.find { it.code == selected } ?: languages.first(),
        offersTranslating = false,
        // Left once the pick is saved, which leaving would cut short
        onPick = { code ->
            scope.launch {
                viewModel.setTranslationLanguage(code).join()
                onBack()
            }
        },
        onBack = onBack
    )
}

/**
 * A page of [languages] to pick from, with a search.
 *
 * @param current The language in effect, which the header names.
 * @param offersTranslating Whether the list opens with a way to help translate Morphe.
 */
@Composable
private fun LanguageList(
    title: String,
    languages: List<LanguageOption>,
    current: LanguageOption,
    offersTranslating: Boolean,
    onPick: (code: String) -> Unit,
    onBack: () -> Unit
) {
    val openUrl = rememberOpenUrl()
    val search = rememberSearchFieldState()

    val filteredLanguages = remember(search.query, languages) {
        if (search.query.isBlank()) {
            languages
        } else {
            languages.filter { language ->
                language.displayName.contains(search.query, ignoreCase = true) ||
                        language.description.contains(search.query, ignoreCase = true) ||
                        language.code.contains(search.query, ignoreCase = true)
            }
        }
    }

    PageScaffold(
        header = {
            PageHeader(
                title = title,
                // The language in effect, so the choice reads before the list is scrolled to it
                subtitle = current.displayName,
                onBack = onBack,
                search = search
            )
        }
    ) {
        SearchFieldBackHandler(search)

        PageLazyList(query = search.query, verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
            // Offered ahead of the languages rather than on a page of its own before them, and
            // left out of a search, which looks for a language rather than how to add one
            if (offersTranslating && search.query.isBlank()) {
                item(key = "translate") {
                    SettingsItem(
                        onClick = { openUrl("$MORPHE_WEBSITE_URL/translate") },
                        showBorder = true,
                        icon = MaterialSymbols.Rounded.Translate,
                        title = stringResource(R.string.settings_appearance_translate),
                        subtitle = stringResource(R.string.settings_appearance_translations_info_title),
                        // Leaves for the browser rather than going on within the manager
                        trailingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored) },
                        modifier = Modifier
                            .animatedListItem(this)
                            .endsBlock()
                    )
                }
            }

            if (filteredLanguages.isEmpty()) {
                item(key = "empty_state") {
                    EmptyState(
                        message = stringResource(R.string.search_no_results),
                        icon = MaterialSymbols.Rounded.Search_off,
                        modifier = Modifier.animatedListItem(this)
                    )
                }
            }

            // Joined into one group, as the choices of the other pickers are
            itemsIndexed(items = filteredLanguages, key = { _, language -> language.code }) { index, language ->
                LanguageItem(
                    language = language,
                    isSelected = current.code == language.code,
                    onClick = { onPick(language.code) },
                    segment = ListSegment.of(index, filteredLanguages.size),
                    modifier = Modifier.animatedListItem(this)
                )
            }
        }
    }
}

/**
 * Individual language item in the list.
 */
@Composable
private fun LanguageItem(
    language: LanguageOption,
    isSelected: Boolean,
    onClick: () -> Unit,
    segment: ListSegment,
    modifier: Modifier = Modifier
) {
    RadioSelectionCard(
        selected = isSelected,
        onSelect = onClick,
        modifier = modifier.endsBlock(segment.endsBlock),
        shape = segment.shape
    ) {
        IconTextRow(
            modifier = Modifier.weight(1f),
            // The flag sits beside the name, as an icon does in the other pickers, and leaves the
            // lead to the same radio mark they carry
            leadingContent = {
                Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Text(text = language.flag, style = MaterialTheme.typography.titleLarge)
                }
            },
            title = language.displayName,
            // A language already shown in its own name has nothing more to say here
            description = language.description.takeIf { it != language.displayName }
        )
    }
}
