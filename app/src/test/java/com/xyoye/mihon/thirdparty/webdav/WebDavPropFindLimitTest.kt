package com.xyoye.mihon.thirdparty.webdav

import com.xyoye.mihon.thirdparty.config.ThirdPartyCredentialStore
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.assertions.throwables.shouldThrow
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
 * desc  : Verifies the PROPFIND safety limit for file and directory resources.
 */
class WebDavPropFindLimitTest {
    // Each test uses a stand-alone serviceend to avoid requesting queues and connection status influencing each other.
    private val server = MockWebServer()

    /** Release the listening port and connection after the test has been completed. */
    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    /** A service should be rejected before parsing a text that is too large. */
    @Test
    fun rejectsPropfindBodyAboveLimit() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(207)
                .setBody(EMPTY_MULTI_STATUS)
                .setHeader("Content-Length", MAX_BODY_BYTES + 1),
        )

        shouldThrow<WebDavException.Protocol> {
            createClient().propFind(config(), emptyList(), depth = 1)
        }
    }

    /** Verifies that exceeding the per-directory resource limit returns a deterministic protocol error. */
    @Test
    fun rejectsPropfindResourceCountAboveLimit() = runTest {
        val body = buildString {
            append("<d:multistatus xmlns:d=\"DAV:\">")
            repeat(MAX_RESOURCES + 1) { index ->
                append("<d:response><d:href>/root/")
                append(index)
                append("</d:href><d:propstat><d:prop><d:displayname>")
                append(index)
                append("</d:displayname></d:prop></d:propstat></d:response>")
            }
            append("</d:multistatus>")
        }
        server.enqueue(MockResponse().setResponseCode(207).setBody(body))

        shouldThrow<WebDavException.Protocol> {
            createClient().propFind(config(), emptyList(), depth = 1)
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

    companion object {
        private const val MAX_BODY_BYTES = 16 * 1024 * 1024
        private const val MAX_RESOURCES = 10_000
        private const val EMPTY_MULTI_STATUS = "<d:multistatus xmlns:d=\"DAV:\"/>"
    }
}
