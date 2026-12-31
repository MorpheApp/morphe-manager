/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/MainActivity.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.morphe.manager.domain.manager.BackgroundType
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.manager.Theme
import app.morphe.manager.domain.manager.ThemeStyle
import app.morphe.manager.domain.manager.UI_SCALE_DEFAULT
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.notification.UpdateNotifications
import app.morphe.manager.service.ForegroundWork
import app.morphe.manager.ui.model.BundleChangelogRequest
import app.morphe.manager.ui.screen.AppNavigation
import app.morphe.manager.ui.screen.home.ExternalBatchPatchDialog
import app.morphe.manager.ui.screen.home.ManagerChangelogDialog
import app.morphe.manager.ui.screen.home.OnboardingState
import app.morphe.manager.ui.screen.home.OnboardingTour
import app.morphe.manager.ui.screen.patcher.PatchingBackground
import app.morphe.manager.ui.screen.shared.AnimatedBackground
import app.morphe.manager.ui.screen.shared.DialogHost
import app.morphe.manager.ui.screen.shared.LocalGlassBackdrop
import app.morphe.manager.ui.screen.shared.MessageHost
import app.morphe.manager.ui.screen.shared.ModalLayer
import app.morphe.manager.ui.screen.shared.RandomBackground
import app.morphe.manager.ui.screen.shared.backdropSource
import app.morphe.manager.ui.screen.shared.getAsState
import app.morphe.manager.ui.screen.shared.rememberGlassBackdrop
import app.morphe.manager.ui.screen.shared.rememberRandomBackground
import app.morphe.manager.ui.screen.sources.BundleChangelogHost
import app.morphe.manager.ui.theme.*
import app.morphe.manager.ui.viewmodel.HomeSources
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.MainViewModel
import app.morphe.manager.util.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.context.GlobalContext
import org.koin.core.parameter.parametersOf

class MainActivity : ComponentActivity() {

    /** Language the activity was attached in, to tell when it has to be recreated. */
    private var attachedLanguage = AppLocale.SYSTEM

    /** Interface scale the activity was attached at. Another one takes a new activity. */
    private var attachedScale = UI_SCALE_DEFAULT

    private val foregroundWork: ForegroundWork by inject()

    private val mainViewModel: MainViewModel by viewModel()

    // Scoped to the activity rather than to the main screen, as other screens share it
    private val homeViewModel: HomeViewModel by viewModel { parametersOf(mainViewModel.navigator) }

    /**
     * Applies the interface scale to the activity context, so every window it opens is drawn at
     * that scale rather than only the composition inside [setContent].
     *
     * On Android 12 and lower the app language is applied here too, since Android has no per-app
     * language there. Both go into one configuration delta, because a context created from
     * another does not keep the overrides the first one was created with.
     */
    override fun attachBaseContext(newBase: Context) {
        // Koin is started in Application.onCreate, which has already run by the time an activity
        // attaches. A scale that cannot be read must not take the launch down with it
        val scale = runCatching {
            GlobalContext.get().get<PreferencesManager>().uiScale.getBlocking()
        }.getOrDefault(UI_SCALE_DEFAULT)

        attachedLanguage = AppLocale.selected.value
        attachedScale = scale
        val overrides = Configuration().apply {
            AppLocale.applyTo(this)
            AppLocale.restoreLayoutDirection(newBase.resources.configuration, this)
            applyUiScale(newBase.resources.configuration.densityDpi, scale)
        }

        super.attachBaseContext(
            if (overrides == Configuration()) newBase else newBase.createConfigurationContext(overrides)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        installSplashScreen()

        // Android 13+ recreates the activity by itself when the app language changes
        if (!AppLocale.appliedBySystem) {
            lifecycleScope.launch {
                AppLocale.selected.first { it != attachedLanguage }
                recreate()
            }
        }

        // The screen timeout would push the app into the background, where some systems end it
        lifecycleScope.launch {
            foregroundWork.underWay.collect { keepScreenOn(it) }
        }

        // The system draws the splash before any of the app runs, so it is told ahead of the next
        // launch. Older versions only ever take the manifest theme
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lifecycleScope.launch {
                mainViewModel.prefs.pureBlackTheme.flow.collect { pureBlack ->
                    splashScreen.setSplashScreenTheme(
                        if (pureBlack) R.style.Theme_MorpheManager_PureBlack else R.style.Theme_MorpheManager
                    )
                }
            }
        }

        // A recreated activity keeps the background RANDOM drew, only a fresh launch draws again
        if (savedInstanceState == null) RandomBackground.newLaunch()

        // Handle deep link on cold start. The task keeps the intent that started it, so a restore
        // after the process was reclaimed - or any recreate - would replay a link already acted on
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            val prefs = mainViewModel.prefs
            val theme by prefs.theme.getAsState()
            val themeStyle by prefs.themeStyle.getAsState()
            val pureBlackTheme by prefs.pureBlackTheme.getAsState()
            val colorAccents by prefs.colorAccents.getAsState()
            val outlines by prefs.outlines.getAsState()
            val glassStyle by prefs.glassStyle.getAsState()
            val glassBlur by prefs.glassBlur.getAsState()
            val customAccentColor by prefs.customAccentColor.getAsState()
            val customThemeColor by prefs.customThemeColor.getAsState()
            val appCardColorMode by prefs.appCardColorMode.getAsState()
            val customAppCardColors by prefs.customAppCardColors.getAsState()
            val appCardColorValues = remember(customAppCardColors) {
                AppCardColorDefaults.decodeColorValues(customAppCardColors)
            }
            val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val effectiveThemeStyle = resolveThemeStyle(themeStyle, supportsDynamicColor)
            val darkTheme = when (theme) {
                Theme.LIGHT -> false
                Theme.DARK -> true
                Theme.SYSTEM -> isSystemInDarkTheme()
            }

            ManagerTheme(
                darkTheme = darkTheme,
                dynamicColor = effectiveThemeStyle == ThemeStyle.MATERIAL_YOU,
                pureBlackTheme = pureBlackTheme,
                traits = ThemeTraits(
                    monochrome = effectiveThemeStyle == ThemeStyle.MONOCHROME,
                    colorAccents = colorAccents,
                    outlines = outlines,
                    glass = glassStyle,
                    glassBlur = glassBlur
                ),
                accentColorHex = customAccentColor.takeUnless { it.isBlank() },
                themeColorHex = customThemeColor.takeUnless { it.isBlank() },
                appCardColorMode = appCardColorMode,
                appCardColorValues = appCardColorValues
            ) {
                CompositionLocalProvider(LocalUiScale provides attachedScale) {
                    MessageHost(modifier = Modifier.fillMaxSize()) {
                        // Dialogs raised over whichever screen is open, such as an update's changelog
                        ModalLayer {
                            MorpheManager(mainViewModel, homeViewModel)
                        }
                    }
                }
            }
        }
    }

    private fun keepScreenOn(enabled: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (enabled) window.addFlags(flag) else window.clearFlags(flag)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Replaces the launch intent, so a later recreate restores this one rather than the
        // link the task was originally started from
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * Tells the launcher a shortcut was used, so it can rank the list by use. The id is dropped
     * once reported, or the same activation counts again when the activity is recreated.
     */
    private fun reportShortcutUsage(intent: Intent) {
        val shortcutId = intent.getStringExtra(EXTRA_SHORTCUT_ID) ?: return
        intent.removeExtra(EXTRA_SHORTCUT_ID)
        runCatching { ShortcutManagerCompat.reportShortcutUsed(this, shortcutId) }
            .onFailure { Log.w(LOG_TAG, "Failed to report shortcut usage", it) }
    }

    /** Acts on what the app is opened for by a notification, a launcher shortcut, another app or the website. */
    private fun handleIntent(intent: Intent) {
        reportShortcutUsage(intent)

        // Handled here rather than in onNewIntent so a cold start from a notification or a
        // launcher shortcut triggers the check as well
        if (intent.getBooleanExtra(UpdateNotifications.EXTRA_TRIGGER_UPDATE_CHECK, false)) {
            homeViewModel.checkForUpdates()
            return
        }

        when (intent.action) {
            // Changelog action of an update notification: checks for nothing on the way in, so the
            // notes are read against the installed version
            ACTION_SHOW_BUNDLE_CHANGELOG -> mainViewModel.changelogSourceUid =
                intent.getIntExtra(EXTRA_CHANGELOG_BUNDLE_UID, PatchBundleRepository.DEFAULT_SOURCE_UID)

            // Same action on a manager update notification. This one does resolve the release on
            // the way in, because the notes it shows belong to a version that is not installed yet
            ACTION_SHOW_MANAGER_CHANGELOG -> mainViewModel.showManagerChangelog = true

            // Batch result notification: reopens the queue it reports about
            ACTION_SHOW_BATCH_RESULT -> mainViewModel.openBatchResult()

            // Notification opening an app's info dialog (e.g. mount replaced)
            ACTION_SHOW_APP_INFO -> intent.getStringExtra(EXTRA_APP_INFO_PACKAGE)
                ?.takeIf { it.isNotBlank() }
                ?.let(homeViewModel::openAppInfo)

            ACTION_BATCH_PATCH -> requestBatchPatch(intent)

            // A file shared via the share sheet: a patch source or an APK-family file
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?.let { homeViewModel.openIncomingFile(it, shared = true) }

            else -> intent.data?.let { data ->
                if (intent.action == Intent.ACTION_VIEW && data.scheme in listOf("file", "content")) {
                    // A file opened with the app, which can only be a patch source
                    homeViewModel.openIncomingFile(data, shared = false)
                } else {
                    HomeSources.DeepLinkSource.from(data)?.let(homeViewModel::handleDeepLinkAddSource)
                }
            }
        }
    }

    /**
     * Batch patch asked for by the launcher shortcut or by another app, for example an automation
     * tool, which [MainViewModel] gates before anything runs.
     */
    private fun requestBatchPatch(intent: Intent) {
        // Only the shortcut can reach the alias, which is not exported. It only opens the
        // preflight list, so it needs no caller gate
        if (intent.component?.className == REPATCH_SHORTCUT_ACTIVITY) {
            mainViewModel.repatchOutdated()
            return
        }

        val packageNames = intent.getStringArrayExtra(EXTRA_BATCH_PACKAGES)?.toList()
            ?: intent.getStringExtra(EXTRA_BATCH_PACKAGES)
                ?.split(',')
                ?.map(String::trim)
                ?.filter(String::isNotBlank)

        mainViewModel.requestBatchPatch(
            packageNames = packageNames?.takeIf { it.isNotEmpty() },
            outdatedOnly = intent.getBooleanExtra(EXTRA_BATCH_OUTDATED_ONLY, false),
            // Only the system-supplied caller is trustworthy here. getReferrer() reads
            // EXTRA_REFERRER, which the sender fills in itself, so it could name any
            // package and both skip the confirmation and misname it in the dialog
            caller = callingPackage
        )
    }

    companion object {
        /** Action other apps use to queue a batch patch run. */
        const val ACTION_BATCH_PATCH = "app.morphe.manager.action.BATCH_PATCH"

        /**
         * Package names to patch, either a string array or a comma-separated string. Left out,
         * the request queues every patched app newer patches are out for.
         */
        const val EXTRA_BATCH_PACKAGES = "packages"

        /** Boolean that narrows [EXTRA_BATCH_PACKAGES] to the apps newer patches are out for. */
        const val EXTRA_BATCH_OUTDATED_ONLY = "outdated_only"

        /** Activity alias the re-patch launcher shortcut opens, see [ACTION_BATCH_PATCH]. */
        const val REPATCH_SHORTCUT_ACTIVITY = "app.morphe.manager.RepatchShortcut"

        /** Identifies the launcher shortcut an intent came from, for usage reporting. */
        const val EXTRA_SHORTCUT_ID = "shortcut_id"

        /** Action behind the update check shortcut. Shortcut intents must carry one. */
        const val ACTION_CHECK_UPDATES = "app.morphe.manager.action.CHECK_UPDATES"

        /** Action that reopens the batch queue from an automatic re-patch notification. */
        const val ACTION_SHOW_BATCH_RESULT = "app.morphe.manager.action.SHOW_BATCH_RESULT"

        /** Action behind the changelog button of an update notification. */
        const val ACTION_SHOW_BUNDLE_CHANGELOG = "app.morphe.manager.action.SHOW_BUNDLE_CHANGELOG"

        /** Source whose changelog the update notification opens. */
        const val EXTRA_CHANGELOG_BUNDLE_UID = "changelog_bundle_uid"

        /** Action behind the changelog button of a manager update notification. */
        const val ACTION_SHOW_MANAGER_CHANGELOG = "app.morphe.manager.action.SHOW_MANAGER_CHANGELOG"

        /** Action behind a notification opening an app's info dialog. */
        const val ACTION_SHOW_APP_INFO = "app.morphe.manager.action.SHOW_APP_INFO"

        /** Package the notification opens the info dialog for. */
        const val EXTRA_APP_INFO_PACKAGE = "app_info_package"
    }
}

/** The background, the screens over it, and what is shown over whichever of them is open. */
@Composable
private fun MorpheManager(mainViewModel: MainViewModel, homeViewModel: HomeViewModel) {
    val prefs = mainViewModel.prefs
    val backgroundType by prefs.backgroundType.getAsState()
    val enableParallax by prefs.enableBackgroundParallax.getAsState()
    val resolvedRandomBackground =
        if (backgroundType == BackgroundType.RANDOM) rememberRandomBackground(prefs) else null
    val seasonalThemes by prefs.seasonalThemes.getAsState()
    // Read once per launch, so an event that begins while the app is open waits for the next one
    val seasonalEvent = remember { SeasonalEvent.on() }

    // Changelog asked for from an update notification, shown over whichever screen is open
    val patchSources by homeViewModel.patchBundleRepository.sources.collectAsStateWithLifecycle()
    BundleChangelogHost(
        request = mainViewModel.changelogSourceUid?.let { BundleChangelogRequest(it) },
        sources = patchSources,
        onDismissRequest = { mainViewModel.changelogSourceUid = null }
    )

    // The manager has no changelog view of its own for a release it has not installed, so the
    // update dialog is the answer to "what's new": it lists exactly the entries being offered
    DialogHost(visible = mainViewModel.showManagerChangelog) {
        ManagerChangelogDialog(
            onDismiss = { mainViewModel.showManagerChangelog = false },
            expectsUpdate = true
        )
    }

    DialogHost(target = mainViewModel.batchPatchConfirmation) { request ->
        ExternalBatchPatchDialog(
            callerPackage = request.callerPackage,
            packageCount = request.targets.size,
            onConfirm = { trustCaller -> mainViewModel.approveExternalBatch(trustCaller) },
            onDismiss = mainViewModel::dismissExternalBatch
        )
    }

    val background = remember { PatchingBackground() }
    val tour = remember { OnboardingState() }

    // Box with background at the highest level
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Show animated background
        AnimatedBackground(
            type = seasonalEvent.backgroundOver(backgroundType, seasonalThemes),
            resolvedType = resolvedRandomBackground,
            enableParallax = enableParallax,
            speedMultiplier = { background.speed },
            patchingCompleted = { background.completed }
        )

        // What the tour's card blurs
        val tourBackdrop = rememberGlassBackdrop()

        // All content on top of background
        AppNavigation(
            mainViewModel = mainViewModel,
            homeViewModel = homeViewModel,
            tour = tour,
            background = background,
            modifier = Modifier.backdropSource(tourBackdrop)
        )

        if (mainViewModel.tourRunning) {
            CompositionLocalProvider(LocalGlassBackdrop provides tourBackdrop) {
                OnboardingTour(state = tour, homeApps = homeViewModel.apps, onEnd = mainViewModel::endTour)
            }
        }
    }
}
