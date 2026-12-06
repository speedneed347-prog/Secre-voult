package com.photovault.multidrive.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToDrive
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.photovault.multidrive.core.util.Formatters
import com.photovault.multidrive.data.local.dao.AccountWithStorage
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.model.AuthStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.ConnectionStatus
import com.photovault.multidrive.domain.model.ProviderPreference
import com.photovault.multidrive.domain.model.UploadTaskStatus
import com.photovault.multidrive.ui.theme.VaultDriveAccent
import com.photovault.multidrive.ui.theme.VaultPhotosAccent
import com.photovault.multidrive.ui.theme.VaultWarningAmber

@Composable
fun ConnectedAccountCard(
    item: AccountWithStorage,
    onPriorityChange: (Int) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onReauthorize: () -> Unit,
    onSyncStorage: () -> Unit,
    onRemove: () -> Unit
) {
    val acc = item.account
    val storage = item.storage
    val isDrive = acc.provider == CloudProvider.GOOGLE_DRIVE
    val needsReauth = acc.authStatus != AuthStatus.AUTHORIZED ||
        acc.connectionStatus == ConnectionStatus.EXPIRED ||
        acc.connectionStatus == ConnectionStatus.REVOKED

    val totalAttempts = acc.recentSuccessCount + acc.recentFailureCount
    val reliabilityPct = if (totalAttempts == 0) 100 else ((acc.recentSuccessCount * 100) / totalAttempts)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("account_card_${acc.accountId}")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = (if (isDrive) VaultDriveAccent else VaultPhotosAccent).copy(alpha = 0.14f),
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = if (isDrive) Icons.Default.AddToDrive else Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        tint = if (isDrive) VaultDriveAccent else VaultPhotosAccent,
                        modifier = Modifier.padding(9.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = acc.email,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (isDrive) "Google Drive" else "Google Photos",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        StatusPill(
                            text = when {
                                storage?.isStorageFull == true -> "Storage Full"
                                needsReauth -> "Reauth Required"
                                !acc.isEnabled -> "Paused"
                                else -> "Connected"
                            },
                            color = when {
                                storage?.isStorageFull == true || needsReauth -> MaterialTheme.colorScheme.error
                                !acc.isEnabled -> VaultWarningAmber
                                else -> MaterialTheme.colorScheme.tertiary
                            }
                        )
                    }
                }
                Switch(
                    checked = acc.isEnabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("account_enabled_switch_${acc.accountId}")
                )
            }

            // Storage Meter (honest representation for Drive vs Google Photos)
            if (storage != null && storage.isCapacityKnown && storage.totalBytes != null && storage.totalBytes > 0L) {
                val used = storage.usedBytes ?: 0L
                val fraction = (used.toFloat() / storage.totalBytes.toFloat()).coerceIn(0f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = if (fraction > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${Formatters.formatBytes(used)} used of ${Formatters.formatBytes(storage.totalBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${Formatters.formatBytes(storage.availableBytes)} free",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            } else {
                Text(
                    text = if (isDrive) "Tap Refresh quota to load live Drive storage"
                    else stringResource(R.string.backup_storage_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Reliability & Last Upload metrics
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Reliability: $reliabilityPct% (${acc.recentSuccessCount} ok / ${acc.recentFailureCount} err)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Last: ${Formatters.formatTimestamp(acc.lastSuccessfulUploadAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Priority slider (1..10)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Priority ${acc.priority}/10",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(86.dp)
                )
                Slider(
                    value = acc.priority.toFloat(),
                    onValueChange = { onPriorityChange(it.toInt().coerceIn(1, 10)) },
                    valueRange = 1f..10f,
                    steps = 8,
                    modifier = Modifier.weight(1f)
                )
            }

            // Account Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (needsReauth) {
                    OutlinedButton(onClick = onReauthorize, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.backup_reauthorize))
                    }
                } else if (isDrive) {
                    OutlinedButton(onClick = onSyncStorage, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.backup_sync_storage))
                    }
                }
                TextButton(onClick = onRemove) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.backup_remove_account), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
fun UploadTaskRow(
    task: UploadTaskEntity,
    mediaName: String,
    accountEmail: String?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val fraction = if (task.totalBytes > 0L) {
        (task.progressBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_task_${task.taskId}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = mediaName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(task.status.name)
                            if (accountEmail != null) append(" • $accountEmail")
                            task.assignedProvider?.let { append(" (${it.name.replace('_', ' ')})") }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                when (task.status) {
                    UploadTaskStatus.RUNNING, UploadTaskStatus.PENDING -> {
                        FilledTonalIconButton(onClick = onPause) {
                            Icon(Icons.Default.Pause, contentDescription = stringResource(R.string.action_pause))
                        }
                    }
                    UploadTaskStatus.PAUSED -> {
                        FilledTonalIconButton(onClick = onResume) {
                            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.action_resume))
                        }
                    }
                    UploadTaskStatus.FAILED -> {
                        FilledTonalIconButton(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_retry))
                        }
                    }
                    else -> Unit
                }
                IconButton(onClick = onCancel) {
                    Icon(Icons.Default.Cancel, contentDescription = stringResource(R.string.action_cancel))
                }
            }

            if (task.status == UploadTaskStatus.RUNNING || task.status == UploadTaskStatus.PAUSED) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                )
                Text(
                    text = "${Formatters.formatBytes(task.progressBytes)} / ${Formatters.formatBytes(task.totalBytes)} (${(fraction * 100).toInt()}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!task.selectionReason.isNullOrBlank()) {
                Text(
                    text = task.selectionReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (!task.lastErrorMessage.isNullOrBlank()) {
                Text(
                    text = "${task.lastErrorCategory.name}: ${task.lastErrorMessage}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
fun DistributionSettingsCard(
    settings: AppSettingsEntity,
    onProviderPrefChange: (ProviderPreference) -> Unit,
    onWeightsChange: (Float, Float, Float, Float) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onBatteryAwareChange: (Boolean) -> Unit,
    onChargingOnlyChange: (Boolean) -> Unit,
    onAutoFailoverChange: (Boolean) -> Unit,
    onScheduleIntervalChange: (Int) -> Unit
) {
    val totalWeight = (settings.weightStorage + settings.weightReliability + settings.weightHealth + settings.weightPriority)
        .coerceAtLeast(0.01f)
    val sPct = ((settings.weightStorage / totalWeight) * 100).toInt()
    val rPct = ((settings.weightReliability / totalWeight) * 100).toInt()
    val hPct = ((settings.weightHealth / totalWeight) * 100).toInt()
    val pPct = (100 - sPct - rPct - hPct).coerceAtLeast(0)

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.backup_distribution_header),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            // Provider Preference Chips
            Text(stringResource(R.string.backup_provider_preference), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ProviderPreference.AUTO to "Auto",
                    ProviderPreference.GOOGLE_DRIVE to "Drive",
                    ProviderPreference.GOOGLE_PHOTOS to "Photos"
                ).forEach { (pref, label) ->
                    FilterChip(
                        selected = settings.providerPreference == pref,
                        onClick = { onProviderPrefChange(pref) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("provider_pref_${pref.name.lowercase()}")
                    )
                }
            }

            // Configurable Scoring Sliders
            WeightSliderRow(
                label = stringResource(R.string.backup_weight_storage),
                percent = sPct,
                value = settings.weightStorage,
                onValueChange = { onWeightsChange(it, settings.weightReliability, settings.weightHealth, settings.weightPriority) }
            )
            WeightSliderRow(
                label = stringResource(R.string.backup_weight_reliability),
                percent = rPct,
                value = settings.weightReliability,
                onValueChange = { onWeightsChange(settings.weightStorage, it, settings.weightHealth, settings.weightPriority) }
            )
            WeightSliderRow(
                label = stringResource(R.string.backup_weight_health),
                percent = hPct,
                value = settings.weightHealth,
                onValueChange = { onWeightsChange(settings.weightStorage, settings.weightReliability, it, settings.weightPriority) }
            )
            WeightSliderRow(
                label = stringResource(R.string.backup_weight_priority),
                percent = pPct,
                value = settings.weightPriority,
                onValueChange = { onWeightsChange(settings.weightStorage, settings.weightReliability, settings.weightHealth, it) }
            )

            SettingSwitchRow(stringResource(R.string.backup_auto_failover), settings.autoFailoverEnabled, onAutoFailoverChange, "toggle_auto_failover")
            SettingSwitchRow(stringResource(R.string.backup_wifi_only), settings.wifiOnly, onWifiOnlyChange, "toggle_wifi_only")
            SettingSwitchRow(stringResource(R.string.backup_battery_aware), settings.requireBatteryNotLow, onBatteryAwareChange, "toggle_battery_aware")
            SettingSwitchRow(stringResource(R.string.backup_charging_only), settings.requireCharging, onChargingOnlyChange, "toggle_charging_only")

            // Upload Schedule Interval
            Text(stringResource(R.string.backup_schedule), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 6, 12, 24).forEach { hrs ->
                    FilterChip(
                        selected = settings.scheduleIntervalHours == hrs,
                        onClick = { onScheduleIntervalChange(hrs) },
                        label = { Text("${hrs}h") }
                    )
                }
            }
        }
    }
}

@Composable
private fun WeightSliderRow(
    label: String,
    percent: Int,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text("$percent%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValueChange,
            valueRange = 0f..1f
        )
    }
}

@Composable
fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(tag))
    }
}

@Composable
fun StatusPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}
