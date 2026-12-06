package com.photovault.multidrive.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.R
import com.photovault.multidrive.data.auth.GoogleOAuthScopes
import com.photovault.multidrive.domain.model.ThemeMode
import com.photovault.multidrive.ui.PhotoVaultUiState

@Composable
fun ProfileScreen(
    uiState: PhotoVaultUiState,
    onLanguageChange: (String) -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onAppLockChange: (Boolean) -> Unit,
    onManageAccountsClick: () -> Unit,
    onRunRecovery: () -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showOAuthGuideDialog by remember { mutableStateOf(false) }

    var notificationsGranted by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted -> notificationsGranted = granted }
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("profile_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.profile_title),
                style = MaterialTheme.typography.headlineMedium
            )
        }

        // Account Overview Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Cloud,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Multi-Account Vault", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "${uiState.accounts.size} connected account(s) • ${uiState.backedUpCount} verified cloud files",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = onManageAccountsClick,
                        modifier = Modifier.testTag("profile_manage_accounts_button")
                    ) {
                        Text("Manage")
                    }
                }
            }
        }

        // Language Selection (English & Bengali)
        item {
            SettingsSectionCard(
                title = stringResource(R.string.profile_language),
                icon = Icons.Default.Language
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = uiState.settings.languageCode == "en",
                        onClick = { onLanguageChange("en") },
                        label = { Text(stringResource(R.string.profile_language_en)) },
                        modifier = Modifier.testTag("lang_chip_en")
                    )
                    FilterChip(
                        selected = uiState.settings.languageCode == "bn",
                        onClick = { onLanguageChange("bn") },
                        label = { Text(stringResource(R.string.profile_language_bn)) },
                        modifier = Modifier.testTag("lang_chip_bn")
                    )
                }
            }
        }

        // Theme Selection
        item {
            SettingsSectionCard(
                title = stringResource(R.string.profile_theme),
                icon = Icons.Default.Palette
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ThemeMode.SYSTEM to R.string.profile_theme_system,
                        ThemeMode.LIGHT to R.string.profile_theme_light,
                        ThemeMode.DARK to R.string.profile_theme_dark
                    ).forEach { (mode, labelRes) ->
                        FilterChip(
                            selected = uiState.settings.themeMode == mode,
                            onClick = { onThemeChange(mode) },
                            label = { Text(stringResource(labelRes)) },
                            modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Security & Privacy
        item {
            SettingsSectionCard(
                title = stringResource(R.string.profile_security),
                icon = Icons.Default.Security
            ) {
                VerifiedBullet(stringResource(R.string.profile_keystore_active))
                VerifiedBullet(stringResource(R.string.profile_https_only))
                VerifiedBullet(stringResource(R.string.profile_no_auto_delete))
                VerifiedBullet("No custom backend, no ads, no third-party analytics")
                Spacer(Modifier.height(4.dp))
                SettingSwitchRow(
                    title = "Require confirmation on cloud actions",
                    checked = uiState.settings.appLockEnabled,
                    onCheckedChange = onAppLockChange,
                    tag = "toggle_app_lock"
                )
            }
        }

        // Permissions & OAuth Scope Status
        item {
            SettingsSectionCard(
                title = stringResource(R.string.profile_permissions),
                icon = Icons.Default.VerifiedUser
            ) {
                VerifiedBullet("Media Selection: Zero-permission Android Photo Picker")
                VerifiedBullet("Drive Scope: ${GoogleOAuthScopes.DRIVE_FILE}")
                VerifiedBullet("Photos Scope: ${GoogleOAuthScopes.PHOTOS_APPEND_ONLY}")
                VerifiedBullet("Photos Picker Scope: ${GoogleOAuthScopes.PHOTOS_PICKER_READONLY}")
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (notificationsGranted) "${stringResource(R.string.profile_notifications)}: Enabled"
                            else "${stringResource(R.string.profile_notifications)}: Not granted",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (!notificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        OutlinedButton(
                            onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            modifier = Modifier.testTag("grant_notifications_button")
                        ) {
                            Text(stringResource(R.string.profile_grant_notifications))
                        }
                    }
                }
            }
        }

        // Advanced & Diagnostics
        item {
            SettingsSectionCard(
                title = stringResource(R.string.profile_advanced),
                icon = Icons.Default.Info
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onRunRecovery,
                        modifier = Modifier.weight(1f).testTag("run_recovery_button")
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Queue Recovery")
                    }
                    OutlinedButton(
                        onClick = onClearHistory,
                        modifier = Modifier.weight(1f).testTag("clear_history_button")
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear History")
                    }
                }
                Spacer(Modifier.height(6.dp))
                FilledTonalButton(
                    onClick = { showOAuthGuideDialog = true },
                    modifier = Modifier.fillMaxWidth().testTag("open_oauth_guide_button")
                ) {
                    Text(stringResource(R.string.profile_oauth_setup))
                }
            }
        }

        // App Information
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.profile_about), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("PhotoVault v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Application ID: ${BuildConfig.APPLICATION_ID}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Kotlin • Jetpack Compose • Room • WorkManager • Google OAuth",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showOAuthGuideDialog) {
        AlertDialog(
            onDismissRequest = { showOAuthGuideDialog = false },
            title = { Text(stringResource(R.string.profile_oauth_setup)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "To authorize real Google Drive and Google Photos accounts on your device:",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("1. Open Google Cloud Console and create/select a project.", style = MaterialTheme.typography.bodySmall)
                    Text("2. Enable Google Drive API, Google Photos Library API, and Google Photos Picker API.", style = MaterialTheme.typography.bodySmall)
                    Text("3. Configure the OAuth Consent Screen with scopes:\n• drive.file\n• photoslibrary.appendonly\n• photospicker.mediaitems.readonly", style = MaterialTheme.typography.bodySmall)
                    Text("4. Create an Android OAuth 2.0 Client ID with:\n• Package name: com.photovault.multidrive\n• SHA-1 fingerprint from your debug/release keystore.", style = MaterialTheme.typography.bodySmall)
                    Text("5. Add your Google accounts as Test Users while in Testing mode, or submit for Google OAuth verification before public Play release.", style = MaterialTheme.typography.bodySmall)
                    Text("See GOOGLE_CLOUD_SETUP.md in the project root for full CLI commands and release signing steps.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            },
            confirmButton = {
                TextButton(onClick = { showOAuthGuideDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun VerifiedBullet(text: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(16.dp).padding(top = 2.dp)
        )
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
