/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.ApkDownloadHelperHost
import app.morphe.manager.ui.model.onHelperResult
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.RunSetup
import app.morphe.manager.util.APK_FILE_MIME_TYPES
import app.morphe.manager.util.ApkDownloadHelperContract
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * The ways to an APK that lead out of the pages of a run, each started for the run it is asked by.
 *
 * @param pickFile Has the user pick the APK file.
 * @param startHelper Has a download helper fetch the APK, false when the run has nothing left to
 *   ask about or the helper is gone.
 */
@Stable
class ApkPickers(
    val pickFile: (RunSetup) -> Unit,
    val startHelper: (RunSetup, ApkDownloadHelperContract.Helper) -> Boolean
)

/**
 * [ApkPickers] whose answers find their run however long they take, for which they are composed over
 * all the screens. A hand-off through an app store can outlive Morphe: [flow] then takes the answer
 * to a run of one app and sets it up anew, while a queue no longer knows the app it asked for.
 */
@Composable
fun rememberApkPickers(flow: RunSetup): ApkPickers {
    val messages = koinInject<UserMessages>()
    var asking by remember { mutableStateOf<RunSetup?>(null) }
    var askedByFlow by rememberSaveable { mutableStateOf(false) }

    fun ask(setup: RunSetup) {
        asking = setup
        askedByFlow = setup == flow
    }

    fun answered(): RunSetup? {
        val setup = asking ?: flow.takeIf { askedByFlow }
        asking = null
        askedByFlow = false
        return setup
    }

    val openFilePicker by rememberUpdatedState(
        rememberAdaptiveFilePicker(APK_FILE_MIME_TYPES) { uri -> answered()?.useApk(uri) }
    )
    val helperLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result -> answered()?.onHelperResult(result.resultCode, result.data, messages) }

    return remember(flow, helperLauncher) {
        ApkPickers(
            pickFile = { setup ->
                ask(setup)
                openFilePicker()
            },
            startHelper = { setup, helper ->
                val intent = setup.createApkDownloadHelperIntent(helper.componentName)
                if (intent == null) false else try {
                    helperLauncher.launch(intent)
                    ask(setup)
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                }
            }
        )
    }
}

/**
 * What a run can be offered of the APK download helpers installed.
 *
 * @param open Starts the helper flow with one of those trusted, null while none is.
 * @param openFirst Starts the first trusted helper without asking, for a flow that downloads on its
 *   own. False when it could not. Null while none is trusted.
 * @param hasUntrusted Whether one is installed that is not trusted yet, which only the settings
 *   let in, while none trusted is there to download with instead.
 * @param opensDirectly Whether the user asked for the helper flow to start as soon as an APK is needed.
 * @param isResolved Whether the installed helpers were looked up already.
 */
@Immutable
class ApkDownloadHelperOffer(
    val open: (() -> Unit)?,
    val openFirst: (() -> Boolean)?,
    val hasUntrusted: Boolean,
    val opensDirectly: Boolean,
    val isResolved: Boolean
)

/**
 * The optional APK download helpers as [host] can be offered them, with the question which of them
 * to hand the download to raised over the page.
 *
 * @param startHelper Starts the helper settled on, see [ApkPickers.startHelper].
 * @param enabled Whether a helper may be offered right now. Resolving helpers queries
 *   PackageManager, so callers pass true only while a helper could start.
 */
@Composable
fun rememberApkDownloadHelpers(
    host: ApkDownloadHelperHost,
    startHelper: (ApkDownloadHelperContract.Helper) -> Boolean,
    enabled: Boolean = true,
    prefs: PreferencesManager = koinInject()
): ApkDownloadHelperOffer {
    val context = LocalContext.current
    val trustedPackages by prefs.trustedApkDownloadHelpers.getAsState()
    val opensDirectly by prefs.openApkDownloadHelperDirectly.getAsState()
    var installed by remember { mutableStateOf(emptyList<ApkDownloadHelperContract.Helper>()) }
    var resolved by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }

    // Re-resolved every time an APK is asked for, so helpers installed mid-session are picked up
    LaunchedEffect(enabled) {
        if (enabled) {
            installed = withContext(Dispatchers.IO) { ApkDownloadHelperContract.findHelpers(context) }
            resolved = true
        } else {
            installed = emptyList()
            resolved = false
        }
    }
    val helpers = installed.filter { it.componentName.packageName in trustedPackages }

    fun start(helper: ApkDownloadHelperContract.Helper): Boolean {
        val started = startHelper(helper)
        // The helper was uninstalled between resolving and starting it
        if (!started) installed = installed - helper
        return started
    }

    // A user who wants the helper right away has nothing left to confirm with a single one trusted,
    // unless the APK it brings cannot be verified, which only the picker warns about
    val open: () -> Unit = {
        val helper = helpers.singleOrNull()?.takeIf { opensDirectly && host.helperSignatureCheckAvailable }
        if (helper != null) start(helper) else showPicker = true
    }

    DialogHost(visible = showPicker && helpers.isNotEmpty()) {
        ApkDownloadHelperDialog(
            helpers = helpers,
            signatureCheckAvailable = host.helperSignatureCheckAvailable,
            onDismiss = { showPicker = false },
            onConfirm = { helper ->
                showPicker = false
                start(helper)
            }
        )
    }

    return ApkDownloadHelperOffer(
        open = open.takeIf { helpers.isNotEmpty() },
        // The first trusted helper answers for a flow that downloads on its own, since stopping for a
        // pick would undo the point of asking for that flow
        openFirst = helpers.firstOrNull()?.let { helper -> { start(helper) } },
        hasUntrusted = helpers.isEmpty() && installed.any { it.componentName.packageName !in trustedPackages },
        opensDirectly = opensDirectly,
        isResolved = resolved
    )
}

/**
 * Names the app the APK will come from and lets the user confirm the hand-off,
 * so a helper can never download on Morphe's behalf unnoticed.
 */
@Composable
private fun DialogHostScope.ApkDownloadHelperDialog(
    helpers: List<ApkDownloadHelperContract.Helper>,
    signatureCheckAvailable: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (ApkDownloadHelperContract.Helper) -> Unit
) {
    var selected by remember(helpers) { mutableStateOf(helpers.firstOrNull()) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.home_apk_helper_title),
        description = stringResource(R.string.home_apk_helper_description),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.home_apk_helper_continue),
                onPrimaryClick = { selected?.let(onConfirm) },
                primaryIcon = MaterialSymbols.Rounded.Download,
                primaryEnabled = selected != null,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
        ) {
            SettingsGroup {
                helpers.forEach { helper ->
                    RadioSelectionCard(
                        selected = selected == helper,
                        onSelect = { selected = helper },
                        title = helper.label,
                        description = helper.componentName.packageName
                    )
                }
            }

            Footnote(
                text = stringResource(
                    if (signatureCheckAvailable) {
                        R.string.home_apk_helper_warning
                    } else {
                        R.string.home_apk_helper_warning_unverified
                    }
                ),
                tone = SemanticTone.Warning
            )
        }
    }
}
