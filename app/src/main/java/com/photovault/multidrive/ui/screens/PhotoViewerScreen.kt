package com.photovault.multidrive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import com.example.R
import com.photovault.multidrive.core.util.Formatters
import com.photovault.multidrive.data.local.dao.AccountWithStorage
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.MediaType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoViewerScreen(
    media: MediaItemEntity?,
    accounts: List<AccountWithStorage>,
    onBack: () -> Unit,
    onToggleFavorite: (String, Boolean) -> Unit,
    onBackupNow: (String) -> Unit,
    onDownloadCloudCopy: (String) -> Unit,
    onConfirmDeleteCloudCopy: (String) -> Unit,
    onSetDestinationOverride: (String, String?) -> Unit
) {
    if (media == null) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text("Media item unavailable", color = Color.White)
        }
        return
    }

    var scale by remember(media.mediaId) { mutableFloatStateOf(1f) }
    var offset by remember(media.mediaId) { mutableStateOf(Offset.Zero) }
    var showDetailsSheet by remember { mutableStateOf(false) }
    var showOverrideDialog by remember { mutableStateOf(false) }
    var showDeleteCloudDialog by remember { mutableStateOf(false) }

    val destAccount = remember(media.destinationAccountId, accounts) {
        accounts.firstOrNull { it.account.accountId == media.destinationAccountId }?.account
    }
    val overrideAccount = remember(media.manualOverrideAccountId, accounts) {
        accounts.firstOrNull { it.account.accountId == media.manualOverrideAccountId }?.account
    }

    val context = LocalContext.current
    val request = remember(media.contentUri, media.mediaType) {
        ImageRequest.Builder(context)
            .data(media.contentUri)
            .apply {
                if (media.mediaType == MediaType.VIDEO) decoderFactory(VideoFrameDecoder.Factory())
            }
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("photo_viewer_root")
    ) {
        // Pinch-to-zoom & double-tap zoom canvas
        AsyncImage(
            model = request,
            contentDescription = media.displayName,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(media.mediaId) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                }
                .pointerInput(media.mediaId) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        offset = if (nextScale > 1f) {
                            Offset(offset.x + pan.x, offset.y + pan.y)
                        } else {
                            Offset.Zero
                        }
                    }
                }
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )

        // Top translucent controls bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("viewer_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = Formatters.formatTimestamp(media.dateTaken),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f)
                )
            }
            IconButton(
                onClick = { onToggleFavorite(media.mediaId, media.isFavorite) },
                modifier = Modifier.testTag("viewer_favorite_button")
            ) {
                Icon(
                    imageVector = if (media.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Toggle Favorite",
                    tint = if (media.isFavorite) Color(0xFFFF6B81) else Color.White
                )
            }
            IconButton(
                onClick = { showDetailsSheet = true },
                modifier = Modifier.testTag("viewer_details_button")
            ) {
                Icon(Icons.Default.Info, contentDescription = stringResource(R.string.viewer_details), tint = Color.White)
            }
        }

        // Bottom action strip
        Surface(
            color = Color.Black.copy(alpha = 0.65f),
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isBackedUp = media.backupStatus == BackupStatus.BACKED_UP ||
                    media.backupStatus == BackupStatus.SKIPPED_DUPLICATE

                if (!isBackedUp) {
                    TextButton(
                        onClick = { onBackupNow(media.mediaId) },
                        modifier = Modifier.testTag("viewer_backup_now_button")
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.backup_run_now), color = Color.White)
                    }
                    TextButton(
                        onClick = { showOverrideDialog = true },
                        modifier = Modifier.testTag("viewer_override_button")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.photos_set_destination), color = Color.White)
                    }
                } else {
                    TextButton(
                        onClick = { onDownloadCloudCopy(media.mediaId) },
                        modifier = Modifier.testTag("viewer_download_button")
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.viewer_download), color = Color.White)
                    }
                    TextButton(
                        onClick = { showDeleteCloudDialog = true },
                        modifier = Modifier.testTag("viewer_delete_cloud_button")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = Color(0xFFFF8A80))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.viewer_delete_cloud), color = Color(0xFFFF8A80))
                    }
                }
            }
        }
    }

    if (showDetailsSheet) {
        ModalBottomSheet(onDismissRequest = { showDetailsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.viewer_details), style = MaterialTheme.typography.titleLarge)

                // Single Cloud Destination Card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.viewer_destination_label),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Status: ${media.backupStatus.name.replace('_', ' ')}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (destAccount != null) {
                            Text(
                                text = "${destAccount.email} • ${destAccount.provider.name.replace('_', ' ')}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!media.remoteFileId.isNullOrBlank()) {
                            Text(
                                text = "Remote ID: ${media.remoteFileId}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!media.lastError.isNullOrBlank()) {
                            Text(
                                text = "Last diagnostic: ${media.lastError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                // Destination Override
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.viewer_override_label), style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = overrideAccount?.let { "${it.email} (${it.provider.name.replace('_', ' ')})" }
                                ?: stringResource(R.string.viewer_automatic_selection),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = { showOverrideDialog = true }) {
                        Text("Change")
                    }
                }

                HorizontalDivider()

                DetailRow("Filename", media.displayName)
                DetailRow("MIME type", media.mimeType)
                DetailRow("File size", Formatters.formatBytes(media.sizeBytes))
                if (media.width != null && media.height != null) {
                    DetailRow("Resolution", "${media.width} × ${media.height}")
                }
                DetailRow(stringResource(R.string.viewer_sha256_label), media.sha256Hash, mono = true)

                Spacer(Modifier.height(20.dp))
            }
        }
    }

    if (showOverrideDialog) {
        DestinationOverrideDialog(
            accounts = accounts,
            currentOverrideId = media.manualOverrideAccountId,
            onDismiss = { showOverrideDialog = false },
            onSelectAccount = { accId ->
                showOverrideDialog = false
                onSetDestinationOverride(media.mediaId, accId)
            }
        )
    }

    if (showDeleteCloudDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteCloudDialog = false },
            title = { Text(stringResource(R.string.viewer_delete_cloud_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.viewer_delete_cloud_message,
                        destAccount?.email ?: "cloud account",
                        media.destinationProvider?.name?.replace('_', ' ') ?: "Cloud"
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteCloudDialog = false
                        onConfirmDeleteCloudCopy(media.mediaId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteCloudDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String, mono: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default
        )
    }
}
