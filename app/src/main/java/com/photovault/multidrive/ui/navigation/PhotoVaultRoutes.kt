package com.photovault.multidrive.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface PhotoVaultRoute {
    @Serializable data object Photos : PhotoVaultRoute
    @Serializable data object Collections : PhotoVaultRoute
    @Serializable data object Backup : PhotoVaultRoute
    @Serializable data object Profile : PhotoVaultRoute
    @Serializable data class PhotoViewer(val mediaId: String) : PhotoVaultRoute
    @Serializable data class AlbumDetail(val albumId: String) : PhotoVaultRoute
    @Serializable data class SmartCollection(val collectionType: String) : PhotoVaultRoute
}
