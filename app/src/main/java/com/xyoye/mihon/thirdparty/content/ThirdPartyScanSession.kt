package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Limits source failures within one full-library scan without affecting independent details refreshes or later retries.
 */
class ThirdPartyScanSession {
    // When configuration changes, new failure counts are used and the connection address and account number cannot be contaminated with each other.
    private val sources = ConcurrentHashMap<ThirdPartySourceConfig, SourceState>()

    /**
     * The same source is detected sequentially, authentication failure ceases immediately, and the current round of requests ceases after two consecutive network or service failures.
     *
     * @param config The full instance configuration used for the current request.
     * @param request Returns failed directory request and cancels must continue to be disseminated upwards.
     * @return Original request result; stopped source return failed, caller retains cache.
     */
    suspend fun <T> request(config: ThirdPartySourceConfig, request: suspend () -> Result<T>): Result<T> {
        val state = sources.getOrPut(config) { SourceState() }
        return state.mutex.withLock {
            // Guard both threshold checks and requests so concurrent workers cannot continue using a source after it becomes unavailable.
            if (state.blocked) return@withLock Result.failure(IllegalStateException("Source unavailable in this scan"))
            val result = request()
            val error = result.exceptionOrNull()
            when {
                // Authentication errors are not usually associated with manga and the continuation of other manga in this round will not be restored.
                error is WebDavException.Authentication -> state.blocked = true
                // Allows an instant failure; stops the current round request if it continues to be time-consuming, network-connected or service is not available.
                error is WebDavException.Network || error is WebDavException.Timeout ||
                    (error is WebDavException.Server && error.statusCode >= 500) ||
                    (error is WebDavException.Protocol && error.statusCode == 429) -> {
                    state.failures += 1
                    state.blocked = state.failures >= 2
                }
                // An empty directory, a normal result, or a resource-specific protocol error still proves that the source itself is reachable.
                else -> state.failures = 0
            }
            result
        }
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/18
     * desc  : Tracks serialized probing and failure count for one source during the current scan cycle.
     */
    private class SourceState {
        // Serial detection, avoids and fails to continue to expand the number of requests.
        val mutex = Mutex()

        // Number of consecutive connections or service failures that can be restored.
        var failures = 0

        // Only stopmarks that are effective for the current cycle and the current configuration.
        var blocked = false
    }
}
