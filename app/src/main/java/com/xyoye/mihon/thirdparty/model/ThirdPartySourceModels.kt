package com.xyoye.mihon.thirdparty.model

import kotlinx.serialization.EncodeDefault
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
    // Whether to allow editing configurations to load saved passwords from encrypted storage.
    val showPasswordOnEdit: Boolean = false,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    // Remote reading of pre-pages; 0 indicates the application of default values.
    val readerPrefetchPages: Int = DEFAULT_READER_PREFETCH_PAGES_SETTING,
) {
    // The number of remote reading pre-pages actually used in the current instance.
    val effectiveReaderPrefetchPages: Int
        get() = readerPrefetchPages.takeIf { it > 0 } ?: DEFAULT_READER_PREFETCH_PAGES

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 10
        const val MIN_TIMEOUT_SECONDS = 3
        const val MAX_TIMEOUT_SECONDS = 120
        const val DEFAULT_READER_PREFETCH_PAGES_SETTING = 0
        const val DEFAULT_READER_PREFETCH_PAGES = 2
        const val MIN_READER_PREFETCH_PAGES = 0
        const val MAX_READER_PREFETCH_PAGES = 10
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Complete configuration snapshot for a third-party content source.
 */
@Serializable
data class ThirdPartySourceSettings(
    @EncodeDefault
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
                    readerPrefetchPages = it.readerPrefetchPages.coerceIn(
                        ThirdPartySourceConfig.MIN_READER_PREFETCH_PAGES,
                        ThirdPartySourceConfig.MAX_READER_PREFETCH_PAGES,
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
        const val CURRENT_SCHEMA_VERSION = 1

        val DEFAULT_SOURCE_ORDER = listOf(
            ContentSourceKind.LOCAL,
            ContentSourceKind.CACHE,
            ContentSourceKind.THIRD_PARTY,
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
    // A hierarchy of rules to be used when remote resources successfully match.
    val matchLevel: ThirdPartyChapterMatchLevel? = null,
    // The actual name selected when remote resources successfully match.
    val matchedResourceName: String? = null,
    // Number of candidates for final matching tier participation sorting.
    val matchCandidateCount: Int = 0,
)

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Matching tiers for third-party chapter resources.
 */
enum class ThirdPartyChapterMatchLevel {
    // The official name generated by the current Mihon rule.
    CURRENT_NAME,

    // The current chapter metadata corresponds to the Mihon historical name.
    LEGACY_NAME,

    // App uploads the remote metadata index maintained.
    INDEX,

    // Removes the same name after the definitive format difference.
    NORMALIZED_NAME,

    // Semantic names of the same volumes, words, subparagraphs and types.
    SEMANTIC,
}
