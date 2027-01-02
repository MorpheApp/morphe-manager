/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import org.koin.androidx.compose.koinViewModel

/**
 * The one [VM] behind every screen that asks for it, kept by the activity rather than by the screen.
 * For work that goes on once its screen is left, and for what several screens show alike.
 */
@Composable
inline fun <reified VM : ViewModel> sharedViewModel(): VM =
    koinViewModel(viewModelStoreOwner = LocalActivity.current as ComponentActivity)
