/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.patcher.progress.LogItemAccumulator
import app.morphe.manager.patcher.progress.PatchRunReport
import app.morphe.manager.patcher.progress.toLogText
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import com.composables.icons.materialsymbols.roundedfilled.Content_copy

/** Share of the report dialog's height the warnings may take before they scroll, the log keeping the rest. */
private const val WarningsMaxHeightFraction = 0.5f

/**
 * What a finished patcher run logged: its warnings first, the part a run that succeeded still has
 * to say, then the whole log they come from. Either folds away to leave the dialog to the other,
 * while a log on its own has nothing to fold for.
 *
 * @param title Names the run, such as the app it patched.
 */
@Composable
fun DialogHostScope.PatchRunReportDialog(
    title: String,
    packageName: String?,
    report: PatchRunReport,
    onDismiss: () -> Unit
) {
    val copyToClipboard = rememberCopyToClipboard()
    // Laid out as the expert log panel lays out a live run
    val logItems = remember(report) { LogItemAccumulator().appendAll(report.log).toList() }

    val warningsExpanded = remember { MutableTransitionState(true) }
    val logExpanded = remember { MutableTransitionState(true) }
    // Kept out of the cards, so folding one does not lose how far it was scrolled
    val warningsScrollState = rememberScrollState()
    // Opened at its end, where a run says how it went, as the live log panel leaves it
    val logListState = rememberLazyListState(
        initialFirstVisibleItemIndex = (logItems.size - 1).coerceAtLeast(0)
    )

    AppDialog(
        onDismissRequest = onDismiss,
        accentColor = rememberAppColor(packageName),
        title = title,
        scrollable = false,
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(android.R.string.copy),
                onPrimaryClick = { copyToClipboard(report.log.toLogText()) },
                primaryIcon = MaterialSymbols.RoundedFilled.Content_copy,
                secondaryText = stringResource(R.string.close),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        FoldingCardStack(
            fillExpanded = logExpanded,
            upperShare = WarningsMaxHeightFraction,
            modifier = Modifier.fillMaxSize()
        ) {
            if (report.warnings.isNotEmpty()) {
                FoldingSectionCard(
                    title = stringResource(R.string.patcher_report_warnings),
                    icon = MaterialSymbols.Rounded.Warning,
                    expandedState = warningsExpanded,
                    trailing = {
                        StatusBadge(
                            text = report.warnings.size.toString(),
                            tone = SemanticTone.Neutral
                        )
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScrollFade(warningsScrollState)
                            .verticalScroll(warningsScrollState)
                            .padding(vertical = PatcherCardMargin)
                    ) {
                        val lastNumber = report.warnings.size.toString()
                        report.warnings.forEachIndexed { index, warning ->
                            LogLine(
                                badge = (index + 1).toString(),
                                message = warning,
                                widestBadge = lastNumber
                            )
                        }
                    }
                }
            }

            FoldingSectionCard(
                title = stringResource(R.string.logs),
                icon = MaterialSymbols.Rounded.Article.autoMirrored,
                expandedState = logExpanded,
                foldable = report.warnings.isNotEmpty()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = logListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScrollFade(logListState),
                        contentPadding = PaddingValues(vertical = PatcherCardMargin)
                    ) {
                        items(count = logItems.size) { index ->
                            LogItemContent(logItems[index])
                        }
                    }
                    // Clear of the card's rounded corner, which the track would run into
                    ListScrollbar(
                        listState = logListState,
                        modifier = Modifier.padding(bottom = Defaults.SpaceSmall)
                    )
                }
            }
        }
    }
}
