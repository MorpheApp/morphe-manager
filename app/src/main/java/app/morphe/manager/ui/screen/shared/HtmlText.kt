/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.text.TextUtils
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml

/**
 * The string [id] with its HTML tags turned into styles. The [args] are shown as they are, since
 * the name of an app or a source can carry markup of its own.
 */
@Composable
fun htmlStringResource(@StringRes id: Int, vararg args: Any): AnnotatedString {
    val html = stringResource(id, *args.map { TextUtils.htmlEncode(it.toString()) }.toTypedArray())
    // HTML reads a line break as a space
    return remember(html) { AnnotatedString.fromHtml(html.replace("\n", "<br>")) }
}
