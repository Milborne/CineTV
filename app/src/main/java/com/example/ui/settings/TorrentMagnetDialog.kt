package com.example.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.torrent.TorrentInput
import com.example.data.torrent.TorrentParseResult
import com.example.data.torrent.TorrentSourceParser
import com.example.ui.theme.LocalCineTvColors

/**
 * Diálogo modal optimizado para D-Pad en Configuración ("Reproducir magnet") que permite
 * pegar un enlace magnet o una URL `.torrent` y abrirlo directamente en el reproductor.
 * El teclado virtual nunca atrapa el foco direccional.
 */
@Composable
fun PlayMagnetDialog(
    onPlayTorrent: (sourceUri: String, title: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val defaultTitle = stringResource(R.string.player_default_title)
    var sourceInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val inputFocusRequester = remember { FocusRequester() }
    val playButtonFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { inputFocusRequester.requestFocus() }
    }

    fun submitSource() {
        when (val result = TorrentSourceParser.parse(sourceInput)) {
            is TorrentParseResult.Invalid -> {
                errorMessage = result.errorMessage
            }

            is TorrentParseResult.Valid -> {
                val (uriToPlay, resolvedTitle) = when (val input = result.input) {
                    is TorrentInput.Magnet -> input.rawUri to (input.displayName ?: defaultTitle)
                    is TorrentInput.TorrentUrl -> input.url to (input.displayName ?: defaultTitle)
                }
                onPlayTorrent(uriToPlay, resolvedTitle)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        val dialogShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 540.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.55f), dialogShape)
                .padding(22.dp)
                .testTag("settings_play_magnet_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_play_magnet_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Text(
                text = stringResource(R.string.settings_play_magnet_dialog_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            TvOutlinedInputField(
                value = sourceInput,
                onValueChange = { updated ->
                    sourceInput = updated
                    if (errorMessage != null) errorMessage = null
                },
                label = stringResource(R.string.settings_play_magnet_label),
                placeholder = stringResource(R.string.settings_play_magnet_placeholder),
                testTag = "settings_play_magnet_input",
                focusRequester = inputFocusRequester,
                isError = errorMessage != null,
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
                onImeAction = {
                    runCatching { playButtonFocusRequester.requestFocus() }
                },
            )

            val currentError = errorMessage
            if (currentError != null) {
                InlineErrorNotice(
                    message = currentError,
                    testTag = "settings_play_magnet_error",
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvActionButton(
                    label = stringResource(R.string.dialog_cancel),
                    onClick = onDismiss,
                    testTag = "settings_play_magnet_cancel_button",
                    tone = TvButtonTone.SECONDARY,
                    modifier = Modifier.weight(1f),
                )

                TvActionButton(
                    label = stringResource(R.string.settings_play_magnet_play),
                    onClick = ::submitSource,
                    testTag = "settings_play_magnet_confirm_button",
                    tone = TvButtonTone.PRIMARY,
                    icon = Icons.Filled.PlayArrow,
                    focusRequester = playButtonFocusRequester,
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = stringResource(R.string.settings_play_magnet_dialog_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}
