package com.photovault.multidrive.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.photovault.multidrive.core.util.Formatters
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.HistoryStatus
import com.photovault.multidrive.domain.model.ProviderPreference
import com.photovault.multidrive.domain.model.UploadTaskStatus
import com.photovault.multidrive.ui.PhotoVaultUiState
import com.photovault.multidrive.ui.theme.VaultWarningAmber

@Composable
fun BackupScreen(
    uiState: PhotoVaultUiState,
    onToggleSmartBackup: (Boolean) -> Unit,
    onRunSmartBackup: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRetryAllFailed: () -> Unit,
    onConnectDrive: () -> Unit,
    onConnectPhotos: () -> Unit,
    onReauthorizeAccount: (CloudProvider, String) -> Unit,
    onSyncAccountStorage: (String) -> Unit,
    onUpdateAccountPriority: (String, Int) -> Unit,
    onToggleAccountEnabled: (String, Boolean) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onProviderPrefChange: (ProviderPreference) -> Unit,
    onWeightsChange: (Float, Float, Float, Float) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onBatteryAwareChange: (Boolean) -> Unit,
    onChargingOnlyChange: (Boolean) -> Unit,
    onAutoFailoverChange: (Boolean) -> Unit,
    onScheduleIntervalChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var accountFilter by remember { mutableStateOf<CloudProvider?>(null) }
    val visibleAccounts = remember(uiState.accounts, accountFilter) {
        if (accountFilter == null) uiState.accounts
        else uiState.accounts.filter { it.account.provider == accountFilter }
    }
    val activeAndFailedTasks = remember(uiState.uploadTasks) {
        uiState.uploadTasks.filter {
            it.status == UploadTaskStatus.PENDING ||
                it.status == UploadTaskStatus.RUNNING ||
                it.status == UploadTaskStatus.PAUSED ||
                it.status == UploadTaskStatus.FAILED
        }
    }
    val mediaById = remember(uiState.mediaItems) { uiState.mediaItems.associateBy { it.mediaId } }
    val accountById = remember(uiState.accounts) { uiState.accounts.associateBy { it.account.accountId } }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("backup_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.backup_title),
                style = MaterialTheme.typography.headlineMedium
            )
        }

        // Smart Backup Hero Card with Generated Artwork Backdrop
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_smart_backup_hero_1796570307946),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .matchParentSize()
                            .alpha(0.28f)
                    )
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (uiState.settings.smartBackupEnabled) {
                                        stringResource(R.string.backup_smart_active)
                                    } else {
                                        stringResource(R.string.backup_smart_paused)
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${uiState.backedUpCount} of ${uiState.mediaItems.size} items protected • ${uiState.accounts.size} account(s)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.settings.smartBackupEnabled,
                                onCheckedChange = onToggleSmartBackup,
                                modifier = Modifier.testTag("smart_backup_master_switch")
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onRunSmartBackup,
                                modifier = Modifier.weight(1f).testTag("run_smart_backup_button")
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.backup_run_now))
                            }
                            if (uiState.pendingUploadCount > 0) {
                                FilledTonalButton(onClick = onPauseAll, modifier = Modifier.testTag("pause_all_button")) {
                                    Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.backup_pause_all))
                                }
                            } else if (activeAndFailedTasks.any { it.status == UploadTaskStatus.PAUSED }) {
                                FilledTonalButton(onClick = onResumeAll, modifier = Modifier.testTag("resume_all_button")) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.backup_resume_all))
                                }
                            }
                        }

                        if (uiState.failedUploadCount > 0) {
                            OutlinedButton(
                                onClick = onRetryAllFailed,
                                modifier = Modifier.fillMaxWidth().testTag("retry_all_failed_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("${stringResource(R.string.backup_retry_failed)} (${uiState.failedUploadCount})")
                            }
                        }
                    }
                }
            }
        }

        // Storage Analytics Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.backup_storage_analytics),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (uiState.totalKnownDriveBytes > 0L) {
                        val usedFraction = (uiState.totalKnownDriveUsedBytes.toFloat() / uiState.totalKnownDriveBytes.toFloat())
                            .coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { usedFraction },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Drive pooled: ${Formatters.formatBytes(uiState.totalKnownDriveUsedBytes)} / ${Formatters.formatBytes(uiState.totalKnownDriveBytes)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "${Formatters.formatBytes(uiState.totalKnownDriveFreeBytes)} free",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        Text(
                            text = "Connect Google Drive accounts to monitor pooled storage capacity. Google Photos accounts are tracked without fabricating unavailable quota numbers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val driveFiles = uiState.cloudFiles.count { it.provider == CloudProvider.GOOGLE_DRIVE }
                        val photosFiles = uiState.cloudFiles.count { it.provider == CloudProvider.GOOGLE_PHOTOS }
                        Text("Drive files: $driveFiles", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Photos uploads: $photosFiles", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Connected Accounts Header + OAuth Connect Buttons
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${stringResource(R.string.backup_accounts_header)} (${uiState.accounts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onConnectDrive,
                        enabled = !uiState.isAuthorizing,
                        modifier = Modifier.weight(1f).testTag("connect_drive_button")
                    ) {
                        Icon(Icons.Default.AddToDrive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Google Drive")
                    }
                    FilledTonalButton(
                        onClick = onConnectPhotos,
                        enabled = !uiState.isAuthorizing,
                        modifier = Modifier.weight(1f).testTag("connect_photos_button")
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Google Photos")
                    }
                }
                if (uiState.accounts.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = accountFilter == null, onClick = { accountFilter = null }, label = { Text("All") })
                        FilterChip(selected = accountFilter == CloudProvider.GOOGLE_DRIVE, onClick = { accountFilter = CloudProvider.GOOGLE_DRIVE }, label = { Text("Drive") })
                        FilterChip(selected = accountFilter == CloudProvider.GOOGLE_PHOTOS, onClick = { accountFilter = CloudProvider.GOOGLE_PHOTOS }, label = { Text("Photos") })
                    }
                }
            }
        }

        if (visibleAccounts.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.backup_no_accounts),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(visibleAccounts, key = { it.account.accountId }) { acc ->
                ConnectedAccountCard(
                    item = acc,
                    onPriorityChange = { onUpdateAccountPriority(acc.account.accountId, it) },
                    onToggleEnabled = { onToggleAccountEnabled(acc.account.accountId, it) },
                    onReauthorize = { onReauthorizeAccount(acc.account.provider, acc.account.email) },
                    onSyncStorage = { onSyncAccountStorage(acc.account.accountId) },
                    onRemove = { onRemoveAccount(acc.account.accountId) }
                )
            }
        }

        // Upload Queue & Failed Uploads
        item {
            Text(
                text = "${stringResource(R.string.backup_queue_header)} (${activeAndFailedTasks.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (activeAndFailedTasks.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.backup_queue_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(activeAndFailedTasks, key = { it.taskId }) { task ->
                UploadTaskRow(
                    task = task,
                    mediaName = mediaById[task.mediaId]?.displayName ?: task.mediaId.take(10),
                    accountEmail = task.assignedAccountId?.let { accountById[it]?.account?.email },
                    onPause = { onPauseTask(task.taskId) },
                    onResume = { onResumeTask(task.taskId) },
                    onRetry = { onRetryTask(task.taskId) },
                    onCancel = { onCancelTask(task.taskId) }
                )
            }
        }

        // Intelligent Distribution Engine Settings
        item {
            DistributionSettingsCard(
                settings = uiState.settings,
                onProviderPrefChange = onProviderPrefChange,
                onWeightsChange = onWeightsChange,
                onWifiOnlyChange = onWifiOnlyChange,
                onBatteryAwareChange = onBatteryAwareChange,
                onChargingOnlyChange = onChargingOnlyChange,
                onAutoFailoverChange = onAutoFailoverChange,
                onScheduleIntervalChange = onScheduleIntervalChange
            )
        }

        // Upload History & Failover Log
        item {
            Text(
                text = stringResource(R.string.backup_history_header),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (uiState.history.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.backup_history_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(uiState.history.take(25), key = { it.historyId }) { entry ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val icon = when (entry.status) {
                            HistoryStatus.SUCCESS, HistoryStatus.SKIPPED_DUPLICATE -> Icons.Default.CloudDone
                            HistoryStatus.FAILOVER -> Icons.Default.SwapHoriz
                            else -> Icons.Default.ErrorOutline
                        }
                        val tint = when (entry.status) {
                            HistoryStatus.SUCCESS -> MaterialTheme.colorScheme.tertiary
                            HistoryStatus.SKIPPED_DUPLICATE -> MaterialTheme.colorScheme.primary
                            HistoryStatus.FAILOVER -> VaultWarningAmber
                            else -> MaterialTheme.colorScheme.error
                        }
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.mediaName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                text = buildString {
                                    append(entry.status.name.replace('_', ' '))
                                    entry.accountEmail?.let { append(" • $it") }
                                    if (!entry.errorMessage.isNullOrBlank()) append("\n${entry.errorMessage}")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = Formatters.formatTimestamp(entry.timestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
