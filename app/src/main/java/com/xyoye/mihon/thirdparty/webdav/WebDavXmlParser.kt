package com.xyoye.mihon.thirdparty.webdav

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Parses resource metadata from a WebDAV Multi-Status response.
 */
object WebDavXmlParser {

    /**
     * Parsing the list of resources returned by PROPFIND.
     *
     * @param xml WebDAV XML Response.
     * @return Normalized Resource List.
     */
    fun parseResources(xml: String): List<WebDavResource> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(StringReader(xml))
        }
        val resources = mutableListOf<WebDavResource>()
        var current: MutableResource? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name.lowercase()) {
                    "response" -> current = MutableResource()
                    "href" -> current?.href = parser.nextText().trim()
                    "displayname" -> current?.displayName = parser.nextText().trim()
                    "getcontentlength" -> current?.contentLength = parser.nextText().trim().toLongOrNull()
                    "getetag" -> current?.etag = parser.nextText().trim().ifEmpty { null }
                    "collection" -> current?.isDirectory = true
                }
            } else if (event == XmlPullParser.END_TAG && parser.name.equals("response", ignoreCase = true)) {
                current?.toResource()?.let(resources::add)
                current = null
            }
            event = parser.next()
        }
        return resources
    }

    /**
     * @author xyoye1997@outlook.com
     * @time 2026/12/07
     * @desc Interval resolution for Multi-Status individual response.
     */
    private data class MutableResource(
        var href: String = "",
        var displayName: String = "",
        var isDirectory: Boolean = false,
        var contentLength: Long? = null,
        var etag: String? = null,
    ) {
        /**
         * Converts to read-only resource models.
         *
         * @return Href returns the resource when it is valid, otherwise returns null.
         */
        fun toResource(): WebDavResource? {
            if (href.isBlank()) return null
            return WebDavResource(
                href = href,
                displayName = displayName.ifBlank { href.trimEnd('/').substringAfterLast('/') },
                isDirectory = isDirectory,
                contentLength = contentLength,
                etag = etag,
            )
        }
    }
}
