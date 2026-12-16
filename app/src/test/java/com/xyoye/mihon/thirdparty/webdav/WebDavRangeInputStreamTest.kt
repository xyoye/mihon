package com.xyoye.mihon.thirdparty.webdav

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/10
 * @desc Verifies complete reads and interruption-driven cancellation of streaming WebDAV range responses.
 */
class WebDavRangeInputStreamTest {

    /** Validation of complete response only reports completion status once and does not change content. */
    @Test
    fun reportsCompletionForFullResponse() {
        val content = ByteArray(128 * 1024) { (it % 251).toByte() }
        val results = mutableListOf<WebDavRangeStreamResult>()
        val call = FakeCall { callback ->
            callback.onResponse(
                this,
                Response.Builder()
                    .request(request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .body(content.toResponseBody())
                    .build(),
            )
        }

        val actual = WebDavRangeInputStream(
            call = call,
            expectedLength = content.size.toLong(),
            validateResponse = { },
            mapError = { it },
            onResult = results::add,
        ).use { it.readBytes() }

        assertArrayEquals(content, actual)
        assertEquals(
            listOf(WebDavRangeStreamResult(WebDavRangeStreamOutcome.COMPLETED, content.size.toLong())),
            results,
        )
        assertFalse(call.cancelled.get())
    }

    /** Verifying that the blocking of reading lines is interrupted closes the flow, cancels the request and reports the cancellation. */
    @Test
    fun cancelsRequestWhenReadIsInterrupted() {
        val results = mutableListOf<WebDavRangeStreamResult>()
        val call = FakeCall()
        val stream = WebDavRangeInputStream(
            call = call,
            expectedLength = 1L,
            validateResponse = { },
            mapError = { it },
            onResult = results::add,
        )
        val started = CountDownLatch(1)
        val readError = AtomicReference<Throwable?>()
        val reader = Thread {
            started.countDown()
            runCatching { stream.read() }
                .onFailure(readError::set)
        }

        reader.start()
        assertTrue(started.await(1, TimeUnit.SECONDS))
        reader.interrupt()
        reader.join(1_000L)

        assertFalse(reader.isAlive)
        assertInstanceOf(InterruptedIOException::class.java, readError.get())
        assertTrue(call.cancelled.get())
        assertEquals(
            listOf(WebDavRangeStreamResult(WebDavRangeStreamOutcome.CANCELLED, 0L)),
            results,
        )
    }

    /** Authentication of the echo over the request area failed before any byte was given to the consumer. */
    @Test
    fun rejectsResponseBodyLongerThanExpected() {
        val call = FakeCall { callback ->
            callback.onResponse(
                this,
                Response.Builder()
                    .request(request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .body(byteArrayOf(1, 2, 3, 4, 5).toResponseBody())
                    .build(),
            )
        }

        val error = runCatching {
            WebDavRangeInputStream(
                call = call,
                expectedLength = 4L,
                validateResponse = { },
                mapError = { it },
                onResult = { },
            ).use { it.readBytes() }
        }.exceptionOrNull()

        assertInstanceOf(WebDavException.InvalidRangeResponse::class.java, error)
    }

    /** An invalid error that returns a stable area at the end of the validation response. */
    @Test
    fun rejectsResponseBodyShorterThanExpected() {
        val call = FakeCall { callback ->
            callback.onResponse(
                this,
                Response.Builder()
                    .request(request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .body(byteArrayOf(1, 2, 3).toResponseBody())
                    .build(),
            )
        }

        val error = runCatching {
            WebDavRangeInputStream(
                call = call,
                expectedLength = 4L,
                validateResponse = { },
                mapError = { it },
                onResult = { },
            ).use { it.readBytes() }
        }.exceptionOrNull()

        assertInstanceOf(WebDavException.InvalidRangeResponse::class.java, error)
    }

    /**
     *    author: xyoye1997@outlook.com
     *    time  : 2026/12/10
     * desc  : Provides controlled enqueue behaviour and records test requests for cancellation status.
     */
    private class FakeCall(
        private val enqueueBlock: FakeCall.(Callback) -> Unit = { },
    ) : Call by OkHttpClient().newCall(TEST_REQUEST) {
        // Whether a cancellation request has been received.
        val cancelled = AtomicBoolean(false)

        /** Send testbacks to predefined behavior processing. */
        override fun enqueue(responseCallback: Callback) {
            enqueueBlock(responseCallback)
        }

        /** Records whether a continuous stream really cancels the bottom request. */
        override fun cancel() {
            cancelled.set(true)
        }
    }

    companion object {
        // A fixed request for a FakeCall commission.
        private val TEST_REQUEST = Request.Builder()
            .url("https://example.invalid/range")
            .build()
    }
}
