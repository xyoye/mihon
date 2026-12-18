package com.xyoye.mihon.archive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies deferred archive-mapping release, idempotent close, and concurrent lease acquisition at the cleanup boundary.
 */
class ArchiveReadLifetimeTest {
    /** Immediately and only once when no reader is available, a new lease is refused after closing. */
    @Test
    fun releasesEmptyMappingOnce() {
        val releases = AtomicInteger()
        val lifetime = ArchiveReadLifetime { releases.incrementAndGet() }
        lifetime.close()
        lifetime.close()
        assertNull(lifetime.acquire())
        assertEquals(1, releases.get())
    }

    /** Once the archive is closed, any stream of images still reads must retain the map. */
    @Test
    fun keepsMappingUntilAllStreamsClose() {
        val releases = AtomicInteger()
        val lifetime = ArchiveReadLifetime { releases.incrementAndGet() }
        val first = checkNotNull(lifetime.acquire())
        val second = checkNotNull(lifetime.acquire())
        lifetime.close()
        assertNull(lifetime.acquire())
        first.close()
        first.close()
        assertEquals(0, releases.get())
        second.close()
        assertEquals(1, releases.get())
    }

    /** An archive that is still in readable condition cannot be released without opening the stream for the time being. */
    @Test
    fun allowsMoreStreamsBeforeReaderCloses() {
        val releases = AtomicInteger()
        val lifetime = ArchiveReadLifetime { releases.incrementAndGet() }
        checkNotNull(lifetime.acquire()).close()
        assertEquals(0, releases.get())
        val next = lifetime.acquire()
        assertNotNull(next)
        next!!.close()
        lifetime.close()
        assertEquals(1, releases.get())
    }

    /** Multiple threads are returned to the same lease and close the archive without early release or repetition of Munmap. */
    @Test
    fun handlesConcurrentRepeatedClose() {
        val executor = Executors.newFixedThreadPool(8)
        try {
            repeat(100) {
                val releases = AtomicInteger()
                val lifetime = ArchiveReadLifetime { releases.incrementAndGet() }
                val lease = checkNotNull(lifetime.acquire())
                val start = CountDownLatch(1)
                val tasks = (0 until 8).map { index ->
                    executor.submit {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        if (index % 2 == 0) lease.close() else lifetime.close()
                    }
                }
                start.countDown()
                tasks.forEach { it.get(5, TimeUnit.SECONDS) }
                assertEquals(1, releases.get())
            }
        } finally {
            executor.shutdownNow()
        }
    }

    /** When applying to compete with closure, the flow of the lease is valid until exits the critical reading area. */
    @Test
    fun neverReleasesWhileLeaseIsHeld() {
        val executor = Executors.newFixedThreadPool(5)
        try {
            repeat(100) {
                val releases = AtomicInteger()
                val lifetime = ArchiveReadLifetime { releases.incrementAndGet() }
                val start = CountDownLatch(1)
                val readers = (0 until 4).map {
                    executor.submit {
                        assertTrue(start.await(5, TimeUnit.SECONDS))
                        lifetime.acquire()?.use {
                            repeat(20) { assertEquals(0, releases.get()) }
                        }
                    }
                }
                val closer = executor.submit {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    lifetime.close()
                }
                start.countDown()
                (readers + closer).forEach { it.get(5, TimeUnit.SECONDS) }
                assertEquals(1, releases.get())
            }
        } finally {
            executor.shutdownNow()
        }
    }
}
