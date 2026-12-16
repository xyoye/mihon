package com.xyoye.mihon.thirdparty.content

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Verifies remote page request deduplication, waiter cancellation, and retries after failure.
 */
class RemotePageLoadCoordinatorTest {
    /** Two co-readers should share a single source reading and get a separate page text. */
    @Test
    fun opensSourceOnceForConcurrentReadsOfSamePage() = runTest {
        val sourceCount = AtomicInteger()
        val sourceOpened = CompletableDeferred<Unit>()
        val allowRead = CompletableDeferred<Unit>()
        val expected = byteArrayOf(1, 2, 3, 4)
        val coordinator = RemotePageLoadCoordinator(
            scope = backgroundScope,
            openPage = { _, _, _ ->
                sourceCount.incrementAndGet()
                sourceOpened.complete(Unit)
                runTestBlocking { allowRead.await() }
                ByteArrayInputStream(expected)
            },
            isCached = { false },
        )
        val request = request()

        val first = async { coordinator.read(request).readByteArray() }
        sourceOpened.await()
        val second = async { coordinator.read(request).readByteArray() }
        runCurrent()
        allowRead.complete(Unit)

        assertArrayEquals(expected, first.await())
        assertArrayEquals(expected, second.await())
        assertEquals(1, sourceCount.get())
    }

    /** A single waiter ' s cancellation cannot affect other callers who are still waiting for the same page. */
    @Test
    fun keepsSharedTaskWhenOneWaiterIsCancelled() = runTest {
        val sourceOpened = CompletableDeferred<Unit>()
        val allowRead = CompletableDeferred<Unit>()
        val coordinator = RemotePageLoadCoordinator(
            scope = backgroundScope,
            openPage = { _, _, _ ->
                sourceOpened.complete(Unit)
                runTestBlocking { allowRead.await() }
                ByteArrayInputStream(byteArrayOf(7, 8))
            },
            isCached = { false },
        )
        val request = request()

        val cancelled = async { coordinator.read(request).readByteArray() }
        sourceOpened.await()
        val retained = async { coordinator.read(request).readByteArray() }
        runCurrent()
        cancelled.cancel()
        allowRead.complete(Unit)

        assertArrayEquals(byteArrayOf(7, 8), retained.await())
        assertFalse(retained.isCancelled)
    }

    /** Failed Tasks Move Out of Recording, Next Read to Reopen Source. */
    @Test
    fun retriesRequestAfterFailure() = runTest {
        val sourceCount = AtomicInteger()
        val coordinator = RemotePageLoadCoordinator(
            scope = backgroundScope,
            openPage = { _, _, _ ->
                if (sourceCount.incrementAndGet() == 1) throw IOException("temporary failure")
                ByteArrayInputStream(byteArrayOf(9))
            },
            isCached = { false },
        )
        val request = request()

        runCatching { coordinator.read(request) }
        val actual = coordinator.read(request).readByteArray()

        assertArrayEquals(byteArrayOf(9), actual)
        assertEquals(2, sourceCount.get())
    }

    /** When all waiters cancel, close the sole bottom source and stop reading. */
    @Test
    fun closesSourceWhenAllWaitersAreCancelled() = runTest {
        val sourceOpened = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()
        val sourceClosed = CompletableDeferred<Unit>()
        val closed = AtomicBoolean(false)
        val coordinator = RemotePageLoadCoordinator(
            scope = backgroundScope,
            openPage = { _, _, _ ->
                sourceOpened.complete(Unit)
                blockingInputStream(allowFinish) {
                    if (closed.compareAndSet(false, true)) sourceClosed.complete(Unit)
                }
            },
            isCached = { false },
        )
        val request = request()
        val first = async { coordinator.read(request) }
        sourceOpened.await()
        val second = async { coordinator.read(request) }
        runCurrent()

        first.cancel()
        second.cancel()
        sourceClosed.await()

        assertTrue(closed.get())
    }

    /** Creates a fixed page request for testing. */
    private fun request(): RemotePageRequest {
        return RemotePageRequest(
            cacheKey = "page",
            expectedLength = 4L,
            readCacheFirst = true,
            source = { ByteArrayInputStream(byteArrayOf()) },
        )
    }

    /** Waiting for test of the protocol signal in the synchronous source plant. */
    private fun runTestBlocking(block: suspend () -> Unit) {
        kotlinx.coroutines.runBlocking { block() }
    }

    /** Creates a test input stream that blocks until it receives a cancellation signal. */
    private fun blockingInputStream(
        allowFinish: CompletableDeferred<Unit>,
        onClosed: () -> Unit,
    ): InputStream {
        return object : InputStream() {
            override fun read(): Int {
                runTestBlocking { allowFinish.await() }
                return -1
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                return read()
            }

            override fun close() {
                onClosed()
                allowFinish.complete(Unit)
            }
        }
    }
}
