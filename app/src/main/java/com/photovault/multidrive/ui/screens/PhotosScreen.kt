package com.photovault.multidrive.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import com.example.R
import com.photovault.multidrive.core.util.Formatters
import com.photovault.multidrive.data.local.dao.AccountWithStorage
import com.photovault.multidrive.data.local.entity.AlbumEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.MediaType
import com.photovault.multidrive.ui.PhotoFilter
import com.photovault.multidrive.ui.PhotoVaultUiState
import com.photovault.multidrive.ui.theme.VaultDriveAccent
import com.photovault.multidrive.ui.theme.VaultPhotosAccent
import com.photovault.multidrive.ui.theme.VaultWarningAmber
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosScreen(
    uiState: PhotoVaultUiState,
    onPickMedia: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onFilterChange: (PhotoFilter) -> Unit,
    onMediaClick: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onClearSelection: () -> Unit,
    onBackupSelected: () -> Unit,
    onAddSelectedToAlbum: (String) -> Unit,
    onSetDestinationForSelected: (String?) -> Unit,
    onOpenBackupTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isSelectionMode = uiState.selectedMediaIds.isNotEmpty()
    var showAlbumPicker by remember { mutableStateOf(false) }
    var showDestinationPicker by remember { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

    val groupedMedia = remember(uiState.filteredMedia, locale) {
        uiState.filteredMedia.groupBy { item ->
            Formatters.formatDateGroupHeader(item.dateTaken, locale)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Contextual Multi-Select Bar OR Clean Google Photos Search Header
            if (isSelectionMode) {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.photos_selected_count, uiState.selectedMediaIds.size),
                            style = MaterialTheme.typography.titleMedium
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onClearSelection,
                            modifier = Modifier.testTag("clear_selection_button")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onBackupSelected,
                            modifier = Modifier.testTag("backup_selected_button")
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = stringResource(R.string.photos_backup_selected))
                        }
                        IconButton(
                            onClick = { showDestinationPicker = true },
                            modifier = Modifier.testTag("set_destination_selected_button")
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = stringResource(R.string.photos_set_destination))
                        }
                        IconButton(
                            onClick = { showAlbumPicker = true },
                            modifier = Modifier.testTag("add_to_album_selected_button")
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = stringResource(R.string.photos_add_to_album))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            } else {
                PhotosHeaderBar(
                    searchQuery = uiState.searchQuery,
                    onSearchQueryChange = onSearchQueryChange,
                    backedUpCount = uiState.backedUpCount,
                    totalCount = uiState.mediaItems.size,
                    pendingCount = uiState.pendingUploadCount,
                    onStatusClick = onOpenBackupTab
                )
            }

            // Filter Chips Row
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val filters = listOf(
                    PhotoFilter.ALL to R.string.photos_filter_all,
                    PhotoFilter.BACKED_UP to R.string.photos_filter_backed_up,
                    PhotoFilter.LOCAL_ONLY to R.string.photos_filter_local,
                    PhotoFilter.VIDEOS to R.string.photos_filter_videos,
                    PhotoFilter.FAVORITES to R.string.photos_filter_favorites
                )
                items(filters) { (filter, labelRes) ->
                    FilterChip(
                        selected = uiState.activeFilter == filter,
                        onClick = { onFilterChange(filter) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                    )
                }
            }

            AnimatedVisibility(visible = uiState.isImporting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (uiState.filteredMedia.isEmpty()) {
                EmptyGalleryState(
                    isSearching = uiState.searchQuery.isNotBlank() || uiState.activeFilter != PhotoFilter.ALL,
                    onPickMedia = onPickMedia,
                    onResetFilters = {
                        onSearchQueryChange("")
                        onFilterChange(PhotoFilter.ALL)
                    }
                )
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val columns = when {
                        maxWidth >= 840.dp -> 5
                        maxWidth >= 600.dp -> 4
                        else -> 3
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("photos_grid")
                    ) {
                        groupedMedia.forEach { (dateHeader, itemsInDate) ->
                            item(
                                key = "header_$dateHeader",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 14.dp, bottom = 6.dp, start = 6.dp, end = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = dateHeader,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${itemsInDate.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            items(items = itemsInDate, key = { it.mediaId }) { item ->
                                val selected = item.mediaId in uiState.selectedMediaIds
                                PhotoGridTile(
                                    item = item,
                                    isSelected = selected,
                                    isSelectionMode = isSelectionMode,
                                    onClick = {
                                        if (isSelectionMode) onToggleSelect(item.mediaId)
                                        else onMediaClick(item.mediaId)
                                    },
                                    onLongClick = { onToggleSelect(item.mediaId) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Primary Photo Picker FAB
        if (!isSelectionMode) {
            ExtendedFloatingActionButton(
                onClick = onPickMedia,
                icon = { Icon(Icons.Default.AddPhotoAlternate, contentDescription = null) },
                text = { Text(stringResource(R.string.photos_add_media)) },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .testTag("add_media_fab")
            )
        }
    }

    if (showAlbumPicker) {
        AlbumSelectionDialog(
            albums = uiState.albums,
            onDismiss = { showAlbumPicker = false },
            onSelectAlbum = { albumId ->
                showAlbumPicker = false
                onAddSelectedToAlbum(albumId)
            }
        )
    }

    if (showDestinationPicker) {
        DestinationOverrideDialog(
            accounts = uiState.accounts,
            currentOverrideId = null,
            onDismiss = { showDestinationPicker = false },
            onSelectAccount = { accId ->
                showDestinationPicker = false
                onSetDestinationForSelected(accId)
            }
        )
    }
}

@Composable
private fun PhotosHeaderBar(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    backedUpCount: Int,
    totalCount: Int,
    pendingCount: Int,
    onStatusClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Surface(
                onClick = onStatusClick,
                shape = RoundedCornerShape(50),
                color = if (pendingCount > 0) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                modifier = Modifier.testTag("backup_status_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (pendingCount > 0) Icons.Default.CloudSync else Icons.Default.CloudDone,
                        contentDescription = null,
                        tint = if (pendingCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (pendingCount > 0) "$pendingCount uploading" else "$backedUpCount/$totalCount",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = {
                Text(
                    text = stringResource(R.string.photos_search_hint),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedBorderColor = Color.Transparent,
                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("photos_search_input")
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoGridTile(
    item: MediaItemEntity,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val imageRequest = remember(item.contentUri, item.mediaType) {
        ImageRequest.Builder(context)
            .data(item.contentUri)
            .crossfade(true)
            .apply {
                if (item.mediaType == MediaType.VIDEO) {
                    decoderFactory(VideoFrameDecoder.Factory())
                }
            }
            .build()
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (isSelected) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                } else Modifier
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("photo_tile_${item.mediaId}")
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = item.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isSelected) 6.dp else 0.dp)
                .clip(RoundedCornerShape(if (isSelected) 8.dp else 10.dp))
        )

        // Subtle bottom gradient scrim for crisp status icons
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f))
                    )
                )
        )

        // Selection indicator (top-left)
        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Video duration pill (top-right)
        if (item.mediaType == MediaType.VIDEO) {
            Surface(
                color = Color.Black.copy(alpha = 0.6f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                    val dur = Formatters.formatDuration(item.durationMs)
                    if (dur.isNotEmpty()) {
                        Text(
                            text = dur,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                }
            }
        }

        // Favorite heart (bottom-left)
        if (item.isFavorite) {
            Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = null,
                tint = Color(0xFFFF6B81),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .size(16.dp)
            )
        }

        // Cloud Status + Provider Indicator (bottom-right)
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            item.destinationProvider?.let { provider ->
                Surface(
                    color = if (provider == CloudProvider.GOOGLE_DRIVE) VaultDriveAccent else VaultPhotosAccent,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = if (provider == CloudProvider.GOOGLE_DRIVE) "D" else "P",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }

            when (item.backupStatus) {
                BackupStatus.BACKED_UP, BackupStatus.SKIPPED_DUPLICATE -> {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = "Backed up",
                        tint = Color(0xFF81E6A5),
                        modifier = Modifier.size(16.dp)
                    )
                }
                BackupStatus.UPLOADING -> {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
                BackupStatus.QUEUED -> {
                    Icon(
                        imageVector = Icons.Default.CloudQueue,
                        contentDescription = "Queued",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                BackupStatus.FAILED -> {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = "Upload failed",
                        tint = VaultWarningAmber,
                        modifier = Modifier.size(16.dp)
                    )
                }
                BackupStatus.LOCAL_ONLY -> {
                    Icon(
                        imageVector = Icons.Default.CloudOff,
                        contentDescription = "Local only",
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyGalleryState(
    isSearching: Boolean,
    onPickMedia: () -> Unit,
    onResetFilters: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_empty_gallery_1796570304049),
            contentDescription = stringResource(R.string.photos_empty_title),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clip(RoundedCornerShape(24.dp))
        )
        Spacer(Modifier.height(22.dp))
        Text(
            text = if (isSearching) "No matching photos" else stringResource(R.string.photos_empty_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (isSearching) {
                "Try a different filename, provider, status, or reset filters."
            } else {
                stringResource(R.string.photos_empty_subtitle)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = if (isSearching) onResetFilters else onPickMedia,
            modifier = Modifier.testTag("empty_gallery_action_button")
        ) {
            Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (isSearching) "Reset filters" else stringResource(R.string.photos_empty_action))
        }
    }
}

@Composable
fun AlbumSelectionDialog(
    albums: List<AlbumEntity>,
    onDismiss: () -> Unit,
    onSelectAlbum: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.photos_add_to_album)) },
        text = {
            if (albums.isEmpty()) {
                Text("Create an album in the Collections tab first.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    albums.forEach { album ->
                        Surface(
                            onClick = { onSelectAlbum(album.albumId) },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null)
                                Spacer(Modifier.width(12.dp))
                                Text(album.title, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
fun DestinationOverrideDialog(
    accounts: List<AccountWithStorage>,
    currentOverrideId: String?,
    onDismiss: () -> Unit,
    onSelectAccount: (String?) -> Unit
) {
    var selectedId by remember(currentOverrideId) { mutableStateOf(currentOverrideId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.viewer_override_label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { selectedId = null }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selectedId == null, onClick = { selectedId = null })
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.viewer_automatic_selection))
                }
                accounts.forEach { accWithStorage ->
                    val acc = accWithStorage.account
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selectedId = acc.accountId }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedId == acc.accountId,
                            onClick = { selectedId = acc.accountId }
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(acc.email, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = acc.provider.name.replace('_', ' '),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSelectAccount(selectedId) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
