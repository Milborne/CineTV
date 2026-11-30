package com.example.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.diagnostics.SelfTestStepId
import com.example.data.diagnostics.SelfTestStepResult
import com.example.data.diagnostics.SelfTestStepStatus
import com.example.data.diagnostics.TorrentEngineSelfTest
import com.example.data.settings.AppSettings
import com.example.ui.theme.LocalCineTvColors

@Composable
fun TorrentSelfTestDialog(
    settings: AppSettings,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    var steps by remember { mutableStateOf(TorrentEngineSelfTest.initialSteps()) }
    var isRunning by remember { mutableStateOf(true) }
    var runTick by remember { mutableIntStateOf(0) }
    val closeFocusRequester = remember { FocusRequester() }

    LaunchedEffect(runTick) {
        isRunning = true
        TorrentEngineSelfTest.run(
            useLowMemoryProfile = settings.lowMemoryMode,
            downloadLimitBytesPerSec = settings.torrentDownloadLimit.bytesPerSec,
            uploadLimitBytesPerSec = settings.torrentUploadLimit.bytesPerSec,
            disableUpload = settings.torrentUploadLimit.disableUpload,
            onProgress = { updated ->
                steps = updated
            },
        )
        isRunning = false
        runCatching { closeFocusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = { if (!isRunning) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !isRunning,
            dismissOnClickOutside = !isRunning,
        ),
    ) {
        val dialogShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 500.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.55f), dialogShape)
                .padding(22.dp)
                .testTag("torrent_selftest_dialog"),
        ) {
            Text(
                text = stringResource(R.string.selftest_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.selftest_dialog_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(16.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                steps.forEach { step ->
                    SelfTestStepRow(step = step)
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvActionButton(
                    label = stringResource(R.string.selftest_rerun),
                    icon = Icons.Filled.Refresh,
                    tone = TvButtonTone.SECONDARY,
                    enabled = !isRunning,
                    testTag = "selftest_rerun_button",
                    modifier = Modifier.weight(1f),
                    onClick = { runTick += 1 },
                )
                TvActionButton(
                    label = stringResource(R.string.selftest_close),
                    tone = TvButtonTone.PRIMARY,
                    enabled = !isRunning,
                    focusRequester = closeFocusRequester,
                    testTag = "selftest_close_button",
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = stringResource(R.string.selftest_dialog_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}

@Composable
private fun SelfTestStepRow(
    step: SelfTestStepResult,
) {
    val extendedColors = LocalCineTvColors.current
    val rowShape = RoundedCornerShape(10.dp)
    val labelRes = when (step.id) {
        SelfTestStepId.LOAD_NATIVE_LIBRARY -> R.string.selftest_step_native_load
        SelfTestStepId.CREATE_SESSION -> R.string.selftest_step_create_session
        SelfTestStepId.APPLY_SETTINGS -> R.string.selftest_step_apply_settings
        SelfTestStepId.STOP_SESSION -> R.string.selftest_step_stop_session
    }
    val statusText = when (step.status) {
        SelfTestStepStatus.PENDING -> stringResource(R.string.selftest_status_pending)
        SelfTestStepStatus.RUNNING -> stringResource(R.string.selftest_status_running)
        SelfTestStepStatus.PASSED -> stringResource(R.string.selftest_status_passed)
        SelfTestStepStatus.FAILED -> stringResource(R.string.selftest_status_failed)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(
                width = 1.dp,
                color = when (step.status) {
                    SelfTestStepStatus.PASSED -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    SelfTestStepStatus.FAILED -> extendedColors.liveBadge.copy(alpha = 0.65f)
                    else -> extendedColors.divider
                },
                shape = rowShape,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("selftest_step_${step.id.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (step.status) {
            SelfTestStepStatus.PENDING -> Icon(
                imageVector = Icons.Filled.HourglassEmpty,
                contentDescription = statusText,
                tint = extendedColors.mutedText,
                modifier = Modifier.size(20.dp),
            )
            SelfTestStepStatus.RUNNING -> CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.5.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            SelfTestStepStatus.PASSED -> Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = statusText,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            SelfTestStepStatus.FAILED -> Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = statusText,
                tint = extendedColors.liveBadge,
                modifier = Modifier.size(20.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            if (step.detail.isNotBlank()) {
                Text(
                    text = step.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (step.status == SelfTestStepStatus.FAILED) {
                        extendedColors.liveBadge
                    } else {
                        extendedColors.mutedText
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Text(
            text = statusText,
            style = MaterialTheme.typography.labelMedium,
            color = when (step.status) {
                SelfTestStepStatus.PASSED -> MaterialTheme.colorScheme.primary
                SelfTestStepStatus.FAILED -> extendedColors.liveBadge
                SelfTestStepStatus.RUNNING -> MaterialTheme.colorScheme.onSurface
                SelfTestStepStatus.PENDING -> extendedColors.mutedText
            },
            fontWeight = FontWeight.SemiBold,
        )
    }
}
