/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.domain.manager.base.Preference

/** The preference as state. Its first value is read on the spot, so nothing flashes in with the default. */
@Composable
fun <T> Preference<T>.getAsState(): State<T> =
    flow.collectAsStateWithLifecycle(initialValue = remember { getBlocking() })
