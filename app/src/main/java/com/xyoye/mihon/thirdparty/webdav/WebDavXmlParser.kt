package com.xyoye.mihon.thirdparty.webdav

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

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
        // Android's own DOM does not support a uniform DTD disablement, pre-interception to avoid infusion by an external entity.
        require(!xml.contains("<!DOCTYPE", ignoreCase = true)) {
            "WebDAV XML responses must not contain a DOCTYPE"
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val responses = document.getElementsByTagNameNS("*", "response")
        return buildList {
            for (index in 0 until responses.length) {
                val response = responses.item(index) as? Element ?: continue
                MutableResource(
                    href = response.textOf("href"),
                    displayName = response.textOf("displayname"),
                    isDirectory = response.getElementsByTagNameNS("*", "collection").length > 0,
                    contentLength = response.textOf("getcontentlength").toLongOrNull(),
                    etag = response.textOf("getetag").ifEmpty { null },
                    lastModified = response.textOf("getlastmodified").ifEmpty { null },
                ).toResource()?.let(::add)
            }
        }
    }

    /** Returns the first text content in the current element that specifies the local name. */
    private fun Element.textOf(localName: String): String {
        return getElementsByTagNameNS("*", localName).item(0)?.textContent?.trim().orEmpty()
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
        var lastModified: String? = null,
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
                lastModified = lastModified,
            )
        }
    }
}
