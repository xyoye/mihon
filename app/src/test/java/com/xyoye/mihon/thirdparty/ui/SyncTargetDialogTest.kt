package com.xyoye.mihon.thirdparty.ui

import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/08
 * desc  : Verifies pending chapter counts and default target selection in the sync dialog.
 */
class SyncTargetDialogTest {

    /** Only missing chapters in third-party sources are counted when verifying that they are not covered. */
    @Test
    fun countsOnlyMissingChaptersWhenSomeAlreadyExist() {
        pendingChapterCount(
            chapterIds = setOf(1L, 2L, 3L),
            matchedChapterIds = setOf(1L),
            overwriteExisting = false,
        ) shouldBe 2
    }

    /** All selected chapters are associated with synchronisation after validating the opening overlay. */
    @Test
    fun countsAllChaptersWhenOverwriteIsEnabled() {
        pendingChapterCount(
            chapterIds = setOf(1L, 2L, 3L),
            matchedChapterIds = setOf(1L, 2L, 3L),
            overwriteExisting = true,
        ) shouldBe 3
    }

    /** Verifies that the first instance is not selected by default when it has no chapters to sync. */
    @Test
    fun doesNotSelectSourceByDefaultWhenAllChaptersExist() {
        val instance = instance("dav-1")

        defaultSyncTargetIds(
            instances = listOf(instance),
            chapterIds = setOf(1L, 2L),
            matchedChapterIdsBySourceId = mapOf(instance.id to setOf(1L, 2L)),
        ) shouldBe emptySet()
    }

    /** Creates a minimum third-party instance configuration for testing. */
    private fun instance(id: String): ThirdPartySourceConfig {
        return ThirdPartySourceConfig(
            id = id,
            name = "WebDAV",
            type = ThirdPartySourceType.WEB_DAV,
            baseUrl = "http://example.invalid/root/",
            username = "tester",
        )
    }
}
