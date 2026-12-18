package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies per-source failure isolation, release boundaries, and recovery probing on the next scan.
 */
class ThirdPartyScanSessionTest {
    // The test source for the current cycle does not contain any real account number.
    private val config = ThirdPartySourceConfig("dav", "WebDAV", ThirdPartySourceType.WEB_DAV, "https://dav/", "user")

    /**
     * When there is an authentication error in a manga distribution, the current round initiates no more than one real request to the source.
     */
    @Test
    fun stopsConcurrentAuthenticationFailuresAndRetriesNextSession() = runTest {
        val session = ThirdPartyScanSession()
        var requests = 0
        val results = (1..20).map {
            async {
                session.request<Unit>(config) {
                    requests += 1
                    Result.failure(WebDavException.Authentication())
                }
            }
        }.awaitAll()
        requests shouldBe 1
        results.all { it.isFailure } shouldBe true

        ThirdPartyScanSession().request(config) {
            requests += 1
            Result.success(Unit)
        }.isSuccess shouldBe true
        requests shouldBe 2
    }

    /**
     * Network, timeout, and server failures stop a source after two consecutive errors; resource-specific failures and successful probes reset the count.
     */
    @Test
    fun boundsTransientFailureProbesAndResetsAfterRecovery() = runTest {
        for (error in listOf(
            WebDavException.Network(IOException("offline")),
            WebDavException.Timeout(IOException("timeout")),
            WebDavException.Server(503),
            WebDavException.Protocol("rate limited", 429),
        )) {
            val session = ThirdPartyScanSession()
            var requests = 0
            repeat(20) {
                session.request<Unit>(config) {
                    requests += 1
                    Result.failure(error)
                }
            }
            requests shouldBe 2
        }
        val recovered = ThirdPartyScanSession()
        repeat(5) {
            recovered.request<Unit>(config) {
                Result.failure(WebDavException.Network(IOException()))
            }.isFailure shouldBe
                true
            recovered.request(config) { Result.success(Unit) }.isSuccess shouldBe true
        }
    }

    /**
     * The source of the failure does not affect other instances, nor does the replacement of the address or account continue the old configuration failure state.
     */
    @Test
    fun isolatesSourcesAndChangedConfigurations() = runTest {
        val session = ThirdPartyScanSession()
        session.request<Unit>(config) { Result.failure(WebDavException.Authentication()) }
        session.request(config.copy(id = "other")) { Result.success(Unit) }.isSuccess shouldBe true
        session.request(config.copy(baseUrl = "https://new/")) { Result.success(Unit) }.isSuccess shouldBe true
        session.request(config.copy(username = "new")) { Result.success(Unit) }.isSuccess shouldBe true
    }

    /**
     * An agreement error in a single directory cannot terminate the entire source and cancellation cannot consume the number of malfunctions.
     */
    @Test
    fun allowsLocalErrorsAndPropagatesCancellation() = runTest {
        val session = ThirdPartyScanSession()
        var requests = 0
        repeat(5) {
            session.request<Unit>(config) {
                requests += 1
                Result.failure(WebDavException.Protocol("folder denied", 403))
            }
        }
        requests shouldBe 5
        val started = CompletableDeferred<Unit>()
        val request = launch {
            session.request<Unit>(config) {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        request.cancelAndJoin()
        session.request(config) { Result.success(Unit) }.isSuccess shouldBe true
    }
}
