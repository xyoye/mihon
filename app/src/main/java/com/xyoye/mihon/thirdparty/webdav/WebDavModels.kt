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
)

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
    class Server(val statusCode: Int) : WebDavException("WebDAV server returned $statusCode")
    class Network(cause: Throwable) : WebDavException("WebDAV network request failed", cause)
}
