package com.xyoye.mihon.thirdparty.webdav

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Normalized information for WebDAV directory entries.
 */
data class WebDavResource(
    val href: String,
    val displayName: String,
    val isDirectory: Boolean,
    val contentLength: Long?,
    val etag: String?,
    // The last time of the service-end declaration can be protected as a version without a strong ETag.
    val lastModified: String? = null,
)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Describes the interval and resource version constraint that the WebDAV Range request must satisfy.
 */
data class WebDavRangeExpectation(
    // Request Interzone Start.
    val startInclusive: Long,
    // Request Interzone Endpoint.
    val endInclusive: Long,
    // The total length of resources recorded when opening a chapter.
    val totalLength: Long,
    // Resource version identifier for If-Range.
    val validator: WebDavResourceValidator?,
)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Stores a strong resource validator suitable for an If-Range request.
 */
sealed interface WebDavResourceValidator {
    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/16
     * desc  : Uses a strong ETag to distinguish resource versions at the same path.
     */
    data class StrongEtag(val value: String) : WebDavResourceValidator

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/16
     * desc  : Uses the last-modified timestamp to keep a reading session on one resource version when no strong ETag is available.
     */
    data class LastModified(val value: String) : WebDavResourceValidator
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Results of WebDAV connectivity and publishing-capability checks.
 */
data class WebDavCapabilities(
    val propFind: Boolean,
    val range: Boolean?,
    val move: Boolean,
    val etag: Boolean,
    val unicodePath: Boolean,
    val serverDescription: String? = null,
)

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Stable WebDAV failure categories that keep UI independent of concrete network exceptions.
 */
sealed class WebDavException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Authentication : WebDavException("WebDAV authentication failed")
    class NotFound : WebDavException("WebDAV resource not found")
    class Timeout(cause: Throwable) : WebDavException("WebDAV request timed out", cause)
    class Protocol(message: String, val statusCode: Int? = null) : WebDavException(message)

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/16
     * desc  : The server did not return the requested byte range.
     */
    class RangeUnsupported(val statusCode: Int? = null) : WebDavException("WebDAV server does not support byte ranges")

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/16
     * desc  : The remote resource changed during the current reading session.
     */
    class ResourceChanged(val statusCode: Int? = null) : WebDavException("WebDAV resource changed during reading")

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/16
     * desc  : The range response status, interval, encoding, or body length does not match the request.
     */
    class InvalidRangeResponse(message: String, val statusCode: Int? = null) : WebDavException(message)
    class Server(val statusCode: Int) : WebDavException("WebDAV server returned $statusCode")
    class Network(cause: Throwable) : WebDavException("WebDAV network request failed", cause)
}
