/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.RemoteSourceRejection
import app.morphe.manager.domain.bundles.RemoteUrlCheck
import app.morphe.manager.domain.repository.PatchBundleRepository.LocalFileCheck
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.NewSourceOptions
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.AddSourceViewModel
import app.morphe.manager.ui.viewmodel.PickedBundle
import app.morphe.manager.util.CodeHost
import app.morphe.manager.util.MPP_FILE_MIME_TYPES
import app.morphe.manager.util.REMOTE_URL_PLACEHOLDER
import app.morphe.manager.util.toFilePath
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import java.util.Locale

/**
 * Page sources are added from, several at once: links pasted in any form and files picked from
 * storage, listed together under both. Each pending source says whether it will be added, and only
 * those that will are counted and handed to [onAdd].
 */
@Composable
fun AddSourceScreen(
    onAdd: (links: List<String>, files: List<PickedBundle>, options: NewSourceOptions) -> Unit,
    onBack: () -> Unit,
    viewModel: AddSourceViewModel = koinViewModel()
) {
    // Checked the way the add will, so a refusal shows before submitting
    val remote = rememberRemoteLinksState(viewModel::checkLink)
    val files = viewModel.files
    val readyCount = remote.readyLinks.size + files.count { it.adds }
    var options by rememberSaveable { mutableStateOf(NewSourceOptions()) }
    val pickFiles = rememberAdaptiveMultiFilePicker(mimeTypes = MPP_FILE_MIME_TYPES, onResult = viewModel::pickFiles)

    var showCommunityNotice by rememberSaveable { mutableStateOf(false) }
    val openCommunityPatches = rememberOpenCommunityPatches(onNoticeNeeded = { showCommunityNotice = true })
    if (showCommunityNotice) {
        CommunityPatchesNoticeDialog(onDismiss = { showCommunityNotice = false })
    }

    SubpageScaffold(
        title = stringResource(R.string.sources_dialog_add_source),
        onBack = onBack,
        actions = {
            // Where sources are found rather than a way of adding one, so it stays out of the form
            TitleAction(
                icon = MaterialSymbols.Rounded.Groups,
                contentDescription = stringResource(R.string.sources_dialog_community),
                onClick = openCommunityPatches,
                style = TitleActionStyle.Neutral
            )
        },
        footer = {
            AppButtonRow(
                primaryText = if (readyCount > 1) {
                    pluralStringResource(R.plurals.sources_dialog_add_count, readyCount, readyCount.toString())
                } else {
                    stringResource(R.string.add)
                },
                onPrimaryClick = { onAdd(remote.readyLinks, files, options) },
                primaryEnabled = readyCount > 0
            )
        }
    ) {
        // The two ways a source comes in, kept together apart from what is asked of it
        Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
            LinkField(remote)
            AppOutlinedButton(
                text = stringResource(R.string.sources_dialog_local_files),
                onClick = pickFiles,
                icon = MaterialSymbols.Rounded.Upload_file,
                modifier = Modifier.fillMaxWidth()
            )
        }
        // Under both of them, so the field stays where it is as the list grows
        PendingSources(state = remote, files = files, onRemoveFile = viewModel::removeFile)
        NewSourceOptionsGroup(
            options = options,
            onOptionsChange = { options = it },
            offersChooseApps = true,
            offersPrerelease = remote.offersPrerelease
        )
    }
}

/**
 * The switches a source is added with, as one group: whether its app list opens once it has loaded,
 * and whether it starts on prerelease. Each row shows only where its choice applies, and the group
 * nothing where none does.
 */
@Composable
internal fun NewSourceOptionsGroup(
    options: NewSourceOptions,
    onOptionsChange: (NewSourceOptions) -> Unit,
    offersChooseApps: Boolean,
    offersPrerelease: Boolean,
    modifier: Modifier = Modifier
) {
    if (!offersChooseApps && !offersPrerelease) return

    // Spaced by each row rather than by the column, so a row folding in brings its gap along
    Column(modifier = modifier) {
        // What a source holds is only known once it has loaded, so this asks now and the list opens then
        if (offersChooseApps) {
            ToggleRow(
                title = stringResource(R.string.sources_dialog_choose_apps),
                description = stringResource(R.string.sources_dialog_choose_apps_description),
                checked = options.chooseApps,
                onCheckedChange = { onOptionsChange(options.copy(chooseApps = it)) },
                showDivider = false
            )
        }
        // Only a source on a stable or dev branch has a pre-release channel, see createRemotes
        ListRowFold(visible = offersPrerelease) {
            ToggleRow(
                title = stringResource(R.string.sources_management_prerelease_toggle),
                description = stringResource(R.string.sources_management_prerelease_toggle_description),
                checked = options.usePrerelease,
                onCheckedChange = { onOptionsChange(options.copy(usePrerelease = it)) },
                modifier = Modifier.padding(top = if (offersChooseApps) Defaults.SpaceSmall else 0.dp),
                showDivider = false
            )
        }
    }
}

/**
 * Links in pasted text however they came: one per line, in a list, or inside prose or markdown.
 * With its scheme a link may name any host, such as an address or a name on the local network,
 * without one only a domain or an IPv4 address reads as a link rather than as a word.
 */
private val LINK_PATTERN = Regex(
    """(?:https?://(?:\[[0-9a-f:.]+]|(?:[\w-]+\.)*[\w-]+)|(?:[\w-]+\.)+[a-z]{2,}|\d{1,3}(?:\.\d{1,3}){3})(?::\d+)?(?:/[^\s,;<>()\[\]"'`]*)?""",
    RegexOption.IGNORE_CASE
)

private fun extractLinks(text: String): List<String> =
    LINK_PATTERN.findAll(text).map { it.value.trimEnd('.') }.toList()

/** A link waiting to be added, with what that would do. */
internal class RemoteLinkEntry(val link: String, val check: RemoteUrlCheck) {
    /** Two links reading the same bundle are the same source, however each was written. */
    val key = ((check as? RemoteUrlCheck.Accepted)?.endpoint ?: link).lowercase(Locale.US)
}

/**
 * The links to add: the ones taken into the list, and the ones still in the field, which count as
 * well. A paste of several links or the keyboard's Done moves the field into the list.
 *
 * Typing is never rewritten, so links typed one after another simply stay in the field until Done.
 */
@Stable
internal class RemoteLinksState(
    private val check: (String) -> RemoteUrlCheck,
    linksState: MutableState<List<String>>,
    /** The field's text. */
    val input: TextFieldState
) {
    private var links by linksState

    val entries by derivedStateOf { links.map { RemoteLinkEntry(it, check(it)) } }

    /** Links in the field. Text that holds none is still checked, to say why it is not one. */
    private val inputEntries by derivedStateOf {
        val text = input.text.toString()
        if (text.isBlank()) emptyList()
        else extractLinks(text).ifEmpty { listOf(text.trim()) }.map { RemoteLinkEntry(it, check(it)) }
    }

    /** What the field holds, checked: the first link it would leave out, or null while it is empty. */
    val inputCheck by derivedStateOf {
        inputEntries.firstOrNull { it.check is RemoteUrlCheck.Rejected }?.check
            ?: inputEntries.firstOrNull()?.check
    }

    private val readyEntries by derivedStateOf {
        (entries + inputEntries)
            .distinctBy { it.key }
            .filter { it.check is RemoteUrlCheck.Accepted }
    }

    /** Links that will become sources, the ones in the field included. */
    val readyLinks by derivedStateOf { readyEntries.map { it.link } }

    /** Whether any of [readyLinks] could start on prerelease. */
    val offersPrerelease by derivedStateOf {
        readyEntries.any { (it.check as RemoteUrlCheck.Accepted).supportsPrerelease }
    }

    /** Takes several links pasted at once straight into the list. */
    val takesPaste = InputTransformation {
        // Text grown by more than a key at once is a paste
        if (length - originalText.length > 1) {
            val pasted = extractLinks(toString())
            if (pasted.size > 1 && add(pasted)) delete(0, length)
        }
    }

    fun commitInput() {
        if (add(extractLinks(input.text.toString()))) input.clearText()
    }

    /** @return Whether [text] held any link. */
    fun paste(text: String): Boolean = add(extractLinks(text))

    fun remove(link: String) {
        links = links - link
    }

    private fun add(newLinks: List<String>): Boolean {
        if (newLinks.isEmpty()) return false
        val taken = entries.mapTo(mutableSetOf()) { it.key }
        links = links + newLinks.filter { taken.add(RemoteLinkEntry(it, check(it)).key) }
        return true
    }
}

@Composable
private fun rememberRemoteLinksState(check: (String) -> RemoteUrlCheck): RemoteLinksState {
    val links = rememberSaveable { mutableStateOf(emptyList<String>()) }
    val input = rememberTextFieldState()
    return remember(check) { RemoteLinksState(check, links, input) }
}

private val RemoteSourceRejection.hintRes: Int
    get() = when (this) {
        // Says what a link has to be rather than only that it is not
        RemoteSourceRejection.Invalid -> R.string.sources_dialog_url_invalid
        else -> messageRes
    }

/** The link without its scheme, the way it reads in the address bar. */
internal fun String.bareLink() = substringAfter("://").removePrefix("www.")

private fun String.linkHost() = bareLink().substringBefore('/').lowercase(Locale.US)

/** The code host whose links name a repository. Links to any other host serve a bundle file. */
private fun String.codeHost() = CodeHost.of(linkHost())

/** A repository as owner/repo, anything else as its bare link. */
internal fun remoteLinkTitle(link: String): String {
    val bare = link.bareLink()
    val segments = bare.substringAfter('/', "").split('/').filter { it.isNotBlank() }
    return if (link.codeHost() != null && segments.size >= 2) "${segments[0]}/${segments[1]}" else bare
}

internal fun remoteLinkIcon(link: String): ImageVector = link.codeHost()?.icon ?: MaterialSymbols.Rounded.Link

@Composable
private fun LinkField(state: RemoteLinksState) {
    val context = LocalContext.current
    val messages = koinInject<UserMessages>()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val inputCheck = state.inputCheck
    val noLinksMessage = stringResource(R.string.sources_dialog_paste_no_links)

    Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
        AppTextField(
            state = state.input,
            label = { Text(stringResource(R.string.sources_dialog_remote_url)) },
            placeholder = { Text(REMOTE_URL_PLACEHOLDER) },
            trailingIcon = {
                if (state.input.text.isNotEmpty()) {
                    TooltipIconButton(
                        onClick = { state.input.clearText() },
                        icon = MaterialSymbols.Rounded.Close,
                        contentDescription = stringResource(R.string.clear)
                    )
                } else {
                    TooltipIconButton(
                        onClick = {
                            scope.launch {
                                val text = clipboard.getClipEntry()?.clipData
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (text == null || !state.paste(text)) {
                                    messages.show(noLinksMessage)
                                }
                            }
                        },
                        icon = MaterialSymbols.Rounded.Content_paste,
                        contentDescription = stringResource(R.string.paste)
                    )
                }
            },
            isError = inputCheck is RemoteUrlCheck.Rejected,
            inputTransformation = state.takesPaste,
            keyboardOptions = RemoteUrlKeyboardOptions,
            onDone = state::commitInput
        )

        RemoteUrlCheckHint(check = inputCheck, showHint = true)
    }
}

/** Keyboard for typing a source link, which takes it as written. */
internal val RemoteUrlKeyboardOptions = KeyboardOptions(
    // A keyboard fixing "github" into "GitHub" or capitalizing a pasted link rewrites it
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Uri,
    imeAction = ImeAction.Done
)

/**
 * Live validation feedback on a link being typed, from its [check]. Without a link to check, it
 * says what a link can be where [showHint] is set, and is gone otherwise.
 */
@Composable
internal fun RemoteUrlCheckHint(check: RemoteUrlCheck?, showHint: Boolean) {
    val hint = when {
        check is RemoteUrlCheck.Rejected -> LinkHint(
            stringResource(check.reason.hintRes),
            MaterialSymbols.Rounded.Error,
            MaterialTheme.colorScheme.error
        )
        check is RemoteUrlCheck.Accepted -> LinkHint(
            stringResource(R.string.sources_dialog_url_valid),
            MaterialSymbols.Rounded.Check_circle,
            SemanticTone.Success.accent
        )
        showHint -> LinkHint(
            stringResource(R.string.sources_dialog_remote_url_hint),
            MaterialSymbols.Rounded.Info,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        else -> null
    }

    FoldingCrossfade(value = hint) { shown ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
        ) {
            Icon(shown.icon, contentDescription = null, tint = shown.color, modifier = Modifier.size(15.dp))
            Text(shown.text, style = MaterialTheme.typography.bodySmall, color = shown.color)
        }
    }
}

private data class LinkHint(val text: String, val icon: ImageVector, val color: Color)

/** The links and files waiting to be added, links first. */
@Composable
private fun PendingSources(
    state: RemoteLinksState,
    files: List<PickedBundle>,
    onRemoveFile: (Uri) -> Unit
) {
    if (state.entries.isEmpty() && files.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(CompactCardSpacing)) {
        state.entries.forEach { entry ->
            val rejection = (entry.check as? RemoteUrlCheck.Rejected)?.reason
            PendingSourceRow(
                icon = remoteLinkIcon(entry.link),
                title = remoteLinkTitle(entry.link),
                detail = rejection?.let { stringResource(it.hintRes) } ?: entry.link.bareLink(),
                isError = rejection != null,
                onRemove = { state.remove(entry.link) }
            )
        }
        files.forEach { file ->
            val check = file.check
            PendingSourceRow(
                icon = if (check is LocalFileCheck.Update) MaterialSymbols.Rounded.Update else MaterialSymbols.Rounded.Draft.autoMirrored,
                title = file.name,
                detail = when (check) {
                    is LocalFileCheck.Update -> stringResource(R.string.sources_dialog_local_updates, check.title)
                    LocalFileCheck.Duplicate -> stringResource(R.string.sources_management_already_exists)
                    LocalFileCheck.NotBundle -> stringResource(R.string.incoming_file_not_patch_source)
                    // Where it is read from, while it is checked and once it is known to be new
                    else -> file.uri.toFilePath().takeIf { it.startsWith("/") }?.substringBeforeLast("/").orEmpty()
                },
                isError = check == LocalFileCheck.Duplicate || check == LocalFileCheck.NotBundle,
                onRemove = { onRemoveFile(file.uri) }
            )
        }
    }
}

/**
 * One source waiting to be added, a link or a file: what it is, and under it where it comes
 * from or why it will be left out.
 */
@Composable
private fun PendingSourceRow(
    icon: ImageVector,
    title: String,
    detail: String,
    isError: Boolean,
    onRemove: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    CompactListCard(onClick = null) {
        if (isError) {
            CompactCardIconTile(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer) {
                Icon(MaterialSymbols.Rounded.Error, contentDescription = null, modifier = Modifier.size(CompactCardGlyphSize))
            }
        } else {
            CompactCardIconTile {
                Icon(icon, contentDescription = null, modifier = Modifier.size(CompactCardGlyphSize))
            }
        }
        CardHeadingText(name = title, description = detail, modifier = Modifier.weight(1f))
        TooltipIconButton(
            onClick = onRemove,
            icon = MaterialSymbols.Rounded.Close,
            contentDescription = stringResource(R.string.remove),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
