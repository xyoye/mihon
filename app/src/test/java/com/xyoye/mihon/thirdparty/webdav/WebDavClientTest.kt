package com.xyoye.mihon.thirdparty.webdav

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WebDavClientTest {

    @Test
    fun encodesPathSegmentsAndPreservesRootDirectory() {
        WebDavClient.buildUrl(
            "https://example.invalid/root/",
            listOf("源 中文", "十罪", "第47话.cbz"),
        ).toString() shouldBe "https://example.invalid/root/%E6%BA%90%20%E4%B8%AD%E6%96%87/%E5%8D%81%E7%BD%AA/%E7%AC%AC47%E8%AF%9D.cbz"
    }
}
