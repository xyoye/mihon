package com.xyoye.mihon.thirdparty.content

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.cache.ReaderCachedPage
import com.xyoye.mihon.thirdparty.archive.ProxyFileDescriptorArchiveReader
import com.xyoye.mihon.thirdparty.archive.RemoteZipArchiveReader
import com.xyoye.mihon.thirdparty.archive.RemoteZipEntry
import com.xyoye.mihon.thirdparty.archive.UnsupportedZipCompressionException
import com.xyoye.mihon.thirdparty.model.ThirdPartyContentFormat
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavRangeStreamOutcome
import com.xyoye.mihon.thirdparty.webdav.WebDavRangeStreamResult
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okio.Buffer
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile
import kotlin.math.ceil

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Creates reader page loaders for WebDAV chapters.
 */
object RemotePageLoaderFactory {
    /**
     * Creates a loader for a remote chapter.
     *
     * @param context Android context.
     * @param chapter Resolved remote chapter.
     * @param client WebDAV client.
     * @param mangaTitle Manga title.
     * @param dbChapter Current database chapter.
     * @param readerCache Unified reader cache.
     * @param preferReaderCache Whether to read cache before fetching remote page bodies.
     * @return Reader page loader.
     */
    fun create(
        context: Context,
        chapter: RemoteChapter,
        client: WebDavClient,
        mangaTitle: String,
        dbChapter: Chapter,
        readerCache: ReaderCacheRepository,
        preferReaderCache: Boolean,
    ): PageLoader {
        return when (chapter.format) {
            ThirdPartyContentFormat.CBZ ->
                RemoteArchivePageLoader(
                    context,
                    chapter,
                    client,
                    mangaTitle,
                    dbChapter,
                    readerCache,
                    preferReaderCache,
                )
            ThirdPartyContentFormat.IMAGE_DIRECTORY ->
                RemoteDirectoryPageLoader(
                    chapter,
                    client,
                    mangaTitle,
                    dbChapter,
                    readerCache,
                    preferReaderCache,
                )
        }
    }
}

/** Page-loader protocol for source fallback, foreground reads, and chapter-level preloading. */
interface ThirdPartyPageLoader {
    val thirdPartySourceId: String
}

/**
 * Reads a remote page completely and closes its network stream promptly on caller cancellation.
 *
 * Interrupting a blocking read alone does not reliably terminate OkHttp; the cancellation handler closes the stream so reader exit and page skips release connections promptly.
 *
 * @param streamFn Creates the remote page input stream.
 * @return Complete page data.
 */
internal suspend fun readThirdPartyPageStream(streamFn: () -> InputStream): Buffer {
    return withContext(Dispatchers.IO) {
        coroutineScope {
            val stream = streamFn()
            val closeOnCancellation = launch {
                try {
                    awaitCancellation()
                } finally {
                    runCatching(stream::close)
                }
            }
            try {
                stream.use { Buffer().readFrom(it) }
            } finally {
                closeOnCancellation.cancelAndJoin()
            }
        }
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Converts remote CBZ entries directly to HTTP Range requests via the ZIP Central Directory.
 */
private class RemoteArchivePageLoader(
    context: Context,
    private val chapter: RemoteChapter,
    private val client: WebDavClient,
    private val mangaTitle: String,
    private val dbChapter: Chapter,
    private val readerCache: ReaderCacheRepository,
    private val preferReaderCache: Boolean,
) : PageLoader(), ThirdPartyPageLoader {
    override val thirdPartySourceId = chapter.source.id
    override var isLocal = false

    private val context = context.applicationContext
    private val rangeCache: RemoteRangeBlockCache
    private val rangeReadLock = Any()
    private val zipReader: RemoteZipArchiveReader
    private val streamOpenCount = AtomicInteger()
    private val entryStreamCompletedCount = AtomicInteger()
    private val entryStreamCancelledCount = AtomicInteger()
    private val entryStreamFailedCount = AtomicInteger()
    private val entryStreamTransferredBytes = AtomicLong()

    // Non-standard compression and unusual archives continue through the libarchive-compatible path.
    private var fallbackCallbackThread: HandlerThread? = null
    private var fallbackReader: ProxyFileDescriptorArchiveReader? = null

    // Use one total budget until initial open succeeds, then restore per-request instance timeouts for normal reading.
    private val timeoutPolicy = RemoteReadTimeoutPolicy(chapter.source.timeoutSeconds)

    init {
        val size = chapter.resource.contentLength ?: throw IOException("Missing WebDAV content length")
        rangeCache = RemoteRangeBlockCache(size) { start, end ->
            val requestConfig = chapter.source.copy(
                timeoutSeconds = timeoutPolicy.requestTimeoutSeconds(),
            )
            client.readRange(requestConfig, chapter.pathSegments, start, end)
        }
        zipReader = RemoteZipArchiveReader(size) { offset, requestedSize ->
            readRangeBlocking(offset, requestedSize)
        }
    }

    override suspend fun getPages(): List<ReaderPage> {
        val pages = try {
            val entries = zipReader.readEntries()
                .asSequence()
                .filter { it.isFile && ImageUtil.isImage(it.name) { openZipEntry(it) } }
                .sortedWith { first, second -> first.name.compareToCaseInsensitiveNaturalOrder(second.name) }
                .toList()
            saveManifest(entries.mapIndexed(::cachedPage))
            entries.mapIndexed { index, entry ->
                ReaderPage(index).apply {
                    stream = { openZipEntry(entry) }
                    status = Page.State.Ready
                }
            }
        } catch (error: IOException) {
            // Preserve libarchive fallback for malformed central directories so existing CBZ compatibility is not narrowed.
            getFallbackPages()
        }
        timeoutPolicy.completeOpening()
        return pages
    }

    /** Archives that cannot use the direct central-directory reader. */
    private fun getFallbackPages(): List<ReaderPage> {
        return getFallbackReader().useEntries { entries ->
            val imageEntries = entries
                .filter { it.isFile && ImageUtil.isImage(it.name) { openTrackedFallbackEntry(it.name) } }
                .sortedWith { first, second -> first.name.compareToCaseInsensitiveNaturalOrder(second.name) }
                .toList()
            saveManifest(imageEntries.mapIndexed { index, entry -> cachedPage(index, entry.name) })
            imageEntries.mapIndexed { index, entry ->
                ReaderPage(index).apply {
                    stream = { openTrackedFallbackEntry(entry.name) }
                    status = Page.State.Ready
                }
            }
        }
    }

    override fun recycle() {
        super.recycle()
        fallbackReader?.close()
        fallbackCallbackThread?.quitSafely()
        logcat {
            "Third-party remote CBZ session: page streams opened=${streamOpenCount.get()}, " +
                "entry streams=completed ${entryStreamCompletedCount.get()}/" +
                "cancelled ${entryStreamCancelledCount.get()}/" +
                "failed ${entryStreamFailedCount.get()}/" +
                "fetched ${entryStreamTransferredBytes.get()} B, ${rangeCache.diagnostics()}"
        }
    }

    /** Opens a ZIP entry by central-directory offset and falls back to libarchive for unsupported compression. */
    private fun openZipEntry(entry: RemoteZipEntry): InputStream {
        val stream = readerCache.openOrCacheThirdPartyPage(
            cacheKey = pageCacheKey(entry.name),
            expectedLength = entry.uncompressedSize,
            readCacheFirst = preferReaderCache,
        ) {
            try {
                zipReader.openInputStream(entry) { offset, length ->
                    require(length > 0L) { "ZIP entry compressed data must not be empty" }
                    val requestConfig = chapter.source.copy(
                        timeoutSeconds = timeoutPolicy.requestTimeoutSeconds(),
                    )
                    client.openRangeStream(
                        config = requestConfig,
                        pathSegments = chapter.pathSegments,
                        startInclusive = offset,
                        endInclusive = Math.addExact(offset, length - 1L),
                        onResult = ::recordEntryStreamResult,
                    )
                }
            } catch (error: UnsupportedZipCompressionException) {
            // Unsupported algorithms still use libarchive while the outer coordinator retains caching and deduplication.
                openFallbackEntry(entry.name)
            }
        }
        streamOpenCount.incrementAndGet()
        return stream
    }

    /**
     * Aggregates terminal state and actual network traffic for session diagnostics.
     *
     * @param result Final result for one entry stream.
     */
    private fun recordEntryStreamResult(result: WebDavRangeStreamResult) {
        entryStreamTransferredBytes.addAndGet(result.transferredBytes)
        when (result.outcome) {
            // Page stream completed in full.
            WebDavRangeStreamOutcome.COMPLETED -> entryStreamCompletedCount.incrementAndGet()

            // Page stream closed early by a page jump or reader exit.
            WebDavRangeStreamOutcome.CANCELLED -> entryStreamCancelledCount.incrementAndGet()

            // Network, protocol, or response-length failure.
            WebDavRangeStreamOutcome.FAILED -> entryStreamFailedCount.incrementAndGet()
        }
    }

    /** Opens the named archive entry through libarchive. */
    private fun openFallbackEntry(name: String): InputStream {
        return getFallbackReader().getInputStream(name) ?: throw IOException("Missing ZIP entry $name")
    }

    /** Opens an archive entry and counts libarchive page streams. */
    private fun openTrackedFallbackEntry(name: String): InputStream {
        return readerCache.openOrCacheThirdPartyPage(
            cacheKey = pageCacheKey(name),
            expectedLength = null,
            readCacheFirst = preferReaderCache,
            source = { openFallbackEntry(name) },
        ).also { streamOpenCount.incrementAndGet() }
    }

    /** Saves remote archive page order so a complete cached source can open offline. */
    private fun saveManifest(pages: List<ReaderCachedPage>) {
        readerCache.saveThirdPartyManifest(
            mangaTitle,
            dbChapter,
            chapter.source.id,
            pages,
            chapter.source.name,
        )
    }

    /** Converts direct entries into chapter-manifest pages. */
    private fun cachedPage(index: Int, entry: RemoteZipEntry): ReaderCachedPage {
        return cachedPage(index, entry.name)
    }

    /** Converts an archive entry name into a chapter-manifest page. */
    private fun cachedPage(index: Int, name: String): ReaderCachedPage {
        return ReaderCachedPage(
            index = index,
            url = name,
            cacheKey = pageCacheKey(name),
        )
    }

    /** Creates a page cache key from remote archive version and entry name. */
    private fun pageCacheKey(name: String): String {
        return readerCache.thirdPartyPageKey(
            sourceId = chapter.source.id,
            pathSegments = chapter.pathSegments,
            version = chapter.resource.etag ?: "length:${chapter.resource.contentLength}",
            pageName = name,
        )
    }

    /** Gets the lazily created libarchive reader. */
    private fun getFallbackReader(): ProxyFileDescriptorArchiveReader {
        fallbackReader?.let { return it }
        return synchronized(this) {
            fallbackReader ?: createFallbackReader().also { fallbackReader = it }
        }
    }

    /** Creates a libarchive-compatible reader backed by a proxy file descriptor. */
    private fun createFallbackReader(): ProxyFileDescriptorArchiveReader {
        val size = chapter.resource.contentLength ?: throw IOException("Missing WebDAV content length")
        val thread = HandlerThread("xyoye-webdav-range-fallback").apply { start() }
        fallbackCallbackThread = thread
        val storageManager = context.getSystemService(StorageManager::class.java)
        return ProxyFileDescriptorArchiveReader {
            storageManager.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                object : ProxyFileDescriptorCallback() {
                    override fun onGetSize() = size

                    override fun onRead(offset: Long, requestedSize: Int, data: ByteArray): Int {
                        if (offset >= size) return 0
                        val bytes = readRangeBlocking(offset, requestedSize)
                        bytes.copyInto(data)
                        return bytes.size
                    }

                    override fun onRelease() = Unit
                },
                Handler(thread.looper),
            )
        }
    }

    /** Serializes session-cache access so concurrent page reads cannot corrupt LRU state. */
    private fun readRangeBlocking(offset: Long, requestedSize: Int): ByteArray {
        return synchronized(rangeReadLock) {
            runBlocking { rangeCache.read(offset, requestedSize) }
        }
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/09
 * @desc Separates the remote chapter's initial-open budget from normal per-request read timeouts.
 */
internal class RemoteReadTimeoutPolicy(
    private val configuredTimeoutSeconds: Int,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    // The initial deadline applies only while creating the page list, never to later reading.
    private val openingDeadlineNanos = nanoTime() + configuredTimeoutSeconds * NANOS_PER_SECOND

    // Reads may cross IO threads, so completion of initial open must be immediately visible.
    @Volatile
    private var openingComplete = false

    /**
     * Gets the timeout allowed for the current Range request.
     *
     * @return Remaining initial budget before open completes, otherwise the instance timeout.
     * @throws IOException When the total initial-open budget is exhausted.
     */
    fun requestTimeoutSeconds(): Int {
        if (openingComplete) return configuredTimeoutSeconds

        val remainingNanos = openingDeadlineNanos - nanoTime()
        if (remainingNanos <= 0L) throw IOException("WebDAV chapter opening budget exceeded")
        return ceil(remainingNanos / NANOS_PER_SECOND.toDouble()).toInt().coerceAtLeast(1)
    }

    /** Marks page-list creation complete so later requests no longer use the fixed initial deadline. */
    fun completeOpening() {
        openingComplete = true
    }

    companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000L
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Coalesces random reads into fixed blocks to reduce small WebDAV Range requests.
 */
internal class RemoteRangeBlockCache(
    private val fileSize: Long,
    private val fetch: suspend (start: Long, endInclusive: Long) -> ByteArray,
) {
    private var readCount = 0L
    private var requestedBytes = 0L
    private var blockHitCount = 0L
    private var blockMissCount = 0L
    private var fetchedBytes = 0L
    private var evictionCount = 0L
    private var rangeFailureCount = 0L
    private var rangeCancellationCount = 0L
    private var rangeElapsedNanos = 0L
    private var maxRangeElapsedNanos = 0L

    // Metadata uses smaller blocks to reduce overfetch for ZIP headers and central-directory reads.
    private val blocks = object : LinkedHashMap<Long, ByteArray>(MAX_BLOCKS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean {
            return (size > MAX_BLOCKS).also { removed ->
                if (removed) evictionCount++
            }
        }
    }

    /**
     * Reads a range, reusing or combining cached blocks as needed.
     *
     * @param offset Start offset.
     * @param requestedSize Requested length.
     * @return The bytes actually read.
     */
    suspend fun read(offset: Long, requestedSize: Int): ByteArray {
        if (offset >= fileSize || requestedSize <= 0) return ByteArray(0)
        val outputSize = requestedSize.toLong().coerceAtMost(fileSize - offset).toInt()
        readCount++
        requestedBytes += outputSize
        val output = ByteArray(outputSize)
        var copied = 0
        while (copied < outputSize) {
            val position = offset + copied
            val blockIndex = position / BLOCK_SIZE
            val blockOffset = (position % BLOCK_SIZE).toInt()
            val block = blocks[blockIndex]?.also {
                blockHitCount++
            } ?: run {
                blockMissCount++
                loadBlock(blockIndex).also { blocks[blockIndex] = it }
            }
            val count = (outputSize - copied).coerceAtMost(block.size - blockOffset)
            block.copyInto(output, copied, blockOffset, blockOffset + count)
            copied += count
        }
        return output
    }

    /** Loads one cache block. */
    private suspend fun loadBlock(blockIndex: Long): ByteArray {
        val start = blockIndex * BLOCK_SIZE
        val end = (start + BLOCK_SIZE - 1).coerceAtMost(fileSize - 1)
        val startedAt = System.nanoTime()
        return try {
            fetch(start, end).also { fetchedBytes += it.size }
        } catch (error: CancellationException) {
            rangeCancellationCount++
            throw error
        } catch (error: Throwable) {
            rangeFailureCount++
            throw error
        } finally {
            val elapsed = System.nanoTime() - startedAt
            rangeElapsedNanos += elapsed
            maxRangeElapsedNanos = maxOf(maxRangeElapsedNanos, elapsed)
        }
    }

    /** Returns Range-request and cache-hit diagnostics for the current reading session. */
    fun diagnostics(): String {
        val rangeCount = blockMissCount
        val averageRangeMillis = if (rangeCount == 0L) 0L else rangeElapsedNanos / rangeCount / NANOS_PER_MILLISECOND
        return "reads=$readCount/$requestedBytes B, " +
            "cache hits=$blockHitCount, cache misses=$blockMissCount, evictions=$evictionCount, " +
            "ranges=$rangeCount/cancelled=$rangeCancellationCount/failed=$rangeFailureCount/fetched=$fetchedBytes B/" +
            "average=$averageRangeMillis ms/max=${maxRangeElapsedNanos / NANOS_PER_MILLISECOND} ms"
    }

    companion object {
        private const val BLOCK_SIZE = 256 * 1024L
        private const val MAX_BLOCKS = 16
        private const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Reads a WebDAV image folder in natural order.
 */
private class RemoteDirectoryPageLoader(
    private val chapter: RemoteChapter,
    private val client: WebDavClient,
    private val mangaTitle: String,
    private val dbChapter: Chapter,
    private val readerCache: ReaderCacheRepository,
    private val preferReaderCache: Boolean,
) : PageLoader(), ThirdPartyPageLoader {
    override val thirdPartySourceId = chapter.source.id
    override var isLocal = false

    override suspend fun getPages(): List<ReaderPage> {
        val remoteChapter = chapter
        val resources = client.propFind(chapter.source, chapter.pathSegments, depth = 1)
            .filterNot { it.isDirectory }
            .sortedWith { first, second -> first.displayName.compareToCaseInsensitiveNaturalOrder(second.displayName) }
        val cachedPages = resources.mapIndexed { index, resource ->
            ReaderCachedPage(
                index = index,
                url = resource.displayName,
                cacheKey = pageCacheKey(resource),
            )
        }
        readerCache.saveThirdPartyManifest(
            mangaTitle,
            dbChapter,
            chapter.source.id,
            cachedPages,
            chapter.source.name,
        )
        return resources.mapIndexed { index, resource ->
            ReaderPage(index).apply {
                stream = {
                    readerCache.openOrCacheThirdPartyPage(
                        cacheKey = pageCacheKey(resource),
                        expectedLength = resource.contentLength,
                        readCacheFirst = preferReaderCache,
                    ) {
                        ByteArrayInputStream(
                            runBlocking {
                                client.readAll(
                                    remoteChapter.source,
                                    remoteChapter.pathSegments + resource.displayName,
                                )
                            },
                        )
                    }
                }
                status = Page.State.Ready
            }
        }
    }

    /** Creates a third-party page cache key based on the image file version. */
    private fun pageCacheKey(resource: com.xyoye.mihon.thirdparty.webdav.WebDavResource): String {
        return readerCache.thirdPartyPageKey(
            sourceId = chapter.source.id,
            pathSegments = chapter.pathSegments,
            version = resource.etag ?: "length:${resource.contentLength}",
            pageName = resource.displayName,
        )
    }
}
