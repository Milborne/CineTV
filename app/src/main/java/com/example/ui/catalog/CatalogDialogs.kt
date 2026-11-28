package com.example.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.catalog.CatalogGenre
import com.example.data.catalog.CatalogMediaType
import com.example.ui.settings.InlineErrorNotice
import com.example.ui.settings.TvActionButton
import com.example.ui.settings.TvButtonTone
import com.example.ui.settings.TvOutlinedInputField
import com.example.ui.theme.LocalCineTvColors

/**
 * Diálogo D-Pad para elegir entre "Populares" y los géneros cargados desde Cinemeta.
 */
@Composable
fun GenrePickerDialog(
    genres: List<CatalogGenre>,
    selectedGenre: CatalogGenre?,
    onSelect: (CatalogGenre?) -> Unit,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val popularLabel = stringResource(R.string.catalog_category_popular)
    val options: List<CatalogGenre?> = remember(genres) {
        listOf<CatalogGenre?>(null) + genres
    }
    val itemRequesters = remember(options) {
        List(options.size) { FocusRequester() }
    }
    val listState = rememberLazyListState()
    val selectedIndex = remember(options, selectedGenre) {
        options.indexOfFirst { option ->
            option?.slug == selectedGenre?.slug
        }.coerceAtLeast(0)
    }

    LaunchedEffect(selectedIndex, options) {
        listState.scrollToItem(selectedIndex)
        withFrameNanos { }
        runCatching {
            itemRequesters.getOrNull(selectedIndex)?.requestFocus()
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
                .widthIn(max = 460.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.6f), dialogShape)
                .padding(22.dp)
                .testTag("catalog_genre_dialog"),
        ) {
            Text(
                text = stringResource(R.string.catalog_genre_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(14.dp))

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = options,
                    key = { _, genre -> genre?.slug ?: "__popular__" },
                ) { index, genre ->
                    val isSelected = genre?.slug == selectedGenre?.slug
                    val label = genre?.displayName ?: popularLabel
                    val interactionSource = remember { MutableInteractionSource() }
                    val isFocused by interactionSource.collectIsFocusedAsState()
                    val itemShape = RoundedCornerShape(10.dp)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("catalog_genre_option_${genre?.slug ?: "popular"}")
                            .focusRequester(itemRequesters[index])
                            .clip(itemShape)
                            .background(
                                when {
                                    isFocused -> extendedColors.tabFocusedContainer
                                    isSelected -> extendedColors.tabSelectedContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                },
                            )
                            .border(
                                width = if (isFocused) 2.5.dp else 1.dp,
                                color = when {
                                    isFocused -> extendedColors.focusRing
                                    isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    else -> extendedColors.divider
                                },
                                shape = itemShape,
                            )
                            .clickable(
                                interactionSource = interactionSource,
                                indication = ripple(color = MaterialTheme.colorScheme.primary),
                                role = Role.RadioButton,
                                onClick = { onSelect(genre) },
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                )
                                .border(
                                    width = 1.5.dp,
                                    color = if (isSelected || isFocused) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (isFocused || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.catalog_genre_dialog_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}

/**
 * Diálogo modal de búsqueda optimizado para teclado TV y D-Pad:
 * el teclado virtual nunca atrapa el foco direccional (Arriba/Abajo mueven el foco limpiamente).
 */
@Composable
fun CatalogSearchDialog(
    mediaType: CatalogMediaType,
    initialQuery: String,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val extendedColors = LocalCineTvColors.current
    val emptyErrorText = stringResource(R.string.catalog_search_empty_error)
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val inputFocusRequester = remember { FocusRequester() }
    val searchButtonFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { inputFocusRequester.requestFocus() }
    }

    fun submitQuery() {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            errorMessage = emptyErrorText
            return
        }
        onSearch(trimmed)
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
                .widthIn(max = 520.dp)
                .clip(dialogShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.5.dp, extendedColors.focusRing.copy(alpha = 0.6f), dialogShape)
                .padding(22.dp)
                .testTag("catalog_search_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    if (mediaType == CatalogMediaType.MOVIE) {
                        R.string.catalog_search_dialog_title_movies
                    } else {
                        R.string.catalog_search_dialog_title_series
                    },
                ),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Text(
                text = stringResource(R.string.catalog_search_dialog_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            TvOutlinedInputField(
                value = query,
                onValueChange = { updated ->
                    query = updated
                    if (errorMessage != null) errorMessage = null
                },
                label = stringResource(R.string.catalog_search_input_label),
                placeholder = stringResource(R.string.catalog_search_input_placeholder),
                testTag = "catalog_search_input",
                focusRequester = inputFocusRequester,
                isError = errorMessage != null,
                keyboardType = KeyboardType.Text,
                autoCorrectEnabled = true,
                imeAction = ImeAction.Done,
                onImeAction = {
                    if (query.trim().isNotEmpty()) {
                        submitQuery()
                    } else {
                        runCatching { searchButtonFocusRequester.requestFocus() }
                    }
                },
            )

            val currentError = errorMessage
            if (currentError != null) {
                InlineErrorNotice(
                    message = currentError,
                    testTag = "catalog_search_error",
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvActionButton(
                    label = stringResource(R.string.dialog_cancel),
                    onClick = onDismiss,
                    testTag = "catalog_search_cancel_button",
                    tone = TvButtonTone.SECONDARY,
                    modifier = Modifier.weight(1f),
                )

                TvActionButton(
                    label = stringResource(R.string.catalog_search_button),
                    onClick = ::submitQuery,
                    testTag = "catalog_search_confirm_button",
                    tone = TvButtonTone.PRIMARY,
                    icon = Icons.Filled.Search,
                    focusRequester = searchButtonFocusRequester,
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = stringResource(R.string.catalog_search_dialog_hint),
                style = MaterialTheme.typography.labelSmall,
                color = extendedColors.mutedText,
            )
        }
    }
}
