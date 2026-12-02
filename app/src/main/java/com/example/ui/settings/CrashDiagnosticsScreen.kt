package com.example.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.diagnostics.CrashDiagnosticsReporter
import com.example.data.diagnostics.CrashDiagnosticsSnapshot
import com.example.ui.theme.LocalCineTvColors
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val LOG_CHUNK_LINES = 18
private const val FEEDBACK_BANNER_DURATION_MS = 2_400L

@Composable
fun CrashDiagnosticsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val extendedColors = LocalCineTvColors.current
    val backgroundColor = MaterialTheme.colorScheme.background
    val backgroundBrush = remember(extendedColors.gradientTop, backgroundColor) {
        Brush.verticalGradient(colors = listOf(extendedColors.gradientTop, backgroundColor))
    }

    var reloadTick by remember { mutableIntStateOf(0) }
    var snapshot by remember {
        mutableStateOf(
            CrashDiagnosticsSnapshot(
                lastCrashText = "",
                exitReasonsText = "",
                currentBreadcrumbsText = "",
                previousBreadcrumbsText = "",
                deviceSummary = "",
            ),
        )
    }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackTick by remember { mutableIntStateOf(0) }

    val copyButtonFocusRequester = remember { FocusRequester() }

    val copiedText = stringResource(R.string.diagnostics_copied_feedback)
    val clearedText = stringResource(R.string.diagnostics_cleared_feedback)
    val shareUnavailableText = stringResource(R.string.diagnostics_share_unavailable)
    val shareChooserTitle = stringResource(R.string.diagnostics_share_chooser_title)

    LaunchedEffect(reloadTick) {
        snapshot = withContext(Dispatchers.IO) {
            CrashDiagnosticsReporter.readSnapshot(context)
        }
    }

    LaunchedEffect(Unit) {
        runCatching { copyButtonFocusRequester.requestFocus() }
    }

    LaunchedEffect(feedbackTick) {
        if (feedbackMessage != null) {
            delay(FEEDBACK_BANNER_DURATION_MS)
            feedbackMessage = null
        }
    }

    BackHandler(onBack = onBack)

    val isTelevision = rememberIsTelevisionDevice()

    val sections = remember(snapshot) {
        listOf(
            DiagnosticLogSection(
                key = "torrent_log",
                titleRes = R.string.diagnostics_section_torrent_log,
                text = snapshot.torrentDiagnosticsText,
            ),
            DiagnosticLogSection(
                key = "last_crash",
                titleRes = R.string.diagnostics_section_last_crash,
                text = snapshot.lastCrashText,
            ),
            DiagnosticLogSection(
                key = "exit_reasons",
                titleRes = R.string.diagnostics_section_exit_reasons,
                text = snapshot.exitReasonsText,
            ),
            DiagnosticLogSection(
                key = "breadcrumbs_current",
                titleRes = R.string.diagnostics_section_breadcrumbs_current,
                text = snapshot.currentBreadcrumbsText,
            ),
            DiagnosticLogSection(
                key = "breadcrumbs_prev",
                titleRes = R.string.diagnostics_section_breadcrumbs_prev,
                text = snapshot.previousBreadcrumbsText,
            ),
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(brush = backgroundBrush)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .tvOverscanSafePadding(isTelevision)
            .testTag("crash_diagnostics_screen"),
    ) {
        val isWideLayout = maxWidth >= 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            SettingsSubScreenHeaderBar(
                title = stringResource(R.string.diagnostics_screen_title),
                dpadHint = stringResource(R.string.diagnostics_dpad_hint),
                isWideLayout = isWideLayout,
                onBackClick = onBack,
                backButtonTestTag = "diagnostics_back_button",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 860.dp)
                        .testTag("diagnostics_list"),
                    contentPadding = PaddingValues(
                        horizontal = if (isWideLayout) 32.dp else 16.dp,
                        vertical = 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(key = "actions_bar") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (snapshot.deviceSummary.isNotBlank()) {
                                Text(
                                    text = snapshot.deviceSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extendedColors.mutedText,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TvActionButton(
                                    label = stringResource(R.string.diagnostics_copy_all),
                                    icon = Icons.Filled.ContentCopy,
                                    tone = TvButtonTone.PRIMARY,
                                    focusRequester = copyButtonFocusRequester,
                                    testTag = "diagnostics_copy_all_button",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val exportText = CrashDiagnosticsReporter.buildExportText(snapshot)
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        if (clipboard != null) {
                                            clipboard.setPrimaryClip(
                                                ClipData.newPlainText("CineTV Diagnostics", exportText),
                                            )
                                            feedbackMessage = copiedText
                                            feedbackTick += 1
                                        }
                                    },
                                )

                                TvActionButton(
                                    label = stringResource(R.string.diagnostics_share),
                                    icon = Icons.Filled.Share,
                                    tone = TvButtonTone.SECONDARY,
                                    testTag = "diagnostics_share_button",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val exportText = CrashDiagnosticsReporter.buildExportText(snapshot)
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, shareChooserTitle)
                                            putExtra(Intent.EXTRA_TEXT, exportText)
                                        }
                                        val launched = runCatching {
                                            context.startActivity(
                                                Intent.createChooser(shareIntent, shareChooserTitle),
                                            )
                                        }.isSuccess
                                        if (!launched) {
                                            feedbackMessage = shareUnavailableText
                                            feedbackTick += 1
                                        }
                                    },
                                )

                                TvActionButton(
                                    label = stringResource(R.string.diagnostics_clear),
                                    icon = Icons.Filled.DeleteOutline,
                                    tone = TvButtonTone.DANGER,
                                    testTag = "diagnostics_clear_button",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        CrashDiagnosticsReporter.clearAll(context)
                                        reloadTick += 1
                                        feedbackMessage = clearedText
                                        feedbackTick += 1
                                    },
                                )
                            }
                        }
                    }

                    sections.forEach { section ->
                        item(key = "header_${section.key}") {
                            Text(
                                text = stringResource(section.titleRes),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }

                        if (section.text.isBlank()) {
                            item(key = "empty_${section.key}") {
                                FocusableLogChunkCard(
                                    text = stringResource(R.string.diagnostics_section_empty),
                                    isMuted = true,
                                    testTag = "diagnostics_empty_${section.key}",
                                )
                            }
                        } else {
                            val chunks = chunkLogText(section.text, LOG_CHUNK_LINES)
                            itemsIndexed(
                                items = chunks,
                                key = { index, _ -> "${section.key}_chunk_$index" },
                            ) { index, chunk ->
                                FocusableLogChunkCard(
                                    text = chunk,
                                    isMuted = false,
                                    testTag = "diagnostics_${section.key}_chunk_$index",
                                )
                            }
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = feedbackMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp, start = 20.dp, end = 20.dp),
                ) {
                    val msg = feedbackMessage
                    if (msg != null) {
                        SubScreenFeedbackBanner(
                            message = msg,
                            testTag = "diagnostics_feedback_banner",
                        )
                    }
                }
            }
        }
    }
}

private data class DiagnosticLogSection(
    val key: String,
    val titleRes: Int,
    val text: String,
)

private fun chunkLogText(text: String, linesPerChunk: Int): List<String> {
    val lines = text.lines()
    if (lines.size <= linesPerChunk) return listOf(text)
    return lines.chunked(linesPerChunk).map { it.joinToString("\n") }
}

@Composable
private fun FocusableLogChunkCard(
    text: String,
    isMuted: Boolean,
    testTag: String,
) {
    val extendedColors = LocalCineTvColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clip(shape)
            .background(
                if (isFocused) {
                    extendedColors.tabFocusedContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) extendedColors.focusRing else extendedColors.divider,
                shape = shape,
            )
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        SelectionContainer {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = if (isMuted) FontFamily.Default else FontFamily.Monospace,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                ),
                color = if (isMuted) {
                    extendedColors.mutedText
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

@Composable
fun CrashDetectedStartupDialog(
    reasonSummary: String,
    onViewDiagnostics: () -> Unit,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val viewFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { viewFocusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        val dialogShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.65f), dialogShape)
                .padding(22.dp)
                .testTag("crash_detected_startup_dialog"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = extendedColors.liveBadge,
                    modifier = Modifier.size(26.dp),
                )
                Text(
                    text = stringResource(R.string.crash_prompt_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.crash_prompt_subtitle, reasonSummary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvActionButton(
                    label = stringResource(R.string.crash_prompt_dismiss),
                    onClick = onDismiss,
                    testTag = "crash_prompt_dismiss_button",
                    tone = TvButtonTone.SECONDARY,
                    modifier = Modifier.weight(1f),
                )
                TvActionButton(
                    label = stringResource(R.string.crash_prompt_view),
                    onClick = onViewDiagnostics,
                    testTag = "crash_prompt_view_button",
                    tone = TvButtonTone.PRIMARY,
                    focusRequester = viewFocusRequester,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.crash_prompt_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}
