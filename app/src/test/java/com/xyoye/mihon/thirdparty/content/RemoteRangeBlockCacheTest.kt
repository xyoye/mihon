package com.xyoye.mihon.thirdparty.content

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Verifies cross-block reads and reuse of cached remote archive blocks.
 */
class RemoteRangeBlockCacheTest {

    /** Verifies that repeated reads in the same block issue only one server request. */
    @Test
    fun reusesCachedBlockForRepeatedReads() = runTest {
        val content = ByteArray(2 * 1024 * 1024) { (it % 251).toByte() }
        var requestCount = 0
        val cache = RemoteRangeBlockCache(content.size.toLong()) { start, end ->
            requestCount++
            content.copyOfRange(start.toInt(), end.toInt() + 1)
        }

        assertArrayEquals(content.copyOfRange(10, 110), cache.read(10, 100))
        assertArrayEquals(content.copyOfRange(100, 200), cache.read(100, 100))
        assertEquals(1, requestCount)
        val diagnostics = cache.diagnostics()
        assertTrue(diagnostics.contains("reads=2/200 B"))
        assertTrue(diagnostics.contains("cache hits=1"))
        assertTrue(diagnostics.contains("cache misses=1"))
        assertTrue(diagnostics.contains("ranges=1/cancelled=0/failed=0/fetched=262144 B"))
    }

    /** Verifies that cross-block reads concatenate data at the correct original offsets. */
    @Test
    fun joinsReadsAcrossBlocksCorrectly() = runTest {
        val content = ByteArray(2 * 1024 * 1024) { (it % 239).toByte() }
        val cache = RemoteRangeBlockCache(content.size.toLong()) { start, end ->
            content.copyOfRange(start.toInt(), end.toInt() + 1)
        }
        val start = 1024 * 1024 - 50

        assertArrayEquals(content.copyOfRange(start, start + 100), cache.read(start.toLong(), 100))
        assertTrue(cache.diagnostics().contains("cache misses=2"))
    }

    /** Verifies that cancelling a page task stops the in-flight remote block read. */
    @Test
    fun propagatesCancellationToRemoteRequest() = runTest {
        val cache = RemoteRangeBlockCache(2 * 1024 * 1024L) { _, _ -> awaitCancellation() }
        val readJob = launch { cache.read(0, 100) }

        testScheduler.runCurrent()
        readJob.cancel()
        readJob.join()

        assertTrue(cache.diagnostics().contains("cancelled=1/failed=0"))
    }

    /** Cancelled queue requests should not continue to occupy the Range read queue after the previous request has been completed. */
    @Test
    fun skipsUnderlyingRequestWhenQueuedReadIsCancelled() = runTest {
        val firstStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseFirst = kotlinx.coroutines.CompletableDeferred<Unit>()
        val requestedOffsets = CopyOnWriteArrayList<Long>()
        val bridge = RemoteRangeReadBridge { offset, _ ->
            requestedOffsets += offset
            if (offset == 0L) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            byteArrayOf(offset.toByte())
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val first = scope.async {
                bridge.readBlocking(0L, 1, coroutineContext.job)
            }
            firstStarted.await()
            val cancelled = scope.async {
                bridge.readBlocking(1L, 1, coroutineContext.job)
            }

            cancelled.cancelAndJoin()
            releaseFirst.complete(Unit)
            assertArrayEquals(byteArrayOf(0), first.await())
            val current = scope.async {
                bridge.readBlocking(2L, 1, coroutineContext.job)
            }

            assertArrayEquals(byteArrayOf(2), current.await())
            assertEquals(listOf(0L, 2L), requestedOffsets)
        } finally {
            scope.cancel()
        }
    }

    /** Verifies that cancelling an active bridge read cancels its underlying coroutine. */
    @Test
    fun propagatesCancellationToActiveRead() = runTest {
        val requestStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val requestCancelled = kotlinx.coroutines.CompletableDeferred<Unit>()
        val bridge = RemoteRangeReadBridge { _, _ ->
            requestStarted.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                requestCancelled.complete(Unit)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val read = scope.async {
                bridge.readBlocking(0L, 1, coroutineContext.job)
            }
            requestStarted.await()

            read.cancelAndJoin()
            requestCancelled.await()

            assertTrue(read.isCancelled)
        } finally {
            scope.cancel()
        }
    }
}
