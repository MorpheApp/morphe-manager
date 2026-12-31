/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import android.content.res.AssetManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.util.isolateLtr
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Search_off
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where the build lays out the libraries the app ships and their licenses, see LicensesAssetsTask. */
private const val LICENSES_DIR = "licenses"

private val urlRegex = Regex("(https?://[\\w./?=&%+-]+)")

@Serializable
private class LicensesIndex(val licenses: Map<String, License>, val libraries: List<Library>) {
    fun licensesOf(library: Library) = library.licenses.mapNotNull(licenses::get)
}

/** @param text The asset holding its text, or null for a license known by its URL alone. */
@Serializable
private class License(val name: String, val url: String? = null, val text: String? = null)

/** @param text The asset shown in place of its licenses, such as the notice of the manager. */
@Serializable
private class Library(
    val name: String,
    val licenses: List<String>,
    val version: String? = null,
    val description: String? = null,
    val website: String? = null,
    val text: String? = null
)

/** What a library comes under: its [licenses] by name, and the [text] of them in full. */
private class LibraryTerms(val licenses: String, val text: String)

private fun AssetManager.readText(name: String) = open("$LICENSES_DIR/$name").bufferedReader().use { it.readText() }

private fun AssetManager.readLicenses(): LicensesIndex = Json.decodeFromString(readText("licenses.json"))

/**
 * The licenses of the library called [name] under its website and description, each license after
 * its URL, or the text it shows in their place.
 */
private fun AssetManager.readTerms(name: String): LibraryTerms {
    val index = readLicenses()
    val library = index.libraries.first { it.name == name }
    val licenses = index.licensesOf(library)
    val text = library.text?.let(::readText) ?: buildString {
        listOfNotNull(library.website, library.description).forEach { append(it).append("\n\n") }
        append(
            licenses.joinToString(separator = "\n\n\n\n") { license ->
                listOfNotNull(license.url, license.text?.let(::readText)).joinToString("\n\n")
            }
        )
    }
    return LibraryTerms(licenses.joinToString { it.name }, text)
}

/**
 * The open-source libraries the manager is built on, with their licenses, each opening on a screen
 * of its own, see [LicenseScreen].
 *
 * @param onOpen Opens the library of that name.
 */
@Composable
fun LicensesScreen(onOpen: (library: String) -> Unit, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val index by produceState<LicensesIndex?>(null) {
        value = withContext(Dispatchers.IO) { assets.readLicenses() }
    }
    val libraryCount = index?.libraries?.size ?: 0
    val search = rememberSearchFieldState()
    // Registered inside the page so it outranks the way back out of it
    SearchFieldBackHandler(search)
    val shown = remember(index, search.query) {
        val loaded = index ?: return@remember emptyList()
        val query = search.query
        if (query.isEmpty()) loaded.libraries
        else loaded.libraries.filter { library ->
            library.name.contains(query, ignoreCase = true) ||
                    loaded.licensesOf(library).any { it.name.contains(query, ignoreCase = true) }
        }
    }

    PageScaffold(
        header = {
            PageHeader(
                title = stringResource(R.string.opensource_licenses),
                subtitle = pluralStringResource(R.plurals.library_count, libraryCount, libraryCount.toString()),
                subtitleLoading = index == null,
                onBack = onBack,
                search = search,
                searchLabel = stringResource(R.string.opensource_licenses_search),
                searchEnabled = index != null
            )
        }
    ) {
        PageBody(loading = index == null) {
            val loaded = index ?: return@PageBody
            PageLazyList(query = search.query, verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                if (shown.isEmpty()) {
                    item(key = "search_empty") {
                        EmptyState(
                            message = stringResource(R.string.search_no_results),
                            icon = MaterialSymbols.Rounded.Search_off
                        )
                    }
                }

                itemsIndexed(shown, key = { _, library -> library.name }) { position, library ->
                    LibraryRow(
                        library = library,
                        licenses = loaded.licensesOf(library),
                        segment = ListSegment.of(position, shown.size),
                        onClick = { onOpen(library.name) }
                    )
                }
            }
        }
    }
}

/** A library as a row of the list: its name, then its version and the licenses it comes under. */
@Composable
private fun LibraryRow(
    library: Library,
    licenses: List<License>,
    segment: ListSegment,
    onClick: () -> Unit
) {
    SettingsItemCard(
        onClick = onClick,
        showBorder = true,
        borderColor = appAccentBorder(null),
        shape = segment.shape,
        modifier = Modifier.endsBlock(segment.endsBlock)
    ) {
        IconTextRow(
            modifier = Modifier.padding(Defaults.SpaceLarge),
            title = library.name,
            description = listOfNotNull(
                library.version?.isolateLtr(),
                licenses.joinToString { it.name }
            ).joinToString(" · "),
            trailingContent = { ForwardChevronIcon() }
        )
    }
}

/** What the [library] of that name comes under, its licenses in full. */
@Composable
fun LicenseScreen(library: String, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val terms by produceState<LibraryTerms?>(null, library) {
        value = withContext(Dispatchers.IO) { assets.readTerms(library) }
    }

    SubpageScaffold(
        title = library,
        onBack = onBack,
        subtitle = terms?.licenses,
        subtitleLoading = terms == null,
        loading = terms == null
    ) {
        terms?.let { AutoLinkText(it.text) }
    }
}

/** [text] with every URL in it a link that opens when tapped. */
@Composable
private fun AutoLinkText(text: String) {
    val linkStyles = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary))
    val annotated = remember(text, linkStyles) {
        buildAnnotatedString {
            var lastIndex = 0
            urlRegex.findAll(text).forEach { match ->
                append(text.substring(lastIndex, match.range.first))
                withLink(LinkAnnotation.Url(match.value, linkStyles)) { append(match.value) }
                lastIndex = match.range.last + 1
            }
            append(text.substring(lastIndex))
        }
    }
    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
}
