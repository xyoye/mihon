package com.xyoye.mihon.archive

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Rejects new leases after close and releases the shared memory mapping after the final read stream exits.
 */
internal class ArchiveReadLifetime(
    // Releases the memory mapping exactly once.
    private val releaseMapping: () -> Unit,
) : Closeable {
    // Lease acquisition and close share one critical section so no lease starts after mapping release.
    private val lock = Any()

    // No new stream is accepted after close begins.
    private var closed = false

    // Counts streams during initialization, entry lookup, and body reads.
    private var readers = 0

    /**
     * Acquires a lease before accessing the mapped address; callers must return it even if initialization fails.
     *
     * @return Idempotently closeable lease, or null after the archive is closed.
     */
    fun acquire(): Closeable? = synchronized(lock) {
        // Share the lock with close so no native reader can be created after release.
        if (closed) return null
        readers++
        val released = AtomicBoolean(false)
        Closeable {
            // Exceptional cleanup and normal close may both run; return this lease only once.
            if (released.compareAndSet(false, true)) release()
        }
    }

    /** Rejects new streams while existing streams retain the mapping; close never blocks the UI thread on active reads. */
    override fun close() {
        val shouldRelease = synchronized(lock) {
            // Repeated close never unmaps the same address twice.
            if (closed) return
            closed = true
            readers == 0
        }
        if (shouldRelease) releaseMapping()
    }

    /** Returns one stream lease; the final lease released after close unmaps the address. */
    private fun release() {
        val shouldRelease = synchronized(lock) {
            readers--
            closed && readers == 0
        }
        if (shouldRelease) releaseMapping()
    }
}
