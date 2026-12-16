package com.xyoye.mihon.thirdparty.webdav

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Verifies WebDAV path construction and Multi-Status parsing rules.
 */
class WebDavClientTest {

    @Test
    fun encodesPathSegmentsAndPreservesRootDirectory() {
        WebDavClient.buildUrl(
            "https://example.invalid/root/",
            listOf("源 中文", "十罪", "第47话.cbz"),
        ).toString() shouldBe
            "https://example.invalid/root/%E6%BA%90%20%E4%B8%AD%E6%96%87/%E5%8D%81%E7%BD%AA/%E7%AC%AC47%E8%AF%9D.cbz"
    }

    /** Verifies parsing of directories, file sizes, and ETags from a namespaced response. */
    @Test
    fun parsesWebDavMultiStatusResources() {
        val resources = WebDavXmlParser.parseResources(
            """<?xml version="1.0" encoding="utf-8"?>
                <d:multistatus xmlns:d="DAV:">
                  <d:response><d:href>/root/十罪/</d:href><d:propstat><d:prop><d:displayname>十罪</d:displayname><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
                  <d:response><d:href>/root/十罪/第47话.cbz</d:href><d:propstat><d:prop><d:displayname>第47话.cbz</d:displayname><d:getcontentlength>3145728</d:getcontentlength><d:getetag>"etag-47"</d:getetag><d:getlastmodified>Wed, 16 Dec 2026 00:00:00 GMT</d:getlastmodified></d:prop></d:propstat></d:response>
                </d:multistatus>
            """.trimIndent(),
        )

        resources.size shouldBe 2
        resources[0].isDirectory shouldBe true
        resources[1].contentLength shouldBe 3_145_728L
        resources[1].etag shouldBe "\"etag-47\""
        resources[1].lastModified shouldBe "Wed, 16 Dec 2026 00:00:00 GMT"
    }

    /** Authentication of DTDs that may declare an external entity was rejected before entering the platform parser. */
    @Test
    fun rejectsResponseContainingDoctype() {
        shouldThrow<IllegalArgumentException> {
            WebDavXmlParser.parseResources(
                """<!DOCTYPE multistatus [<!ENTITY external SYSTEM "file:///etc/passwd">]><multistatus>&external;</multistatus>""",
            )
        }
    }
}
