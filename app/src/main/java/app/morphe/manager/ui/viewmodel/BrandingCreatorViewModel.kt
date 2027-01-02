/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.notification.UserMessages
import kotlinx.coroutines.launch

/** What the pages making a picture for the branding patches share: writing it out and saying how that went. */
abstract class BrandingCreatorViewModel(private val messages: UserMessages) : ViewModel() {
    /** Whether the files are being written, which the page waits for. */
    var isCreating by mutableStateOf(false)
        private set

    /** Runs [write] and hands the folder it wrote to [onCreated], the page staying as it is where it failed. */
    protected fun create(
        @StringRes done: Int,
        @StringRes failed: Int,
        onCreated: (String) -> Unit,
        write: suspend () -> String?
    ) {
        if (isCreating) return
        isCreating = true
        viewModelScope.launch {
            val folder = write()
            isCreating = false
            messages.show(if (folder != null) done else failed)
            if (folder != null) onCreated(folder)
        }
    }
}
