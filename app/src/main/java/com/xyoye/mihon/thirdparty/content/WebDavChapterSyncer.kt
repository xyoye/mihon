package com.xyoye.mihon.thirdparty.content

import android.content.Context
import com.hippo.unifile.UniFile
import com.xyoye.mihon.cache.ReaderCacheAccess
import com.xyoye.mihon.cache.ReaderChapterManifest
import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferProgress
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferProgressUnit
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferState
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Publishes local downloads or plugin chapters atomically to WebDAV as CBZ archives.
 */
@Inject
@SingleIn(AppScope::class)
class WebDavChapterSyncer(
    private val context: Context,
    private val preferences: ThirdPartySourcePreferences,
    private val downloadProvider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val chapterCache: ReaderCacheAccess,
    private val chapterMatcher: ThirdPartyChapterMatcher,
    private val indexStore: ThirdPartyMangaIndexStore,
    private val webDavClient: WebDavClient,
    private val scanCache: ThirdPartyMangaScanCacheStore,
) {
    /**
     * Synchronizes a chapter to the specified third-party instance and skips existing equivalent content by default.
     *
     * @param sourceId Third-party instance ID.
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     * @param overwriteExisting Whether to overwrite the same-name chapter on the third-party source.
     * @param migrateToLocalAfterSuccess Whether to retain the generated archive as a final local download after success.
     * @param onProgress Transfer progress callback.
     * @return Synchronization result.
     */
    suspend fun sync(
        sourceId: String,
        manga: Manga,
        chapter: Chapter,
        source: Source,
        overwriteExisting: Boolean = false,
        migrateToLocalAfterSuccess: Boolean = false,
        onProgress: (ThirdPartyTransferProgress) -> Unit = {},
    ): ChapterSyncResult {
        val config = preferences.settings.get().instances.firstOrNull { it.id == sourceId && it.enabled }
            ?: return ChapterSyncResult.Failed("source_unavailable")
        val sourceDir = downloadProvider.getSourceDirName(source)
        val mangaDir = downloadProvider.getMangaDirName(manga.title)
        val fileName = "${downloadProvider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)}.cbz"

        // Validate the user-configured root before fetching an entire plugin chapter.
        try {
            webDavClient.propFind(config, emptyList(), depth = 0)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return ChapterSyncResult.Failed(error.toFailureReason(isRootRequest = true))
        }

        // Share the matcher with scanning and reading so equivalent names from different plugins are not uploaded twice.
        val remoteResources = try {
            webDavClient.propFind(config, listOf(sourceDir, mangaDir), depth = 1)
        } catch (_: WebDavException.NotFound) {
            emptyList()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return ChapterSyncResult.Failed(error.toFailureReason())
        }
        val validResources = remoteResources.validChapterResources()
        val mangaIndex = if (validResources.isEmpty()) {
            ThirdPartyMangaIndex()
        } else {
            indexStore.loadOrEmpty(config, sourceDir, mangaDir)
        }
        val match = chapterMatcher.match(
            mangaTitle = manga.title,
            chapter = chapter,
            resourceNames = validResources.map { it.displayName },
            index = mangaIndex,
        )
        val matchedExisting = match?.let { result ->
            validResources.firstOrNull { it.displayName == result.resourceName }
        }
        val destinationName = matchedExisting?.displayName ?: fileName
        val destination = listOf(sourceDir, mangaDir, destinationName)
        val existing = matchedExisting ?: try {
            // Check the final target even without a valid match, and never overwrite a zero-byte placeholder implicitly.
            findRemoteResource(config, destination)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return ChapterSyncResult.Failed(error.toFailureReason())
        }
        if (existing != null && !overwriteExisting) {
            if (!existing.isDirectory && (existing.contentLength ?: 0L) <= 0L) {
                return ChapterSyncResult.Failed("invalid_existing_content")
            }
            rememberRemoteChapter(config, sourceDir, mangaDir, manga, chapter, destinationName)
            if (!migrateToLocalAfterSuccess) {
                return ChapterSyncResult.Skipped
            }
            // If another device publishes the remote chapter after scanning, still complete the requested local migration without overwriting it.
            val archive = withContext(Dispatchers.IO) { buildArchive(manga, chapter, source, onProgress) }
                ?: return ChapterSyncResult.Failed("content_unavailable")
            return try {
                publishLocalDownload(archive, manga, chapter, source)
                ChapterSyncResult.Success
            } catch (error: Exception) {
                ChapterSyncResult.Failed(error.javaClass.simpleName)
            } finally {
                archive.delete()
            }
        }
        if (existing?.isDirectory == true) {
            // Synchronization output is fixed to CBZ and cannot overwrite the image directory without deleting the remote directory.
            return ChapterSyncResult.Failed("existing_directory_cannot_overwrite")
        }

        onProgress(ThirdPartyTransferProgress(ThirdPartyTransferState.PREPARING))
        val archive = withContext(Dispatchers.IO) { buildArchive(manga, chapter, source, onProgress) }
            ?: return ChapterSyncResult.Failed("content_unavailable")
        val staging = listOf(".mihon", "staging", "${UUID.randomUUID()}.part")
        return try {
            ensureCollections(config, listOf(sourceDir, mangaDir))
            ensureCollections(config, listOf(".mihon", "staging"))
            webDavClient.put(config, staging, archive.asRequestBody(onProgress), overwrite = false)
            onProgress(ThirdPartyTransferProgress(ThirdPartyTransferState.VERIFYING))
            try {
                webDavClient.move(config, staging, destination, overwrite = overwriteExisting)
            } catch (error: WebDavException.Protocol) {
                // Only a same-name MOVE race may degrade to skipped after the final target is revalidated.
                val isMoveConflict = error.statusCode?.let(MOVE_CONFLICT_STATUS_CODES::contains) == true
                if (overwriteExisting || !isMoveConflict) throw error
                val remote = findRemoteResource(config, destination)
                    ?: return ChapterSyncResult.Failed(error.toFailureReason())
                if ((remote.contentLength ?: 0L) <= 0L) {
                    return ChapterSyncResult.Failed("invalid_existing_content")
                }
                rememberRemoteChapter(config, sourceDir, mangaDir, manga, chapter, destinationName)
                if (migrateToLocalAfterSuccess) {
                    publishLocalDownload(archive, manga, chapter, source)
                    return ChapterSyncResult.Success
                }
                return ChapterSyncResult.Skipped
            }

            // After MOVE, require a non-zero final file instead of trusting the response status alone.
            val published = findRemoteResource(config, destination)
                ?: return ChapterSyncResult.Failed("published_content_missing")
            if ((published.contentLength ?: 0L) <= 0L) {
                return ChapterSyncResult.Failed("invalid_published_content")
            }
            rememberRemoteChapter(config, sourceDir, mangaDir, manga, chapter, destinationName)
            if (migrateToLocalAfterSuccess) {
                publishLocalDownload(archive, manga, chapter, source)
            }
            registerPublishedChapter(
                config = config,
                sourceDir = sourceDir,
                mangaDir = mangaDir,
                manga = manga,
                chapter = chapter,
                resourceName = destinationName,
                contentLength = published.contentLength,
            )
            ChapterSyncResult.Success
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ChapterSyncResult.Failed(error.toFailureReason())
        } finally {
            // A successful MOVE already removes staging; otherwise cleanup is best-effort and must not replace the task result.
            runCatching { webDavClient.delete(config, staging) }
            archive.delete()
        }
    }

    /**
     * Records a verified remote chapter in the local match cache so the library updates without reopening details.
     *
     * @param config Immutable instance configuration captured for this upload.
     * @param sourceDir Plugin source directory name.
     * @param mangaDir Manga directory name.
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param resourceName Confirmed remote resource name.
     */
    private suspend fun rememberRemoteChapter(
        config: com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig,
        sourceDir: String,
        mangaDir: String,
        manga: Manga,
        chapter: Chapter,
        resourceName: String,
    ) {
        val entry = chapterMatcher.createSemanticKey(manga.title, chapter)?.let { key ->
            ThirdPartyChapterIndexEntry(
                key = key,
                resourceName = resourceName,
                aliases = chapterMatcher.createIndexAliases(chapter) + resourceName,
                updatedAtMillis = System.currentTimeMillis(),
            )
        }
        scanCache.recordResource(thirdPartyMangaScanCacheKey(config, sourceDir, mangaDir), resourceName, entry)
    }

    /**
     * Queries a remote target, returning null only when it does not exist and propagating all other errors.
     *
     * @param config Third-party instance configuration.
     * @param path Target relative path.
     * @return The remote resource, or null when it does not exist.
     */
    private suspend fun findRemoteResource(
        config: com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig,
        path: List<String>,
    ) = try {
        webDavClient.propFind(config, path, depth = 0).firstOrNull()
    } catch (_: WebDavException.NotFound) {
        null
    }

    /**
     * Updates the rebuildable index for resources successfully uploaded or overwritten by the app.
     *
     * @param config Third-party instance configuration.
     * @param sourceDir Plugin source directory name.
     * @param mangaDir Manga directory name.
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param resourceName Published remote resource name.
     * @param contentLength Published resource size in bytes.
     */
    private suspend fun registerPublishedChapter(
        config: com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig,
        sourceDir: String,
        mangaDir: String,
        manga: Manga,
        chapter: Chapter,
        resourceName: String,
        contentLength: Long?,
    ) {
        val semanticKey = chapterMatcher.createSemanticKey(manga.title, chapter) ?: return
        // Index failure does not roll back proven chapter content, which can still be identified by name and semantic rules.
        indexStore.upsert(
            config = config,
            sourceDir = sourceDir,
            mangaDir = mangaDir,
            entry = ThirdPartyChapterIndexEntry(
                key = semanticKey,
                resourceName = resourceName,
                aliases = chapterMatcher.createIndexAliases(chapter) + resourceName,
                contentLength = contentLength,
                updatedAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Converts synchronization exceptions into stable, persistable failure reasons.
     *
     * @param isRootRequest Whether the user-configured WebDAV root directory is being validated.
     * @return Failure reason without addresses or credentials.
     */
    private fun Throwable.toFailureReason(isRootRequest: Boolean = false): String {
        return when (this) {
            is WebDavException.Authentication -> "webdav_authentication_failed"
            is WebDavException.NotFound -> if (isRootRequest) "webdav_root_not_found" else "webdav_not_found"
            is WebDavException.Timeout -> "webdav_timeout"
            is WebDavException.Protocol -> statusCode?.let { "webdav_protocol_$it" } ?: "webdav_protocol_error"
            is WebDavException.RangeUnsupported -> statusCode?.let { "webdav_range_unsupported_$it" }
                ?: "webdav_range_unsupported"
            is WebDavException.ResourceChanged -> statusCode?.let { "webdav_resource_changed_$it" }
                ?: "webdav_resource_changed"
            is WebDavException.InvalidRangeResponse -> statusCode?.let { "webdav_invalid_range_$it" }
                ?: "webdav_invalid_range"
            is WebDavException.Server -> "webdav_server_$statusCode"
            is WebDavException.Network -> "webdav_network_error"
            else -> javaClass.simpleName.ifBlank { "unknown_error" }
        }
    }

    /**
     * Publishes a complete generated CBZ atomically into Mihon's download directory and updates the download cache.
     *
     * @param archive Completed provisional CBZ.
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     */
    private suspend fun publishLocalDownload(
        archive: File,
        manga: Manga,
        chapter: Chapter,
        source: Source,
    ) {
        val mangaDir = downloadProvider.getMangaDir(manga.title, source).getOrThrow()
        val chapterName = downloadProvider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)
        val existing = mangaDir.findFile(chapterName) ?: mangaDir.findFile("$chapterName.cbz")
        if (existing != null) {
            downloadCache.addChapter(chapterName, mangaDir, manga)
            return
        }
        val temporaryName = "$chapterName.cbz.part"
        mangaDir.findFile(temporaryName)?.delete()
        val temporary = mangaDir.createFile(temporaryName)
            ?: throw IOException("Unable to create temporary local CBZ")
        try {
            archive.inputStream().use { input -> temporary.openOutputStream().use(input::copyTo) }
            if (temporary.length() <= 0L || !temporary.renameTo("$chapterName.cbz")) {
                throw IOException("Unable to publish local CBZ")
            }
            downloadCache.addChapter(chapterName, mangaDir, manga)
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    /** Creates collections one level at a time for servers that cannot create multiple path levels at once. */
    private suspend fun ensureCollections(
        config: com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig,
        path: List<String>,
    ) {
        path.indices.forEach { index -> webDavClient.makeCollection(config, path.take(index + 1)) }
    }

    /** Reuses local downloads or a complete reader cache before fetching the full chapter from the plugin. */
    private suspend fun buildArchive(
        manga: Manga,
        chapter: Chapter,
        source: Source,
        onProgress: (ThirdPartyTransferProgress) -> Unit,
    ): File? {
        val local = downloadProvider.findChapterDir(
            chapter.name,
            chapter.scanlator,
            chapter.url,
            manga.title,
            source,
        )
        val output = File.createTempFile("xyoye-sync-", ".cbz", context.cacheDir)
        if (local != null) {
            if (local.isFile) {
                local.openInputStream().use { input -> output.outputStream().use(input::copyTo) }
            } else {
                zipLocalDirectory(local, output)
            }
            return output
        }
        val cachedManifest = chapterCache.getCompleteManifest(manga.title, chapter)
        if (cachedManifest != null) {
            try {
                zipCachedChapter(cachedManifest, output, onProgress)
                return output
            } catch (error: CancellationException) {
                output.delete()
                throw error
            } catch (_: IOException) {
                // Capacity or TTL cleanup may race completeness checks; recreate the output and fall back to the plugin.
                output.delete()
            }
        }
        val httpSource = source as? HttpSource ?: return output.also(File::delete).let { null }
        val pluginOutput = if (output.exists()) {
            output
        } else {
            File.createTempFile("xyoye-sync-", ".cbz", context.cacheDir)
        }
        return runCatching {
            zipPluginChapter(httpSource, chapter, pluginOutput, onProgress)
            pluginOutput
        }.getOrElse {
            pluginOutput.delete()
            null
        }
    }

    /** Converts a local image directory to CBZ. */
    private fun zipLocalDirectory(directory: UniFile, output: File) {
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            directory.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.forEach { file ->
                zip.putNextEntry(ZipEntry(file.name ?: return@forEach))
                file.openInputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * Generates a CBZ in unified cache-manifest page order.
     *
     * @param manifest Cache manifest whose page bodies were confirmed complete.
     * @param output Temporary CBZ output file.
     * @param onProgress Page packaging progress callback.
     * @throws IOException When a page is removed or becomes unreadable during packaging.
     */
    private fun zipCachedChapter(
        manifest: ReaderChapterManifest,
        output: File,
        onProgress: (ThirdPartyTransferProgress) -> Unit,
    ) {
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            manifest.pages.forEachIndexed { index, page ->
                val input = chapterCache.openCachedPage(page)
                    ?: throw IOException("Cached page was removed")
                input.use {
                    val extension = page.imageUrl.orEmpty()
                        .ifBlank { page.url }
                        .substringAfterLast('.', "jpg")
                        .substringBefore('?')
                        .ifBlank { "jpg" }
                    zip.putNextEntry(ZipEntry("%03d.%s".format(Locale.ENGLISH, index + 1, extension)))
                    input.copyTo(zip)
                    zip.closeEntry()
                }
                onProgress(
                    ThirdPartyTransferProgress(
                        state = ThirdPartyTransferState.PREPARING,
                        current = (index + 1).toLong(),
                        total = manifest.pages.size.toLong(),
                        unit = ThirdPartyTransferProgressUnit.PAGES,
                    ),
                )
            }
        }
    }

    /** Fetches the complete plugin chapter and builds a CBZ without exposing partial output. */
    private suspend fun zipPluginChapter(
        source: HttpSource,
        chapter: Chapter,
        output: File,
        onProgress: (ThirdPartyTransferProgress) -> Unit,
    ) {
        val pages = source.getPageList(chapter.toSChapter())
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            pages.forEachIndexed { index, page ->
                if (page.imageUrl.isNullOrBlank()) page.imageUrl = source.getImageUrl(page)
                val imageUrl = requireNotNull(page.imageUrl)
                val extension = imageUrl.substringAfterLast('.', "jpg").substringBefore('?').ifBlank { "jpg" }
                val fileName = "%03d.%s".format(Locale.ENGLISH, index + 1, extension)
                zip.putNextEntry(ZipEntry(fileName))
                val cachedInput = chapterCache.openImage(source.id, imageUrl)
                if (cachedInput == null) {
                    // On a cache miss, request the plugin so synchronization never depends on reading history.
                    source.getImage(page).use { response -> response.body.byteStream().use { it.copyTo(zip) } }
                } else {
                    cachedInput.use { it.copyTo(zip) }
                }
                zip.closeEntry()
                onProgress(
                    ThirdPartyTransferProgress(
                        state = ThirdPartyTransferState.PREPARING,
                        current = (index + 1).toLong(),
                        total = pages.size.toLong(),
                        unit = ThirdPartyTransferProgressUnit.PAGES,
                    ),
                )
            }
        }
    }

    /** Wraps a temporary file in a streaming request body so large chapters are not loaded into memory. */
    private fun File.asRequestBody(onProgress: (ThirdPartyTransferProgress) -> Unit): RequestBody {
        val file = this
        return object : RequestBody() {
            override fun contentType() = "application/vnd.comicbook+zip".toMediaType()
            override fun contentLength() = file.length()
            override fun writeTo(sink: BufferedSink) {
                file.source().use { source ->
                    var written = 0L
                    while (true) {
                        val count = source.read(sink.buffer, UPLOAD_BUFFER_SIZE)
                        if (count == -1L) break
                        written += count
                        sink.emitCompleteSegments()
                        onProgress(
                            ThirdPartyTransferProgress(
                                state = ThirdPartyTransferState.TRANSFERRING,
                                current = written,
                                total = file.length(),
                                unit = ThirdPartyTransferProgressUnit.BYTES,
                            ),
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val UPLOAD_BUFFER_SIZE = 64L * 1024L
        private val MOVE_CONFLICT_STATUS_CODES = setOf(409, 412)
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Stable chapter synchronization results used by the UI to distinguish success, skip, and failure.
 */
sealed interface ChapterSyncResult {
    data object Success : ChapterSyncResult
    data object Skipped : ChapterSyncResult
    data class Failed(val reason: String) : ChapterSyncResult
}
