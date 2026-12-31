/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.util.LOG_TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The apps on the device that can be patched with universal patches. */
class InstalledAppsViewModel(private val apks: PatchFlowApks) : ViewModel() {
    /** The apps by label, null until they are read. */
    val apps: StateFlow<List<InstalledAppPickerItem>?>
        field = MutableStateFlow<List<InstalledAppPickerItem>?>(null)

    init {
        viewModelScope.launch {
            apps.value = try {
                apks.installedApps()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "Failed to load installed apps", e)
                emptyList()
            }
        }
    }
}
