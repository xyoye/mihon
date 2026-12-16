package com.xyoye.mihon.thirdparty.webdav

import com.xyoye.mihon.thirdparty.config.ThirdPartyCredentialStore
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Verifies WebDAV range headers, intervals, and resource-version protection over real HTTP requests.
 */
class WebDavRangeRequestTest {
    // Each test uses a stand-alone serviceend to avoid requesting queues and connection status influencing each other.
    private val server = MockWebServer()

    /** Release the listening port and connection after the test has been completed. */
    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    /** The correct area should be returned to the body of text and carried with identity, Range and strong ETag. */
    @Test
    fun validRangeRequestIncludesVersionProtectionAndReturnsBody() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-5/10")
                .setHeader("ETag", "\"version-1\"")
                .setBody("2345"),
        )
        val client = createClient()
        val expectation = WebDavRangeSupport.expectation(resource(etag = "\"version-1\""), 2L, 5L)

        client.readRange(config(), listOf("chapter.cbz"), expectation).decodeToString() shouldBe "2345"

        val request = server.takeRequest()
        request.getHeader("Range") shouldBe "bytes=2-5"
        request.getHeader("Accept-Encoding") shouldBe "identity"
        request.getHeader("If-Range") shouldBe "\"version-1\""
    }

    /** The full resource stream should return directly to the body of the text without adding the Range request header. */
    @Test
    fun readsFullContentWithoutRangeHeader() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("image-content"))

        val content = createClient().openContentStream(
            config(),
            listOf("chapter", "001.webp"),
            expectedLength = 13L,
        ).use { it.readBytes().decodeToString() }

        content shouldBe "image-content"
        server.takeRequest().getHeader("Range") shouldBe null
    }

    /** The PPROPFIND length should not be read when it is inconsistent with the full response statement. */
    @Test
    fun rejectsFullContentStreamWhenLengthChanges() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("changed"))

        shouldThrow<WebDavException.Protocol> {
            createClient().openContentStream(
                config(),
                listOf("chapter", "001.webp"),
                expectedLength = 13L,
            ).use { it.readBytes() }
        }
    }

    /** The same length but the response from the starting error cannot enter the archive parsing. */
    @Test
    fun identifiesResourceChangeWhenRangeIsMisaligned() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 3-6/10")
                .setBody("3456"),
        )

        shouldThrow<WebDavException.ResourceChanged> {
            createClient().readRange(
                config(),
                listOf("chapter.cbz"),
                WebDavRangeSupport.expectation(resource(), 2L, 5L),
            )
        }
    }

    /** The lack of 206 responses for Concent-Range cannot enter the archive parsing. */
    @Test
    fun rejectsResponseWithoutContentRange() = runTest {
        server.enqueue(MockResponse().setResponseCode(206).setBody("2345"))

        shouldThrow<WebDavException.InvalidRangeResponse> {
            createClient().readRange(
                config(),
                listOf("chapter.cbz"),
                WebDavRangeSupport.expectation(resource(), 2L, 5L),
            )
        }
    }

    /** Any discrepancy between the starting point, end point or total length should be recognized as a resource change. */
    @Test
    fun identifiesResourceChangeWhenAnyRangeBoundaryDiffers() = runTest {
        listOf("bytes 3-5/10", "bytes 2-6/10", "bytes 2-5/11").forEach { contentRange ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", contentRange)
                    .setBody("2345"),
            )
            shouldThrow<WebDavException.ResourceChanged> {
                createClient().readRange(
                    config(),
                    listOf("chapter.cbz"),
                    WebDavRangeSupport.expectation(resource(), 2L, 5L),
                )
            }
        }
    }

    /** Responds are rejected before reading when shorter than the declared range. */
    @Test
    fun rejectsRangeResponseWithShortBody() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-5/10")
                .setBody("234"),
        )

        shouldThrow<WebDavException.InvalidRangeResponse> {
            createClient().readRange(
                config(),
                listOf("chapter.cbz"),
                WebDavRangeSupport.expectation(resource(), 2L, 5L),
            )
        }
    }

    /** Responds should be rejected before reading longer than the declared area. */
    @Test
    fun rejectsRangeResponseWithLongBody() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-5/10")
                .setBody("23456"),
        )

        shouldThrow<WebDavException.InvalidRangeResponse> {
            createClient().readRange(
                config(),
                listOf("chapter.cbz"),
                WebDavRangeSupport.expectation(resource(), 2L, 5L),
            )
        }
    }

    /** Resource changes should be clearly reported when the If-Range mismatched returns to the full text. */
    @Test
    fun identifiesResourceChangeWhenIfRangeReturnsFullContent() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("0123456789"))

        shouldThrow<WebDavException.ResourceChanged> {
            createClient().readRange(
                config(),
                listOf("chapter.cbz"),
                WebDavRangeSupport.expectation(resource(etag = "\"version-1\""), 2L, 5L),
            )
        }
    }

    /** The resource changes should be recognized as if the area within a known range was still returned to 416. */
    @Test
    fun identifiesResourceChangeWhenValidRangeReturns416() = runTest {
        server.enqueue(MockResponse().setResponseCode(416))

        shouldThrow<WebDavException.ResourceChanged> {
            createClient().readRange(
                config(),
                listOf("chapter.cbz"),
                WebDavRangeSupport.expectation(resource(), 2L, 5L),
            )
        }
    }

    /** Weak ETag is not available for If-Range and should revert to the legal last time of modification. */
    @Test
    fun usesLastModifiedWhenEtagIsWeak() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-5/10")
                .setHeader("Last-Modified", "Wed, 16 Dec 2026 00:00:00 +0000")
                .setBody("2345"),
        )
        val lastModified = "Wed, 16 Dec 2026 00:00:00 GMT"
        val expectation = WebDavRangeSupport.expectation(
            resource(etag = "W/\"version-1\"", lastModified = lastModified),
            2L,
            5L,
        )

        createClient().readRange(config(), listOf("chapter.cbz"), expectation)

        server.takeRequest().getHeader("If-Range") shouldBe lastModified
    }

    /** If you are weak ETag and do not generate If-Range without a valid final modification time. */
    @Test
    fun doesNotUseWeakEtagForRangeValidation() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-5/10")
                .setBody("2345"),
        )
        val expectation = WebDavRangeSupport.expectation(
            resource(etag = "W/\"version-1\"", lastModified = "invalid-date"),
            2L,
            5L,
        )

        createClient().readRange(config(), listOf("chapter.cbz"), expectation)

        server.takeRequest().getHeader("If-Range") shouldBe null
    }

    /** The non-identity content encoding changes the byte synonym and must be rejected. */
    @Test
    fun rejectsRangeResponseWithContentEncoding() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-5/10")
                .setHeader("Content-Encoding", "gzip")
                .setBody("2345"),
        )

        shouldThrow<WebDavException.InvalidRangeResponse> {
            createClient().readRange(
                config(),
                listOf("chapter.cbz"),
                WebDavRangeSupport.expectation(resource(), 2L, 5L),
            )
        }
    }

    /** Creates a WebDAV client that uses a test HTTP client without authentication information. */
    private fun createClient(): WebDavClient {
        val networkHelper = mockk<NetworkHelper> {
            every { client } returns OkHttpClient()
        }
        val credentialStore = mockk<ThirdPartyCredentialStore> {
            every { getPassword(any()) } returns null
        }
        return WebDavClient(networkHelper, credentialStore)
    }

    /** Creates a third-party source configuration pointing to the test server. */
    private fun config(): ThirdPartySourceConfig {
        return ThirdPartySourceConfig(
            id = "webdav",
            name = "WebDAV",
            type = ThirdPartySourceType.WEB_DAV,
            baseUrl = server.url("/root/").toString(),
            username = "develop",
        )
    }

    /** Creates a remote resource snapshot of a fixed total length. */
    private fun resource(
        etag: String? = null,
        lastModified: String? = null,
    ): WebDavResource {
        return WebDavResource(
            href = "/root/chapter.cbz",
            displayName = "chapter.cbz",
            isDirectory = false,
            contentLength = 10L,
            etag = etag,
            lastModified = lastModified,
        )
    }
}
