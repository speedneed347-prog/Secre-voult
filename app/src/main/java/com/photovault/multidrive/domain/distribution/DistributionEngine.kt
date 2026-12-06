package com.photovault.multidrive.domain.distribution

import com.photovault.multidrive.data.cloud.photos.GooglePhotosClient
import com.photovault.multidrive.data.local.dao.AccountWithStorage
import com.photovault.multidrive.data.local.entity.AppSettingsEntity
import com.photovault.multidrive.domain.model.AuthStatus
import com.photovault.multidrive.domain.model.CloudProvider
import com.photovault.multidrive.domain.model.ConnectionStatus
import com.photovault.multidrive.domain.model.ProviderPreference
import kotlin.math.max

data class DistributionWeights(
    val storageSuitability: Double = 0.50,
    val uploadReliability: Double = 0.25,
    val connectionHealth: Double = 0.15,
    val userPriority: Double = 0.10
) {
    fun normalized(): DistributionWeights {
        val sum = storageSuitability + uploadReliability + connectionHealth + userPriority
        if (sum <= 0.0001) return DistributionWeights()
        return DistributionWeights(
            storageSuitability = storageSuitability / sum,
            uploadReliability = uploadReliability / sum,
            connectionHealth = connectionHealth / sum,
            userPriority = userPriority / sum
        )
    }

    companion object {
        fun fromSettings(settings: AppSettingsEntity): DistributionWeights = DistributionWeights(
            storageSuitability = settings.weightStorage.toDouble().coerceAtLeast(0.0),
            uploadReliability = settings.weightReliability.toDouble().coerceAtLeast(0.0),
            connectionHealth = settings.weightHealth.toDouble().coerceAtLeast(0.0),
            userPriority = settings.weightPriority.toDouble().coerceAtLeast(0.0)
        ).normalized()
    }
}

data class MediaUploadCandidate(
    val mediaId: String,
    val mimeType: String,
    val sizeBytes: Long,
    val manualOverrideAccountId: String? = null
)

data class AccountEvaluationInput(
    val accountWithStorage: AccountWithStorage,
    val hasValidToken: Boolean,
    val pendingQueueCount: Int
)

data class DestinationScoreBreakdown(
    val accountId: String,
    val email: String,
    val provider: CloudProvider,
    val storageScore: Double,
    val reliabilityScore: Double,
    val healthScore: Double,
    val priorityScore: Double,
    val providerBonus: Double,
    val totalScore: Double,
    val explanation: String
)

data class IneligibleReason(
    val accountId: String,
    val email: String,
    val provider: CloudProvider,
    val reason: String
)

sealed interface DistributionDecision {
    data class Selected(
        val winner: AccountWithStorage,
        val breakdown: DestinationScoreBreakdown,
        val allScored: List<DestinationScoreBreakdown>,
        val rejected: List<IneligibleReason>,
        val isManualOverride: Boolean
    ) : DistributionDecision

    data class NoEligibleDestination(
        val rejected: List<IneligibleReason>,
        val summary: String
    ) : DistributionDecision
}

/**
 * Intelligent multi-cloud destination selection engine.
 *
 * Step 1: Excludes all ineligible accounts BEFORE scoring (disabled, unauthorized, expired/revoked token,
 *         storage full, insufficient known Drive space, unsupported provider format, or failover-excluded).
 * Step 2: Scores all eligible accounts with configurable normalized weights:
 *         - Storage suitability (default 50%) — honest handling: never fabricates Google Photos capacity.
 *         - Upload reliability (default 25%) — Bayesian success rate minus consecutive failure penalty.
 *         - Connection health (default 15%) — connection status + pending queue congestion factor.
 *         - User priority (default 10%) — normalized 1..10 account priority + optional provider preference.
 */
class DistributionEngine(
    private val driveSafetyMarginBytes: Long = DEFAULT_DRIVE_SAFETY_MARGIN_BYTES
) {
    fun selectDestination(
        media: MediaUploadCandidate,
        candidates: List<AccountEvaluationInput>,
        excludedAccountIds: Set<String> = emptySet(),
        providerPreference: ProviderPreference = ProviderPreference.AUTO,
        weights: DistributionWeights = DistributionWeights()
    ): DistributionDecision {
        if (candidates.isEmpty()) {
            return DistributionDecision.NoEligibleDestination(
                rejected = emptyList(),
                summary = "No connected cloud accounts available."
            )
        }

        val normalizedWeights = weights.normalized()
        val rejected = mutableListOf<IneligibleReason>()
        val eligible = mutableListOf<AccountEvaluationInput>()

        for (candidate in candidates) {
            val rejection = checkIneligibility(candidate, media, excludedAccountIds)
            if (rejection != null) {
                rejected.add(
                    IneligibleReason(
                        accountId = candidate.accountWithStorage.account.accountId,
                        email = candidate.accountWithStorage.account.email,
                        provider = candidate.accountWithStorage.account.provider,
                        reason = rejection
                    )
                )
            } else {
                eligible.add(candidate)
            }
        }

        if (eligible.isEmpty()) {
            val reasonSummary = rejected.joinToString("; ") { "${it.email} (${it.provider.name}): ${it.reason}" }
            return DistributionDecision.NoEligibleDestination(
                rejected = rejected,
                summary = "All connected accounts are currently ineligible: $reasonSummary"
            )
        }

        // Respect manual per-file override when the overridden account is eligible
        val overrideId = media.manualOverrideAccountId
        if (!overrideId.isNullOrBlank()) {
            val overrideMatch = eligible.firstOrNull { it.accountWithStorage.account.accountId == overrideId }
            if (overrideMatch != null) {
                val breakdown = scoreCandidate(
                    candidate = overrideMatch,
                    media = media,
                    weights = normalizedWeights,
                    providerPreference = providerPreference,
                    maxAvailableKnownBytes = computeMaxKnownAvailable(eligible)
                ).copy(explanation = "Manual per-file destination override selected by user.")
                return DistributionDecision.Selected(
                    winner = overrideMatch.accountWithStorage,
                    breakdown = breakdown,
                    allScored = listOf(breakdown),
                    rejected = rejected,
                    isManualOverride = true
                )
            }
        }

        val maxAvailableKnown = computeMaxKnownAvailable(eligible)
        val scored = eligible.map { candidate ->
            val breakdown = scoreCandidate(
                candidate = candidate,
                media = media,
                weights = normalizedWeights,
                providerPreference = providerPreference,
                maxAvailableKnownBytes = maxAvailableKnown
            )
            candidate to breakdown
        }.sortedWith(
            compareByDescending<Pair<AccountEvaluationInput, DestinationScoreBreakdown>> { it.second.totalScore }
                .thenByDescending { it.first.accountWithStorage.account.priority }
                .thenBy { it.first.pendingQueueCount }
        )

        val (bestInput, bestBreakdown) = scored.first()
        return DistributionDecision.Selected(
            winner = bestInput.accountWithStorage,
            breakdown = bestBreakdown,
            allScored = scored.map { it.second },
            rejected = rejected,
            isManualOverride = false
        )
    }

    private fun checkIneligibility(
        input: AccountEvaluationInput,
        media: MediaUploadCandidate,
        excludedAccountIds: Set<String>
    ): String? {
        val acc = input.accountWithStorage.account
        val storage = input.accountWithStorage.storage

        if (acc.accountId in excludedAccountIds) {
            return "Excluded after prior failure for this upload"
        }
        if (!acc.isEnabled) {
            return "Account disabled by user"
        }
        if (acc.authStatus != AuthStatus.AUTHORIZED) {
            return "Authorization required (${acc.authStatus.name})"
        }
        if (!input.hasValidToken) {
            return "OAuth token expired or missing"
        }
        if (acc.connectionStatus == ConnectionStatus.REVOKED ||
            acc.connectionStatus == ConnectionStatus.DISCONNECTED ||
            acc.connectionStatus == ConnectionStatus.EXPIRED
        ) {
            return "Connection unavailable (${acc.connectionStatus.name})"
        }
        if (storage?.isStorageFull == true) {
            return "Cloud storage reported full"
        }

        // Provider-specific restrictions & capacity checks
        when (acc.provider) {
            CloudProvider.GOOGLE_DRIVE -> {
                if (storage != null && storage.isCapacityKnown) {
                    val avail = storage.availableBytes ?: 0L
                    val required = media.sizeBytes + driveSafetyMarginBytes
                    if (avail < required) {
                        return "Insufficient Drive storage (${avail / (1024 * 1024)} MB free; requires ${required / (1024 * 1024)} MB)"
                    }
                }
            }
            CloudProvider.GOOGLE_PHOTOS -> {
                if (!GooglePhotosClient.isFormatSupported(media.mimeType, media.sizeBytes)) {
                    return "Unsupported format or size for Google Photos (${media.mimeType})"
                }
            }
        }
        return null
    }

    private fun computeMaxKnownAvailable(eligible: List<AccountEvaluationInput>): Long {
        return eligible
            .mapNotNull { it.accountWithStorage.storage?.takeIf { s -> s.isCapacityKnown }?.availableBytes }
            .maxOrNull()
            ?.coerceAtLeast(1L) ?: 1L
    }

    private fun scoreCandidate(
        candidate: AccountEvaluationInput,
        media: MediaUploadCandidate,
        weights: DistributionWeights,
        providerPreference: ProviderPreference,
        maxAvailableKnownBytes: Long
    ): DestinationScoreBreakdown {
        val acc = candidate.accountWithStorage.account
        val storage = candidate.accountWithStorage.storage

        // 1. Storage suitability (0.0 .. 1.0)
        // NEVER invent Google Photos capacity when isCapacityKnown == false.
        val storageScore: Double
        val storageNote: String
        if (storage != null && storage.isCapacityKnown && storage.availableBytes != null && storage.totalBytes != null && storage.totalBytes > 0L) {
            val remainingAfterUpload = max(0L, storage.availableBytes - media.sizeBytes)
            val freeRatio = (remainingAfterUpload.toDouble() / storage.totalBytes.toDouble()).coerceIn(0.0, 1.0)
            val relativeFree = (remainingAfterUpload.toDouble() / maxAvailableKnownBytes.toDouble()).coerceIn(0.0, 1.0)
            storageScore = (0.55 * freeRatio + 0.45 * relativeFree).coerceIn(0.0, 1.0)
            storageNote = "Verified Drive free space"
        } else {
            // Honest neutral baseline when provider API does not expose capacity (e.g., Google Photos)
            storageScore = 0.50
            storageNote = "Capacity not exposed by API (neutral baseline)"
        }

        // 2. Upload reliability (0.0 .. 1.0) — Bayesian prior (2 successes) + consecutive failure penalty
        val baseRate = (acc.recentSuccessCount + 2.0) / (acc.recentSuccessCount + acc.recentFailureCount + 2.0)
        val failurePenalty = (acc.consecutiveFailures * 0.15).coerceAtMost(0.60)
        val reliabilityScore = (baseRate - failurePenalty).coerceIn(0.05, 1.0)

        // 3. Connection health (0.0 .. 1.0) — status + pending queue congestion
        val statusBase = when (acc.connectionStatus) {
            ConnectionStatus.CONNECTED -> 1.0
            ConnectionStatus.ERROR -> 0.45
            else -> 0.10
        }
        val queueFactor = 1.0 / (1.0 + candidate.pendingQueueCount * 0.18)
        val healthScore = (statusBase * queueFactor).coerceIn(0.05, 1.0)

        // 4. User priority (0.0 .. 1.0)
        val priorityScore = (acc.priority.coerceIn(1, 10) / 10.0)

        // Optional provider preference adjustment (keeps scoring deterministic while honoring user preference)
        val providerBonus = when {
            providerPreference == ProviderPreference.GOOGLE_DRIVE && acc.provider == CloudProvider.GOOGLE_DRIVE -> 0.12
            providerPreference == ProviderPreference.GOOGLE_PHOTOS && acc.provider == CloudProvider.GOOGLE_PHOTOS -> 0.12
            else -> 0.0
        }

        val weightedSum = (storageScore * weights.storageSuitability) +
            (reliabilityScore * weights.uploadReliability) +
            (healthScore * weights.connectionHealth) +
            (priorityScore * weights.userPriority) +
            providerBonus

        val explanation = "$storageNote • Reliability ${(reliabilityScore * 100).toInt()}% • Health ${(healthScore * 100).toInt()}% • Priority ${acc.priority}/10"

        return DestinationScoreBreakdown(
            accountId = acc.accountId,
            email = acc.email,
            provider = acc.provider,
            storageScore = storageScore,
            reliabilityScore = reliabilityScore,
            healthScore = healthScore,
            priorityScore = priorityScore,
            providerBonus = providerBonus,
            totalScore = weightedSum,
            explanation = explanation
        )
    }

    companion object {
        const val DEFAULT_DRIVE_SAFETY_MARGIN_BYTES = 5L * 1024L * 1024L // 5 MB safety buffer
    }
}
