package com.xyoye.mihon.thirdparty.model

import kotlinx.serialization.Serializable

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Protocols supported by third-party content sources.
 */
@Serializable
enum class ThirdPartySourceType {
    WEB_DAV,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Content-source kinds used to order chapter loading.
 */
@Serializable
enum class ContentSourceKind {
    LOCAL,
    THIRD_PARTY,
    CACHE,
    PLUGIN,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Non-sensitive configuration for third-party content source instances.
 */
@Serializable
data class ThirdPartySourceConfig(
    // Configures the identifier for connection host encryption, which cannot be replaced by a remote path.
    val id: String,
    val name: String,
    val type: ThirdPartySourceType,
    val baseUrl: String,
    val username: String,
    val enabled: Boolean = true,
    // Whether the original download button is allowed to download this instance as a remote candidate.
    val downloadEnabled: Boolean = true,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
) {
    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 10
        const val MIN_TIMEOUT_SECONDS = 3
        const val MAX_TIMEOUT_SECONDS = 120
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Complete configuration snapshot for a third-party content source.
 */
@Serializable
data class ThirdPartySourceSettings(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val sourceOrder: List<ContentSourceKind> = DEFAULT_SOURCE_ORDER,
    val instances: List<ThirdPartySourceConfig> = emptyList(),
    // The target instance that was recently identified for synchronizing windows.
    val lastSyncTargetIds: Set<String> = emptySet(),
    // Whether local downloads should be deleted after synchronisation has been successful and will be closed by default.
    val deleteLocalAfterSync: Boolean = false,
) {
    /**
     * Normalizes persisted settings so every source kind appears exactly once in ordering.
     *
     * @return Be directly involved in the customizing configuration of business judgements.
     */
    fun normalized(): ThirdPartySourceSettings {
        val normalizedOrder = buildList {
            sourceOrder.distinct().forEach(::add)
            ContentSourceKind.entries.filterNot(::contains).forEach(::add)
        }
        val normalizedInstances = instances
            .distinctBy(ThirdPartySourceConfig::id)
            .map {
                it.copy(
                    timeoutSeconds = it.timeoutSeconds.coerceIn(
                        ThirdPartySourceConfig.MIN_TIMEOUT_SECONDS,
                        ThirdPartySourceConfig.MAX_TIMEOUT_SECONDS,
                    ),
                )
            }
        return copy(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            sourceOrder = normalizedOrder,
            instances = normalizedInstances,
            lastSyncTargetIds = lastSyncTargetIds.intersect(normalizedInstances.mapTo(HashSet()) { it.id }),
        )
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2

        val DEFAULT_SOURCE_ORDER = listOf(
            ContentSourceKind.LOCAL,
            ContentSourceKind.THIRD_PARTY,
            ContentSourceKind.CACHE,
            ContentSourceKind.PLUGIN,
        )
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Physical format for third-party chapter content.
 */
enum class ThirdPartyContentFormat {
    CBZ,
    IMAGE_DIRECTORY,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc A stable failure classification for chapter source diagnosis.
 */
enum class SourceFailureReason {
    NOT_FOUND,
    AUTHENTICATION_FAILED,
    TIMEOUT,
    RANGE_UNSUPPORTED,
    CORRUPTED_CONTENT,
    PROTOCOL_UNSUPPORTED,
    NETWORK_ERROR,
    SERVER_ERROR,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Diagnostic results from individual chapter source candidates.
 */
data class ChapterSourceDiagnostic(
    val sourceKind: ContentSourceKind,
    val sourceId: String? = null,
    val sourceName: String,
    val available: Boolean,
    val format: ThirdPartyContentFormat? = null,
    val size: Long? = null,
    val failureReason: SourceFailureReason? = null,
    val detail: String? = null,
)
