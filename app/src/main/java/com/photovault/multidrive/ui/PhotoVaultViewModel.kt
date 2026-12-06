package com.photovault.multidrive.ui

import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.photovault.multidrive.PhotoVaultContainer
import com.photovault.multidrive.data.auth.OAuthInitiationResult
import com.photovault.multidrive.data.local.dao.AccountWithStorage
import com.photovault.multidrive.data.local.entity.AlbumEntity
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.data.local.entity.CloudFileEntity
import com.photovault.multidrive.data.local.entity.MediaItemEntity
import com.photovault.multidrive.data.local.entity.UploadHistoryEntity
import com.photovault.multidrive.data.local.entity.UploadTaskEntity
import com.photovault.multidrive.domain.model.BackupStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.MediaType
import com.photovault.multidrive.domain.model.ProviderPreference
import com.photovault.multidrive.domain.model.ThemeMode
import com.photovault.multidrive.domain.model.UploadTaskStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PhotoFilter {
    ALL,
    BACKED_UP,
    LOCAL_ONLY,
    VIDEOS,
    FAVORITES
}

data class PendingOAuthResolution(
    val intentSender: IntentSender,
    val provider: CloudProvider
)

sealed interface PhotoVaultEffect {
    data class ShowMessage(val message: String) : PhotoVaultEffect
    data class LaunchOAuthIntent(val resolution: PendingOAuthResolution) : PhotoVaultEffect
    data class OpenCustomTab(val url: String) : PhotoVaultEffect
}

data class PhotoVaultUiState(
    val mediaItems: List<MediaItemEntity> = emptyList(),
    val filteredMedia: List<MediaItemEntity> = emptyList(),
    val accounts: List<AccountWithStorage> = emptyList(),
    val uploadTasks: List<UploadTaskEntity> = emptyList(),
    val cloudFiles: List<CloudFileEntity> = emptyList(),
    val history: List<UploadHistoryEntity> = emptyList(),
    val albums: List<AlbumEntity> = emptyList(),
    val settings: AppSettingsEntity = AppSettingsEntity(),
    val searchQuery: String = "",
    val activeFilter: PhotoFilter = PhotoFilter.ALL,
    val selectedMediaIds: Set<String> = emptySet(),
    val isImporting: Boolean = false,
    val isAuthorizing: Boolean = false
) {
    val backedUpCount: Int get() = mediaItems.count {
        it.backupStatus == BackupStatus.BACKED_UP || it.backupStatus == BackupStatus.SKIPPED_DUPLICATE
    }
    val pendingUploadCount: Int get() = uploadTasks.count {
        it.status == UploadTaskStatus.PENDING || it.status == UploadTaskStatus.RUNNING
    }
    val failedUploadCount: Int get() = uploadTasks.count { it.status == UploadTaskStatus.FAILED }
    val totalKnownDriveBytes: Long get() = accounts.mapNotNull { it.storage?.takeIf { s -> s.isCapacityKnown }?.totalBytes }.sum()
    val totalKnownDriveFreeBytes: Long get() = accounts.mapNotNull { it.storage?.takeIf { s -> s.isCapacityKnown }?.availableBytes }.sum()
    val totalKnownDriveUsedBytes: Long get() = accounts.mapNotNull { it.storage?.takeIf { s -> s.isCapacityKnown }?.usedBytes }.sum()
}

private data class UiInteractionState(
    val searchQuery: String = "",
    val activeFilter: PhotoFilter = PhotoFilter.ALL,
    val selectedMediaIds: Set<String> = emptySet(),
    val isImporting: Boolean = false,
    val isAuthorizing: Boolean = false
)

class PhotoVaultViewModel(
    private val container: PhotoVaultContainer
) : ViewModel() {

    private val repository = container.repository
    private val authManager = container.authManager
    private val queueManager = container.uploadQueueManager

    private val interactionState = MutableStateFlow(UiInteractionState())
    private val _effects = MutableSharedFlow<PhotoVaultEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<PhotoVaultEffect> = _effects.asSharedFlow()

    private var pendingOAuthProvider: CloudProvider? = null

    private val dataFlow1 = combine(
        repository.allMedia,
        repository.accountsWithStorage,
        repository.allUploadTasks,
        repository.allCloudFiles
    ) { media, accounts, tasks, cloudFiles ->
        Quad(media, accounts, tasks, cloudFiles)
    }

    private val dataFlow2 = combine(
        repository.uploadHistory,
        repository.albums,
        repository.settings,
        interactionState
    ) { history, albums, settings, ui ->
        Quad(history, albums, settings, ui)
    }

    val uiState: StateFlow<PhotoVaultUiState> = combine(dataFlow1, dataFlow2) { d1, d2 ->
        val (media, accounts, tasks, cloudFiles) = d1
        val (history, albums, settings, ui) = d2

        val accountsById = accounts.associateBy { it.account.accountId }
        val filtered = media.filter { item ->
            val matchesFilter = when (ui.activeFilter) {
                PhotoFilter.ALL -> true
                PhotoFilter.BACKED_UP -> item.backupStatus == BackupStatus.BACKED_UP || item.backupStatus == BackupStatus.SKIPPED_DUPLICATE
                PhotoFilter.LOCAL_ONLY -> item.backupStatus == BackupStatus.LOCAL_ONLY || item.backupStatus == BackupStatus.FAILED
                PhotoFilter.VIDEOS -> item.mediaType == MediaType.VIDEO
                PhotoFilter.FAVORITES -> item.isFavorite
            }
            if (!matchesFilter) return@filter false
            val q = ui.searchQuery.trim().lowercase()
            if (q.isEmpty()) return@filter true
            val destEmail = item.destinationAccountId?.let { accountsById[it]?.account?.email }?.lowercase().orEmpty()
            val providerName = item.destinationProvider?.name?.lowercase().orEmpty()
            item.displayName.lowercase().contains(q) ||
                item.mimeType.lowercase().contains(q) ||
                item.sha256Hash.lowercase().contains(q) ||
                destEmail.contains(q) ||
                providerName.contains(q) ||
                item.backupStatus.name.lowercase().contains(q)
        }

        PhotoVaultUiState(
            mediaItems = media,
            filteredMedia = filtered,
            accounts = accounts,
            uploadTasks = tasks,
            cloudFiles = cloudFiles,
            history = history,
            albums = albums,
            settings = settings,
            searchQuery = ui.searchQuery,
            activeFilter = ui.activeFilter,
            selectedMediaIds = ui.selectedMediaIds,
            isImporting = ui.isImporting,
            isAuthorizing = ui.isAuthorizing
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PhotoVaultUiState()
    )

    // --- Media Selection & Search ---

    fun setSearchQuery(query: String) {
        interactionState.update { it.copy(searchQuery = query) }
    }

    fun setPhotoFilter(filter: PhotoFilter) {
        interactionState.update { it.copy(activeFilter = filter) }
    }

    fun toggleMediaSelection(mediaId: String) {
        interactionState.update { state ->
            val next = state.selectedMediaIds.toMutableSet()
            if (!next.add(mediaId)) next.remove(mediaId)
            state.copy(selectedMediaIds = next)
        }
    }

    fun clearSelection() {
        interactionState.update { it.copy(selectedMediaIds = emptySet()) }
    }

    fun importPickedMedia(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            interactionState.update { it.copy(isImporting = true) }
            val summary = repository.importPickedMedia(uris)
            interactionState.update { it.copy(isImporting = false) }
            val msg = buildString {
                append("Added ${summary.importedCount} item(s)")
                if (summary.duplicateSkippedCount > 0) append(" • ${summary.duplicateSkippedCount} SHA-256 duplicate(s) skipped")
                if (summary.queuedCount > 0) append(" • ${summary.queuedCount} queued for backup")
                if (summary.failedCount > 0) append(" • ${summary.failedCount} unreadable")
            }
            _effects.emit(PhotoVaultEffect.ShowMessage(msg))
        }
    }

    fun backupSelectedMedia() {
        val ids = interactionState.value.selectedMediaIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            var queued = 0
            for (id in ids) {
                if (queueManager.enqueueMedia(id) != null) queued++
            }
            clearSelection()
            _effects.emit(PhotoVaultEffect.ShowMessage("Queued $queued item(s) for intelligent backup"))
        }
    }

    fun backupSingleMedia(mediaId: String) {
        viewModelScope.launch {
            val task = queueManager.enqueueMedia(mediaId)
            if (task != null) {
                _effects.emit(PhotoVaultEffect.ShowMessage("Queued for single-destination backup"))
            } else {
                _effects.emit(PhotoVaultEffect.ShowMessage("Skipped: SHA-256 already backed up or queued"))
            }
        }
    }

    fun toggleFavorite(mediaId: String, currentValue: Boolean) {
        viewModelScope.launch {
            repository.toggleFavorite(mediaId, !currentValue)
        }
    }

    fun setDestinationOverride(mediaId: String, accountId: String?) {
        viewModelScope.launch {
            repository.setManualDestinationOverride(mediaId, accountId)
            _effects.emit(
                PhotoVaultEffect.ShowMessage(
                    if (accountId == null) "Reset to Automatic Intelligent Selection"
                    else "Manual destination override saved"
                )
            )
        }
    }

    fun setDestinationOverrideForSelected(accountId: String?) {
        val ids = interactionState.value.selectedMediaIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            for (id in ids) {
                repository.setManualDestinationOverride(id, accountId)
            }
            clearSelection()
            _effects.emit(PhotoVaultEffect.ShowMessage("Destination updated for ${ids.size} item(s)"))
        }
    }

    fun downloadCloudCopy(mediaId: String) {
        viewModelScope.launch {
            repository.downloadCloudCopy(mediaId)
                .onSuccess { path -> _effects.emit(PhotoVaultEffect.ShowMessage("Saved copy to $path")) }
                .onFailure { err -> _effects.emit(PhotoVaultEffect.ShowMessage(err.message ?: "Download failed")) }
        }
    }

    fun confirmDeleteCloudCopy(mediaId: String) {
        viewModelScope.launch {
            repository.deleteManagedCloudFile(mediaId)
                .onSuccess {
                    _effects.emit(PhotoVaultEffect.ShowMessage("Cloud copy removed. Local original kept untouched."))
                }
                .onFailure { err ->
                    _effects.emit(PhotoVaultEffect.ShowMessage(err.message ?: "Cloud deletion failed"))
                }
        }
    }

    // --- Albums & Google Photos Picker ---

    fun createAlbum(title: String) {
        viewModelScope.launch {
            val album = repository.createAlbum(title)
            _effects.emit(PhotoVaultEffect.ShowMessage("Created album \"${album.title}\""))
        }
    }

    fun deleteAlbum(albumId: String) {
        viewModelScope.launch {
            repository.deleteAlbum(albumId)
        }
    }

    fun addSelectedToAlbum(albumId: String) {
        val ids = interactionState.value.selectedMediaIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.addMediaToAlbum(ids, albumId)
            clearSelection()
            _effects.emit(PhotoVaultEffect.ShowMessage("Added ${ids.size} item(s) to album"))
        }
    }

    fun launchGooglePhotosPicker(accountId: String) {
        viewModelScope.launch {
            repository.createGooglePhotosPickerSession(accountId)
                .onSuccess { session ->
                    _effects.emit(PhotoVaultEffect.OpenCustomTab(session.pickerUri))
                }
                .onFailure { err ->
                    _effects.emit(PhotoVaultEffect.ShowMessage(err.message ?: "Unable to start Google Photos Picker session"))
                }
        }
    }

    // --- Multi-Account OAuth ---

    fun startAccountAuthorization(
        provider: CloudProvider,
        targetEmail: String? = null,
        includePhotosPicker: Boolean = false
    ) {
        viewModelScope.launch {
            interactionState.update { it.copy(isAuthorizing = true) }
            pendingOAuthProvider = provider
            when (val res = authManager.requestAuthorization(provider, targetEmail, includePhotosPicker)) {
                is OAuthInitiationResult.Authorized -> {
                    completeOAuthToken(res.provider, res.accessToken, res.grantedScopes)
                }
                is OAuthInitiationResult.ResolutionRequired -> {
                    interactionState.update { it.copy(isAuthorizing = false) }
                    _effects.emit(
                        PhotoVaultEffect.LaunchOAuthIntent(
                            PendingOAuthResolution(res.intentSender, res.provider)
                        )
                    )
                }
                is OAuthInitiationResult.Error -> {
                    interactionState.update { it.copy(isAuthorizing = false) }
                    _effects.emit(PhotoVaultEffect.ShowMessage(res.message))
                }
            }
        }
    }

    fun handleOAuthActivityResult(data: Intent?) {
        val provider = pendingOAuthProvider ?: return
        viewModelScope.launch {
            interactionState.update { it.copy(isAuthorizing = true) }
            when (val parsed = authManager.parseAuthorizationIntent(data, provider)) {
                is OAuthInitiationResult.Authorized -> {
                    completeOAuthToken(parsed.provider, parsed.accessToken, parsed.grantedScopes)
                }
                is OAuthInitiationResult.Error -> {
                    interactionState.update { it.copy(isAuthorizing = false) }
                    _effects.emit(PhotoVaultEffect.ShowMessage(parsed.message))
                }
                is OAuthInitiationResult.ResolutionRequired -> {
                    interactionState.update { it.copy(isAuthorizing = false) }
                }
            }
        }
    }

    private suspend fun completeOAuthToken(
        provider: CloudProvider,
        accessToken: String,
        grantedScopes: List<String>
    ) {
        authManager.completeAccountConnection(provider, accessToken, grantedScopes)
            .onSuccess { account ->
                repository.syncAccountStorage(account.accountId)
                interactionState.update { it.copy(isAuthorizing = false) }
                _effects.emit(PhotoVaultEffect.ShowMessage("Connected ${account.email} (${provider.name.replace('_', ' ')})"))
            }
            .onFailure { err ->
                interactionState.update { it.copy(isAuthorizing = false) }
                _effects.emit(PhotoVaultEffect.ShowMessage(err.message ?: "Failed to finalize account connection"))
            }
    }

    fun syncAccountStorage(accountId: String) {
        viewModelScope.launch {
            repository.syncAccountStorage(accountId)
                .onSuccess { _effects.emit(PhotoVaultEffect.ShowMessage("Storage status updated")) }
                .onFailure { err -> _effects.emit(PhotoVaultEffect.ShowMessage(err.message ?: "Quota refresh failed")) }
        }
    }

    fun updateAccountPriority(accountId: String, priority: Int) {
        viewModelScope.launch { repository.updateAccountPriority(accountId, priority) }
    }

    fun updateAccountEnabled(accountId: String, enabled: Boolean) {
        viewModelScope.launch { repository.updateAccountEnabled(accountId, enabled) }
    }

    fun removeAccount(accountId: String) {
        viewModelScope.launch {
            repository.removeAccount(accountId)
            _effects.emit(PhotoVaultEffect.ShowMessage("Account disconnected and encrypted tokens erased"))
        }
    }

    // --- Queue Controls ---

    fun runSmartBackupNow() {
        viewModelScope.launch {
            val count = queueManager.enqueueAllPendingMedia()
            _effects.emit(
                PhotoVaultEffect.ShowMessage(
                    if (count > 0) "Queued $count media item(s) for backup"
                    else "All eligible photos are already backed up or queued"
                )
            )
        }
    }

    fun pauseTask(taskId: String) = viewModelScope.launch { queueManager.pauseTask(taskId) }
    fun resumeTask(taskId: String) = viewModelScope.launch { queueManager.resumeTask(taskId) }
    fun cancelTask(taskId: String) = viewModelScope.launch { queueManager.cancelTask(taskId) }
    fun retryTask(taskId: String) = viewModelScope.launch { queueManager.retryTask(taskId) }
    fun pauseAll() = viewModelScope.launch {
        queueManager.pauseAll()
        _effects.emit(PhotoVaultEffect.ShowMessage("Upload queue paused"))
    }
    fun resumeAll() = viewModelScope.launch {
        queueManager.resumeAll()
        _effects.emit(PhotoVaultEffect.ShowMessage("Upload queue resumed"))
    }
    fun retryAllFailed() = viewModelScope.launch {
        val count = queueManager.retryAllFailed()
        _effects.emit(PhotoVaultEffect.ShowMessage("Retrying $count failed upload(s)"))
    }

    fun runWorkManagerRecovery() = viewModelScope.launch {
        val count = queueManager.recoverInterruptedUploads()
        _effects.emit(PhotoVaultEffect.ShowMessage("WorkManager recovery verified ($count pending task(s))"))
    }

    fun clearHistory() = viewModelScope.launch {
        repository.clearUploadHistory()
        _effects.emit(PhotoVaultEffect.ShowMessage("Upload history cleared"))
    }

    // --- Settings ---

    fun updateSmartBackupEnabled(enabled: Boolean) = viewModelScope.launch {
        repository.updateSettings { it.copy(smartBackupEnabled = enabled) }
    }

    fun updateWifiOnly(wifiOnly: Boolean) = viewModelScope.launch {
        repository.updateSettings { it.copy(wifiOnly = wifiOnly) }
    }

    fun updateBatteryAware(batteryNotLow: Boolean) = viewModelScope.launch {
        repository.updateSettings { it.copy(requireBatteryNotLow = batteryNotLow) }
    }

    fun updateRequireCharging(charging: Boolean) = viewModelScope.launch {
        repository.updateSettings { it.copy(requireCharging = charging) }
    }

    fun updateAutoFailover(enabled: Boolean) = viewModelScope.launch {
        repository.updateSettings { it.copy(autoFailoverEnabled = enabled) }
    }

    fun updateProviderPreference(pref: ProviderPreference) = viewModelScope.launch {
        repository.updateSettings { it.copy(providerPreference = pref) }
    }

    fun updateDistributionWeights(storage: Float, reliability: Float, health: Float, priority: Float) = viewModelScope.launch {
        repository.updateSettings {
            it.copy(
                weightStorage = storage,
                weightReliability = reliability,
                weightHealth = health,
                weightPriority = priority
            )
        }
    }

    fun updateScheduleInterval(hours: Int) = viewModelScope.launch {
        repository.updateSettings { it.copy(scheduleIntervalHours = hours) }
    }

    fun updateLanguage(code: String) = viewModelScope.launch {
        repository.updateSettings { it.copy(languageCode = code) }
    }

    fun updateThemeMode(mode: ThemeMode) = viewModelScope.launch {
        repository.updateSettings { it.copy(themeMode = mode) }
    }

    fun updateAppLock(enabled: Boolean) = viewModelScope.launch {
        repository.updateSettings { it.copy(appLockEnabled = enabled) }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    class Factory(private val container: PhotoVaultContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PhotoVaultViewModel(container) as T
        }
    }
}
