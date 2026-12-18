package mihon.core.archive

import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import mihon.core.archive.ArchiveEntry as MihonArchiveEntry

internal class ArchiveInputStream(
    buffer: Long,
    size: Long,
    // Return the shared mapping lease only after releasing the native handle.
    private val releaseMappingLease: () -> Unit,
) : InputStream() {
    // Reads and handle release share a lock so close cannot free the handle during a native call.
    private val lock = Any()

    private var isClosed = false

    // Register cleanup before native initialization so constructor failure cannot leak the handle.
    private val oneByteBuffer = ByteBuffer.allocateDirect(1)

    private val archive = Archive.readNew()

    init {
        try {
            Archive.setCharset(archive, Charsets.UTF_8.name().toByteArray())
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatAll(archive)
            Archive.readOpenMemoryUnsafe(archive, buffer, size)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override fun read(): Int = synchronized(lock) {
        checkOpen()
        read(oneByteBuffer)
        if (oneByteBuffer.hasRemaining()) oneByteBuffer.get().toUByte().toInt() else -1
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int = synchronized(lock) {
        checkOpen()
        val buffer = ByteBuffer.wrap(b, off, len)
        // Preserve caller offset and length instead of clearing and overwriting the full target array.
        if (len == 0) return 0
        Archive.readData(archive, buffer)
        val read = buffer.position() - off
        if (read > 0) read else -1
    }

    private fun read(buffer: ByteBuffer) {
        buffer.clear()
        Archive.readData(archive, buffer)
        buffer.flip()
    }

    override fun close() {
        synchronized(lock) {
            if (isClosed) return
            isClosed = true
            try {
                Archive.readFree(archive)
            } finally {
                // Return the lease even when native release fails so the mapping cannot leak permanently.
                releaseMappingLease()
            }
        }
    }

    fun getNextEntry(): MihonArchiveEntry? = synchronized(lock) {
        checkOpen()
        Archive.readNextHeader(archive).takeUnless { it == 0L }?.let { entry ->
            val name =
                ArchiveEntry.pathnameUtf8(entry) ?: ArchiveEntry.pathname(entry)?.decodeToString() ?: return@let null
            val isFile = ArchiveEntry.filetype(entry) == ArchiveEntry.AE_IFREG
            MihonArchiveEntry(name, isFile)
        }
    }

    /** Prevents closed streams from entering native code and reports closure as an I/O failure. */
    private fun checkOpen() {
        if (isClosed) throw IOException("Archive stream is closed")
        // runInterruptible cancels by interrupting the thread; stop the next read after the current JNI call returns.
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Archive read interrupted")
    }
}
