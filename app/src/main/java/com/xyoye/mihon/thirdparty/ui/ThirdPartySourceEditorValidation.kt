package com.xyoye.mihon.thirdparty.ui

import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import dev.icerock.moko.resources.StringResource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.i18n.MR
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Stores localized field-validation results shared by the third-party source editor and tests.
 */
internal data class SourceEditorErrors(
    // Validation hint for source name.
    val name: StringResource?,
    // Checktip to root address.
    val baseUrl: StringResource?,
    // Checktip for username.
    val username: StringResource?,
    // Timeout validation error shown by the connection check.
    val timeout: StringResource?,
) {
    // The configuration to be saved or tested can only be constructed after all fields have been passed.
    val isValid: Boolean get() = name == null && baseUrl == null && username == null && timeout == null
}

/**
 * Validate mandatory information, HTTP(S) root address and timeout range, without modifying user input or reading passwords.
 *
 * @param name Source Name.
 * @param baseUrl WebDAV Root Address.
 * @param username Username.
 * @param timeout Timeout seconds string.
 * @return Error hints for each field; the adopted field is null.
 */
internal fun validateSourceEditor(
    name: String,
    baseUrl: String,
    username: String,
    timeout: String,
): SourceEditorErrors {
    val timeoutValue = timeout.toIntOrNull()
    return SourceEditorErrors(
        name = MR.strings.xyoye_source_field_required.takeIf { name.isBlank() },
        baseUrl = when {
            // An empty address is separated from a form error hint to avoid letting users guess why the buttons are disabled.
            baseUrl.isBlank() -> MR.strings.xyoye_source_field_required
            // OkHttp only accepts HTTP(S) URLs that can be used for actual requests.
            baseUrl.trim().toHttpUrlOrNull() == null -> MR.strings.xyoye_source_url_invalid
            else -> null
        },
        username = MR.strings.xyoye_source_field_required.takeIf { username.isBlank() },
        timeout = MR.strings.xyoye_source_timeout_invalid.takeIf {
            timeoutValue == null || timeoutValue !in
                ThirdPartySourceConfig.MIN_TIMEOUT_SECONDS..ThirdPartySourceConfig.MAX_TIMEOUT_SECONDS
        },
    )
}

/**
 * Convert connection test anomalies to actionable tips without exposure to unusual names, addresses or authentication information.
 *
 * @param error An anomaly that failed this test.
 * @return Corresponding reasons for failure to localize.
 */
internal fun sourceConnectionErrorResource(error: Throwable?): StringResource {
    val causes = generateSequence(error) { it.cause }.toList()
    return when {
        // Priority is given to maintaining the identified business error on the protocol layer and is not overtaken by the bottom.
        causes.any { it is WebDavException.Authentication } -> MR.strings.xyoye_source_test_authentication_failed
        causes.any { it is WebDavException.NotFound } -> MR.strings.xyoye_source_test_not_found
        causes.any { it is WebDavException.Server } -> MR.strings.xyoye_source_test_server_failed
        causes.any { it is WebDavException.Timeout || it is InterruptedIOException } ->
            MR.strings.xyoye_source_test_timeout
        causes.any { it is UnknownHostException } -> MR.strings.xyoye_source_test_host_failed
        causes.any { it is SSLException } -> MR.strings.xyoye_source_test_tls_failed
        causes.any { it is WebDavException.Protocol } -> MR.strings.xyoye_source_test_protocol_failed
        // Keep utility and URL validation errors classified so retry guidance remains actionable.
        else -> MR.strings.xyoye_source_test_network_failed
    }
}
