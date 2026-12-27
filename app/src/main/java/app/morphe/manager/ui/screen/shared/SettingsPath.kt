/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import app.morphe.manager.util.settingsPath

/** [settingsPath] in the language the UI is shown in. */
@Composable
fun settingsPath(@StringRes vararg steps: Int): String = LocalResources.current.settingsPath(*steps)
