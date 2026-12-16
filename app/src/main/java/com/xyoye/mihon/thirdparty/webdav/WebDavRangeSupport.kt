package com.xyoye.mihon.thirdparty.webdav

import okhttp3.Request
import okhttp3.Response
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Builds and validates WebDAV range requests so changed resources or invalid ranges never reach archive parsing.
 */
internal object WebDavRangeSupport {
    // Fontent-Range must give the identified starting position and total resource length.
    private val contentRangePattern = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)

    /**
     * Restricted request for remote resource snapshot creation.
     *
     * @param resource Remote resource snapshots obtained when opening a chapter.
     * @param startInclusive Request starting point.
     * @param endInclusive Request Endpoint.
     * @return May be used for both the request header and the constraint to respond to the check.
     */
    fun expectation(
        resource: WebDavResource,
        startInclusive: Long,
        endInclusive: Long,
    ): WebDavRangeExpectation {
        val totalLength = requireNotNull(resource.contentLength) { "Missing WebDAV content length" }
        require(startInclusive >= 0L && endInclusive >= startInclusive && endInclusive < totalLength)
        return WebDavRangeExpectation(
            startInclusive = startInclusive,
            endInclusive = endInclusive,
            totalLength = totalLength,
            validator = selectValidator(resource),
        )
    }

    /**
     * Request the addition of a proscription code and resource version header for Range.
     *
     * @param builder Request Constructor to be supplemented.
     * @param expectation This request is binding.
     * @return Original request for a tectonic.
     */
    fun applyRequestHeaders(
        builder: Request.Builder,
        expectation: WebDavRangeExpectation,
    ): Request.Builder {
        builder
            .header("Range", "bytes=${expectation.startInclusive}-${expectation.endInclusive}")
            .header("Accept-Encoding", "identity")
        expectation.validator?.let { validator ->
            builder.header(
                "If-Range",
                when (validator) {
                    is WebDavResourceValidator.StrongEtag -> validator.value
                    is WebDavResourceValidator.LastModified -> validator.value
                },
            )
        }
        return builder
    }

    /**
     * Validate Range Response Status, Interval, Encoding, Resource Version and Declaration Length.
     *
     * @param response HTTP Response.
     * @param expectation This request is binding.
     * @return Number of bytes expected to respond.
     */
    fun validateResponse(
        response: Response,
        expectation: WebDavRangeExpectation,
    ): Long {
        when (response.code) {
            // If-Range ' s mismatches degrade into complete responses and must be considered to have changed resources.
            200 -> if (expectation.validator != null) {
                throw WebDavException.ResourceChanged(response.code)
            } else {
                throw WebDavException.RangeUnsupported(response.code)
            }

            // The requested area is constructed on the basis of a known total length and is still not satisfactory to indicate that the remote snapshot is no longer valid.
            416 -> throw WebDavException.ResourceChanged(response.code)
            401, 403 -> throw WebDavException.Authentication()
            404 -> throw WebDavException.NotFound()
            in 500..599 -> throw WebDavException.Server(response.code)
            206 -> Unit
            else -> throw WebDavException.InvalidRangeResponse(
                message = "Unexpected WebDAV range status ${response.code}",
                statusCode = response.code,
            )
        }

        val contentEncoding = response.header("Content-Encoding")
        if (contentEncoding != null && !contentEncoding.equals("identity", ignoreCase = true)) {
            throw WebDavException.InvalidRangeResponse("Unexpected WebDAV content encoding: $contentEncoding")
        }

        val contentRange = response.header("Content-Range")
            ?: throw WebDavException.InvalidRangeResponse("Missing WebDAV Content-Range")
        val match = contentRangePattern.matchEntire(contentRange.trim())
            ?: throw WebDavException.InvalidRangeResponse("Invalid WebDAV Content-Range: $contentRange")
        val actualStart = match.groupValues[1].toLongOrNull()
        val actualEnd = match.groupValues[2].toLongOrNull()
        val actualTotal = match.groupValues[3].toLongOrNull()
        if (
            actualStart != expectation.startInclusive ||
            actualEnd != expectation.endInclusive ||
            actualTotal != expectation.totalLength
        ) {
            throw WebDavException.ResourceChanged(response.code)
        }

        validateResponseValidator(response, expectation.validator)
        val expectedLength = Math.addExact(expectation.endInclusive - expectation.startInclusive, 1L)
        val declaredLength = response.body.contentLength()
        if (declaredLength >= 0L && declaredLength != expectedLength) {
            throw WebDavException.InvalidRangeResponse(
                "Unexpected WebDAV range length: $declaredLength != $expectedLength",
            )
        }
        return expectedLength
    }

    /** Select the verification identifier from the resource attribute that meets the If-Range requirements. */
    private fun selectValidator(resource: WebDavResource): WebDavResourceValidator? {
        val etag = resource.etag?.trim()
        if (
            etag != null &&
            !etag.startsWith("W/", ignoreCase = true) &&
            etag.length >= 2 &&
            etag.startsWith('"') &&
            etag.endsWith('"')
        ) {
            // Weak ETag cannot be used in If-Range, but only a strong ETag with full quote marks can protect the bytes.
            return WebDavResourceValidator.StrongEtag(etag)
        }
        val lastModified = resource.lastModified?.trim()?.takeIf { value -> parseHttpDate(value) != null }
        return lastModified?.let(WebDavResourceValidator::LastModified)
    }

    /** Verifies that the server's resource validator still satisfies the request. */
    private fun validateResponseValidator(
        response: Response,
        validator: WebDavResourceValidator?,
    ) {
        when (validator) {
            is WebDavResourceValidator.StrongEtag -> {
                val responseEtag = response.header("ETag") ?: return
                if (responseEtag.trim() != validator.value) throw WebDavException.ResourceChanged(response.code)
            }

            is WebDavResourceValidator.LastModified -> {
                val responseLastModified = response.header("Last-Modified") ?: return
                val expectedTime = parseHttpDate(validator.value)
                val responseTime = parseHttpDate(responseLastModified.trim())
                if (expectedTime == null || responseTime != expectedTime) {
                    throw WebDavException.ResourceChanged(response.code)
                }
            }

            null -> Unit
        }
    }

    /**
     * Parsing RFC 1123 time that can be handed over to If-Range.
     *
     * @param value HTTP date to be parsed.
     * @return Corresponds to the time point; returns null when the format is not working.
     */
    private fun parseHttpDate(value: String): Instant? {
        return runCatching {
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        }.getOrNull()
    }
}
