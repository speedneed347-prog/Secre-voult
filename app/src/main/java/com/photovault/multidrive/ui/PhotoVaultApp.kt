package com.photovault.multidrive.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.R
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.ui.locale.ProvideAppLocale
import com.photovault.multidrive.ui.navigation.PhotoVaultRoute
import com.photovault.multidrive.ui.screens.BackupScreen
import com.photovault.multidrive.ui.screens.CollectionDetailScreen
import com.photovault.multidrive.ui.screens.CollectionsScreen
import com.photovault.multidrive.ui.screens.PhotoViewerScreen
import com.photovault.multidrive.ui.screens.PhotosScreen
import com.photovault.multidrive.ui.screens.ProfileScreen
import com.photovault.multidrive.ui.screens.SmartCollectionType
import com.photovault.multidrive.ui.screens.filterItemsForSmartCollection
import com.photovault.multidrive.ui.theme.PhotoVaultTheme

private data class TopLevelTab(
    val route: PhotoVaultRoute,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@Composable
fun PhotoVaultApp(
    viewModel: PhotoVaultViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    // Zero-permission Android Photo Picker (multi-selection for photos & videos)
    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50),
        onResult = { uris ->
            if (uris.isNotEmpty()) viewModel.importPickedMedia(uris)
        }
    )

    // Real Google OAuth AuthorizationClient resolution launcher
    val oauthIntentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
        onResult = { activityResult ->
            viewModel.handleOAuthActivityResult(activityResult.data)
        }
    )

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is PhotoVaultEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message)
                is PhotoVaultEffect.LaunchOAuthIntent -> {
                    oauthIntentLauncher.launch(
                        IntentSenderRequest.Builder(effect.resolution.intentSender).build()
                    )
                }
                is PhotoVaultEffect.OpenCustomTab -> {
                    runCatching {
                        CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(effect.url))
                    }.onFailure {
                        snackbarHostState.showSnackbar("Unable to open Google Photos Picker URL")
                    }
                }
            }
        }
    }

    ProvideAppLocale(languageCode = uiState.settings.languageCode) {
        PhotoVaultTheme(
            themeMode = uiState.settings.themeMode,
            languageCode = uiState.settings.languageCode
        ) {
            val navController = rememberNavController()
            val backStackEntry by navController.currentBackStackEntryAsState()
            val currentDestination = backStackEntry?.destination

            val topLevelTabs = remember {
                listOf(
                    TopLevelTab(
                        route = PhotoVaultRoute.Photos,
                        labelRes = R.string.nav_photos,
                        selectedIcon = Icons.Filled.Photo,
                        unselectedIcon = Icons.Outlined.Photo,
                        testTag = "nav_tab_photos"
                    ),
                    TopLevelTab(
                        route = PhotoVaultRoute.Collections,
                        labelRes = R.string.nav_collections,
                        selectedIcon = Icons.Filled.PhotoLibrary,
                        unselectedIcon = Icons.Outlined.PhotoLibrary,
                        testTag = "nav_tab_collections"
                    ),
                    TopLevelTab(
                        route = PhotoVaultRoute.Backup,
                        labelRes = R.string.nav_backup,
                        selectedIcon = Icons.Filled.CloudSync,
                        unselectedIcon = Icons.Outlined.CloudSync,
                        testTag = "nav_tab_backup"
                    ),
                    TopLevelTab(
                        route = PhotoVaultRoute.Profile,
                        labelRes = R.string.nav_profile,
                        selectedIcon = Icons.Filled.Person,
                        unselectedIcon = Icons.Outlined.Person,
                        testTag = "nav_tab_profile"
                    )
                )
            }

            val showNavChrome = currentDestination?.let { dest ->
                dest.hasRoute<PhotoVaultRoute.Photos>() ||
                    dest.hasRoute<PhotoVaultRoute.Collections>() ||
                    dest.hasRoute<PhotoVaultRoute.Backup>() ||
                    dest.hasRoute<PhotoVaultRoute.Profile>()
            } ?: true

            val navigateToTab: (PhotoVaultRoute) -> Unit = { route ->
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavigationRail = maxWidth >= 600.dp

                Row(modifier = Modifier.fillMaxSize()) {
                    if (useNavigationRail && showNavChrome) {
                        NavigationRail {
                            topLevelTabs.forEach { tab ->
                                val selected = currentDestination?.hasRoute(tab.route::class) == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateToTab(tab.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }

                    Scaffold(
                        modifier = Modifier.weight(1f),
                        contentWindowInsets = if (showNavChrome) {
                            WindowInsets.statusBars
                        } else {
                            WindowInsets(0, 0, 0, 0)
                        },
                        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                        bottomBar = {
                            if (!useNavigationRail && showNavChrome) {
                                NavigationBar {
                                    topLevelTabs.forEach { tab ->
                                        val selected = currentDestination?.hasRoute(tab.route::class) == true
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { navigateToTab(tab.route) },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = stringResource(tab.labelRes)
                                                )
                                            },
                                            label = { Text(stringResource(tab.labelRes)) },
                                            modifier = Modifier.testTag(tab.testTag)
                                        )
                                    }
                                }
                            }
                        }
                    ) { innerPadding ->
                        NavHost(
                            navController = navController,
                            startDestination = PhotoVaultRoute.Photos,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            composable<PhotoVaultRoute.Photos> {
                                PhotosScreen(
                                    uiState = uiState,
                                    onPickMedia = {
                                        mediaPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                        )
                                    },
                                    onSearchQueryChange = viewModel::setSearchQuery,
                                    onFilterChange = viewModel::setPhotoFilter,
                                    onMediaClick = { mediaId ->
                                        navController.navigate(PhotoVaultRoute.PhotoViewer(mediaId))
                                    },
                                    onToggleSelect = viewModel::toggleMediaSelection,
                                    onClearSelection = viewModel::clearSelection,
                                    onBackupSelected = viewModel::backupSelectedMedia,
                                    onAddSelectedToAlbum = viewModel::addSelectedToAlbum,
                                    onSetDestinationForSelected = viewModel::setDestinationOverrideForSelected,
                                    onOpenBackupTab = { navigateToTab(PhotoVaultRoute.Backup) }
                                )
                            }

                            composable<PhotoVaultRoute.Collections> {
                                CollectionsScreen(
                                    uiState = uiState,
                                    onOpenSmartCollection = { type ->
                                        navController.navigate(PhotoVaultRoute.SmartCollection(type))
                                    },
                                    onOpenAlbum = { albumId ->
                                        navController.navigate(PhotoVaultRoute.AlbumDetail(albumId))
                                    },
                                    onCreateAlbum = viewModel::createAlbum,
                                    onDeleteAlbum = viewModel::deleteAlbum,
                                    onLaunchPhotosPicker = viewModel::launchGooglePhotosPicker
                                )
                            }

                            composable<PhotoVaultRoute.Backup> {
                                BackupScreen(
                                    uiState = uiState,
                                    onToggleSmartBackup = viewModel::updateSmartBackupEnabled,
                                    onRunSmartBackup = viewModel::runSmartBackupNow,
                                    onPauseAll = viewModel::pauseAll,
                                    onResumeAll = viewModel::resumeAll,
                                    onRetryAllFailed = viewModel::retryAllFailed,
                                    onConnectDrive = { viewModel.startAccountAuthorization(CloudProvider.GOOGLE_DRIVE) },
                                    onConnectPhotos = {
                                        viewModel.startAccountAuthorization(
                                            provider = CloudProvider.GOOGLE_PHOTOS,
                                            includePhotosPicker = true
                                        )
                                    },
                                    onReauthorizeAccount = { provider, email ->
                                        viewModel.startAccountAuthorization(provider, targetEmail = email)
                                    },
                                    onSyncAccountStorage = viewModel::syncAccountStorage,
                                    onUpdateAccountPriority = viewModel::updateAccountPriority,
                                    onToggleAccountEnabled = viewModel::updateAccountEnabled,
                                    onRemoveAccount = viewModel::removeAccount,
                                    onPauseTask = viewModel::pauseTask,
                                    onResumeTask = viewModel::resumeTask,
                                    onRetryTask = viewModel::retryTask,
                                    onCancelTask = viewModel::cancelTask,
                                    onProviderPrefChange = viewModel::updateProviderPreference,
                                    onWeightsChange = viewModel::updateDistributionWeights,
                                    onWifiOnlyChange = viewModel::updateWifiOnly,
                                    onBatteryAwareChange = viewModel::updateBatteryAware,
                                    onChargingOnlyChange = viewModel::updateRequireCharging,
                                    onAutoFailoverChange = viewModel::updateAutoFailover,
                                    onScheduleIntervalChange = viewModel::updateScheduleInterval
                                )
                            }

                            composable<PhotoVaultRoute.Profile> {
                                ProfileScreen(
                                    uiState = uiState,
                                    onLanguageChange = viewModel::updateLanguage,
                                    onThemeChange = viewModel::updateThemeMode,
                                    onAppLockChange = viewModel::updateAppLock,
                                    onManageAccountsClick = { navigateToTab(PhotoVaultRoute.Backup) },
                                    onRunRecovery = viewModel::runWorkManagerRecovery,
                                    onClearHistory = viewModel::clearHistory
                                )
                            }

                            composable<PhotoVaultRoute.PhotoViewer> { entry ->
                                val route = entry.toRoute<PhotoVaultRoute.PhotoViewer>()
                                val media = uiState.mediaItems.firstOrNull { it.mediaId == route.mediaId }
                                PhotoViewerScreen(
                                    media = media,
                                    accounts = uiState.accounts,
                                    onBack = { navController.popBackStack() },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onBackupNow = viewModel::backupSingleMedia,
                                    onDownloadCloudCopy = viewModel::downloadCloudCopy,
                                    onConfirmDeleteCloudCopy = viewModel::confirmDeleteCloudCopy,
                                    onSetDestinationOverride = viewModel::setDestinationOverride
                                )
                            }

                            composable<PhotoVaultRoute.AlbumDetail> { entry ->
                                val route = entry.toRoute<PhotoVaultRoute.AlbumDetail>()
                                val album = uiState.albums.firstOrNull { it.albumId == route.albumId }
                                val albumMedia = uiState.mediaItems.filter { it.albumId == route.albumId }
                                CollectionDetailScreen(
                                    title = album?.title ?: "Album",
                                    items = albumMedia,
                                    onBack = { navController.popBackStack() },
                                    onMediaClick = { mediaId ->
                                        navController.navigate(PhotoVaultRoute.PhotoViewer(mediaId))
                                    }
                                )
                            }

                            composable<PhotoVaultRoute.SmartCollection> { entry ->
                                val route = entry.toRoute<PhotoVaultRoute.SmartCollection>()
                                val title = when (route.collectionType) {
                                    SmartCollectionType.FAVORITES -> stringResource(R.string.collections_favorites)
                                    SmartCollectionType.VIDEOS -> stringResource(R.string.collections_videos)
                                    SmartCollectionType.RECENT -> stringResource(R.string.collections_recent)
                                    SmartCollectionType.BACKED_UP -> stringResource(R.string.collections_backed_up)
                                    SmartCollectionType.GOOGLE_DRIVE -> stringResource(R.string.collections_drive_files)
                                    SmartCollectionType.GOOGLE_PHOTOS -> stringResource(R.string.collections_photos_uploads)
                                    else -> stringResource(R.string.collections_title)
                                }
                                val filtered = filterItemsForSmartCollection(uiState.mediaItems, route.collectionType)
                                CollectionDetailScreen(
                                    title = title,
                                    items = filtered,
                                    onBack = { navController.popBackStack() },
                                    onMediaClick = { mediaId ->
                                        navController.navigate(PhotoVaultRoute.PhotoViewer(mediaId))
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
