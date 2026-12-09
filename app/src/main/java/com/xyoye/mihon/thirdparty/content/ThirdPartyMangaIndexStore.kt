package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.util.lang.Hash
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Reads and updates the app-maintained WebDAV chapter index.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyMangaIndexStore(
    private val json: Json,
    private val webDavClient: WebDavClient,
) {

    /**
     * Reads the manga index; indexes are downgraded by empty index when they do not exist or when the format is broken.
     *
     * @param config Third-party instance configuration.
     * @param sourceDir Plugin source directory name.
     * @param mangaDir Manga directory name.
     * @return Participating in matching index contents.
     */
    suspend fun loadOrEmpty(
        config: ThirdPartySourceConfig,
        sourceDir: String,
        mangaDir: String,
    ): ThirdPartyMangaIndex {
        return try {
            loadSnapshot(config, sourceDir, mangaDir).index
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Indexes are recreated acceleration layers and reading failure does not interrupt the name matching of the visible directory.
            ThirdPartyMangaIndex()
        }
    }

    /**
     * Registers chapter master resources after App uploads or overwrites successfully.
     *
     * @param config Third-party instance configuration.
     * @param sourceDir Plugin source directory name.
     * @param mangaDir Manga directory name.
     * @param entry Index record of chapters to write to.
     * @return Whether the index has been successfully written; the content release results do not depend on the return value.
     */
    suspend fun upsert(
        config: ThirdPartySourceConfig,
        sourceDir: String,
        mangaDir: String,
        entry: ThirdPartyChapterIndexEntry,
    ): Boolean {
        val indexPath = indexPath(sourceDir, mangaDir)
        repeat(MAX_UPDATE_ATTEMPTS) {
            val snapshot = try {
                loadSnapshot(config, sourceDir, mangaDir)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                IndexSnapshot(ThirdPartyMangaIndex(), etag = null, exists = false)
            }
            val oldEntry = snapshot.index.entries.firstOrNull { it.key == entry.key }
            val mergedEntry = entry.copy(
                aliases = (oldEntry?.aliases.orEmpty() + oldEntry?.resourceName.orEmpty() + entry.aliases)
                    .filter { it.isNotBlank() }
                    .toSet(),
            )
            val updatedIndex = snapshot.index.copy(
                schemaVersion = ThirdPartyMangaIndex.CURRENT_SCHEMA_VERSION,
                entries = (snapshot.index.entries.filterNot { it.key == entry.key } + mergedEntry)
                    .sortedBy(ThirdPartyChapterIndexEntry::key),
            )
            try {
                ensureIndexDirectory(config)
                val body = json.encodeToString(updatedIndex).toRequestBody(JSON_MEDIA_TYPE)
                webDavClient.put(
                    config = config,
                    pathSegments = indexPath,
                    body = body,
                    overwrite = snapshot.exists,
                    ifMatch = snapshot.etag,
                )
                return true
            } catch (error: CancellationException) {
                throw error
            } catch (error: WebDavException.Protocol) {
                // On concurrent writes, reread and merge the shared index. Other protocol errors are not retried.
                if (error.statusCode !in INDEX_CONFLICT_STATUS_CODES) return false
            } catch (_: Exception) {
                return false
            }
        }
        return false
    }

    /**
     * Read the index body and ETag for condition updates.
     *
     * @param config Third-party instance configuration.
     * @param sourceDir Plugin source directory name.
     * @param mangaDir Manga directory name.
     * @return Index content and remote state.
     */
    private suspend fun loadSnapshot(
        config: ThirdPartySourceConfig,
        sourceDir: String,
        mangaDir: String,
    ): IndexSnapshot {
        val path = indexPath(sourceDir, mangaDir)
        val resource = try {
            webDavClient.propFind(config, path, depth = 0).firstOrNull()
        } catch (_: WebDavException.NotFound) {
            null
        }
        if (resource == null) return IndexSnapshot(ThirdPartyMangaIndex(), etag = null, exists = false)
        val index = json.decodeFromString<ThirdPartyMangaIndex>(webDavClient.readAll(config, path).decodeToString())
            .takeIf { it.schemaVersion == ThirdPartyMangaIndex.CURRENT_SCHEMA_VERSION }
            ?: ThirdPartyMangaIndex()
        return IndexSnapshot(index, resource.etag, exists = true)
    }

    /**
     * Creates a fixed directory where the index file is located.
     *
     * @param config Third-party instance configuration.
     */
    private suspend fun ensureIndexDirectory(config: ThirdPartySourceConfig) {
        INDEX_DIRECTORY.indices.forEach { index ->
            webDavClient.makeCollection(config, INDEX_DIRECTORY.take(index + 1))
        }
    }

    /**
     * Use Visible Directory Identity to generate index paths that do not contain device database ID.
     *
     * @param sourceDir Plugin source directory name.
     * @param mangaDir Manga directory name.
     * @return Index path relative to third-party root directory.
     */
    private fun indexPath(sourceDir: String, mangaDir: String): List<String> {
        val mangaIdentity = Hash.sha256("$sourceDir\n$mangaDir")
        return INDEX_DIRECTORY + "$mangaIdentity.json"
    }

    /**
     *    author: xyoye1997@outlook.com
     *    time  : 2026/12/09
     * desc  : Text and Remote Status for Conditional Update Index
     */
    private data class IndexSnapshot(
        // A deconstructed manga index.
        val index: ThirdPartyMangaIndex,
        // ETag returned by the serviceend; time is not supported.
        val etag: String?,
        // Is an index file available at a remote end.
        val exists: Boolean,
    )

    companion object {
        private const val MAX_UPDATE_ATTEMPTS = 3
        private val INDEX_DIRECTORY = listOf(".mihon", "manga", "v1")
        private val INDEX_CONFLICT_STATUS_CODES = setOf(409, 412)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : A recreated chapter index for a single manga maintained by App
 */
@Serializable
data class ThirdPartyMangaIndex(
    // Index Structure Version.
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    // Master resource records saved by regular chapter keys.
    val entries: List<ThirdPartyChapterIndexEntry> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Records an app-uploaded remote resource and its historical aliases.
 */
@Serializable
data class ThirdPartyChapterIndexEntry(
    // Does not contain the standard chapter key for plugin URL and device database ID.
    val key: String,
    // Remote file or directory name of the current primary resource.
    val resourceName: String,
    // Other compatible names that App has seen in this chapter.
    val aliases: Set<String> = emptySet(),
    // Number of bytes of main resource; image directory or server is empty when not provided.
    val contentLength: Long? = null,
    // The last time a successful time stamp was published by or overwrited by App.
    val updatedAtMillis: Long,
)
