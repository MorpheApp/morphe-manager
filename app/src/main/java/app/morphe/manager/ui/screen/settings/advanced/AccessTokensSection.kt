/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.advanced

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.network.api.TokenCheck
import app.morphe.manager.network.api.TokenHost
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch

/**
 * Kept in English because the hosts have no localized name for it and users look for this exact
 * name there.
 */
private val TokenHost.tokenName: String get() = "${codeHost.label} Personal Access Token"

/** [tokenName] short enough for the label of a field. */
private val TokenHost.shortTokenName: String get() = "${codeHost.label} PAT"

private val TokenHost.descriptionRes: Int
    get() = when (this) {
        TokenHost.GITHUB -> R.string.settings_advanced_github_pat_description
        TokenHost.GITLAB -> R.string.settings_advanced_gitlab_pat_description
    }

/**
 * Access tokens settings item, a row of the updates group. It says whether a host turned its
 * token down, since requests then go out without it and nothing else would show it.
 */
@Composable
fun AccessTokensSettingsItem(settingsViewModel: SettingsViewModel) {
    val saved by settingsViewModel.accessTokens.collectAsStateWithLifecycle(emptyMap())
    val rejectedHosts by settingsViewModel.rejectedTokenHosts.collectAsStateWithLifecycle(emptySet())
    val includeInExport by settingsViewModel.prefs.includeGitHubPatInExports.getAsState()
    val showDialog = rememberSaveable { mutableStateOf(false) }
    val hasToken = saved.values.any { it.isNotBlank() }
    val rejectedHost = rejectedHosts.firstOrNull()
    val tone = when {
        rejectedHost != null -> SemanticTone.Warning
        hasToken -> SemanticTone.Primary
        else -> SemanticTone.Neutral
    }

    SettingsItem(
        onClick = { showDialog.value = true },
        icon = MaterialSymbols.Rounded.Vpn_key,
        title = stringResource(R.string.settings_advanced_access_tokens),
        subtitle = when {
            rejectedHost != null ->
                stringResource(R.string.settings_advanced_access_token_rejected, rejectedHost.codeHost.label)
            hasToken -> stringResource(R.string.settings_advanced_github_pat_configured)
            else -> stringResource(R.string.settings_advanced_github_pat_summary)
        },
        statusContent = {
            StatusCircleIcon(
                icon = if (rejectedHost != null) MaterialSymbols.Rounded.Warning else MaterialSymbols.Rounded.Check,
                containerColor = tone.container,
                contentColor = tone.content
            )
        }
    )

    DialogHost(visible = showDialog.value) {
        AccessTokensDialog(
            saved = saved,
            // The token that needs a look is the one to open on
            initialHost = rejectedHost ?: TokenHost.entries.first(),
            currentIncludeInExport = includeInExport,
            onCheck = settingsViewModel::checkAccessToken,
            onSave = { tokens, include ->
                settingsViewModel.setAccessTokens(tokens, include)
                showDialog.value = false
            },
            onDismiss = { showDialog.value = false }
        )
    }
}

/** The token of one host as the dialog edits it, with what the host made of it. */
@Stable
private class TokenForm(val saved: String, val input: TextFieldState) {
    // Tagged with the token it was made for, so editing the field leaves it behind
    private var lastCheck by mutableStateOf<Pair<String, TokenCheck>?>(null)

    var checking by mutableStateOf(false)
        private set

    val token: String get() = input.text.trim().toString()

    val check: TokenCheck? get() = lastCheck?.takeIf { it.first == token }?.second

    /** What the host makes of the token in the field, asked once for each, or null for an empty field. */
    suspend fun verdict(ask: suspend (String) -> TokenCheck): TokenCheck? {
        val asked = token
        if (asked.isEmpty()) return null
        check?.let { return it }

        checking = true
        return try {
            ask(asked).also { lastCheck = asked to it }
        } finally {
            checking = false
        }
    }
}

@Composable
private fun rememberTokenForm(saved: String): TokenForm {
    val input = rememberTextFieldState(saved)
    return remember(input) { TokenForm(saved, input) }
}

/**
 * Sets the token of every host, one at a time, checking each with its host first: one the host
 * turns down is not saved, while one it could not be asked about is, as it may well be fine. A
 * saved token is checked as its host is opened, so the dialog says whose it is before anything
 * is changed.
 */
@Composable
private fun DialogHostScope.AccessTokensDialog(
    saved: Map<TokenHost, String>,
    initialHost: TokenHost,
    currentIncludeInExport: Boolean,
    onCheck: suspend (TokenHost, String) -> TokenCheck,
    onSave: (Map<TokenHost, String>, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val forms = TokenHost.entries.associateWith { host ->
        key(host) { rememberTokenForm(saved[host].orEmpty()) }
    }
    var shownHost by rememberSaveable { mutableStateOf(initialHost) }
    var includeInExport by rememberSaveable { mutableStateOf(currentIncludeInExport) }
    val scope = rememberCoroutineScope()
    val openUrl = rememberOpenUrl()

    val form = forms.getValue(shownHost)
    val hostName = shownHost.codeHost.label

    LaunchedEffect(shownHost) {
        form.verdict { onCheck(shownHost, it) }
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = shownHost.tokenName,
        description = stringResource(shownHost.descriptionRes),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.save),
                onPrimaryClick = {
                    scope.launch {
                        val turnedDown = forms.entries.firstOrNull { (host, hostForm) ->
                            hostForm.verdict { onCheck(host, it) } == TokenCheck.Rejected
                        }
                        // Opened rather than left out of the save, so it is plain which token holds it back
                        if (turnedDown != null) shownHost = turnedDown.key
                        else onSave(forms.mapValues { it.value.token }, includeInExport)
                    }
                },
                primaryIcon = MaterialSymbols.Rounded.Save,
                primaryEnabled = forms.values.none { it.checking },
                // A saved token is taken away here, there being nothing else to cancel but the dialog
                secondaryText = stringResource(if (form.saved.isNotBlank()) R.string.remove else android.R.string.cancel),
                secondaryIcon = MaterialSymbols.Rounded.Delete.takeIf { form.saved.isNotBlank() },
                onSecondaryClick = {
                    if (form.saved.isNotBlank()) {
                        onSave(forms.mapValues { (host, hostForm) -> if (host == shownHost) "" else hostForm.saved }, includeInExport)
                    } else {
                        onDismiss()
                    }
                }
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
        ) {
            OptionGroup(items = TokenHost.entries) { host, shape, interactionSource, itemModifier ->
                ModernIconOptionCard(
                    selected = host == shownHost,
                    onClick = { shownHost = host },
                    icon = host.codeHost.icon,
                    label = host.codeHost.label,
                    modifier = itemModifier,
                    compact = true,
                    shape = shape,
                    interactionSource = interactionSource
                )
            }

            Column {
                // Keyed so a token shown in the clear is hidden again on the way to another host
                key(shownHost) {
                    AppDialogPasswordField(
                        state = form.input,
                        label = { Text(shownHost.shortTokenName) },
                        placeholder = { Text("${shownHost.tokenPrefix}xxxxxxxxxxxxxxx") },
                        leadingIcon = { Icon(imageVector = MaterialSymbols.Rounded.Key, contentDescription = null) },
                        isError = form.check == TokenCheck.Rejected,
                        showClearButton = true
                    )
                }
                TokenCheckFooter(hostName = hostName, check = form.check, checking = form.checking)
            }

            SettingsItem(
                onClick = { openUrl(shownHost.createUrl) },
                showBorder = true,
                icon = shownHost.codeHost.icon,
                title = stringResource(R.string.settings_advanced_access_token_create, hostName),
                subtitle = stringResource(
                    R.string.settings_advanced_access_token_create_description,
                    hostName,
                    shownHost.scope
                ),
                // Leaves for the browser rather than going on within the dialog
                trailingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored) }
            )

            Column {
                SettingsSwitchItem(
                    checked = includeInExport,
                    onToggle = { includeInExport = !includeInExport },
                    showBorder = true,
                    icon = MaterialSymbols.Rounded.Upload,
                    title = stringResource(R.string.settings_advanced_github_pat_export_include_label),
                    subtitle = stringResource(R.string.settings_advanced_access_token_export_include_supporting)
                )
                // Said right under the switch rather than asked first, so turning it on stays one tap
                FoldingVisibility(visible = includeInExport) {
                    SettingsFooter(
                        text = stringResource(R.string.settings_advanced_access_token_export_warning),
                        modifier = Modifier.padding(top = Defaults.SpaceSmall),
                        tone = SemanticTone.Warning
                    )
                }
            }
        }
    }
}

/** What the host made of the token in the field, while it is asked and once it has answered. */
@Composable
private fun TokenCheckFooter(hostName: String, check: TokenCheck?, checking: Boolean) {
    val footer = when {
        checking -> CheckFooter(
            stringResource(R.string.settings_advanced_access_token_checking, hostName),
            MaterialSymbols.Rounded.Hourglass_empty,
            SemanticTone.Neutral
        )
        check is TokenCheck.Valid -> CheckFooter(
            stringResource(R.string.settings_advanced_access_token_account, hostName, check.account),
            MaterialSymbols.Rounded.Check_circle,
            SemanticTone.Success
        )
        check == TokenCheck.Rejected -> CheckFooter(
            stringResource(R.string.settings_advanced_access_token_rejected, hostName),
            MaterialSymbols.Rounded.Error,
            SemanticTone.Error
        )
        check == TokenCheck.Unreachable -> CheckFooter(
            stringResource(R.string.settings_advanced_access_token_unreachable, hostName),
            MaterialSymbols.Rounded.Cloud_off,
            SemanticTone.Neutral
        )
        else -> null
    }

    FoldingVisibility(visible = footer != null) {
        AnimatedContent(
            targetState = rememberLatest(footer),
            transitionSpec = Animations.fadeCrossfade(),
            label = "tokenCheck"
        ) { shown ->
            if (shown != null) {
                SettingsFooter(
                    text = shown.text,
                    modifier = Modifier.padding(top = Defaults.SpaceSmall),
                    tone = shown.tone,
                    icon = shown.icon
                )
            }
        }
    }
}

private data class CheckFooter(val text: String, val icon: ImageVector, val tone: SemanticTone)
