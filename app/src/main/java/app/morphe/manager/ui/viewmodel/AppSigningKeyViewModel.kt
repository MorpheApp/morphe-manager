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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.domain.manager.KeystoreManager
import app.morphe.manager.domain.manager.SigningKeyInfo
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.notification.reportingFailure
import app.morphe.patcher.apk.ApkSigner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.deleteIfExists

/** The key patched apps are signed with, backed up to a file and brought back from one. */
class AppSigningKeyViewModel(
    private val app: Application,
    private val messages: UserMessages,
    private val keystoreManager: KeystoreManager
) : ViewModel() {
    private val contentResolver = app.contentResolver

    /** Whether [key] is still being read. */
    var isLoading by mutableStateOf(true)
        private set

    /** The key patching signs with, null until the first patch creates one. */
    var key by mutableStateOf<SigningKeyInfo?>(null)
        private set

    // A copy of the keystore being imported, kept while the user is asked what opens it
    private var openedKeystore by mutableStateOf<Path?>(null)

    /** Whether the keystore being imported opens with none of the credentials known. */
    val needsCredentials: Boolean get() = openedKeystore != null

    /** The alias and password that last failed to open it. */
    var refusedCredentials by mutableStateOf<Pair<String, String>?>(null)
        private set

    init {
        viewModelScope.launch { readKey() }
    }

    private suspend fun readKey() {
        key = keystoreManager.signingKeyInfo()
        isLoading = false
    }

    fun import(source: Uri) = viewModelScope.launch {
        messages.reportingFailure(R.string.settings_system_import_keystore_failed, "Failed to import keystore") {
            val keystore = withContext(Dispatchers.IO) {
                File.createTempFile("signing", "ks", app.cacheDir).toPath().also {
                    Files.copy(contentResolver.openInputStream(source)!!, it, StandardCopyOption.REPLACE_EXISTING)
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
                    if (import(keystore, alias, password)) return@launch
                }
            }

            refusedCredentials = null
            openedKeystore = keystore
        }
    }

    /** Goes on with an import that [needsCredentials]. */
    fun importWith(alias: String, password: String) = viewModelScope.launch {
        val keystore = openedKeystore ?: return@launch
        if (!import(keystore, alias, password)) refusedCredentials = alias to password
    }

    fun cancelImport() {
        openedKeystore?.deleteIfExists()
        openedKeystore = null
    }

    private suspend fun import(keystore: Path, alias: String, password: String): Boolean {
        val imported = keystoreManager.import(alias, password, keystore.toFile())
        if (imported) {
            messages.show(R.string.settings_system_import_keystore_success)
            // The copy holds the private key
            withContext(Dispatchers.IO) { keystore.deleteIfExists() }
            openedKeystore = null
            readKey()
        }
        return imported
    }

    fun export(target: Uri) = viewModelScope.launch {
        messages.reportingFailure(R.string.settings_system_export_keystore_failed, "Failed to export keystore") {
            withContext(Dispatchers.IO) {
                keystoreManager.export(contentResolver.openOutputStream(target)!!)
            }
            messages.show(R.string.settings_system_export_keystore_success)
        }
    }

    override fun onCleared() = cancelImport()

    private companion object {
        val aliases = arrayOf(KeystoreManager.DEFAULT, "alias", "Morphe Key")
        val knownPasswords = arrayOf("Morphe", "s3cur3p@ssw0rd")
    }
}
