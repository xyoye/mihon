package com.xyoye.mihon.thirdparty.transfer

import com.hippo.unifile.UniFile
import com.xyoye.mihon.thirdparty.content.RemoteChapter
import com.xyoye.mihon.thirdparty.content.ThirdPartyContentResolver
import com.xyoye.mihon.thirdparty.model.ThirdPartyContentFormat
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Safely writes a WebDAV chapter into Mihon's local download directory, trying instances in order.
 */
@Inject
@SingleIn(AppScope::class)
class WebDavChapterDownloader(
    private val resolver: ThirdPartyContentResolver,
    private val downloadProvider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val webDavClient: WebDavClient,
) {
    /**
     * Tries all available remote candidates in order and refreshes the upstream download cache after success.
     *
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin Source.
     * @param onSourceChanged Reports the instance currently being attempted.
     * @param onProgress Transfer progress callback.
     * @return Remote download results.
     */
    suspend fun download(
        manga: Manga,
        chapter: Chapter,
        source: Source,
        onSourceChanged: (RemoteChapter) -> Unit,
        onProgress: (ThirdPartyTransferProgress) -> Unit,
    ): ThirdPartyDownloadResult {
        val candidates = resolver.findDownloadCandidates(manga, chapter, source)
        if (candidates.isEmpty()) return ThirdPartyDownloadResult.Unavailable
        var lastFailure: Throwable? = null
        candidates.forEach { remote ->
            onSourceChanged(remote)
            try {
                downloadCandidate(remote, manga, chapter, source, onProgress)
                return ThirdPartyDownloadResult.Success
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Remove only this attempt's temporary output before trying the next instance.
                lastFailure = error
            }
        }
        return ThirdPartyDownloadResult.Failed(lastFailure?.javaClass?.simpleName ?: "remote_unavailable")
    }

    /** Downloads a single remote chapter that has been located. */
    private suspend fun downloadCandidate(
        remote: RemoteChapter,
        manga: Manga,
        chapter: Chapter,
        source: Source,
        onProgress: (ThirdPartyTransferProgress) -> Unit,
    ) {
        val mangaDir = downloadProvider.getMangaDir(manga.title, source).getOrThrow()
        val chapterName = downloadProvider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)
        val existing = mangaDir.findFile(chapterName) ?: mangaDir.findFile("$chapterName.cbz")
        if (existing != null) {
            downloadCache.addChapter(chapterName, mangaDir, manga)
            return
        }
        onProgress(ThirdPartyTransferProgress(ThirdPartyTransferState.PREPARING))
        when (remote.format) {
            ThirdPartyContentFormat.CBZ -> downloadArchive(remote, mangaDir, chapterName, onProgress)
            ThirdPartyContentFormat.IMAGE_DIRECTORY -> downloadDirectory(remote, mangaDir, chapterName, onProgress)
        }
        onProgress(ThirdPartyTransferProgress(ThirdPartyTransferState.VERIFYING))
        val downloaded = mangaDir.findFile(chapterName) ?: mangaDir.findFile("$chapterName.cbz")
        if (downloaded == null || (!downloaded.isDirectory && downloaded.length() <= 0L)) {
            throw IOException("Downloaded chapter is empty")
        }
        downloadCache.addChapter(chapterName, mangaDir, manga)
    }

    /** Downloads a remote CBZ and atomically renames it after the complete write. */
    private suspend fun downloadArchive(
        remote: RemoteChapter,
        mangaDir: UniFile,
        chapterName: String,
        onProgress: (ThirdPartyTransferProgress) -> Unit,
    ) {
        val temporaryName = "$chapterName.cbz.part"
        mangaDir.findFile(temporaryName)?.delete()
        val temporary = mangaDir.createFile(temporaryName) ?: throw IOException("Unable to create temporary CBZ")
        try {
            temporary.openOutputStream().use { output ->
                webDavClient.download(remote.source, remote.pathSegments, output) { current, total ->
                    onProgress(
                        ThirdPartyTransferProgress(
                            state = ThirdPartyTransferState.TRANSFERRING,
                            current = current,
                            total = total,
                            unit = ThirdPartyTransferProgressUnit.BYTES,
                        ),
                    )
                }
            }
            if (temporary.length() <= 0L || !hasReadableArchiveEntry(temporary)) {
                throw IOException("Downloaded CBZ is invalid")
            }
            if (!temporary.renameTo("$chapterName.cbz")) {
                throw IOException("Unable to publish downloaded CBZ")
            }
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    /** Downloads a remote image folder and atomically renames it after all pages complete. */
    private suspend fun downloadDirectory(
        remote: RemoteChapter,
        mangaDir: UniFile,
        chapterName: String,
        onProgress: (ThirdPartyTransferProgress) -> Unit,
    ) {
        val temporaryName = "${chapterName}_tmp"
        mangaDir.findFile(temporaryName)?.delete()
        val temporary =
            mangaDir.createDirectory(temporaryName) ?: throw IOException("Unable to create temporary folder")
        try {
            val pages = webDavClient.propFind(remote.source, remote.pathSegments, depth = 1)
                .filterNot { it.isDirectory }
                .sortedBy { it.displayName.lowercase() }
            if (pages.isEmpty()) throw IOException("Remote chapter has no pages")
            pages.forEachIndexed { index, page ->
                val fileName = page.displayName.substringAfterLast('/').substringAfterLast('\\')
                if (fileName.isBlank() || fileName == "." || fileName == "..") {
                    throw IOException("Remote page name is invalid")
                }
                val file = temporary.createFile(fileName)
                    ?: throw IOException("Unable to create chapter page")
                file.openOutputStream().use { output ->
                    webDavClient.download(remote.source, remote.pathSegments + page.displayName, output)
                }
                if (file.length() <= 0L) throw IOException("Downloaded page is empty")
                onProgress(
                    ThirdPartyTransferProgress(
                        state = ThirdPartyTransferState.TRANSFERRING,
                        current = (index + 1).toLong(),
                        total = pages.size.toLong(),
                        unit = ThirdPartyTransferProgressUnit.PAGES,
                    ),
                )
            }
            if (!temporary.renameTo(chapterName)) throw IOException("Unable to publish downloaded folder")
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    /** Checks that CBZ contains at least one readable non-dir entry. */
    private fun hasReadableArchiveEntry(file: UniFile): Boolean {
        return runCatching {
            ZipInputStream(file.openInputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) return@use true
                    entry = zip.nextEntry
                }
                false
            }
        }.getOrDefault(false)
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Third-party download result used by routing logic to decide whether to fall back to the plugin source.
 */
sealed interface ThirdPartyDownloadResult {
    data object Success : ThirdPartyDownloadResult
    data object Unavailable : ThirdPartyDownloadResult
    data class Failed(val reason: String) : ThirdPartyDownloadResult
}
