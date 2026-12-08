package com.xyoye.mihon.thirdparty.content

import android.content.Context
import com.hippo.unifile.UniFile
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
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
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
    private val chapterCache: ChapterCache,
    private val webDavClient: WebDavClient,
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
        val destination = listOf(sourceDir, mangaDir, fileName)

        // Recheck the target before publication so concurrent writes between diagnosis and synchronization cannot be overwritten.
        val exists = try {
            webDavClient.propFind(config, destination, depth = 0).isNotEmpty()
        } catch (_: WebDavException.NotFound) {
            false
        }
        if (exists && !overwriteExisting) {
            val remote = webDavClient.propFind(config, destination, depth = 0).firstOrNull()
            if ((remote?.contentLength ?: 0L) <= 0L) {
                return ChapterSyncResult.Failed("invalid_existing_content")
            }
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

        onProgress(ThirdPartyTransferProgress(ThirdPartyTransferState.PREPARING))
        val archive = withContext(Dispatchers.IO) { buildArchive(manga, chapter, source, onProgress) }
            ?: return ChapterSyncResult.Failed("content_unavailable")
        val staging = listOf(".mihon", "staging", "${UUID.randomUUID()}.part")
        return try {
            ensureCollections(config, listOf(sourceDir, mangaDir))
            ensureCollections(config, listOf(".mihon", "staging"))
            webDavClient.put(config, staging, archive.asRequestBody(onProgress), overwrite = false)
            onProgress(ThirdPartyTransferProgress(ThirdPartyTransferState.VERIFYING))
            webDavClient.move(config, staging, destination, overwrite = overwriteExisting)
            if (migrateToLocalAfterSuccess) {
                publishLocalDownload(archive, manga, chapter, source)
            }
            ChapterSyncResult.Success
        } catch (error: WebDavException.Protocol) {
            runCatching { webDavClient.delete(config, staging) }
            // Treat a concurrent same-name MOVE conflict as skipped in default mode; expose protocol failures to the user in overwrite mode.
            if (overwriteExisting) {
                ChapterSyncResult.Failed(error.javaClass.simpleName)
            } else {
                ChapterSyncResult.Skipped
            }
        } catch (error: Exception) {
            runCatching { webDavClient.delete(config, staging) }
            ChapterSyncResult.Failed(error.javaClass.simpleName)
        } finally {
            archive.delete()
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
        val httpSource = source as? HttpSource ?: return output.also(File::delete).let { null }
        return runCatching {
            zipPluginChapter(httpSource, chapter, output, onProgress)
            output
        }.getOrElse {
            output.delete()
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
                val cachedFile = chapterCache.getImageFile(imageUrl).takeIf {
                    chapterCache.isImageInCache(imageUrl) && it.length() > 0L
                }
                val extension = imageUrl.substringAfterLast('.', "jpg").substringBefore('?').ifBlank { "jpg" }
                val fileName = "%03d.%s".format(Locale.ENGLISH, index + 1, extension)
                zip.putNextEntry(ZipEntry(fileName))
                if (cachedFile != null) {
                    cachedFile.inputStream().use { it.copyTo(zip) }
                } else {
                    source.getImage(page).use { response -> response.body.byteStream().use { it.copyTo(zip) } }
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
