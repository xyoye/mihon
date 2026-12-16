package com.xyoye.mihon.thirdparty.webdav

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Converts a single OkHttp Range response to an interrupted input stream with back pressure.
 */
internal class WebDavRangeInputStream(
    private val call: Call,
    private val expectedLength: Long?,
    private val validateResponse: (Response) -> Unit,
    private val mapError: (Throwable) -> Throwable,
    private val onResult: (WebDavRangeStreamResult) -> Unit,
) : InputStream() {
    // Pipeline capacity only controls data between producers and consumers and does not grow at page size.
    private val pipeInput = PipedInputStream(PIPE_BUFFER_SIZE)
    private val pipeOutput = PipedOutputStream(pipeInput)
    private val closed = AtomicBoolean(false)
    private val terminal = AtomicBoolean(false)
    private val transferredBytes = AtomicLong(0L)
    private val failure = AtomicReference<Throwable?>(null)

    init {
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    completeFailure(mapError(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            validateResponse(it)
                            copyResponse(it.body.byteStream())
                            val actualLength = transferredBytes.get()
                            if (expectedLength != null && actualLength != expectedLength) {
                                throw WebDavException.InvalidRangeResponse(
                                    "Unexpected WebDAV range length: $actualLength != $expectedLength",
                                )
                            }
                            finish(WebDavRangeStreamOutcome.COMPLETED)
                        } catch (error: Throwable) {
                            completeFailure(mapError(error))
                        } finally {
                            pipeOutput.closeSafely()
                        }
                    }
                }
            },
        )
    }

    /**
     * Reads a single byte; a pipeline can be terminated while waiting.
     *
     * @return Bytes or Flow End Mark.
     */
    override fun read(): Int {
        return readInterruptibly { pipeInput.read() }
    }

    /**
     * Reads the response body data; a pipeline can be terminated while waiting.
     *
     * @param buffer Target buffer zone.
     * @param offset Write the starting point.
     * @param length Maximum read length.
     * @return Reads the length or flow end tag actually.
     */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return readInterruptibly { pipeInput.read(buffer, offset, length) }
    }

    /** Shutdown Consumers and Network Requests; Unfinished Response is recorded as Cancelled. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (!terminal.get()) {
            if (expectedLength != null && transferredBytes.get() == expectedLength) {
                // When network data are fully entered into the pipeline, even if the producer has not yet had the opportunity to read EOF, it should be recorded as complete.
                finish(WebDavRangeStreamOutcome.COMPLETED)
            } else {
                // The page jumps only cancels the not yet fully received Range and avoids the screen-off page from continuing to occupy bandwidth.
                finish(WebDavRangeStreamOutcome.CANCELLED)
                call.cancel()
            }
        }
        pipeInput.closeSafely()
        pipeOutput.closeSafely()
    }

    /**
     * Executing can interrupt reading and transmit producer anomalies at the end of the stream.
     *
     * @param block Actual Pipeline Read Operations.
     * @return Read the results actually.
     */
    private inline fun readInterruptibly(block: () -> Int): Int {
        return try {
            block().also { result ->
                if (result < 0) failure.get()?.let { throw it }
            }
        } catch (error: InterruptedIOException) {
            close()
            throw error
        }
    }

    /**
     * Copies the network response into the bounded pipe and counts the actual transferred bytes.
     *
     * @param input HTTP Response Input Flow.
     */
    private fun copyResponse(input: InputStream) {
        input.use {
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) return
                val nextTotal = transferredBytes.get() + count
                if (expectedLength != null && nextTotal > expectedLength) {
                    throw WebDavException.InvalidRangeResponse(
                        "Unexpected WebDAV range length: $nextTotal > $expectedLength",
                    )
                }
                pipeOutput.write(buffer, 0, count)
                transferredBytes.addAndGet(count.toLong())
            }
        }
    }

    /**
     * Preservation of producer anomalies and ending consumer waiting.
     *
     * @param error A mapd business anomaly.
     */
    private fun completeFailure(error: Throwable) {
        if (terminal.get()) return
        failure.compareAndSet(null, error)
        finish(WebDavRangeStreamOutcome.FAILED)
        pipeOutput.closeSafely()
    }

    /**
     * Report final status only once.
     *
     * @param outcome Final Status.
     */
    private fun finish(outcome: WebDavRangeStreamOutcome) {
        if (!terminal.compareAndSet(false, true)) return
        onResult(WebDavRangeStreamResult(outcome, transferredBytes.get()))
    }

    /** Ignores and closes duplicate anomalies. */
    private fun AutoCloseable.closeSafely() {
        runCatching(::close)
    }

    companion object {
        private const val PIPE_BUFFER_SIZE = 256 * 1024
        private const val COPY_BUFFER_SIZE = 64 * 1024
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Describes the final state of the continuous WebDAV Range stream.
 */
internal enum class WebDavRangeStreamOutcome {
    // Response body transferred completely.
    COMPLETED,

    // Consumer closed the stream before transfer completed.
    CANCELLED,

    // Network, protocol or length validation failed.
    FAILED,
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Records the final state and transferred byte count of a streaming WebDAV range response.
 */
internal data class WebDavRangeStreamResult(
    // Final Status.
    val outcome: WebDavRangeStreamOutcome,
    // Bytes read from the responder.
    val transferredBytes: Long,
)
