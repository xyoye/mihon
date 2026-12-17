package com.xyoye.mihon.thirdparty.ui

import com.xyoye.mihon.thirdparty.webdav.WebDavException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.i18n.MR
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies that editor validation blocks invalid configuration and preserves connection-failure details.
 */
class ThirdPartySourceEditorValidationTest {
    /**
     * Accepts the HTTP(S) address that is actually supported by the request, including port, Chinese directory and input endspace.
     */
    @Test
    fun acceptsUsableHttpAddresses() {
        listOf("http://192.168.1.2:5005/root", " https://example.com/漫画/ ").forEach { url ->
            assertTrue(validateSourceEditor("来源", url, "user", "10").isValid)
        }
    }

    /**
     * Rejection of non-HTTP(S), lack of protocols and uninterpretable addresses to avoid misreporting at the request stage.
     */
    @Test
    fun rejectsUnusableAddresses() {
        listOf("example.com", "ftp://example.com/", "https://", "not a url").forEach { url ->
            assertEquals(MR.strings.xyoye_source_url_invalid, validateSourceEditor("来源", url, "user", "10").baseUrl)
        }
    }

    /**
     * Returns all missing-field errors together so submission can focus each field, while keeping timeout validation separate from required-field errors.
     */
    @Test
    fun reportsErrorsForEachMissingField() {
        val errors = validateSourceEditor(" ", "", "\t", "")
        assertFalse(errors.isValid)
        assertEquals(MR.strings.xyoye_source_field_required, errors.name)
        assertEquals(MR.strings.xyoye_source_field_required, errors.baseUrl)
        assertEquals(MR.strings.xyoye_source_field_required, errors.username)
        assertEquals(MR.strings.xyoye_source_timeout_invalid, errors.timeout)
    }

    /**
     * Accepts the upper-and-down boundary over time, rejects cross-border, non-integer and overflow inputs, and cannot automatically be converted to boundary values.
     */
    @Test
    fun validatesTimeoutWithoutClamping() {
        listOf("3", "120").forEach { timeout ->
            assertTrue(validateSourceEditor("来源", "https://example.com", "user", timeout).isValid)
        }
        listOf("2", "121", "0", "-1", "3.5", "999999999999999", "abc").forEach { timeout ->
            assertEquals(
                MR.strings.xyoye_source_timeout_invalid,
                validateSourceEditor("来源", "https://example.com", "user", timeout).timeout,
            )
        }
    }

    /**
     * Reasons for which errors have been identified and retained for the user after packaging, such as authentication and path.
     */
    @Test
    fun preservesClassifiedConnectionFailures() {
        assertEquals(
            MR.strings.xyoye_source_test_authentication_failed,
            sourceConnectionErrorResource(IOException(WebDavException.Authentication())),
        )
        assertEquals(MR.strings.xyoye_source_test_not_found, sourceConnectionErrorResource(WebDavException.NotFound()))
        assertEquals(
            MR.strings.xyoye_source_test_server_failed,
            sourceConnectionErrorResource(WebDavException.Server(503)),
        )
        assertEquals(
            MR.strings.xyoye_source_test_protocol_failed,
            sourceConnectionErrorResource(WebDavException.Protocol("test", 405)),
        )
    }

    /**
     * Recursively identify the reasons for network failure and do not show the bottom anomaly name directly to the user.
     */
    @Test
    fun explainsUnderlyingNetworkFailures() {
        assertEquals(
            MR.strings.xyoye_source_test_timeout,
            sourceConnectionErrorResource(WebDavException.Timeout(SocketTimeoutException())),
        )
        assertEquals(
            MR.strings.xyoye_source_test_host_failed,
            sourceConnectionErrorResource(WebDavException.Network(UnknownHostException())),
        )
        assertEquals(
            MR.strings.xyoye_source_test_tls_failed,
            sourceConnectionErrorResource(WebDavException.Network(SSLHandshakeException("test"))),
        )
        assertEquals(MR.strings.xyoye_source_test_network_failed, sourceConnectionErrorResource(null))
    }
}
