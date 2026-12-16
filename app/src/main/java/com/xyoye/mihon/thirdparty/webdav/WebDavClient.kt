package com.xyoye.mihon.thirdparty.webdav

import com.xyoye.mihon.thirdparty.config.ThirdPartyCredentialStore
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Provides WebDAV metadata queries, ranged reads, streaming transfers, and atomic publication.
 */
@Inject
@SingleIn(AppScope::class)
class WebDavClient(
    networkHelper: NetworkHelper,
    private val credentialStore: ThirdPartyCredentialStore,
) {
    // Apply instance timeouts on a dedicated client so plugin sources keep their shared network behavior.
    private val baseClient = networkHelper.client

    /**
     * Checks the WebDAV root directory and base publishing capability.
     *
     * @param config Instance configuration.
     * @return Server capability result.
     */
    suspend fun testConnection(config: ThirdPartySourceConfig): WebDavCapabilities {
        return testConnectionInternal(config, credentialStore.getPassword(config.id))
    }

    /**
     * Checks a WebDAV connection with a test-only password that is never written to credential storage.
     *
     * @param config Instance configuration.
     * @param password The password used for this connection test.
     * @return Server capability result.
     */
    suspend fun testConnection(config: ThirdPartySourceConfig, password: String): WebDavCapabilities {
        return testConnectionInternal(config, password)
    }

    /**
     * Performs the WebDAV connection checks with an explicitly supplied password.
     *
     * @param config Instance configuration.
     * @param password Password for this request; null omits the authorization header.
     * @return Server capability result.
     */
    private suspend fun testConnectionInternal(
        config: ThirdPartySourceConfig,
        password: String?,
    ): WebDavCapabilities {
        val resources = propFind(config, emptyList(), depth = 0, password = password)
        val root = resources.firstOrNull()
        return execute(
            config,
            request(config, emptyList(), password).method("OPTIONS", EMPTY_BODY).build(),
        ) { response ->
            val allow = response.header("Allow").orEmpty().uppercase()
            val dav = response.header("DAV").orEmpty()
            WebDavCapabilities(
                propFind = true,
                // Range support must be verified against a file and cannot be inferred from a directory response.
                range = null,
                move = "MOVE" in allow || dav.isNotBlank(),
                etag = root?.etag != null,
                unicodePath = true,
                serverDescription = response.header("Server"),
            )
        }
    }

    /**
     * Queries properties for a directory or resource.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param depth Query depth; only 0 or 1 is allowed.
     * @return WebDAV resources.
     */
    suspend fun propFind(config: ThirdPartySourceConfig, pathSegments: List<String>, depth: Int): List<WebDavResource> {
        return propFind(config, pathSegments, depth, credentialStore.getPassword(config.id))
    }

    /**
     * Queries directory or resource properties with an explicitly supplied password.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param depth Query depth; only 0 or 1 is allowed.
     * @param password Password for this request; null omits the authorization header.
     * @return WebDAV resources.
     */
    private suspend fun propFind(
        config: ThirdPartySourceConfig,
        pathSegments: List<String>,
        depth: Int,
        password: String?,
    ): List<WebDavResource> {
        require(depth == 0 || depth == 1)
        val body = PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE)
        val request = request(config, pathSegments, password)
            .header("Depth", depth.toString())
            .method("PROPFIND", body)
            .build()
        return execute(config, request) { response ->
            requireSuccessful(response, setOf(207))
            val resources = WebDavXmlParser.parseResources(readResponseBodyLimited(response, MAX_PROPFIND_BYTES))
            if (resources.size > MAX_PROPFIND_RESOURCES) {
                throw WebDavException.Protocol("WebDAV PROPFIND returned too many resources")
            }
            resources
        }
    }

    /**
     * Reads a byte range from a remote file.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param expectation Range and resource-version constraints.
     * @return Response bytes.
     */
    suspend fun readRange(
        config: ThirdPartySourceConfig,
        pathSegments: List<String>,
        expectation: WebDavRangeExpectation,
    ): ByteArray {
        val request = WebDavRangeSupport.applyRequestHeaders(request(config, pathSegments), expectation).get().build()
        return executeCancellable(config, request) { response ->
            val expectedLength = WebDavRangeSupport.validateResponse(response, expectation)
            response.body.bytes().also { bytes ->
                if (bytes.size.toLong() != expectedLength) {
                    throw WebDavException.InvalidRangeResponse(
                        "Unexpected WebDAV range length: ${bytes.size} != $expectedLength",
                    )
                }
            }
        }
    }

    /**
     * Opens a remote file interval as one continuous HTTP Range response.
     *
     * Streaming disables total call timeout while retaining connect and idle-read timeouts, so large pages are not interrupted during active transfer.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param expectation Range and resource-version constraints.
     * @param onResult Final stream-state callback.
     * @return Response-body stream cancellable by close or thread interruption.
     */
    internal fun openRangeStream(
        config: ThirdPartySourceConfig,
        pathSegments: List<String>,
        expectation: WebDavRangeExpectation,
        onResult: (WebDavRangeStreamResult) -> Unit,
    ): InputStream {
        val request = WebDavRangeSupport.applyRequestHeaders(request(config, pathSegments), expectation).get().build()
        val expectedLength = Math.addExact(expectation.endInclusive - expectation.startInclusive, 1L)
        return WebDavRangeInputStream(
            call = newStreamingCall(config, request),
            expectedLength = expectedLength,
            validateResponse = { response -> WebDavRangeSupport.validateResponse(response, expectation) },
            mapError = ::mapException,
            onResult = onResult,
        )
    }

    /**
     * Opens a complete remote file as one continuous HTTP response.
     *
     * Closing the stream cancels the underlying call. Active transfer has no fixed total timeout, only connect and idle-read timeouts.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param expectedLength The file length recorded in PROPFIND is null when unknown.
     * @return Response-body stream cancellable by close or thread interruption.
     */
    internal fun openContentStream(
        config: ThirdPartySourceConfig,
        pathSegments: List<String>,
        expectedLength: Long?,
    ): InputStream {
        val request = request(config, pathSegments).get().build()
        return WebDavRangeInputStream(
            call = newStreamingCall(config, request),
            expectedLength = expectedLength,
            validateResponse = { response ->
                requireSuccessful(response, setOf(200))
                val declaredLength = response.body.contentLength()
                if (expectedLength != null && declaredLength >= 0L && declaredLength != expectedLength) {
                    throw WebDavException.Protocol(
                        "Unexpected WebDAV content length: $declaredLength != $expectedLength",
                    )
                }
            },
            mapError = ::mapException,
            onResult = {},
        )
    }

    /**
     * Reads a size-bounded remote resource completely, primarily one image from an image-folder chapter.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @return Response bytes.
     */
    suspend fun readAll(config: ThirdPartySourceConfig, pathSegments: List<String>): ByteArray {
        val request = request(config, pathSegments).get().build()
        return execute(config, request) { response ->
            requireSuccessful(response, setOf(200))
            response.body.bytes()
        }
    }

    /**
     * Streams a remote resource into an output and reports transferred bytes.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param output Destination stream owned by the caller.
     * @param onProgress Byte progress callback receiving written and total bytes.
     */
    suspend fun download(
        config: ThirdPartySourceConfig,
        pathSegments: List<String>,
        output: OutputStream,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        val request = request(config, pathSegments).get().build()
        execute(config, request) { response ->
            requireSuccessful(response, setOf(200))
            val total = response.body.contentLength().coerceAtLeast(0L)
            response.body.byteStream().use { input ->
                val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                var written = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    written += count
                    onProgress(written, total)
                }
                output.flush()
            }
        }
    }

    /**
     * Uploads content to a specified remote path.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param body Upload request body.
     * @param overwrite Whether an existing file may be overwritten.
     * @param ifMatch Overwrite only when the remote ETag matches; null skips ETag validation.
     * @return ETag returned by the server.
     */
    suspend fun put(
        config: ThirdPartySourceConfig,
        pathSegments: List<String>,
        body: RequestBody,
        overwrite: Boolean = false,
        ifMatch: String? = null,
    ): String? {
        val builder = request(config, pathSegments).put(body)
        when {
            // Protect shared-index updates with ETag so devices cannot silently overwrite one another.
            ifMatch != null -> builder.header("If-Match", ifMatch)
            // Reject a same-name resource created after scanning.
            !overwrite -> builder.header("If-None-Match", "*")
        }
        return execute(config, builder.build()) { response ->
            requireSuccessful(response, setOf(200, 201, 204))
            response.header("ETag")
        }
    }

    /**
     * Atomically moves a temporary resource to its final path.
     *
     * @param config Instance configuration.
     * @param sourcePath Temporary path segments.
     * @param destinationPath Final path segments.
     * @param overwrite Whether an existing destination may be overwritten.
     */
    suspend fun move(
        config: ThirdPartySourceConfig,
        sourcePath: List<String>,
        destinationPath: List<String>,
        overwrite: Boolean = false,
    ) {
        val destination = buildUrl(config.baseUrl, destinationPath)
        val request = request(config, sourcePath)
            .header("Destination", destination.toString())
            .header("Overwrite", if (overwrite) "T" else "F")
            .method("MOVE", EMPTY_BODY)
            .build()
        execute(config, request) { response -> requireSuccessful(response, setOf(201, 204)) }
    }

    /**
     * Creates the WebDAV collection; the collection is considered successful when it exists.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     */
    suspend fun makeCollection(config: ThirdPartySourceConfig, pathSegments: List<String>) {
        val request = request(config, pathSegments).method("MKCOL", EMPTY_BODY).build()
        execute(config, request) { response -> requireSuccessful(response, setOf(201, 405)) }
    }

    /**
     * Deletes a temporary resource from app-owned staging.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     */
    suspend fun delete(config: ThirdPartySourceConfig, pathSegments: List<String>) {
        val request = request(config, pathSegments).delete().build()
        execute(config, request) { response -> requireSuccessful(response, setOf(200, 204, 404)) }
    }

    /**
     * Creates an authenticated request builder.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @return Request builder.
     */
    private fun request(config: ThirdPartySourceConfig, pathSegments: List<String>): Request.Builder {
        return request(config, pathSegments, credentialStore.getPassword(config.id))
    }

    /**
     * Creates an authenticated request builder using the supplied password.
     *
     * @param config Instance configuration.
     * @param pathSegments Path segments relative to the configured root.
     * @param password Password for this request; null omits the authorization header.
     * @return Request builder.
     */
    private fun request(
        config: ThirdPartySourceConfig,
        pathSegments: List<String>,
        password: String?,
    ): Request.Builder {
        val builder = Request.Builder().url(buildUrl(config.baseUrl, pathSegments))
        password?.let { value ->
            builder.header("Authorization", Credentials.basic(config.username, value))
        }
        return builder
    }

    /**
     * Executes a request, consumes and closes its response on the IO dispatcher, and maps network failures consistently.
     *
     * @param config Instance configuration.
     * @param request Built request.
     * @param consume Response consumer that must finish body reads before returning.
     * @return Consumer result.
     */
    private suspend fun <T> execute(
        config: ThirdPartySourceConfig,
        request: Request,
        consume: (Response) -> T,
    ): T = withContext(Dispatchers.IO) {
        try {
            newCall(config, request)
                .await()
                .use(consume)
        } catch (error: InterruptedIOException) {
            throw WebDavException.Timeout(error)
        } catch (error: IOException) {
            throw WebDavException.Network(error)
        }
    }

    /**
     * Keeps coroutine cancellation linked to the OkHttp call until response consumption finishes.
     *
     * @param config Instance configuration.
     * @param request Built request.
     * @param consume Response consumer that must finish body reads before returning.
     * @return Consumer result.
     */
    private suspend fun <T> executeCancellable(
        config: ThirdPartySourceConfig,
        request: Request,
        consume: (Response) -> T,
    ): T {
        try {
            val call = newCall(config, request)
            return suspendCancellableCoroutine { continuation ->
                // Resume the coroutine only after body consumption, keeping cancellation able to close the active socket.
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            val token = continuation.tryResumeWithException(mapException(e))
                            if (token != null) {
                                continuation.completeResume(token)
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            response.use {
                                runCatching { consume(it) }
                                    .onSuccess { value ->
                                        val token = continuation.tryResume(value)
                                        if (token != null) {
                                            continuation.completeResume(token)
                                        }
                                    }
                                    .onFailure { error ->
                                        val token = continuation.tryResumeWithException(mapException(error))
                                        if (token != null) {
                                            continuation.completeResume(token)
                                        }
                                    }
                            }
                        }
                    },
                )
            }
        } catch (error: InterruptedIOException) {
            throw WebDavException.Timeout(error)
        } catch (error: IOException) {
            throw WebDavException.Network(error)
        }
    }

    /**
     * Creates a normal request to use the instance timeout.
     *
     * @param config Instance configuration.
     * @param request Built request.
     * @return OkHttp call.
     */
    private fun newCall(config: ThirdPartySourceConfig, request: Request): Call {
        return baseClient.newBuilder()
            .connectTimeout(config.timeoutSeconds.seconds)
            .readTimeout(config.timeoutSeconds.seconds)
            .callTimeout(config.timeoutSeconds.seconds)
            .build()
            .newCall(request)
    }

    /**
     * Creates a streaming call for continuous transfer of large pages.
     *
     * @param config Instance configuration.
     * @param request Built request.
     * @return OkHttp call with no total transfer timeout.
     */
    private fun newStreamingCall(config: ThirdPartySourceConfig, request: Request): Call {
        return baseClient.newBuilder()
            .connectTimeout(config.timeoutSeconds.seconds)
            .readTimeout(config.timeoutSeconds.seconds)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
            .newCall(request)
    }

    /** Maps WebDAV network failures to stable domain errors while preserving already classified protocol and authentication errors. */
    private fun mapException(error: Throwable): Throwable {
        return when (error) {
            is WebDavException -> error
            is InterruptedIOException -> WebDavException.Timeout(error)
            is IOException -> WebDavException.Network(error)
            else -> error
        }
    }

    /**
     * Validates response status and maps failures to stable error types.
     *
     * @param response HTTP response.
     * @param acceptedCodes Accepted status codes for this operation.
     */
    private fun requireSuccessful(response: Response, acceptedCodes: Set<Int>) {
        if (response.code in acceptedCodes) return
        when (response.code) {
            401, 403 -> throw WebDavException.Authentication()
            404 -> throw WebDavException.NotFound()
            in 500..599 -> throw WebDavException.Server(response.code)
            else -> throw WebDavException.Protocol(
                message = "Unexpected WebDAV status ${response.code}",
                statusCode = response.code,
            )
        }
    }

    /**
     * Reads a response body within a fixed limit so a malformed server cannot exhaust memory with a large PROPFIND response.
     *
     * @param response HTTP response.
     * @param maxBytes Maximum bytes allowed to read.
     * @return UTF-8 decoded response body.
     */
    private fun readResponseBodyLimited(response: Response, maxBytes: Int): String {
        val declaredLength = response.body.contentLength()
        if (declaredLength > maxBytes) {
            throw WebDavException.Protocol("WebDAV response exceeds the allowed size")
        }
        val output = ByteArrayOutputStream(minOf(maxBytes, declaredLength.coerceAtLeast(0L).toInt()))
        response.body.byteStream().use { input ->
            val buffer = ByteArray(RESPONSE_BUFFER_SIZE)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) {
                    throw WebDavException.Protocol("WebDAV response exceeds the allowed size")
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(StandardCharsets.UTF_8.name())
    }

    companion object {
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)
        private const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
        private const val RESPONSE_BUFFER_SIZE = 16 * 1024
        private const val MAX_PROPFIND_BYTES = 16 * 1024 * 1024
        private const val MAX_PROPFIND_RESOURCES = 10_000
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
            <d:propfind xmlns:d="DAV:"><d:prop><d:displayname/><d:resourcetype/><d:getcontentlength/><d:getetag/><d:getlastmodified/></d:prop></d:propfind>
        """

        /**
         * Safely joins a WebDAV root URL with individually encoded relative path segments.
         *
         * @param baseUrl WebDAV root URL.
         * @param pathSegments Relative path segments.
         * @return Complete HTTP URL.
         */
        fun buildUrl(baseUrl: String, pathSegments: List<String>): HttpUrl {
            val normalizedBase = if (baseUrl.endsWith('/')) baseUrl else "$baseUrl/"
            return normalizedBase.toHttpUrl().newBuilder().apply {
                pathSegments.forEach(::addPathSegment)
            }.build()
        }
    }
}
