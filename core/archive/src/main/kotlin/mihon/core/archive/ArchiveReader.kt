package mihon.core.archive

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.xyoye.mihon.archive.ArchiveReadLifetime
import java.io.Closeable
import java.io.IOException
import java.io.InputStream

class ArchiveReader(pfd: ParcelFileDescriptor) : Closeable {
    private val size = pfd.statSize
    private val address = Os.mmap(0, size, OsConstants.PROT_READ, OsConstants.MAP_PRIVATE, pfd.fileDescriptor, 0)

    // Every stream holds a lease until its native reader closes, preventing chapter cleanup from unmapping early.
    private val lifetime = ArchiveReadLifetime { Os.munmap(address, size) }

    fun <T> useEntries(block: (Sequence<ArchiveEntry>) -> T): T {
        val archive = openStream() ?: throw IOException("Archive reader is closed")
        return archive.use {
            block(generateSequence { it.getNextEntry() })
        }
    }

    fun getInputStream(entryName: String): InputStream? {
        val archive = openStream() ?: return null
        try {
            while (true) {
                val entry = archive.getNextEntry() ?: break
                if (entry.name == entryName) {
                    return archive
                }
            }
        } catch (e: Throwable) {
            archive.close()
            throw e
        }
        archive.close()
        return null
    }

    override fun close() {
        lifetime.close()
    }

    /**
     * Acquires a mapping lease before creating the native archive stream and returns it on failure.
     *
     * @return Lease-protected archive stream, or null when the reader is closed.
     */
    private fun openStream(): ArchiveInputStream? {
        val lease = lifetime.acquire() ?: return null
        return try {
            ArchiveInputStream(address, size, lease::close)
        } catch (error: Throwable) {
            // Construction can fail before stream cleanup is active, so return the lease here.
            lease.close()
            throw error
        }
    }
}
