package com.xyoye.mihon.thirdparty.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/09
 * @desc Verifies timeout rules for remote chapter initial-open budgets and normal page requests.
 */
class RemoteReadTimeoutPolicyTest {

    /** Validation start-up phase is limited to the remaining total budget requested by Range. */
    @Test
    fun usesRemainingBudgetDuringInitialOpenAndFailsWhenExhausted() {
        var nowNanos = 0L
        val policy = RemoteReadTimeoutPolicy(10) { nowNanos }

        assertEquals(10, policy.requestTimeoutSeconds())
        nowNanos = 9_100_000_000L
        assertEquals(1, policy.requestTimeoutSeconds())
        nowNanos = 10_000_000_000L
        assertThrows(IOException::class.java) { policy.requestTimeoutSeconds() }
    }

    /** The single request to restore the case configuration after validation has been successful is timed out. */
    @Test
    fun removesFixedDeadlineAfterInitialOpenCompletes() {
        var nowNanos = 0L
        val policy = RemoteReadTimeoutPolicy(10) { nowNanos }

        policy.completeOpening()
        nowNanos = 60_000_000_000L

        assertEquals(10, policy.requestTimeoutSeconds())
    }
}
