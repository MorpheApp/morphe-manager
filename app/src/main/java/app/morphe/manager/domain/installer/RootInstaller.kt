/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Application
import android.content.pm.PackageInfo
import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.patcher.split.SplitApkInspector
import app.morphe.manager.patcher.util.NativeLibs
import app.morphe.manager.util.PLAY_STORE_INSTALLER_PACKAGE
import app.morphe.patcher.apk.SplitArchive
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.time.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Duration
import java.util.zip.ZipFile
import kotlin.time.Duration.Companion.milliseconds

private const val TAG = "Morphe RootInstaller"

class RootInstaller(
    private val app: Application,
    private val pm: PM,
    private val prefs: PreferencesManager
) {
    @Volatile
    private var cachedHasRoot: Boolean? = null
    @Volatile
    private var lastRootCheck = 0L
    @Volatile
    private var cachedIsMagisk: Boolean? = null
    @Volatile
    private var cachedNoMountBin: String? = null
    @Volatile
    private var cachedNoMountReason: String? = null
    @Volatile
    private var lastNoMountCheck = 0L

    /**
     * The NoMount CLI Morphe ships, for drivers built into a kernel or a root manager, which bring
     * none. Null on an ABI it is not built for.
     */
    private val bundledNoMountCli by lazy {
        File(app.applicationInfo.nativeLibraryDir, NO_MOUNT_LIBRARY).takeIf { it.isFile }
    }

    /** Package names whose mount or redirect was put in place or lifted, which no package broadcast reports. */
    val mountChanges: SharedFlow<String>
        field = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private suspend fun getShell() = with(CompletableDeferred<Shell>()) {
        Shell.getShell(::complete)

        await()
    }

    // A job keeps no output unless it is given lists to fill, and callers read both streams.
    // It blocks until the shell answers, so it never runs on the caller's thread
    suspend fun execute(vararg commands: String): Shell.Result = withContext(Dispatchers.IO) {
        getShell().newJob().add(*commands).to(ArrayList(), ArrayList()).exec()
    }

    fun hasRootAccess(): Boolean {
        knownRootAccess()?.let { return it }

        synchronized(this) {
            // Another caller may have probed while this one waited for the lock
            knownRootAccess()?.let { return it }

            val probeResult = runCatching { Shell.cmd("id").exec() }.getOrNull()
            lastRootCheck = SystemClock.elapsedRealtime()

            val granted = Shell.isAppGrantedRoot() == true || probeResult?.hasRootUid() == true
            cachedHasRoot = granted

            return granted
        }
    }

    /**
     * Root access as known without probing: what libsu learned, else a cached answer that is
     * still fresh. Null when only a probe can tell.
     */
    private fun knownRootAccess(): Boolean? {
        Shell.isAppGrantedRoot()?.let { granted ->
            if (granted) cachedHasRoot = true
            return granted
        }
        return when (cachedHasRoot) {
            true -> true
            false if SystemClock.elapsedRealtime() - lastRootCheck < ROOT_CHECK_INTERVAL_MS -> false
            else -> null
        }
    }

    fun isDeviceRooted() = System.getenv("PATH")?.split(":")?.any { path ->
        File(path, "su").canExecute()
    } ?: false

    /**
     * Whether root comes from Magisk, which never hides module mounts from apps as KernelSU and
     * APatch can. Only asked once root is granted, so it never raises the root prompt itself.
     */
    suspend fun isMagisk(): Boolean {
        cachedIsMagisk?.let { return it }
        return Shell.isAppGrantedRoot() == true &&
                execute("magisk -V").isSuccess.also { cachedIsMagisk = it }
    }

    /**
     * Whether NoMount can redirect the patched APK in the kernel instead of mounting it, which no
     * mount table shows and no root manager unmounts from an app.
     */
    suspend fun isNoMountAvailable() = noMountBin() != null

    /**
     * Whether root comes from a manager that may hide module mounts from an app, which hides the
     * patched APK from it too. Magisk never does, and a NoMount redirect is no mount to hide.
     */
    suspend fun mayHideModuleMounts() = !isMagisk() && !isNoMountAvailable()

    /**
     * The NoMount CLI, when its driver is loaded and speaks the protocol of the UID scoped rules.
     * Rechecked now and then, as the module can be installed or removed while Morphe runs.
     */
    internal suspend fun noMountBin(): String? {
        if (Shell.isAppGrantedRoot() != true) return null
        if (isMagisk()) {
            cachedNoMountReason = "NoMount does not run on Magisk"
            return null
        }
        val now = SystemClock.elapsedRealtime()
        if (lastNoMountCheck != 0L && now - lastNoMountCheck < NO_MOUNT_CHECK_INTERVAL_MS) return cachedNoMountBin

        // The CLI prints the driver's protocol and build count, such as "22 (605)", and fails
        // without the driver
        val bins = NO_MOUNT_BINS + listOfNotNull(bundledNoMountCli?.path)
        val probe = execute(
            $$"""
                for nm in $${bins.joinToString(" ") { it.shellQuote() }}; do
                    if [ -x "$nm" ] && version=$("$nm" version 2>/dev/null); then echo "$nm $version"; break; fi;
                done
            """.trimIndent()
        ).out.firstOrNull()?.trim().orEmpty()
        val bin = probe.substringBefore(' ').takeIf { it.isNotEmpty() }
        val protocol = probe.substringAfter(' ', "").substringBefore(' ').toIntOrNull() ?: 0

        cachedNoMountBin = bin?.takeIf { protocol >= NO_MOUNT_MIN_PROTOCOL }
        // A driver too old for the UID scoped rules is told apart, as it looks installed and working
        cachedNoMountReason = if (bin != null && cachedNoMountBin == null) {
            "NoMount driver protocol $protocol is outdated ($NO_MOUNT_MIN_VERSION or newer required)"
                .also { Log.w(TAG, "$it, found at $bin") }
        } else null
        lastNoMountCheck = now
        return cachedNoMountBin
    }

    suspend fun isAppMounted(packageName: String) = withContext(Dispatchers.IO) {
        val stockPath = pm.getPackageInfo(packageName)?.applicationInfo?.sourceDir?.shellQuote()
            ?: return@withContext false

        val redirected = noMountBin()?.let { nm ->
            execute("${nm.shellQuote()} rule list 2>/dev/null | grep -F $stockPath").isSuccess
        } == true
        if (redirected || execute("mount | grep -F $stockPath").isSuccess) return@withContext true

        // A redirect Morphe did not set up, such as a VFS rule of another provider, shows in no
        // table, but root reads the patched APK through the stock path. A stock APK of the very
        // same size is not a case worth telling apart
        val patchedPath = "$MODULES_PATH/${moduleId(packageName)}/$packageName.apk".shellQuote()
        execute(
            "[ -f $patchedPath ] && [ \"$(stat -c %s $stockPath)\" = \"$(stat -c %s $patchedPath)\" ]"
        ).isSuccess
    }

    suspend fun mount(packageName: String) {
        withContext(Dispatchers.IO) {
            val stockAPK = pm.getPackageInfo(packageName)?.applicationInfo?.sourceDir
                ?: throw Exception("Failed to load application info")
            val patchedAPK = resolvePatchedApkPath(packageName)
            val stockPath = stockAPK.shellQuote()
            val patchedPath = patchedAPK.shellQuote()
            val splitPaths = patchedSplitPaths(packageName).map { it.shellQuote() }
            val forceStop = "am force-stop ${packageName.shellQuote()}"

            // The redirect leaves system_server on the stock APK, so a framework restart scans that
            // one and needs no watcher. Whatever a bind mount left behind is lifted first, and only
            // the rule decides whether the redirect took
            val noMountOnly = prefs.noMountOnly.get()
            val marker = "$MODULES_PATH/${moduleId(packageName)}/$NO_MOUNT_MARKER".shellQuote()
            execute("printf %s ${noMountMarker(noMountOnly)} > $marker")
                .assertSuccess("Failed to save the NoMount only setting")
            val nm = noMountBin()?.shellQuote()
            val redirected = nm?.let {
                execute(
                    "chcon u:object_r:apk_data_file:s0 $patchedPath; " +
                            unmountBindCommands(stockPath) + "; " +
                            frameworkWatcherCommand(packageName, "stop") + "; " +
                            noMountRemoveCommand(nm, stockPath) + "; " +
                            "$nm rule add $NO_MOUNT_SCOPE $stockPath $patchedPath"
                ).also { result ->
                    if (!result.isSuccess) Log.w(TAG, "NoMount redirect failed: ${result.failureDetail()}")
                }.isSuccess
            } == true

            val redirectSplits = nm?.let {
                splitPaths.joinToString("") { splitPath ->
                    unmountBindCommands(splitPath) + "; " +
                            noMountRemoveCommand(nm, splitPath) + "; " +
                            "$nm rule add $NO_MOUNT_SCOPE $splitPath $patchedPath; "
                }
            }.orEmpty()

            if (redirected) {
                execute(
                    redirectSplits +
                            moduleStatusCommand(packageName, "Redirected the patched APK in Morphe with NoMount") + "; " +
                            forceStop + "; " +
                            detachCommand(packageName) + "; " +
                            recompileCommand(packageName)
                )
            } else if (noMountOnly) {
                // Whatever a bind mount left behind is lifted, so the app is left on the stock APK
                val reason = if (nm == null) (cachedNoMountReason ?: "NoMount is unavailable") else "NoMount redirect failed"
                execute(
                    unmountBindCommands(stockPath) + "; " +
                            frameworkWatcherCommand(packageName, "stop") + "; " +
                            moduleStatusCommand(packageName, "Not mounted in Morphe: $reason and bind mounts are off") + "; " +
                            forceStop
                )
                error("$reason and bind mounts are off")
            } else {
                // Set SELinux context and bind-mount in the root and zygote namespaces
                val mounted = execute(
                    "chcon u:object_r:apk_data_file:s0 $patchedPath; " +
                            unmountBindCommands(stockPath) + "; " +
                            "mount -o bind $patchedPath $stockPath; " +
                            mountInZygoteNamespacesCommand(patchedAPK, stockPath)
                )
                // The commands above report only the last one, so the mount is judged by what the
                // stock path holds afterward
                if (!execute(isMountedOverCommand(patchedPath, stockPath)).isSuccess) {
                    throw mounted.failure("Failed to mount APK")
                }
                // Replace any other APK running processes still hold, and restart the app so its
                // next process inherits the patched APK view
                val mountSplits = splitPaths.joinToString("") { splitPath ->
                    unmountBindCommands(splitPath) + "; " +
                            "mount -o bind $patchedPath $splitPath; " +
                            mountInZygoteNamespacesCommand(patchedAPK, splitPath) + "; " +
                            replaceOtherMountsCommand(patchedAPK, splitPath) + "; "
                }
                execute(
                    replaceOtherMountsCommand(patchedAPK, stockPath) + "; " +
                            mountSplits +
                            frameworkWatcherCommand(packageName, "watch") + "; " +
                            moduleStatusCommand(packageName, "Mounted the patched APK in Morphe") + "; " +
                            forceStop + "; " +
                            detachCommand(packageName) + "; " +
                            recompileCommand(packageName)
                )
            }

            mountChanges.emit(packageName)
        }
    }

    /**
     * Lifts the mount over [packageName].
     *
     * @param recompile Whether to compile the stock app again, see [recompileCommand]. Not worth it when
     *   the app is mounted or installed again right after, which compiles it once more.
     */
    suspend fun unmount(packageName: String, recompile: Boolean = true) {
        withContext(Dispatchers.IO) {
            val stockAPK = pm.getPackageInfo(packageName)?.applicationInfo?.sourceDir
                ?: return@withContext
            val stockPaths = (listOf(stockAPK) + patchedSplitPaths(packageName)).map { it.shellQuote() }
            val removeRedirect = noMountBin()?.shellQuote()?.let { nm ->
                stockPaths.joinToString("") { noMountRemoveCommand(nm, it) + "; " }
            }.orEmpty()

            // Force-stop the app so it restarts clean without the unmounted patched APK.
            execute(
                removeRedirect +
                        stockPaths.joinToString("") { unmountBindCommands(it) + "; " } +
                        frameworkWatcherCommand(packageName, "stop") + "; " +
                        moduleStatusCommand(packageName, "Unmounted in Morphe until the next boot") + "; " +
                        "am force-stop ${packageName.shellQuote()}"
            ).assertSuccess("Failed to unmount APK")
            if (recompile) execute(recompileCommand(packageName))
            mountChanges.emit(packageName)
        }
    }

    /**
     * Writes the module that mounts [patchedAPK] over [packageName] at every boot.
     *
     * The module is staged beside the files it replaces and only switched in after [onStaged].
     * A failure or a process killed during the slow copies leaves the previous module in place,
     * still matching what was recorded about it.
     *
     * [stockAPK], an APK or a split archive, is only installed when the matching stock app is
     * missing. The stock copy the module mounts at boot always comes from the installed APK, and
     * [repairStock] supplies an original to install again when that APK does not read as stock.
     */
    suspend fun install(
        patchedAPK: File,
        stockAPK: File?,
        packageName: String,
        version: String,
        label: String,
        repairStock: suspend () -> File? = { null },
        onStage: (MountStage) -> Unit = {},
        onStaged: suspend () -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }

        // Use new path for new installations
        val moduleId = moduleId(packageName)
        val modulePath = "$MODULES_PATH/$moduleId"

        unmount(packageName)
        removeOtherRootInstalls(packageName)

        var installedStockInfo = pm.getPackageInfo(packageName)
        var stockRestored = false

        suspend fun restoreStock(stockApp: File, force: Boolean) {
            val stockInfo = readStockInfo(stockApp)
                ?: error("Failed to get package info for stock app")
            if (stockInfo.packageName != packageName) {
                error("Stock APK package (${stockInfo.packageName}) does not match $packageName")
            }

            if (force || installedStockInfo?.isBuildOf(stockInfo) != true) {
                onStage(MountStage.RESTORING_STOCK)
                // The same build installed again settles only at a new path, or a failed install
                // would pass for one that landed
                val previousPath = installedStockInfo?.applicationInfo?.sourceDir.takeIf { force }
                installStockApp(stockApp, packageName) {
                    it.isBuildOf(stockInfo) && it.applicationInfo?.sourceDir != previousPath
                }
                stockRestored = true
            }

            installedStockInfo = pm.getPackageInfo(packageName)
        }

        stockAPK?.let { restoreStock(it, force = false) }

        onStage(MountStage.COPYING)
        var stockSnapshot = installedStockInfo?.applicationInfo?.sourceDir
            ?.takeIf { it.isNotBlank() }
            ?.let { snapshotInstalledStock(packageName, it) }
        if (stockSnapshot == null && installedStockInfo != null) {
            // Installed again only once, a stock app that still fails would fail the same way at boot
            val original = (if (stockRestored) null else stockAPK ?: repairStock())
                ?: throw StockApkMismatchException()
            restoreStock(original, force = true)
            onStage(MountStage.COPYING)
            stockSnapshot = installedStockInfo?.applicationInfo?.sourceDir
                ?.let { snapshotInstalledStock(packageName, it) }
                ?: throw StockApkMismatchException()
        }

        try {
            stageModule(patchedAPK, packageName, version, label, modulePath, installedStockInfo, stockSnapshot, onStaged)
        } finally {
            stockSnapshot?.delete()
        }
    }

    /**
     * Copies the installed stock APK at [path] into the cache as root reads it, or null when it is
     * not signed like the app PackageManager recorded. A patched APK still mounted there in root's
     * namespace would otherwise become the stock copy, and mounting that one at boot fails
     * PackageManager's certificate check, which removes the app.
     */
    private suspend fun snapshotInstalledStock(packageName: String, path: String): File? = withContext(Dispatchers.IO) {
        val expected = pm.getSignature(packageName) ?: return@withContext null
        // A copy cut short, by a full disk say, says nothing about the APK, so it fails the
        // install rather than reinstalling the stock app
        val copy = copyStockForApp(path)
        var genuine = false
        try {
            genuine = pm.getArchiveSignature(copy) == expected
        } finally {
            if (!genuine) copy.delete()
        }
        copy.takeIf { genuine }
    }

    /** Copies the stock APK at [path], readable only by root, into the cache. */
    private suspend fun copyStockForApp(path: String): File = withContext(Dispatchers.IO) {
        // Created by the app and only filled by root, so the app can still read it
        val copy = File.createTempFile("stock-", ".apk", app.cacheDir)
        try {
            execute("cat ${path.shellQuote()} > ${copy.absolutePath.shellQuote()}")
                .assertSuccess("Failed to copy the stock APK")
        } catch (e: Exception) {
            copy.delete()
            throw e
        }
        copy
    }

    /**
     * The package info of the base stock APK the module of [packageName] keeps, which
     * [restoreFromModule] installs again, or null when it cannot be read.
     */
    suspend fun moduleStockInfo(packageName: String): PackageInfo? = withContext(Dispatchers.IO) {
        val path = "$MODULES_PATH/${moduleId(packageName)}/$packageName-stock.apk"
        val copy = try {
            copyStockForApp(path)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return@withContext null
        }
        try {
            pm.getPackageInfo(copy)
        } finally {
            copy.delete()
        }
    }

    /** Stages and switches in the module of [install], keeping [stockSnapshot] as its stock APK. */
    private suspend fun stageModule(
        patchedAPK: File,
        packageName: String,
        version: String,
        label: String,
        modulePath: String,
        installedStockInfo: PackageInfo?,
        stockSnapshot: File?,
        onStaged: suspend () -> Unit
    ) {
        val installedStockPath = installedStockInfo?.applicationInfo?.sourceDir
        val stockMountPaths = collectStockMountPaths(packageName, installedStockPath)
        val stockModuleApk = "$modulePath/$packageName-stock.apk"
        // post-fs-data mounts this copy over the installed APK at boot, where one that differs fails
        // PackageManager's certificate check and the app is removed
        val stockCopy = stockSnapshot?.takeIf { stockMountPaths.isNotEmpty() }
        val stockModuleApkWritten = stockCopy != null
        // Kept for restoreFromModule alone, as the stock app installed again needs its splits too
        val stockSplitApks = if (stockModuleApkWritten) {
            installedStockInfo?.applicationInfo?.splitSourceDirs.orEmpty()
                .associateWith { "$modulePath/$packageName$STOCK_SPLIT_INFIX${File(it).name}" }
        } else {
            emptyMap()
        }

        val placeholders = mapOf(
            "__PKG_NAME__" to packageName,
            "__MANAGER_PKG__" to app.packageName,
            "__MODULE_ID__" to moduleId(packageName),
            "__VERSION__" to version,
            "__LABEL__" to label
        )
        val moduleFiles = MODULE_FILES.associateWith { file ->
            // Version and label come from the APK, and the scripts run as root at every boot
            val escape: (String) -> String =
                if (file in MODULE_SCRIPTS) { value -> value.shellQuote() } else { value -> value.singleLine() }
            app.assets.open("root/$file").use { String(it.readBytes()) }
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .let { text -> placeholders.entries.fold(text) { acc, [key, value] -> acc.replace(key, escape(value)) } }
        }
        val stockPathsFile = if (stockModuleApkWritten) {
            mapOf(STOCK_PATHS_FILE to stockMountPaths.joinToString("\n", postfix = "\n"))
        } else {
            emptyMap()
        }
        val noMountFile = NO_MOUNT_MARKER to noMountMarker(prefs.noMountOnly.get())
        val patchedSplitsFile = PATCHED_SPLITS_FILE to
                installedStockInfo?.applicationInfo?.splitSourceDirs.orEmpty().map(::File)
                    .filter { NativeLibs.hasLibrariesChangedIn(it, patchedAPK) }
                    .joinToString("") { "${it.name}\n" }
        val textFiles = (moduleFiles + stockPathsFile + noMountFile + patchedSplitsFile)
            .mapKeys { [name, _] -> "$modulePath/$name" }
        // Without it the scripts leave NoMount alone on Magisk too, as Morphe itself does
        val noMountCli = bundledNoMountCli.takeUnless { isMagisk() }
        val moduleNoMountCli = "$modulePath/$NO_MOUNT_MODULE_CLI"
        val executables = listOfNotNull(noMountCli?.let { moduleNoMountCli })
        val patchedModuleApk = "$modulePath/$packageName.apk"
        val apkPaths = listOfNotNull(patchedModuleApk, stockModuleApk.takeIf { stockModuleApkWritten }) +
                stockSplitApks.values

        try {
            stageModuleFiles(modulePath, textFiles)
            stockCopy?.let { stageCopy(it.absolutePath, stockModuleApk, "Stock APK doesn't exist") }
            stockSplitApks.forEach { [source, target] -> stageCopy(source, target, "Stock split APK doesn't exist") }
            stageCopy(patchedAPK.absolutePath, patchedModuleApk, "File doesn't exist")
            // The scripts cannot run the one in the app, whose path changes with every update
            noMountCli?.let { stageCopy(it.path, moduleNoMountCli, "NoMount CLI doesn't exist") }
            setStagedFilePermissions(
                apkPaths = apkPaths,
                executablePaths = MODULE_SCRIPTS.map { "$modulePath/$it" } + executables
            )

            onStaged()
        } catch (e: Throwable) {
            // Nothing is switched in yet, so the previous module stays as it was without the staged copies
            withContext(NonCancellable) { execute("rm -f ${modulePath.shellQuote()}/*.tmp") }
            throw e
        }
        commitStaged(textFiles.keys + apkPaths + executables)

        // Splits of the version staged before would not install beside this one
        val staleSplits = moduleStockSplits(packageName) - stockSplitApks.values.toSet()
        if (staleSplits.isNotEmpty()) execute("rm -f ${staleSplits.joinToString(" ") { it.shellQuote() }}")
    }

    /** The split APKs of the stock app the module of [packageName] keeps beside its stock APK. */
    private suspend fun moduleStockSplits(packageName: String): List<String> {
        val prefix = "$MODULES_PATH/${moduleId(packageName)}/$packageName$STOCK_SPLIT_INFIX"
        return execute($$"""for f in $${prefix.shellQuote()}*.apk; do [ -f "$f" ] && echo "$f"; done""")
            .out.filter { it.isNotBlank() }
    }

    /** The installed splits of [packageName] its module mounts the patched APK over, see [PATCHED_SPLITS_FILE]. */
    private suspend fun patchedSplitPaths(packageName: String): List<String> {
        val list = "$MODULES_PATH/${moduleId(packageName)}/$PATCHED_SPLITS_FILE"
        val names = execute("cat ${list.shellQuote()} 2>/dev/null").out.toSet()
        return pm.getPackageInfo(packageName)?.applicationInfo?.splitSourceDirs.orEmpty()
            .filter { File(it).name in names }
    }

    /** The package info of a stock APK, or of the base module of a split archive. */
    suspend fun readStockInfo(file: File): PackageInfo? =
        SplitApkInspector.withRepresentativeApk(file, app.cacheDir) { apk -> pm.getPackageInfo(apk) }

    /**
     * Installs [apkFile] with root, recording Google Play Store as its install source when [asPlayStore].
     * Kept to the user Morphe runs in, see [appUserId], as root would otherwise install for every user.
     *
     * The dex metadata of the APK goes along in the same session, see [dexMetadataOf], unless the
     * system rejects it, in which case the APK is installed alone.
     */
    suspend fun installPackage(apkFile: File, asPlayStore: Boolean) = withContext(Dispatchers.IO) {
        if (!apkFile.exists()) throw Exception("File doesn't exist")

        val source = if (asPlayStore) " -i ${PLAY_STORE_INSTALLER_PACKAGE.shellQuote()}" else ""
        // A session, as pm install takes no dex metadata, which the session pairs with the APK by name
        suspend fun install(): Shell.Result {
            val metadata = dexMetadataOf(apkFile)?.let { bytes ->
                app.cacheDir.resolve(DEX_METADATA_NAME).apply { writeBytes(bytes) }
            }
            try {
                val paths = listOfNotNull(apkFile.absolutePath, metadata?.absolutePath)
                return execute(
                    withSystemReadableCopies(INSTALL_TEMP_DIR, paths) { copies ->
                        sessionInstallCommand("-t -r --user $appUserId$source", listOf(BASE_APK_NAME, DEX_METADATA_NAME).zip(copies))
                    }
                )
            } finally {
                metadata?.delete()
            }
        }

        val result = install()
        val installed = if (!result.isSuccess && isDexMetadataRejection(result.failureDetail())) install() else result
        installed.assertSuccess("Failed to install APK")
    }

    /** Uninstalls [packageName] for the user Morphe runs in, the one [installPackage] installs for. */
    suspend fun uninstallPackage(packageName: String) = withContext(Dispatchers.IO) {
        execute(
            "pm uninstall --user $appUserId ${packageName.shellQuote()}"
        ).assertSuccess("Failed to uninstall app")
    }

    suspend fun uninstall(packageName: String) {
        if (isAppMounted(packageName))
            unmount(packageName)

        // A NoMount only module redirects the hidden system copy to its stock APK until the next
        // boot, and the rule would point at nothing once the module is gone
        val modulePath = "$MODULES_PATH/${moduleId(packageName)}"
        val removeStockRedirects = noMountBin()?.let { nm ->
            noMountRemoveRedirectsToCommand(nm.shellQuote(), "$modulePath/$packageName-stock.apk") + "; "
        }.orEmpty()
        execute(removeStockRedirects + reattachCommand(packageName) + "; rm -rf ${modulePath.shellQuote()}")
            .assertSuccess("Failed to delete files")
    }

    /**
     * Starts ("watch") or stops ("stop") the module's watcher for a framework restart, see service.sh,
     * in init's mount namespace where the framework starts. An older module's script has no watcher
     * and would mount the app all over again instead, so it is left alone.
     */
    private fun frameworkWatcherCommand(packageName: String, action: String): String {
        val script = "$MODULES_PATH/${moduleId(packageName)}/service.sh".shellQuote()
        return "if grep -q watch_framework_restarts $script; then " +
                "(nsenter -t 1 -m -- sh $script $action </dev/null >/dev/null 2>&1 &); fi"
    }

    /**
     * Sets the description root managers show for the module, so it does not read as mounted once
     * unmounted. Written the way set_status in service.sh writes it, see there why.
     */
    private fun moduleStatusCommand(packageName: String, status: String): String {
        val path = "$MODULES_PATH/${moduleId(packageName)}/module.prop"
        val prop = path.shellQuote()
        val staging = staged(path).shellQuote()
        val line = "description=$status"
        return "{ grep -qxF ${line.shellQuote()} $prop || " +
                "{ sed ${"s|^description=.*|$line|".shellQuote()} $prop > $staging && sync && mv -f $staging $prop; }; } 2>/dev/null"
    }

    /**
     * Resolve the path of the patched APK stored in the Morphe module directory.
     */
    private suspend fun resolvePatchedApkPath(packageName: String): String {
        val moduleApk = "$MODULES_PATH/${moduleId(packageName)}/$packageName.apk"
        if (execute("test -f ${moduleApk.shellQuote()}").isSuccess) return moduleApk

        throw Exception("Patched APK not found for mount")
    }

    /**
     * Copies [sourcePath] to the staging file of [targetPath] in the same directory. The module's
     * APK is bind mounted over the app at boot, so a copy cut short by a full disk or a power loss
     * must never be left under the name the mount script looks for.
     */
    private suspend fun stageCopy(sourcePath: String, targetPath: String, missingMessage: String) {
        val source = sourcePath.shellQuote()
        val staging = staged(targetPath).shellQuote()

        if (!execute("test -f $source").isSuccess) throw Exception(missingMessage)

        execute("cp $source $staging || { rm -f $staging; false; }")
            .assertSuccess("Failed to copy $sourcePath to $targetPath")
    }

    /** Moves the staged files of [targetPaths] over them in a single call, so the switch is near instant. */
    private suspend fun commitStaged(targetPaths: Collection<String>) {
        execute(targetPaths.joinToString(" && ") { commitStagedCommand(it) })
            .assertSuccess("Failed to put the module in place")
    }

    /**
     * Moves the staged file of [targetPath] over it. Kernels before 3.18 refuse to rename over a
     * path mounted on in any other namespace until the next boot, so the staged contents are then
     * written into the file in place, which keeps its owner, mode and SELinux context.
     */
    private fun commitStagedCommand(targetPath: String): String {
        val staging = staged(targetPath).shellQuote()
        val target = targetPath.shellQuote()
        return $$"""
            { err=$(mv -f $$staging $$target 2>&1) || case "$err" in
                *"Device or resource busy"*) cat $$staging > $$target && rm -f $$staging ;;
                *) echo "$err" >&2; false ;;
            esac; }
        """.trimIndent()
    }

    /**
     * Installs the stock app from [stockApp], see [installStockApks]. A split archive is installed
     * from its own modules: the merged APK patching builds from one keeps the base module's signing
     * block over contents it no longer describes, so PackageManager rejects it.
     */
    private suspend fun installStockApp(stockApp: File, packageName: String, settled: (PackageInfo) -> Boolean) {
        val extractDir = app.cacheDir.resolve("stock-splits-$packageName")

        try {
            val modules = if (SplitArchive.isSplitArchive(stockApp)) {
                withContext(Dispatchers.IO) {
                    extractDir.deleteRecursively()
                    extractDir.mkdirs()
                    ZipFile(stockApp).use { zip ->
                        SplitArchive.modules(zip).map { entry ->
                            extractDir.resolve(entry.name).also { module ->
                                zip.getInputStream(entry).use { input -> module.outputStream().use { input.copyTo(it) } }
                            }
                        }.toList()
                    }
                }.ifEmpty { error("Split archive does not contain any APK entries") }
            } else {
                listOf(stockApp)
            }
            installStockApks(modules.map { it.absolutePath }, packageName, settled)
        } finally {
            extractDir.deleteRecursively()
        }
    }

    /**
     * Installs [apkPaths], the APKs of the stock app, in one session as a store does, and waits for
     * PackageManager to hold a build [settled] accepts. They are read as root, so they can be files
     * only root reaches, as the copies a module keeps are.
     *
     * @throws StockAppInstallException If no such build settles.
     */
    private suspend fun installStockApks(apkPaths: List<String>, packageName: String, settled: (PackageInfo) -> Boolean) {
        // A module that fails to write abandons the session, so nothing half installed is left
        val result = execute(
            withSystemReadableCopies("/data/local/tmp/morphe-stock-$packageName", apkPaths) { copies ->
                sessionInstallCommand("-r -d --user $appUserId", apkPaths.map { File(it).name }.zip(copies))
            }
        )

        val settledInTime = withTimeoutOrNull(STOCK_INSTALL_SETTLE_TIMEOUT) {
            while (pm.getPackageInfo(packageName)?.let(settled) != true) delay(STOCK_INSTALL_SETTLE_POLL)
        } != null
        if (!settledInTime) {
            if (!result.isSuccess) throw StockAppInstallException(result.failureDetail())
            throw StockAppInstallException("Stock app install did not settle")
        }
    }

    /**
     * A single-line command that installs files in one PackageManager session created with [options], and
     * abandons the session if a file fails to write, so nothing half installed is left.
     *
     * @param files The name each file gets in the session, with its quoted path.
     */
    private fun sessionInstallCommand(options: String, files: List<Pair<String, String>>): String {
        val writes = files.joinToString(" && ") { [name, path] ->
            $$"""pm install-write -S "$(stat -c %s $$path)" "$session" $${name.shellQuote()} $$path"""
        }
        return $$"""session="$(pm install-create $$options | sed -n 's/.*\[\([0-9]*\)\].*/\1/p')" && [ -n "$session" ] && { $$writes && pm install-commit "$session" || { pm install-abandon "$session"; false; }; }"""
    }

    /**
     * A command that runs [install] on copies of [apkPaths] in [tempDir] and removes them whatever it
     * returns. PackageManager opens the paths as system_server, which SELinux keeps out of the app's
     * private files under root solutions other than Magisk, while it may read /data/local/tmp.
     *
     * @param install Builds the single-line install command from the quoted paths of the copies.
     */
    private fun withSystemReadableCopies(
        tempDir: String,
        apkPaths: List<String>,
        install: (copies: List<String>) -> String
    ): String {
        val dir = tempDir.shellQuote()
        val copies = apkPaths.map { "$tempDir/${File(it).name}".shellQuote() }

        // The subshell keeps exit from closing the shared root shell, which would leave the
        // commands queued after this one reading nothing back
        return $$"""
            (
                rm -rf $$dir;
                mkdir -p $$dir &&
                cp $${apkPaths.joinToString(" ") { it.shellQuote() }} $$dir/ &&
                chmod 644 $$dir/* &&
                $${install(copies)};
                result=$?;
                rm -rf $$dir;
                exit $result
            )
        """.trimIndent()
    }

    private fun PackageInfo.isBuildOf(other: PackageInfo) =
        pm.getVersionCode(this) == pm.getVersionCode(other) && versionName == other.versionName

    /**
     * Whether the module of [packageName] still holds the patched APK it mounts and the stock APK it
     * was staged from, which is all [restoreFromModule] needs.
     */
    suspend fun hasModuleCopies(packageName: String) = withContext(Dispatchers.IO) {
        val modulePath = "$MODULES_PATH/${moduleId(packageName)}"
        hasRootAccess() && execute(
            "test -f ${"$modulePath/$packageName.apk".shellQuote()} && " +
                    "test -f ${"$modulePath/$packageName-stock.apk".shellQuote()}"
        ).isSuccess
    }

    /**
     * Puts a mount another version replaced, usually a store update, back from the copies its
     * module keeps, which outlast any Morphe saved: the stock APK it was staged from is installed
     * again with its splits and the module staged anew over it, as the reinstalled app has moved.
     * [version] is the one the module mounts. The module is mounted again by [mount].
     */
    suspend fun restoreFromModule(
        packageName: String,
        version: String,
        onStage: (MountStage) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val modulePath = "$MODULES_PATH/${moduleId(packageName)}"

        onStage(MountStage.RESTORING_STOCK)
        installStockApks(
            listOf("$modulePath/$packageName-stock.apk") + moduleStockSplits(packageName),
            packageName
        ) { it.versionName == version }

        val label = pm.getPackageInfo(packageName)?.let { with(pm) { it.label() } } ?: packageName
        install(File("$modulePath/$packageName.apk"), null, packageName, version, label, onStage = onStage)
    }

    private suspend fun collectStockMountPaths(
        packageName: String,
        installedStockPath: String?
    ): List<String> {
        val hiddenSystemPath = execute("dumpsys package ${packageName.shellQuote()} 2>/dev/null")
            .out
            .hiddenSystemPackagePath(packageName)

        return listOfNotNull(
            installedStockPath?.takeIf { it.isNotBlank() },
            hiddenSystemPath
        ).distinct()
    }

    /** Stages each of [files], keyed by the path it ends up at, in [modulePath], which is created first. */
    private suspend fun stageModuleFiles(modulePath: String, files: Map<String, String>) {
        val commands = listOf("mkdir -p ${modulePath.shellQuote()}") + files.map { [path, content] ->
            "printf '%s' ${content.shellQuote()} > ${staged(path).shellQuote()}"
        }
        execute(commands.joinToString(" && ")).assertSuccess("Failed to write the module files")
    }

    // A move keeps the owner, mode and SELinux context, so the staged files get them up front
    private suspend fun setStagedFilePermissions(apkPaths: List<String>, executablePaths: List<String>) {
        val commands = apkPaths.map { staged(it).shellQuote() }.flatMap { path ->
            listOf(
                "chmod 644 $path",
                "chown system:system $path",
                "chcon u:object_r:apk_data_file:s0 $path"
            )
        } + executablePaths.map { "chmod +x ${staged(it).shellQuote()}" }
        execute(commands.joinToString(" && ")).assertSuccess("Failed to set file permissions")
    }

    // The toybox nsenter reads every option up to the command as its own and rejects
    // mount's -o, so the command is set apart with --
    // Where zygote's /data is a slave of the root one, the root mount already reached it, and a
    // second layer would take two unmounts to lift, which hiding modules do only once
    private fun mountInZygoteNamespacesCommand(patchedAPK: String, targetPath: String): String {
        val sourcePath = patchedAPK.shellQuote()
        // Mount tables name a source by its path within the data partition
        val mountSource = patchedAPK.removePrefix("/data")

        return $$"""
            for zpid in $(pidof zygote64) $(pidof zygote); do
                grep -qF " "$${mountSource.shellQuote()}" "$$targetPath" " /proc/$zpid/mountinfo ||
                    nsenter -t "$zpid" -m -- mount -o bind $$sourcePath $$targetPath 2>/dev/null || true;
            done
        """.trimIndent()
    }

    // Succeeds when the root namespace sees the source file at the target path, which a bind mount
    // of it there shows as the same device and inode
    private fun isMountedOverCommand(sourcePath: String, targetPath: String) =
        "[ \"$(stat -Lc %d:%i $targetPath)\" = \"$(stat -Lc %d:%i $sourcePath)\" ]"

    // Processes started before the mount, such as System UI, keep what their namespace held, and an
    // APK another root install left there makes them look up the app's resources in another version.
    // A previous patched APK counts too, it shows up marked deleted once a new one replaced it.
    // Morphe's own namespace is skipped so the APK it reads back for patching stays the stock one.
    // Hundreds of processes share a few namespaces, and forking for each of them takes seconds.
    // The candidates are found in single passes instead, and one per namespace is entered.
    // In a container with its own /proc, Android tools fail to find themselves there and crash in a
    // loop, so it is skipped
    private fun replaceOtherMountsCommand(patchedAPK: String, targetPath: String): String {
        val sourcePath = patchedAPK.shellQuote()
        // Mount tables name a source by its path within the data partition
        val mountSource = patchedAPK.removePrefix("/data")

        return $$"""
            own_ns=$(stat -Lc %i /proc/$${Process.myPid()}/ns/mnt);
            for pid in $(grep -F " "$$targetPath" " /proc/[0-9]*/mountinfo 2>/dev/null |
                grep -vF " "$${mountSource.shellQuote()}" "$$targetPath" " |
                sed 's|/mountinfo:.*|/ns/mnt|' | sort -u | xargs stat -Lc '%i %n' 2>/dev/null |
                grep -v "^$own_ns " | sort -u -k1,1 | cut -d/ -f3); do
                [ -e "/proc/$pid/root/proc/self/exe" ] || continue;
                $${liftLayersOfPidCommand(targetPath)};
                nsenter -t "$pid" -m -- mount -o bind $$sourcePath $$targetPath 2>/dev/null || true;
            done
        """.trimIndent()
    }

    /**
     * Removes what other managers' root installs of the app leave behind. They mount their own APK
     * over the same stock path at boot, racing the module, so only one of them can be kept.
     */
    private suspend fun removeOtherRootInstalls(packageName: String) {
        val paths = listOf(
            // ReVanced Manager before its rewrite, with a boot script outside the modules
            "/data/adb/service.d/$packageName.sh",
            "/data/adb/revanced/$packageName",
            // ReVanced Manager
            "$MODULES_PATH/$packageName-ReVanced",
            // Universal ReVanced Manager, and Morphe before its modules were renamed
            "$MODULES_PATH/$packageName-revanced"
        )
        val removed = execute(
            paths.joinToString("; ") { path ->
                "if [ -e ${path.shellQuote()} ]; then rm -rf ${path.shellQuote()} && echo ${path.shellQuote()}; fi"
            } + "; true"
        ).out
        removed.forEach { Log.i(TAG, "Removed another root install: $it") }
    }

    // A rule is only deleted under the UID scope it was added with, so the unscoped one other root
    // installs add for the same path goes too
    private fun noMountRemoveCommand(nm: String, stockPath: String) =
        "$nm rule del $NO_MOUNT_SCOPE $stockPath 2>/dev/null; $nm rule del $stockPath 2>/dev/null; true"

    // Removes the unscoped rules redirecting to the real path, which are listed as "virtual -> real"
    private fun noMountRemoveRedirectsToCommand(nm: String, realPath: String) =
        $$"""
            $$nm rule list 2>/dev/null | grep -F $${" -> $realPath".shellQuote()} | sed 's| -> .*||' |
                while IFS= read -r path; do $$nm rule del "$path"; done; true
        """.trimIndent()

    // A namespace can hold the patched APK twice, once propagated from the root namespace and
    // once mounted into it directly, and a single umount only lifts the top one. Morphe's own
    // namespace was copied from zygote's, so it is cleared too or the APK it reads back for
    // patching stays the patched one
    private fun unmountBindCommands(targetPath: String) =
        $$"""
            for pid in $(pidof zygote64) $(pidof zygote) $${Process.myPid()}; do
                $${liftLayersOfPidCommand(targetPath)};
            done;
            $${liftLayersCommand(targetPath, "/proc/self/mountinfo", "umount -l $targetPath")};
            true
        """.trimIndent()

    /**
     * Runs [umount] while [mountTable] lists the quoted [targetPath], one layer per run. Bounded, as
     * a root that hides mounts can report each umount as done and hold the shell there forever.
     */
    private fun liftLayersCommand(targetPath: String, mountTable: String, umount: String) =
        "for _ in 1 2 3 4 5 6 7 8 9 10; do " +
                "grep -qF \" \"$targetPath\" \" $mountTable && $umount 2>/dev/null || break; done"

    /** [liftLayersCommand] in the namespace of the process the shell holds in `$pid`. */
    private fun liftLayersOfPidCommand(targetPath: String) = liftLayersCommand(
        targetPath,
        mountTable = $$"\"/proc/$pid/mountinfo\"",
        umount = $$"nsenter -t \"$pid\" -m -- umount -l $$targetPath"
    )

    /**
     * Compiles [packageName] again as a fresh install would, in the background, as it takes a while. Code
     * compiled for the APK that was under the stock path before no longer matches it, so ART would run
     * the app uncompiled until the device next compiles apps while idle. The patched APK brings its own
     * baseline profile, which ART reads from it on Android 15 and up.
     */
    private fun recompileCommand(packageName: String) =
        "(pm compile --reset ${packageName.shellQuote()} </dev/null >/dev/null 2>&1 &)"

    /**
     * Hides the app from Play Store updates, which would replace the stock APK under the mount, when
     * zygisk-detach is installed. The marker records that Morphe detached it, not the user.
     */
    private fun detachCommand(packageName: String): String {
        val marker = "$MODULES_PATH/${moduleId(packageName)}/$DETACHED_MARKER".shellQuote()
        return $$"""
            if [ -x $$DETACH_BIN ] && out=$($$DETACH_BIN detach $${packageName.shellQuote()} 2>/dev/null); then
                case "$out" in *"already detached"*) ;; *) touch $$marker ;; esac;
            fi; true
        """.trimIndent()
    }

    /** Gives the app back to Play Store updates, unless the user detached it before Morphe did. */
    private fun reattachCommand(packageName: String): String {
        val marker = "$MODULES_PATH/${moduleId(packageName)}/$DETACHED_MARKER".shellQuote()
        return "if [ -f $marker ] && [ -x $DETACH_BIN ]; then " +
                "$DETACH_BIN reattach ${packageName.shellQuote()} >/dev/null 2>&1; fi"
    }

    companion object {
        const val MODULES_PATH = "/data/adb/modules"

        /**
         * The module an app is mounted by, which is both the directory holding it and the id it
         * declares. Root implementations look a module up by its id and expect to find it at
         * that path, so the two are the same string or the module cannot be managed at all.
         */
        fun moduleId(packageName: String) = "$packageName-morphe"

        private fun Shell.Result.assertSuccess(errorMessage: String) {
            if (!isSuccess) throw failure(errorMessage)
        }

        /** [errorMessage] with what the shell printed, if anything. */
        private fun Shell.Result.failure(errorMessage: String): Exception {
            val detail = failureDetail()
            return Exception(if (detail.isBlank()) errorMessage else "$errorMessage: $detail")
        }

        private fun Shell.Result.failureDetail() = (err + out).joinToString("\n").trim()

        // Two or more segments, each starting with a letter, as Android requires of a package name
        private val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        internal fun isValidPackageName(packageName: String) = PACKAGE_NAME.matches(packageName)

        private fun String.singleLine() = replace(Regex("[\r\n]+"), " ")

        private fun staged(path: String) = "$path.tmp"

        private const val ROOT_CHECK_INTERVAL_MS = 1_000L
        private const val NO_MOUNT_CHECK_INTERVAL_MS = 5_000L
        private val STOCK_INSTALL_SETTLE_TIMEOUT = Duration.ofSeconds(30L)
        private val STOCK_INSTALL_SETTLE_POLL = 1_000.milliseconds

        /** Where [installPackage] copies the APK to, a directory system_server is allowed to read. */
        private const val INSTALL_TEMP_DIR = "/data/local/tmp/morphe-install"

        /** The scripts the root manager runs, which have to be executable. action.sh opens the app from the module list. */
        private val MODULE_SCRIPTS = listOf("service.sh", "post-fs-data.sh", "action.sh")

        /**
         * Declares the module to Treat Wheel, which unmounts it in every process but the patched
         * app's own, so no other app sees the mount. See `assets/root/tw_config`.
         */
        private const val TREAT_WHEEL_CONFIG = "tw_config"

        private val MODULE_FILES = MODULE_SCRIPTS + listOf("module.prop", TREAT_WHEEL_CONFIG)
        private const val STOCK_PATHS_FILE = "stock-paths.txt"

        /** Lists the installed splits the patched APK is mounted over too, see [NativeLibs.hasLibrariesChangedIn]. */
        private const val PATCHED_SPLITS_FILE = "patched-splits.txt"

        // Between the package name and the split's own file name, so no split reads as the stock APK
        private const val STOCK_SPLIT_INFIX = "-stock-"
        /** Holds "1" when the module may only redirect with NoMount and never falls back to a bind mount. */
        private const val NO_MOUNT_MARKER = "nomount-only"

        private fun noMountMarker(noMountOnly: Boolean) = if (noMountOnly) "1" else "0"

        /** Where NoMount puts its CLI, linked next to the root manager's own tools. */
        private val NO_MOUNT_BINS = listOf(
            "/data/adb/modules/nomount/bin/nm",
            "/data/adb/ksu/bin/nm",
            "/data/adb/ap/bin/nm"
        )

        /** The bundled NoMount CLI, see `nomount.c`, and the name a module keeps its copy under. */
        private const val NO_MOUNT_LIBRARY = "libnomount.so"
        private const val NO_MOUNT_MODULE_CLI = "nm"

        /** The driver protocol that brought UID scoped rules. */
        private const val NO_MOUNT_MIN_PROTOCOL = 22

        /** The NoMount release that brought [NO_MOUNT_MIN_PROTOCOL]. */
        private const val NO_MOUNT_MIN_VERSION = "2.2.0"

        // Every UID but system_server's, so PackageManager keeps seeing the stock APK it verifies
        private const val NO_MOUNT_SCOPE = "--uid-range all --uid-excluded 1000-1000"

        /** Where zygisk-detach puts its CLI. */
        private const val DETACH_BIN = "$MODULES_PATH/zygisk-detach/detach"
        /** Present when Morphe, not the user, detached the app with zygisk-detach. */
        private const val DETACHED_MARKER = "detached"
    }
}

/** The steps of a mount install that take long enough to be named while they run. */
enum class MountStage {
    RESTORING_STOCK,
    COPYING,
    MOUNTING
}

class StockAppInstallException(detail: String) : Exception(
    if (detail.isBlank()) "Failed to install stock app" else "Failed to install stock app: $detail"
)

/** The installed APK root reads is not signed like the installed app, with no original to install again. */
class StockApkMismatchException : Exception("The installed APK is not the original app")

private fun Shell.Result.hasRootUid() = isSuccess && out.any { line ->
    line.contains("uid=0")
}

private fun List<String>.hiddenSystemPackagePath(packageName: String): String? {
    var inHiddenSection = false
    var inPackage = false

    for (rawLine in this) {
        val line = rawLine.trim()
        if (line.contains("Hidden system package")) {
            inHiddenSection = true
            inPackage = false
            continue
        }
        if (!inHiddenSection) continue

        if (line.startsWith("Package [")) {
            inPackage = line.startsWith("Package [$packageName]")
            continue
        }
        if (!inPackage) continue

        if (line.startsWith("resourcePath=") || line.startsWith("codePath=")) {
            return line.substringAfter('=').trim().takeIf { it.isNotBlank() }
        }
    }

    return null
}
