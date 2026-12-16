package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.cache.ReaderCacheRepository
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Verifies that loader-level page prefetch does not depend on a holder and stops underlying reads when the chapter is released.
 */
class RemotePageLoadSessionTest {
    /** Old caches should not be released to offscreen Holder when the source has priority over the cache. */
    @Test
    fun doesNotPublishHistoricalCacheWhenSourceIsPreferred() = runTest {
        val repository = mockk<ReaderCacheRepository> {
            every { hasThirdPartyPage(any()) } returns true
            every { canCacheThirdPartyPage(any()) } returns true
        }
        val session = RemotePageLoadSession(repository, backgroundScope)

        session.setRequests(
            listOf(
                request("page-0", readCacheFirst = false) { ByteArrayInputStream(byteArrayOf(0)) },
                request("page-1", readCacheFirst = false) { ByteArrayInputStream(byteArrayOf(1)) },
            ),
        )

        session.cachedPageIndexes.value shouldBe emptySet()
        session.recycle()
    }

    /** Disk pre-emption of the current session should be page-by-page notification that Holder has been bound to decode. */
    @Test
    fun publishesCachedPageAfterPrefetchCompletes() = runTest {
        val cachedKeys = mutableSetOf<String>()
        val secondPrefetchCompleted = CompletableDeferred<Unit>()
        val repository = mockk<ReaderCacheRepository> {
            every { hasThirdPartyPage(any()) } answers { arg<String>(0) in cachedKeys }
            every { canCacheThirdPartyPage(any()) } returns true
            every { openOrCacheThirdPartyPage(any(), any(), any(), any()) } answers {
                val cacheKey = arg<String>(0)
                arg<() -> InputStream>(3).invoke().also {
                    cachedKeys += cacheKey
                    if (cacheKey == "page-2") secondPrefetchCompleted.complete(Unit)
                }
            }
        }
        val session = RemotePageLoadSession(
            readerCache = repository,
            scope = backgroundScope,
            prefetchPageCount = 2,
        )
        session.setRequests(
            listOf(
                request("page-0", readCacheFirst = false) { ByteArrayInputStream(byteArrayOf(0)) },
                request("page-1", readCacheFirst = false) { ByteArrayInputStream(byteArrayOf(1)) },
                request("page-2", readCacheFirst = false) { ByteArrayInputStream(byteArrayOf(2)) },
            ),
        )

        session.selectPage(ReaderPage(0))
        session.readPage(ReaderPage(0)).clear()
        awaitWithRealTimeout(secondPrefetchCompleted)
        runCurrent()

        session.cachedPageIndexes.value shouldBe setOf(0, 1, 2)
        session.recycle()
    }

    /** When the current page is read in its entirety, open the next page and close the preloading source when the chapter is recovered. */
    @Test
    fun prefetchesNextPageAfterCurrentPageAndCancelsOnRecycle() = runTest {
        val prefetchOpened = CompletableDeferred<Unit>()
        val allowPrefetchFinish = CompletableDeferred<Unit>()
        val prefetchClosed = CompletableDeferred<Unit>()
        val closed = AtomicBoolean(false)
        val repository = mockk<ReaderCacheRepository> {
            every { hasThirdPartyPage(any()) } returns false
            every { canCacheThirdPartyPage(any()) } returns true
            every { openOrCacheThirdPartyPage(any(), any(), any(), any()) } answers {
                arg<() -> InputStream>(3).invoke()
            }
        }
        val session = RemotePageLoadSession(repository, backgroundScope)
        session.setRequests(
            listOf(
                request("page-0") { ByteArrayInputStream(byteArrayOf(1)) },
                request("page-1") {
                    prefetchOpened.complete(Unit)
                    blockingInputStream(allowPrefetchFinish) {
                        if (closed.compareAndSet(false, true)) prefetchClosed.complete(Unit)
                    }
                },
            ),
        )

        session.selectPage(ReaderPage(0))
        session.readPage(ReaderPage(0)).clear()
        runCurrent()
        awaitWithRealTimeout(prefetchOpened)
        session.recycle()
        awaitWithRealTimeout(prefetchClosed)

        assertTrue(closed.get())
    }

    /** Configure multipage preloads should fill the window with a line in the direction of reading and do not continue reading the outside of the window page. */
    @Test
    fun prefetchesConfiguredNumberOfPagesSequentially() = runTest {
        val openedPages = CopyOnWriteArrayList<String>()
        val secondPrefetchCompleted = CompletableDeferred<Unit>()
        val repository = mockk<ReaderCacheRepository> {
            every { hasThirdPartyPage(any()) } returns true
            every { canCacheThirdPartyPage(any()) } returns true
            every { openOrCacheThirdPartyPage(any(), any(), any(), any()) } answers {
                arg<() -> InputStream>(3).invoke()
            }
        }
        val session = RemotePageLoadSession(
            readerCache = repository,
            scope = backgroundScope,
            prefetchPageCount = 2,
        )
        session.setRequests(
            listOf(
                request("page-0") {
                    openedPages += "page-0"
                    ByteArrayInputStream(byteArrayOf(0))
                },
                request("page-1") {
                    openedPages += "page-1"
                    ByteArrayInputStream(byteArrayOf(1))
                },
                request("page-2") {
                    openedPages += "page-2"
                    secondPrefetchCompleted.complete(Unit)
                    ByteArrayInputStream(byteArrayOf(2))
                },
                request("page-3") {
                    openedPages += "page-3"
                    ByteArrayInputStream(byteArrayOf(3))
                },
            ),
        )

        session.selectPage(ReaderPage(0))
        session.readPage(ReaderPage(0)).clear()
        awaitWithRealTimeout(secondPrefetchCompleted)

        openedPages shouldBe listOf("page-0", "page-1", "page-2")
        session.recycle()
    }

    /**
     * Remote page request to create a fixed key.
     *
     * @param cacheKey Page Cache Key.
     * @param readCacheFirst Whether to allow priority reading of historical caches.
     * @param source Page Source Plant.
     * @return Test page request.
     */
    private fun request(
        cacheKey: String,
        readCacheFirst: Boolean = true,
        source: () -> InputStream,
    ): RemotePageRequest {
        return RemotePageRequest(
            cacheKey = cacheKey,
            expectedLength = null,
            readCacheFirst = readCacheFirst,
            source = { source() },
        )
    }

    /**
     * Creates a test input stream that blocks until it receives a cancellation signal.
     *
     * @param allowFinish Allows you to block reading of the end signal.
     * @param onClosed Enter stream off callback.
     * @return Test the input stream.
     */
    private fun blockingInputStream(
        allowFinish: CompletableDeferred<Unit>,
        onClosed: () -> Unit,
    ): InputStream {
        return object : InputStream() {
            override fun read(): Int {
                kotlinx.coroutines.runBlocking { allowFinish.await() }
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

    /**
     * Use real time to wait for the I/O scheduler signal and avoid testing virtual time before real threads run directly over time.
     *
     * @param signal Test signal to wait for.
     */
    private suspend fun awaitWithRealTimeout(signal: CompletableDeferred<Unit>) {
        withContext(Dispatchers.Default.limitedParallelism(1)) {
            withTimeout(TEST_TIMEOUT_MILLIS) { signal.await() }
        }
    }

    companion object {
        private const val TEST_TIMEOUT_MILLIS = 5_000L
    }
}
