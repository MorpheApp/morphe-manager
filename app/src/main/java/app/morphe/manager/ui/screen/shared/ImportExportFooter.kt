/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Footer of a page that moves data in and out of Morphe.
 *
 * @param onImport Null where the page only exports, which leaves export on its own.
 * @param onExport Null while there is nothing to export, which leaves import on its own.
 * @param exportLeads Puts export in the filled, leading spot, for data whose backup matters more
 *        than its restore.
 * @param enabled False while the page has nothing picked to move either way.
 */
@Composable
fun ImportExportFooter(
    onImport: (() -> Unit)?,
    onExport: (() -> Unit)?,
    exportLeads: Boolean = false,
    enabled: Boolean = true
) {
    val import = onImport?.let {
        DialogAction(
            text = stringResource(R.string.import_),
            onClick = it,
            icon = MaterialSymbols.Rounded.Download,
            enabled = enabled
        )
    }
    val export = onExport?.let {
        DialogAction(
            text = stringResource(R.string.export),
            onClick = it,
            icon = MaterialSymbols.Rounded.Upload,
            enabled = enabled
        )
    }

    val transfers = if (exportLeads) listOfNotNull(export, import) else listOfNotNull(import, export)
    AppDialogActions(
        actions = transfers,
        layout = if (transfers.size > 1) DialogButtonLayout.Horizontal else DialogButtonLayout.Vertical
    )
}
