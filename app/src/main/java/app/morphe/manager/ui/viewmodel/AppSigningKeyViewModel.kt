/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/viewmodel/ImportExportViewModel.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.domain.apk.LocalApkSources
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.SignedInstall
import app.morphe.manager.domain.backup.AutoBackup
import app.morphe.manager.domain.manager.KeystoreManager
import app.morphe.manager.domain.manager.OpenedKey
import app.morphe.manager.domain.manager.SigningKeyInfo
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.notification.reportingFailure
import app.morphe.patcher.apk.ApkSigner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.deleteIfExists

/**
 * The signing key and the patched apps on the device.
 *
 * @param key The key patching signs with, null until the first patch creates one.
 * @param apps The apps signed with it, by name.
 * @param otherApps Those signed with another one, which take no update signed with it.
 */
@Immutable
data class SigningKeyState(
    val key: SigningKeyInfo?,
    val apps: List<SignedInstall>,
    val otherApps: List<SignedInstall>
) {
    companion object {
        /** Told apart by [key] alone, as its keystore can hold older ones patching no longer signs with. */
        fun of(key: SigningKeyInfo?, installs: List<SignedInstall>): SigningKeyState {
            val [apps, otherApps] = installs.sortedBy { it.name.lowercase() }
                .partition { key?.sha256 in it.certificates }
            return SigningKeyState(key, apps, otherApps)
        }
    }
}

/** The key patched apps are signed with, backed up to a file and brought back from one. */
class AppSigningKeyViewModel(
    private val app: Application,
    private val messages: UserMessages,
    private val keystoreManager: KeystoreManager,
    private val autoBackup: AutoBackup,
    private val localApkSources: LocalApkSources,
    pm: PM
) : ViewModel() {
    private val contentResolver = app.contentResolver

    // Counts the imports and exports, as each changes what is shown
    private val transfers = MutableStateFlow(0)

    /** Read anew as apps come and go while the page is on screen, null until first read. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<SigningKeyState?> = merge(transfers, pm.packageChanges)
        .mapLatest { readState() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // A copy of the keystore being imported, kept while the user is asked what opens it
    private var openedKeystore by mutableStateOf<Path?>(null)

    /** Whether the keystore being imported opens with none of the credentials known. */
    val needsCredentials: Boolean get() = openedKeystore != null

    /** The alias and password that last failed to open it. */
    var refusedCredentials by mutableStateOf<Pair<String, String>?>(null)
        private set

    // The key being imported, kept while the user is asked whether it may replace the current one
    private var openedKey by mutableStateOf<OpenedKey?>(null)

    /** Whether the import would lose the current key for good, as no file is known to hold a copy of it. */
    val needsConsent: Boolean get() = openedKey != null

    private suspend fun readState(): SigningKeyState = coroutineScope {
        val installs = async { localApkSources.signedInstalls() }
        SigningKeyState.of(key = readKey(), installs = installs.await())
    }

    private suspend fun readKey(): SigningKeyInfo? = keystoreManager.signingKeyInfo()?.let {
        // The backup folder can hold a copy that never went on record
        it.copy(copiedAt = it.copiedAt ?: autoBackup.signingKeyCopiedAt(it))
    }

    fun import(source: Uri) = launchImport {
        val keystore = withContext(Dispatchers.IO) {
            File.createTempFile("signing", "ks", app.cacheDir).toPath().also { copy ->
                contentResolver.openInputStream(source)!!.use {
                    Files.copy(it, copy, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }

        // No credentials open a file that is no keystore, so none are asked for
        val data = withContext(Dispatchers.IO) { Files.readAllBytes(keystore) }
        if (ApkSigner.KeyStoreType.of(data) == null) {
            withContext(Dispatchers.IO) { keystore.deleteIfExists() }
            throw IllegalArgumentException("Unrecognized keystore format")
        }

        for (alias in aliases) {
            for (password in knownPasswords) {
                if (import(keystore, alias, password)) return@launchImport
            }
        }

        refusedCredentials = null
        openedKeystore = keystore
    }

    /** Goes on with an import that [needsCredentials]. */
    fun importWith(alias: String, password: String) = launchImport {
        val keystore = openedKeystore ?: return@launchImport
        if (!import(keystore, alias, password)) refusedCredentials = alias to password
    }

    /** Goes on with an import that [needsConsent]. */
    fun replaceKey() = launchImport {
        val key = openedKey ?: return@launchImport
        openedKey = null
        import(key)
    }

    fun cancelImport() {
        openedKeystore?.deleteIfExists()
        openedKeystore = null
        openedKey = null
    }

    private fun launchImport(block: suspend () -> Unit) = viewModelScope.launch {
        messages.reportingFailure(R.string.settings_system_import_keystore_failed, "Failed to import keystore") {
            block()
        }
    }

    /** Imports the key [alias] of [keystore] or asks about it first. False if [password] does not open it. */
    private suspend fun import(keystore: Path, alias: String, password: String): Boolean {
        val key = keystoreManager.open(alias, password, keystore.toFile()) ?: return false
        val current = readKey()
        // The copy holds the private key
        withContext(Dispatchers.IO) { keystore.deleteIfExists() }
        openedKeystore = null

        if (current != null && current.copiedAt == null && current.sha256 != key.sha256) {
            openedKey = key
        } else {
            import(key)
        }
        return true
    }

    private suspend fun import(key: OpenedKey) {
        keystoreManager.import(key)
        messages.show(R.string.settings_system_import_keystore_success)
        transfers.update { it + 1 }
    }

    fun export(target: Uri) = viewModelScope.launch {
        messages.reportingFailure(R.string.settings_system_export_keystore_failed, "Failed to export keystore") {
            withContext(Dispatchers.IO) {
                keystoreManager.export(contentResolver.openOutputStream(target, "wt")!!)
            }
            transfers.update { it + 1 }
            messages.show(R.string.settings_system_export_keystore_success)
        }
    }

    override fun onCleared() = cancelImport()

    private companion object {
        val aliases = arrayOf(KeystoreManager.DEFAULT, "alias", "Morphe Key")
        val knownPasswords = arrayOf("Morphe", "s3cur3p@ssw0rd")
    }
}
