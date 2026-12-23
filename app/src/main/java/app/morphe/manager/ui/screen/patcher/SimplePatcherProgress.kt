/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.morphe.manager.R
import app.morphe.manager.patcher.progress.PatchProgressSource
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.HomeAndPatcherMessages
import app.morphe.manager.util.isSlowPatchingDevice
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * Simple mode patching screen.
 *
 * Shows an Animated message, circular progress indicator with percentage and patch count, and
 * progress message.
 *
 * @param stepLabel Shown in place of the step the run is on, for a queue to say what it is busy
 *   with once the run it shows is over.
 */
@Composable
fun SimplePatchingInProgress(
    progress: () -> Float,
    patchProgress: PatchProgressSource,
    showLongStepWarning: Boolean = false,
    queueHeader: (@Composable () -> Unit)? = null,
    stepLabel: String? = null,
    onCancelClick: () -> Unit,
    onGamesClick: (() -> Unit)? = null
) {
    val windowSize = rememberWindowSize()
    val run = patchProgress.state.collectAsRunState()
    // Only the counts, so the patcher getting on with a task leaves the screen as it is
    val patchCounts by remember(run) { derivedStateOf { run.value.run { completedPatches to totalPatches } } }
    val (completed, total) = patchCounts
    val context = LocalContext.current

    val currentMessage = remember {
        mutableIntStateOf(
            HomeAndPatcherMessages.getPatcherMessage(context)
        )
    }

    // Rotate messages every 10 seconds
    LaunchedEffect(Unit) {
        while (true) {
            delay(10.seconds)
            currentMessage.intValue = HomeAndPatcherMessages.getPatcherMessage(context)
        }
    }

    // Main content area
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        // Content with weight to push bottom bar down
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            AdaptiveProgressContent(
                windowSize = windowSize,
                currentMessage = currentMessage.intValue,
                progress = progress,
                completed = completed,
                total = total,
                showLongStepWarning = showLongStepWarning,
                patchProgress = patchProgress,
                queueHeader = queueHeader,
                stepLabel = stepLabel,
                onCancelClick = onCancelClick,
                onGamesClick = onGamesClick
            )
        }

        // Bottom action bar
        if (!isLandscape()) {
            PatcherBottomActionBar(
                showHomeButton = false,
                onCancelClick = onCancelClick,
                onGamesClick = onGamesClick
            )
        }
    }
}

/**
 * Adaptive content layout for patching progress.
 */
@Composable
private fun AdaptiveProgressContent(
    windowSize: WindowSize,
    currentMessage: Int,
    progress: () -> Float,
    completed: Int,
    total: Int,
    showLongStepWarning: Boolean,
    patchProgress: PatchProgressSource,
    queueHeader: (@Composable () -> Unit)? = null,
    stepLabel: String?,
    onCancelClick: () -> Unit,
    onGamesClick: (() -> Unit)?
) {
    val contentPadding = windowSize.contentPadding
    val itemSpacing = windowSize.itemSpacing
    val useTwoColumns = isLandscape()

    if (useTwoColumns) {
        // Two-column layout for landscape, each column as wide as a dialog's pane
        Row(
            modifier = Modifier
                .contentColumn(Defaults.SplitContentMaxWidth)
                .padding(horizontal = contentPadding),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing * 3),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left column: Message, details + action bar
            Column(
                modifier = Modifier
                    .weight(0.5f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                queueHeader?.invoke()

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ProgressMessageSection(currentMessage)

                    ProgressDetailsSection(
                        showLongStepWarning = showLongStepWarning,
                        patchProgress = patchProgress,
                        stepLabel = stepLabel,
                        windowSize = windowSize
                    )
                }

                // Action bar
                PatcherBottomActionBar(
                    horizontalPadding = 0.dp,
                    showHomeButton = false,
                    onCancelClick = onCancelClick,
                    onGamesClick = onGamesClick
                )
            }

            // Right column: Circular progress
            Box(
                modifier = Modifier
                    .weight(0.5f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressWithStats(
                    progress = progress,
                    completed = completed,
                    total = total,
                    modifier = Modifier.size(280.dp)
                )
            }
        }
    } else {
        // Single-column layout for compact windows (portrait)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(itemSpacing * 3)
        ) {
            queueHeader?.invoke()

            ProgressMessageSection(currentMessage)

            CircularProgressWithStats(
                progress = progress,
                completed = completed,
                total = total,
                modifier = Modifier.size(280.dp)
            )

            ProgressDetailsSection(
                showLongStepWarning = showLongStepWarning,
                patchProgress = patchProgress,
                stepLabel = stepLabel,
                windowSize = windowSize
            )
        }
    }
}

/**
 * Progress message section.
 */
@Composable
private fun ProgressMessageSection(currentMessage: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp),
        contentAlignment = Alignment.Center
    ) {
        AnimatedMessage(currentMessage)
    }
}

/**
 * Progress details section.
 */
@Composable
private fun ProgressDetailsSection(
    showLongStepWarning: Boolean,
    patchProgress: PatchProgressSource,
    stepLabel: String?,
    windowSize: WindowSize
) {
    FoldingColumn(
        spacing = windowSize.itemSpacing,
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Long step warning
        FoldingVisibility(visible = showLongStepWarning) {
            Notice(
                text = stringResource(R.string.patcher_long_step_warning),
                tone = SemanticTone.Primary,
                icon = MaterialSymbols.Rounded.Info,
                isCentered = true,
                density = NoticeDensity.Compact
            )
        }

        // Current step indicator
        CurrentStepIndicator(
            patchProgress = patchProgress,
            stepLabel = stepLabel,
            windowSize = windowSize
        )
    }
}

/**
 * Animated message with fade transitions, which a slow device goes without.
 */
@Composable
private fun AnimatedMessage(messageResId: Int) {
    CrossfadeText(
        text = stringResource(messageResId),
        transitionSpec = Animations.fadeCrossfade(1000),
        // A step under the home greeting, so the rotating line reads as status rather than a heading
        style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp),
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
        label = "message_animation",
        animated = !isSlowPatchingDevice
    )
}

/**
 * Progress ring with percentage and patch count.
 */
@Composable
private fun CircularProgressWithStats(
    progress: () -> Float,
    completed: Int,
    total: Int,
    modifier: Modifier = Modifier
) {
    // Only the whole percent is read while composing, which changes less often than the progress
    val percent by remember(progress) { derivedStateOf { (progress() * 100).toInt() } }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
    ) {
        PatchingProgressRing(
            progress = progress,
            modifier = Modifier.fillMaxSize(),
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )

        // Stats in center
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = stringResource(R.string.patcher_percentage, percent),
                style = MaterialTheme.typography.displayLarge,
                fontWeight = FontWeight.Bold,
                fontSize = 56.sp,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(Modifier.height(Defaults.SpaceSmall))

            val totalPatchesText = pluralStringResource(
                R.plurals.patch_count,
                total,
                total.toString()
            )

            Text(
                text = stringResource(
                    R.string.patcher_patches_progress_format,
                    completed,
                    totalPatchesText
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Current step indicator.
 */
@Composable
fun CurrentStepIndicator(
    patchProgress: PatchProgressSource,
    stepLabel: String? = null,
    windowSize: WindowSize
) {
    val run = patchProgress.state.collectAsRunState()
    val currentStep by remember(run) { derivedStateOf { run.value.runningStep } }
    // In the app's color, as the ring above it is
    val stepColor = LocalAccent.current ?: MaterialTheme.colorScheme.primary

    val stepStyle = when (windowSize.widthSizeClass) {
        WindowWidthSizeClass.Compact -> MaterialTheme.typography.bodyLarge
        else -> MaterialTheme.typography.titleMedium
    }

    CrossfadeText(
        text = stepLabel ?: currentStep?.name,
        transitionSpec = Animations.fadeCrossfade(400),
        style = stepStyle,
        color = stepColor,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
        label = "step_animation",
        animated = !isSlowPatchingDevice
    )
}
