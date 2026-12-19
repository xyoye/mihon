package com.xyoye.mihon.app

import eu.kanade.tachiyomi.data.updater.AppUpdateChecker
import eu.kanade.tachiyomi.data.updater.GITHUB_REPO
import eu.kanade.tachiyomi.data.updater.RELEASE_URL
import io.kotest.matchers.shouldBe
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.release.interactor.GetApplicationRelease

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies that neither automatic nor direct update checks contact the upstream update service.
 */
class ForkUpdatePolicyTest {
    /** When auto-update closes, neither ordinary nor mandatory checks can initiate a remote request. */
    @Test
    fun disabledUpdaterNeverCallsReleaseService() = runTest {
        val releases = mockk<GetApplicationRelease>()
        val checker = AppUpdateChecker(releases)
        checker.checkForUpdate() shouldBe GetApplicationRelease.Result.NoNewUpdate
        checker.checkForUpdate(forceCheck = true) shouldBe GetApplicationRelease.Result.NoNewUpdate
        coVerify(exactly = 0) { releases.await(any()) }
    }

    /** Verifies that About-page release links and update checks use the fork repository rather than a nonexistent upstream fork build. */
    @Test
    fun projectLinksStayWithinForkRepository() {
        GITHUB_REPO shouldBe "xyoye/mihonx"
        RELEASE_URL shouldBe "https://github.com/xyoye/mihonx/releases"
        ForkBuildInfo.upstreamReleaseUrl shouldBe "https://github.com/mihonapp/mihon/releases/tag/v0.21.3"
    }
}
