package com.photovault.multidrive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.photovault.multidrive.data.local.entity.AlbumEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.MediaType
import com.photovault.multidrive.ui.PhotoVaultUiState
import com.photovault.multidrive.ui.theme.VaultDriveAccent
import com.photovault.multidrive.ui.theme.VaultPhotosAccent

object SmartCollectionType {
    const val FAVORITES = "favorites"
    const val VIDEOS = "videos"
    const val RECENT = "recent"
    const val BACKED_UP = "backed_up"
    const val GOOGLE_DRIVE = "google_drive"
    const val GOOGLE_PHOTOS = "google_photos"
}

@Composable
fun CollectionsScreen(
    uiState: PhotoVaultUiState,
    onOpenSmartCollection: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onCreateAlbum: (String) -> Unit,
    onDeleteAlbum: (String) -> Unit,
    onLaunchPhotosPicker: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showNewAlbumDialog by remember { mutableStateOf(false) }
    val favCount = uiState.mediaItems.count { it.isFavorite }
    val videoCount = uiState.mediaItems.count { it.mediaType == MediaType.VIDEO }
    val recentCount = uiState.mediaItems.size.coerceAtMost(30)
    val backedUpCount = uiState.backedUpCount
    val driveCount = uiState.mediaItems.count { it.destinationProvider == CloudProvider.GOOGLE_DRIVE }
    val photosCount = uiState.mediaItems.count { it.destinationProvider == CloudProvider.GOOGLE_PHOTOS }
    val photosAccount = uiState.accounts.firstOrNull { it.account.provider == CloudProvider.GOOGLE_PHOTOS }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("collections_screen"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.collections_title),
                    style = MaterialTheme.typography.headlineMedium
                )
                FilledTonalButton(
                    onClick = { showNewAlbumDialog = true },
                    modifier = Modifier.testTag("create_album_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.collections_new_album))
                }
            }
        }

        // Google Photos-inspired 2-column quick collection pills
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickCollectionTile(
                        title = stringResource(R.string.collections_favorites),
                        count = favCount,
                        icon = Icons.Default.Favorite,
                        accent = Color(0xFFD9306A),
                        onClick = { onOpenSmartCollection(SmartCollectionType.FAVORITES) },
                        modifier = Modifier.weight(1f).testTag("collection_favorites")
                    )
                    QuickCollectionTile(
                        title = stringResource(R.string.collections_videos),
                        count = videoCount,
                        icon = Icons.Default.Videocam,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { onOpenSmartCollection(SmartCollectionType.VIDEOS) },
                        modifier = Modifier.weight(1f).testTag("collection_videos")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickCollectionTile(
                        title = stringResource(R.string.collections_recent),
                        count = recentCount,
                        icon = Icons.Default.Schedule,
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = { onOpenSmartCollection(SmartCollectionType.RECENT) },
                        modifier = Modifier.weight(1f).testTag("collection_recent")
                    )
                    QuickCollectionTile(
                        title = stringResource(R.string.collections_backed_up),
                        count = backedUpCount,
                        icon = Icons.Default.CloudDone,
                        accent = VaultPhotosAccent,
                        onClick = { onOpenSmartCollection(SmartCollectionType.BACKED_UP) },
                        modifier = Modifier.weight(1f).testTag("collection_backed_up")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickCollectionTile(
                        title = stringResource(R.string.collections_drive_files),
                        count = driveCount,
                        icon = Icons.Default.AddToDrive,
                        accent = VaultDriveAccent,
                        onClick = { onOpenSmartCollection(SmartCollectionType.GOOGLE_DRIVE) },
                        modifier = Modifier.weight(1f).testTag("collection_drive")
                    )
                    QuickCollectionTile(
                        title = stringResource(R.string.collections_photos_uploads),
                        count = photosCount,
                        icon = Icons.Default.PhotoLibrary,
                        accent = VaultPhotosAccent,
                        onClick = { onOpenSmartCollection(SmartCollectionType.GOOGLE_PHOTOS) },
                        modifier = Modifier.weight(1f).testTag("collection_photos")
                    )
                }
            }
        }

        // Google Photos Picker API Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.collections_photos_picker_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.collections_photos_picker_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (photosAccount != null) {
                        FilledTonalButton(
                            onClick = { onLaunchPhotosPicker(photosAccount.account.accountId) },
                            modifier = Modifier.testTag("launch_photos_picker_button")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.collections_launch_picker))
                        }
                    } else {
                        Text(
                            text = "Connect a Google Photos account in the Backup tab to use Photos Picker.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // User Albums Section
        item {
            Text(
                text = stringResource(R.string.collections_albums_header),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (uiState.albums.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No albums yet. Create an album to organize trips, family memories, or cloud folders.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            item {
                val rows = uiState.albums.chunked(2)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    rows.forEach { rowAlbums ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            rowAlbums.forEach { album ->
                                val itemCount = uiState.mediaItems.count { it.albumId == album.albumId }
                                AlbumCard(
                                    album = album,
                                    itemCount = itemCount,
                                    onClick = { onOpenAlbum(album.albumId) },
                                    onDelete = { onDeleteAlbum(album.albumId) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowAlbums.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewAlbumDialog) {
        CreateAlbumDialog(
            onDismiss = { showNewAlbumDialog = false },
            onCreate = { title ->
                showNewAlbumDialog = false
                onCreateAlbum(title)
            }
        )
    }
}

@Composable
private fun QuickCollectionTile(
    title: String,
    count: Int,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$count items",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AlbumCard(
    album: AlbumEntity,
    itemCount: Int,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.1f)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            if (!album.coverUri.isNullOrBlank()) {
                AsyncImage(
                    model = album.coverUri,
                    contentDescription = album.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.PhotoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, start = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$itemCount items",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete album",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CreateAlbumDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.collections_new_album)) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = { Text(stringResource(R.string.collections_album_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("album_name_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onCreate(title) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("confirm_create_album_button")
            ) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionDetailScreen(
    title: String,
    items: List<MediaItemEntity>,
    onBack: () -> Unit,
    onMediaClick: (String) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("$title (${items.size})") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        if (items.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No items in this collection yet.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            ) {
                items(items = items, key = { it.mediaId }) { item ->
                    PhotoGridTile(
                        item = item,
                        isSelected = false,
                        isSelectionMode = false,
                        onClick = { onMediaClick(item.mediaId) },
                        onLongClick = { onMediaClick(item.mediaId) }
                    )
                }
            }
        }
    }
}

fun filterItemsForSmartCollection(
    allMedia: List<MediaItemEntity>,
    collectionType: String
): List<MediaItemEntity> = when (collectionType) {
    SmartCollectionType.FAVORITES -> allMedia.filter { it.isFavorite }
    SmartCollectionType.VIDEOS -> allMedia.filter { it.mediaType == MediaType.VIDEO }
    SmartCollectionType.RECENT -> allMedia.sortedByDescending { it.dateAdded }.take(30)
    SmartCollectionType.BACKED_UP -> allMedia.filter {
        it.backupStatus == BackupStatus.BACKED_UP || it.backupStatus == BackupStatus.SKIPPED_DUPLICATE
    }
    SmartCollectionType.GOOGLE_DRIVE -> allMedia.filter { it.destinationProvider == CloudProvider.GOOGLE_DRIVE }
    SmartCollectionType.GOOGLE_PHOTOS -> allMedia.filter { it.destinationProvider == CloudProvider.GOOGLE_PHOTOS }
    else -> allMedia
}
