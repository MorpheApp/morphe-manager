/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/installer/InstallerManager.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.installer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.isSystemApp
import app.morphe.manager.domain.manager.AfterPatching
import app.morphe.manager.domain.manager.InstallerPreferenceTokens
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.manager.RootPatchMode
import app.morphe.manager.util.AOSP_INSTALLER_LABEL
import app.morphe.manager.util.AOSP_INSTALLER_PACKAGE
import app.morphe.manager.util.AOSP_INSTALLER_PACKAGE_LEGACY
import app.morphe.manager.util.APK_MIMETYPE
import app.morphe.manager.util.PLAY_STORE_INSTALLER_PACKAGE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "Morphe InstallerManager"

class InstallerManager(
    private val app: Application,
    private val prefs: PreferencesManager,
    private val pm: PM,
    private val rootInstaller: RootInstaller,
    private val sessionInstaller: SessionInstaller
) {
    private val packageManager: PackageManager = app.packageManager
    private val dummyUri: Uri = InstallerFileProvider.buildUri(app, "dummy.apk")
    private val defaultInstallerComponent: ComponentName? by lazy { resolveDefaultInstallerComponent() }
    private val entryOrder = compareBy<Entry>({ it.label.lowercase() }, { it.activityLabel?.lowercase() })
    private val defaultInstallerPackage: String? get() = defaultInstallerComponent?.packageName
    private val hiddenInstallerPackages: Set<String>
        get() = prefs.installerHiddenComponents.getBlocking()
            .mapNotNull(ComponentName::unflattenFromString)
            .map { it.packageName }
            .toSet()

    /**
     * The installers to pick from, [selected] among them even once the device no longer offers it,
     * so a choice made earlier never drops out of the list.
     */
    fun listEntries(selected: Token): List<Entry> {
        val hiddenPackages = hiddenInstallerPackages
        val entries = listOf(
            Token.Internal,
            Token.PlayStore,
            Token.Root,
            Token.RootPlayStore,
            Token.Shizuku,
            Token.ShizukuPlayStore,
            Token.Dhizuku
        ).mapTo(mutableListOf()) { entryFor(it) }

        entries += queryInstallerActivities()
            .asSequence()
            // Every activity, as in the system's own chooser: an app can open an APK in several, and
            // nothing tells which of them installs it
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
            .distinct()
            .filterNot { component ->
                isDefaultComponent(component) || component.packageName in hiddenPackages
            }
            .map { entryFor(Token.Component(it)) }
            .sortedWith(entryOrder)

        entries += readCustomInstallerTokens()
            .filterNot { token ->
                token.componentName.packageName in hiddenPackages || entries.any { it.token == token }
            }
            .map { entryFor(it) }
            .sortedWith(entryOrder)

        if (entries.none { it.token == selected }) entries += entryFor(selected)

        return entries
    }

    fun describeEntry(token: Token): Entry = entryFor(token)

    fun parseToken(value: String?): Token {
        val token = when (value) {
            InstallerPreferenceTokens.SYSTEM -> Token.Internal
            InstallerPreferenceTokens.PLAY_STORE -> Token.PlayStore
            InstallerPreferenceTokens.ROOT -> Token.Root
            InstallerPreferenceTokens.ROOT_PLAY_STORE -> Token.RootPlayStore
            InstallerPreferenceTokens.NONE -> Token.None
            InstallerPreferenceTokens.SHIZUKU -> Token.Shizuku
            InstallerPreferenceTokens.SHIZUKU_PLAY_STORE -> Token.ShizukuPlayStore
            InstallerPreferenceTokens.DHIZUKU -> Token.Dhizuku
            InstallerPreferenceTokens.INTERNAL, null, "" -> Token.Internal
            else -> ComponentName.unflattenFromString(value)?.let { component ->
                if (isDefaultComponent(component)) Token.Internal else Token.Component(component)
            } ?: Token.Internal
        }
        Log.d(TAG, "parseToken($value) -> ${token.describe()}")
        return token
    }

    fun tokenToPreference(token: Token): String = when (token) {
        Token.Internal -> InstallerPreferenceTokens.INTERNAL
        Token.PlayStore -> InstallerPreferenceTokens.PLAY_STORE
        Token.Root -> InstallerPreferenceTokens.ROOT
        Token.RootPlayStore -> InstallerPreferenceTokens.ROOT_PLAY_STORE
        Token.None -> InstallerPreferenceTokens.NONE
        Token.Shizuku -> InstallerPreferenceTokens.SHIZUKU
        Token.ShizukuPlayStore -> InstallerPreferenceTokens.SHIZUKU_PLAY_STORE
        Token.Dhizuku -> InstallerPreferenceTokens.DHIZUKU
        is Token.Component -> token.componentName.flattenToString()
    }

    fun getPreferredToken(): Token = parseToken(prefs.installerPrimary.getBlocking())

    private val preferredToken: Flow<Token> =
        prefs.installerPrimary.flow.map(::parseToken).distinctUntilChanged()

    /** The [preferredEntries] read last, for a page to open with while it reads them again. Null until then. */
    @Volatile
    var knownEntries: List<Entry>? = null
        private set

    /** [listEntries] of the preferred installer, kept current as [current] does. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val preferredEntries: Flow<List<Entry>> = preferredToken
        .flatMapLatest { token -> current { listEntries(token) } }
        .onEach { knownEntries = it }

    /** [describeEntry] of the preferred installer, kept current as [current] does. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val preferredEntry: Flow<Entry> = preferredToken.flatMapLatest { token -> current { describeEntry(token) } }

    /** [shizukuStatus], kept current as [current] does. */
    val shizukuStatusUpdates: Flow<SessionInstaller.ShizukuStatus> = current(::shizukuStatus)

    /** [dhizukuStatus], kept current as [current] does. */
    val dhizukuStatusUpdates: Flow<DhizukuStatus> = current(::dhizukuStatus)

    /**
     * What [read] returns, read again while collected whenever an app, Shizuku or Dhizuku changes, so an
     * installer that came, went or changed its availability shows up on its own. Each read asks
     * PackageManager or one of the two, so it stays off the main thread, and a burst of changes is read once.
     */
    private fun <T> current(read: () -> T): Flow<T> =
        merge(pm.packageChanges.map { }, sessionInstaller.shizukuChanges, sessionInstaller.dhizukuChanges)
            .onStart { emit(Unit) }
            .conflate()
            .map { read() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    /** Whether apps are patched for root mount without asking first. */
    fun mountsByDefault(): Boolean =
        rootInstaller.isDeviceRooted() && prefs.rootPatchMode.getBlocking() == RootPatchMode.MOUNT

    /** Whether a rooted device asks before patching whether to patch for root mount. */
    suspend fun promptsBeforePatching(): Boolean =
        rootInstaller.isDeviceRooted() && prefs.rootPatchMode.get() == RootPatchMode.ASK

    /**
     * Whether an install started right after patching reaches the user on its own, either
     * silently or through a confirmation the installer knows how to put in front of them.
     *
     * @param mount Whether the build is mounted rather than installed, which root does without
     *   any installer, so the setting alone decides whether it starts on its own.
     */
    suspend fun autoInstallAllowed(targetPackageName: String, mount: Boolean): Boolean {
        if (prefs.afterPatching.get() != AfterPatching.INSTALL) return false
        if (mount) return true

        return when (val token = parseToken(prefs.installerPrimary.get())) {
            // A system session only updates an app silently in some cases
            Token.Internal -> sessionInstaller.canUpdateSilently(targetPackageName)
            else -> token.supportsAutoInstall
        }
    }

    suspend fun updatePreferredToken(token: Token) {
        Log.d(TAG, "updatePreferredToken -> ${token.describe()}")
        prefs.installerPrimary.update(tokenToPreference(token))
    }

    suspend fun uninstallPackage(packageName: String, installType: InstallType?) {
        if (installType == InstallType.MOUNT) {
            rootInstaller.uninstall(packageName)
            return
        }

        when (val preferredToken = getPreferredToken()) {
            Token.Shizuku,
            Token.ShizukuPlayStore -> {
                if (availabilityFor(preferredToken, checkRoot = true).available) {
                    when (val result = sessionInstaller.uninstallShizuku(packageName)) {
                        UninstallResult.Success -> return
                        is UninstallResult.Failure -> throw Exception(
                            result.message ?: app.getString(R.string.installer_hint_generic)
                        )
                    }
                }
                sessionInstaller.uninstall(packageName)
            }

            Token.Dhizuku -> {
                val available = withContext(Dispatchers.IO) { availabilityFor(preferredToken).available }
                if (available) {
                    when (val result = sessionInstaller.uninstallDhizuku(packageName)) {
                        UninstallResult.Success -> return
                        is UninstallResult.Failure -> throw Exception(
                            result.message ?: app.getString(R.string.installer_hint_generic)
                        )
                    }
                }
                sessionInstaller.uninstall(packageName)
            }

            Token.Root,
            Token.RootPlayStore -> {
                if (availabilityFor(preferredToken, checkRoot = true).available) {
                    rootInstaller.uninstallPackage(packageName)
                } else {
                    sessionInstaller.uninstall(packageName)
                }
            }

            else -> sessionInstaller.uninstall(packageName)
        }
    }

    /**
     * Resolves the installation plan based on user's preferred installer.
     * Returns a [ResolvedPlan] which includes the plan and information about
     * whether the preferred installer was unavailable.
     */
    fun resolvePlanWithStatus(
        sourceFile: File,
        expectedPackage: String,
        tokenOverride: Token? = null
    ): ResolvedPlan {
        val preferredToken = tokenOverride ?: getPreferredToken()
        val preferredAvailability = availabilityFor(preferredToken, checkRoot = true)

        // If the preferred installer is available, use it
        if (preferredAvailability.available) {
            val plan = createPlan(preferredToken, sourceFile, expectedPackage)
            if (plan != null) {
                return ResolvedPlan(
                    plan = plan,
                    preferredUnavailable = false,
                    preferredToken = preferredToken,
                    unavailabilityReason = null
                )
            }
        }

        // The preferred installer is unavailable - check if it's Shizuku, Dhizuku or root (special cases)
        val isSpecialInstaller = preferredToken.usesPrivilegedService || preferredToken.usesRoot

        if (isSpecialInstaller) {
            // Return info about unavailability so the UI can tell what to do about it
            return ResolvedPlan(
                plan = InstallPlan.Internal, // Fallback
                preferredUnavailable = true,
                preferredToken = preferredToken,
                unavailabilityReason = preferredAvailability.reason
            )
        }

        // For other installers, try fallback sequence
        val sequence = buildSequence()
        sequence.forEach { token ->
            createPlan(token, sourceFile, expectedPackage)?.let { plan ->
                return ResolvedPlan(
                    plan = plan,
                    preferredUnavailable = preferredToken != token,
                    preferredToken = preferredToken,
                    unavailabilityReason = if (preferredToken != token) preferredAvailability.reason else null
                )
            }
        }

        // Fallback to internal install
        return ResolvedPlan(
            plan = InstallPlan.Internal,
            preferredUnavailable = preferredToken != Token.Internal,
            preferredToken = preferredToken,
            unavailabilityReason = preferredAvailability.reason
        )
    }

    /**
     * Hands [plan] to its installer app and waits for how the install ends.
     *
     * @throws InstallCancelledException if the user dismissed the installer.
     */
    suspend fun installExternal(plan: InstallPlan.External): InstallResult {
        val startedAt = System.currentTimeMillis()
        try {
            return sessionInstaller.installWithApp(plan.intent, plan.expectedPackage, plan.installerLabel) {
                installedSince(plan.expectedPackage, startedAt)
            }
        } finally {
            // Held until here, as the other app reads the APK for as long as it installs
            runCatching { app.revokeUriPermission(plan.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    /** Whether [packageName] was installed or updated at [time] or later. */
    private suspend fun installedSince(packageName: String, time: Long): Boolean = withContext(Dispatchers.IO) {
        runCatching { packageManager.getPackageInfo(packageName, 0).lastUpdateTime >= time }.getOrDefault(false)
    }

    private fun readCustomInstallerTokens(): List<Token.Component> =
        prefs.installerCustomComponents.getBlocking()
            .mapNotNull { ComponentName.unflattenFromString(it) }
            .distinct()
            .map { Token.Component(it) }

    /** The plan for [token], whose availability callers have already checked. */
    private fun createPlan(
        token: Token,
        sourceFile: File,
        expectedPackage: String
    ): InstallPlan? {
        return when (token) {
            Token.Internal -> InstallPlan.Internal
            Token.PlayStore -> InstallPlan.PlayStore
            Token.Root -> InstallPlan.Root
            Token.RootPlayStore -> InstallPlan.RootPlayStore
            Token.None -> null
            Token.Shizuku -> InstallPlan.Shizuku
            Token.ShizukuPlayStore -> InstallPlan.ShizukuPlayStore
            Token.Dhizuku -> InstallPlan.Dhizuku
            is Token.Component -> {
                val uri = InstallerFileProvider.getUriForFile(app, sourceFile)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, APK_MIMETYPE)
                    @SuppressLint("WrongConstant")
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    )
                    clipData = ClipData.newRawUri("APK", uri)
                    putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                    putExtra(Intent.EXTRA_RETURN_RESULT, true)
                    putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, app.packageName)
                    component = token.componentName
                }
                @SuppressLint("WrongConstant")
                app.grantUriPermission(
                    token.componentName.packageName,
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
                InstallPlan.External(
                    intent = intent,
                    uri = uri,
                    expectedPackage = expectedPackage,
                    installerLabel = resolveLabels(token.componentName).first,
                    token = token
                )
            }
        }
    }

    /** The app's name with the activity's own, which is null where it only repeats the app's. */
    private fun resolveLabels(componentName: ComponentName): Pair<String, String?> =
        runCatching {
            val activityInfo: ActivityInfo = packageManager.getActivityInfo(componentName, 0)
            val appLabel = activityInfo.applicationInfo.loadLabel(packageManager).toString()
            val activityLabel = activityInfo.loadLabel(packageManager).toString()
            appLabel to activityLabel.takeIf { it != appLabel }
        }.getOrDefault(componentName.packageName to null)

    /**
     * How [token] is offered. Availability is only what can be told without asking for root, since
     * entries are read again on every change while an installer choice is on screen.
     */
    private fun entryFor(token: Token): Entry {
        val [label, description] = when (token) {
            Token.Internal ->
                R.string.home_app_info_install_type_system_installer to R.string.installer_internal_description
            Token.None -> R.string.installer_option_none to R.string.installer_none_description
            Token.PlayStore ->
                R.string.home_app_info_install_type_play_store to R.string.installer_play_store_description
            Token.Root -> R.string.home_app_info_install_type_root to R.string.installer_root_description
            Token.RootPlayStore ->
                R.string.home_app_info_install_type_root_play_store to R.string.installer_root_play_store_description
            Token.Shizuku -> R.string.home_app_info_install_type_shizuku to R.string.installer_shizuku_description
            Token.ShizukuPlayStore ->
                R.string.home_app_info_install_type_shizuku_play_store to R.string.installer_shizuku_play_store_description
            Token.Dhizuku -> R.string.home_app_info_install_type_dhizuku to R.string.installer_dhizuku_description
            is Token.Component -> {
                val [appLabel, activityLabel] = resolveLabels(token.componentName)
                return Entry(
                    token = token,
                    label = appLabel,
                    activityLabel = activityLabel,
                    description = token.componentName.packageName,
                    availability = availabilityFor(token, checkRoot = false),
                    iconPackageName = token.componentName.packageName
                )
            }
        }
        return Entry(
            token = token,
            label = app.getString(label),
            description = app.getString(description),
            availability = availabilityFor(token, checkRoot = false),
            iconPackageName = when (token) {
                Token.PlayStore, Token.RootPlayStore -> PLAY_STORE_INSTALLER_PACKAGE
                Token.Shizuku, Token.ShizukuPlayStore -> sessionInstaller.shizukuPackageName()
                Token.Dhizuku -> sessionInstaller.dhizukuPackageName()
                else -> null
            }
        )
    }

    private fun buildSequence(): List<Token> {
        val tokens = mutableListOf<Token>()
        val preferred = getPreferredToken()

        fun add(token: Token) {
            if (token == Token.None) return
            if (token in tokens) return
            // Use checkRoot = true here to ensure we only add available installers
            if (!availabilityFor(token, checkRoot = true).available) return
            tokens += token
        }

        add(preferred)

        if (Token.Internal !in tokens) add(Token.Internal)

        return tokens
    }

    private fun availabilityFor(token: Token, checkRoot: Boolean = true): Availability = when (token) {
        Token.Internal,
        Token.PlayStore -> Availability(true)
        Token.Root,
        Token.RootPlayStore -> if (checkRoot) {
            if (!rootInstaller.hasRootAccess()) {
                Availability(false, R.string.installer_status_requires_root)
            } else {
                Availability(true)
            }
        } else {
            if (!rootInstaller.isDeviceRooted()) {
                Availability(false, R.string.installer_status_requires_root)
            } else {
                Availability(true)
            }
        }
        Token.None -> Availability(true)

        Token.Shizuku,
        Token.ShizukuPlayStore -> {
            if (!sessionInstaller.isShizukuInstalled()) {
                Availability(false, R.string.installer_status_shizuku_not_installed)
            } else if (checkRoot) {
                // Full availability check
                sessionInstaller.shizukuAvailability()
            } else {
                // Just verify Shizuku is installed (for UI display)
                Availability(true)
            }
        }

        Token.Dhizuku -> if (checkRoot) {
            sessionInstaller.dhizukuStatus().availability
        } else if (sessionInstaller.dhizukuPackageName() == null) {
            Availability(false, R.string.installer_status_dhizuku_not_installed)
        } else {
            // Just verify Dhizuku is installed, as asking it for more would start it
            Availability(true)
        }

        is Token.Component -> {
            if (isComponentAvailable(token.componentName)) Availability(true)
            else Availability(false, R.string.installer_status_not_supported)
        }
    }

    // Asked of PackageManager, as Intent.resolveActivity returns a set component without looking it up
    private fun isComponentAvailable(componentName: ComponentName): Boolean =
        packageManager.resolveActivity(openApkIntent().setComponent(componentName), 0) != null

    /** Opens an APK that does not exist, only to ask which activities would take one. */
    private fun openApkIntent() = Intent(Intent.ACTION_VIEW)
        .setDataAndType(dummyUri, APK_MIMETYPE)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** The activities opening an APK, of apps that may install one. Each app is asked about only once. */
    private fun queryInstallerActivities(): List<ResolveInfo> =
        packageManager.queryIntentActivities(openApkIntent(), PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.exported }
            .groupBy { it.activityInfo.packageName }
            .filterKeys(::mayInstallPackages)
            .values.flatten()

    private fun resolveDefaultInstallerComponent(): ComponentName? {
        val candidates = queryInstallerActivities()
            .filter { it.activityInfo.applicationInfo.isSystemApp }

        if (candidates.isEmpty()) return null

        val preferredPackages = listOf(
            AOSP_INSTALLER_PACKAGE,
            AOSP_INSTALLER_PACKAGE_LEGACY
        )

        val chosen = preferredPackages.firstNotNullOfOrNull { pkg ->
            candidates.firstOrNull { it.activityInfo.packageName == pkg }
        } ?: candidates.firstOrNull { info ->
            info.loadLabel(packageManager).toString()
                .equals(AOSP_INSTALLER_LABEL, ignoreCase = true)
        } ?: candidates.first()

        val activityInfo = chosen.activityInfo
        return ComponentName(activityInfo.packageName, activityInfo.name)
    }

    private fun isDefaultComponent(componentName: ComponentName): Boolean =
        defaultInstallerPackage == componentName.packageName

    private fun mayInstallPackages(packageName: String): Boolean {
        val requestedPermissions = runCatching {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        }.getOrNull() ?: return false

        return requestedPermissions.any {
            it == Manifest.permission.REQUEST_INSTALL_PACKAGES ||
                    it == Manifest.permission.INSTALL_PACKAGES
        }
    }

    /**
     * An installer as it is offered. Holds no drawable, so two reads that found the same compare
     * equal and reading them again recomposes nothing until something changes.
     *
     * @param activityLabel What tells the activity from the others its app may offer, null for one
     *   named as the app and for an installer that is no activity.
     * @param iconPackageName The app whose icon stands for the installer, null for a generic one.
     */
    data class Entry(
        val token: Token,
        val label: String,
        val description: String?,
        val availability: Availability,
        val iconPackageName: String?,
        val activityLabel: String? = null
    )

    data class Availability(
        val available: Boolean,
        @param:StringRes val reason: Int? = null
    )

    /**
     * Result of [resolvePlanWithStatus] that includes information about
     * whether the user's preferred installer was unavailable.
     */
    data class ResolvedPlan(
        val plan: InstallPlan,
        val preferredUnavailable: Boolean,
        val preferredToken: Token,
        @param:StringRes val unavailabilityReason: Int?
    )

    sealed class Token {
        /**
         * Whether an install through it can go ahead right after patching, which is what the
         * auto-install setting is offered for. The system installer needs Android 12+ to update
         * silently.
         */
        val supportsAutoInstall: Boolean
            get() = when (this) {
                Shizuku, ShizukuPlayStore, Dhizuku, Root, RootPlayStore -> true
                Internal -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                else -> false
            }

        /** The same installer with Google Play as the install source, null where it has none. */
        val playStoreVariant: Token?
            get() = when (this) {
                Internal -> PlayStore
                Root -> RootPlayStore
                Shizuku -> ShizukuPlayStore
                else -> null
            }

        /** The installer a Play Store variant goes through, the token itself for any other. */
        val withoutPlayStore: Token
            get() = when (this) {
                PlayStore -> Internal
                RootPlayStore -> Root
                ShizukuPlayStore -> Shizuku
                else -> this
            }

        val isPlayStoreVariant: Boolean
            get() = withoutPlayStore != this

        /** Whether it installs with root, with or without Google Play as the install source. */
        val usesRoot: Boolean
            get() = withoutPlayStore == Root

        /** Whether it installs through Shizuku or Sui, with or without Google Play as the install source. */
        val usesShizuku: Boolean
            get() = withoutPlayStore == Shizuku

        /** Whether it installs through an app lending its rights, which installs and uninstalls without asking. */
        val usesPrivilegedService: Boolean
            get() = usesShizuku || this == Dhizuku

        object Internal : Token()
        object PlayStore : Token()

        object Root : Token()
        object RootPlayStore : Token()
        object Shizuku : Token()
        object ShizukuPlayStore : Token()
        object Dhizuku : Token()
        object None : Token()
        data class Component(val componentName: ComponentName) : Token()
    }

    sealed class InstallPlan {
        /** The installer this plan goes through. */
        abstract val token: Token

        /** How an app installed through this plan is recorded. */
        val installType: InstallType
            get() = when (this) {
                Internal -> InstallType.DEFAULT
                PlayStore -> InstallType.PLAY_STORE
                Root -> InstallType.ROOT
                RootPlayStore -> InstallType.ROOT_PLAY_STORE
                Shizuku -> InstallType.SHIZUKU
                ShizukuPlayStore -> InstallType.SHIZUKU_PLAY_STORE
                Dhizuku -> InstallType.DHIZUKU
                is External -> InstallType.CUSTOM
            }

        data object Internal : InstallPlan() {
            override val token get() = Token.Internal
        }
        data object PlayStore : InstallPlan() {
            override val token get() = Token.PlayStore
        }
        data object Root : InstallPlan() {
            override val token get() = Token.Root
        }
        data object RootPlayStore : InstallPlan() {
            override val token get() = Token.RootPlayStore
        }
        data object Shizuku : InstallPlan() {
            override val token get() = Token.Shizuku
        }
        data object ShizukuPlayStore : InstallPlan() {
            override val token get() = Token.ShizukuPlayStore
        }
        data object Dhizuku : InstallPlan() {
            override val token get() = Token.Dhizuku
        }
        data class External(
            val intent: Intent,
            val uri: Uri,
            val expectedPackage: String,
            val installerLabel: String,
            override val token: Token.Component
        ) : InstallPlan()
    }

    fun openShizukuApp(): Boolean = sessionInstaller.launchShizukuApp()

    fun shizukuStatus(): SessionInstaller.ShizukuStatus = sessionInstaller.shizukuStatus()

    fun requestShizukuPermission(): Boolean = sessionInstaller.requestShizukuPermission()

    fun openDhizukuApp(): Boolean = sessionInstaller.launchDhizukuApp()

    fun dhizukuStatus(): DhizukuStatus = sessionInstaller.dhizukuStatus()

    fun recheckDhizuku() = sessionInstaller.recheckDhizuku()

    fun requestDhizukuPermission(): Boolean = sessionInstaller.requestDhizukuPermission()
}

private fun InstallerManager.Token.describe(): String = when (this) {
    InstallerManager.Token.Internal -> "Internal"
    InstallerManager.Token.PlayStore -> "PlayStore"
    InstallerManager.Token.Root -> "Root"
    InstallerManager.Token.RootPlayStore -> "RootPlayStore"
    InstallerManager.Token.Shizuku -> "Shizuku"
    InstallerManager.Token.ShizukuPlayStore -> "ShizukuPlayStore"
    InstallerManager.Token.Dhizuku -> "Dhizuku"
    InstallerManager.Token.None -> "None"
    is InstallerManager.Token.Component -> "Component(${componentName.flattenToString()})"
}
