package com.xyoye.mihon.thirdparty.content

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import com.xyoye.mihon.thirdparty.model.ThirdPartyContentFormat
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.runBlocking
import mihon.core.archive.ArchiveReader
import tachiyomi.core.common.util.system.ImageUtil
import java.io.ByteArrayInputStream
import java.io.IOException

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
interface ThirdPartyPageLoader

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
    override var isLocal = false

    // Proxy callbacks must run on a dedicated thread so archive reads cannot block the main thread.
    private val callbackThread = HandlerThread("xyoye-webdav-range").apply { start() }
    private val descriptor: ParcelFileDescriptor
    private val reader: ArchiveReader

    init {
        val size = chapter.resource.contentLength ?: throw IOException("Missing WebDAV content length")
        val storageManager = context.getSystemService(StorageManager::class.java)
        descriptor = storageManager.openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            object : ProxyFileDescriptorCallback() {
                override fun onGetSize() = size

                override fun onRead(offset: Long, requestedSize: Int, data: ByteArray): Int {
                    if (offset >= size) return 0
                    val end = (offset + requestedSize - 1).coerceAtMost(size - 1)
                    val bytes = runBlocking { client.readRange(chapter.source, chapter.pathSegments, offset, end) }
                    bytes.copyInto(data)
                    return bytes.size
                }

                override fun onRelease() = Unit
            },
            Handler(callbackThread.looper),
        )
        reader = ArchiveReader(descriptor)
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
        descriptor.close()
        callbackThread.quitSafely()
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
