package com.xyoye.mihon.thirdparty.content

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import com.xyoye.mihon.thirdparty.archive.ProxyFileDescriptorArchiveReader
import com.xyoye.mihon.thirdparty.model.ThirdPartyContentFormat
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.runBlocking
import tachiyomi.core.common.util.system.ImageUtil
import java.io.ByteArrayInputStream
import java.io.IOException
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
     * @return Reader page loader.
     */
    fun create(context: Context, chapter: RemoteChapter, client: WebDavClient): PageLoader {
        return when (chapter.format) {
            ThirdPartyContentFormat.CBZ -> RemoteArchivePageLoader(context, chapter, client)
            ThirdPartyContentFormat.IMAGE_DIRECTORY -> RemoteDirectoryPageLoader(chapter, client)
        }
    }
}

/** Page-loader protocol for source fallback, foreground reads, and chapter-level preloading. */
interface ThirdPartyPageLoader {
    val thirdPartySourceId: String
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
) : PageLoader(), ThirdPartyPageLoader {
    override val thirdPartySourceId = chapter.source.id
    override var isLocal = false

    // Proxy callbacks must run on a dedicated thread so archive reads cannot block the main thread.
    private val callbackThread = HandlerThread("xyoye-webdav-range").apply { start() }
    private val reader: ProxyFileDescriptorArchiveReader
    private val rangeCache: RemoteRangeBlockCache

    // Measure the chapter initial-open budget from remote loader creation; the reader handles timeout fallback to the next source.
    private val deadlineNanos = System.nanoTime() + chapter.source.timeoutSeconds * 1_000_000_000L

    init {
        val size = chapter.resource.contentLength ?: throw IOException("Missing WebDAV content length")
        rangeCache = RemoteRangeBlockCache(size) { start, end ->
            val remainingMillis = (deadlineNanos - System.nanoTime()) / 1_000_000
            if (remainingMillis <= 0) throw IOException("WebDAV chapter opening budget exceeded")
            val requestConfig = chapter.source.copy(
                timeoutSeconds = ceil(remainingMillis / 1000.0).toInt().coerceAtLeast(1),
            )
            client.readRange(requestConfig, chapter.pathSegments, start, end)
        }
        val storageManager = context.getSystemService(StorageManager::class.java)
        // On proxy-file failure, regular reads return catchable I/O errors, while mmap escalates page faults to SIGBUS.
        reader = ProxyFileDescriptorArchiveReader {
            storageManager.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                object : ProxyFileDescriptorCallback() {
                    override fun onGetSize() = size

                    override fun onRead(offset: Long, requestedSize: Int, data: ByteArray): Int {
                        if (offset >= size) return 0
                        val bytes = runBlocking { rangeCache.read(offset, requestedSize) }
                        bytes.copyInto(data)
                        return bytes.size
                    }

                    override fun onRelease() = Unit
                },
                Handler(callbackThread.looper),
            )
        }
    }

    override suspend fun getPages(): List<ReaderPage> = reader.useEntries { entries ->
        entries
            .filter { it.isFile && ImageUtil.isImage(it.name) { reader.getInputStream(it.name)!! } }
            .sortedWith { first, second -> first.name.compareToCaseInsensitiveNaturalOrder(second.name) }
            .mapIndexed { index, entry ->
                ReaderPage(index).apply {
                    stream = { reader.getInputStream(entry.name)!! }
                    status = Page.State.Ready
                }
            }
            .toList()
    }

    override fun recycle() {
        super.recycle()
        reader.close()
        callbackThread.quitSafely()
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
    // Retain at most 4 MiB per reader session so large chapter indexes cannot cause unbounded memory growth.
    private val blocks = object : LinkedHashMap<Long, ByteArray>(MAX_BLOCKS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > MAX_BLOCKS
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
        val output = ByteArray(outputSize)
        var copied = 0
        while (copied < outputSize) {
            val position = offset + copied
            val blockIndex = position / BLOCK_SIZE
            val blockOffset = (position % BLOCK_SIZE).toInt()
            val block = blocks[blockIndex] ?: loadBlock(blockIndex).also { blocks[blockIndex] = it }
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
        return fetch(start, end)
    }

    companion object {
        private const val BLOCK_SIZE = 256 * 1024L
        private const val MAX_BLOCKS = 16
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
) : PageLoader(), ThirdPartyPageLoader {
    override val thirdPartySourceId = chapter.source.id
    override var isLocal = false

    override suspend fun getPages(): List<ReaderPage> {
        val remoteChapter = chapter
        return client.propFind(chapter.source, chapter.pathSegments, depth = 1)
            .filterNot { it.isDirectory }
            .sortedWith { first, second -> first.displayName.compareToCaseInsensitiveNaturalOrder(second.displayName) }
            .mapIndexed { index, resource ->
                ReaderPage(index).apply {
                    stream = {
                        ByteArrayInputStream(
                            runBlocking {
                                client.readAll(
                                    remoteChapter.source,
                                    remoteChapter.pathSegments + resource.displayName,
                                )
                            },
                        )
                    }
                    status = Page.State.Ready
                }
            }
    }
}
