package com.xyoye.mihon.thirdparty.archive

import android.os.ParcelFileDescriptor
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.Closeable
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.concurrent.Volatile
import mihon.core.archive.ArchiveEntry as MihonArchiveEntry

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/07
 * desc  : Uses independent file descriptors instead of mmap so read failures cannot trigger SIGBUS during page access.
 */
class ProxyFileDescriptorArchiveReader(
    private val openDescriptor: () -> ParcelFileDescriptor,
) : Closeable {
    // Prevents new streams after reader recycling.
    private var isClosed = false

    /**
     * Iterates archive entries through an independent file descriptor.
     *
     * @param block Entry-processing callback.
     * @return Callback result.
     */
    fun <T> useEntries(block: (Sequence<MihonArchiveEntry>) -> T): T {
        return openStream().use { stream ->
            block(generateSequence { stream.getNextEntry() })
        }
    }

    /**
     * Reopens the archive and returns the content stream for a named entry.
     *
     * @param entryName Archive entry name.
     * @return Entry content stream, or null when absent.
     */
    fun getInputStream(entryName: String): InputStream? {
        val stream = openStream()
        try {
            while (true) {
                val entry = stream.getNextEntry() ?: break
                if (entry.name == entryName) return stream
            }
        } catch (error: ArchiveException) {
            stream.close()
            throw error
        }
        stream.close()
        return null
    }

    /**
     * Opens an independent descriptor so concurrent page streams never share file position.
     *
     * @return Independent archive input stream.
     */
    private fun openStream(): FileDescriptorArchiveInputStream {
        check(!isClosed) { "Archive reader is closed" }
        return FileDescriptorArchiveInputStream(openDescriptor())
    }

    /** Prevents new streams while existing page streams continue on their own descriptors. */
    override fun close() {
        if (isClosed) return
        isClosed = true
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/07
 * desc  : Reads one archive through libarchive's file-descriptor API and owns its native resources.
 */
private class FileDescriptorArchiveInputStream(
    private val descriptor: ParcelFileDescriptor,
) : InputStream() {
    private val lock = Any()

    @Volatile
    private var isClosed = false

    private val archive = Archive.readNew()

    init {
        try {
            Archive.setCharset(archive, Charsets.UTF_8.name().toByteArray())
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatAll(archive)
            Archive.readOpenFd(archive, descriptor.fd, READ_BLOCK_SIZE)
        } catch (error: ArchiveException) {
            close()
            throw error
        }
    }

    // Reuse a direct one-byte buffer to satisfy libarchive JNI requirements.
    private val oneByteBuffer = ByteBuffer.allocateDirect(1)

    /** Reads a single byte. */
    override fun read(): Int {
        read(oneByteBuffer)
        return if (oneByteBuffer.hasRemaining()) oneByteBuffer.get().toUByte().toInt() else -1
    }

    /** Reads the contents of the archive entry. */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val byteBuffer = ByteBuffer.wrap(buffer, offset, length)
        read(byteBuffer)
        return if (byteBuffer.hasRemaining()) byteBuffer.remaining() else -1
    }

    /** Reads the archive contents to the target buffer. */
    private fun read(buffer: ByteBuffer) {
        buffer.clear()
        Archive.readData(archive, buffer)
        buffer.flip()
    }

    /**
     * Reads the next archive entry.
     *
     * @return Next archive entry, or null at end of archive.
     */
    fun getNextEntry(): MihonArchiveEntry? {
        return Archive.readNextHeader(archive).takeUnless { it == 0L }?.let { entry ->
            val name = ArchiveEntry.pathnameUtf8(entry)
                ?: ArchiveEntry.pathname(entry)?.decodeToString()
                ?: return null
            val isFile = ArchiveEntry.filetype(entry) == ArchiveEntry.AE_IFREG
            MihonArchiveEntry(name, isFile)
        }
    }

    /** Releases libarchive and the duplicated file descriptor. */
    override fun close() {
        synchronized(lock) {
            if (isClosed) return
            isClosed = true
        }
        try {
            Archive.readFree(archive)
        } finally {
            descriptor.close()
        }
    }

    companion object {
        private const val READ_BLOCK_SIZE = 64 * 1024L
    }
}
