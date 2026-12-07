package com.xyoye.mihon.thirdparty.content

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Verifies cross-block reads and reuse of cached remote archive blocks.
 */
class RemoteRangeBlockCacheTest {

    /** Verifies that repeated reads in the same block issue only one server request. */
    @Test
    fun reusesCachedBlockForRepeatedReads() = runTest {
        val content = ByteArray(512 * 1024) { (it % 251).toByte() }
        var requestCount = 0
        val cache = RemoteRangeBlockCache(content.size.toLong()) { start, end ->
            requestCount++
            content.copyOfRange(start.toInt(), end.toInt() + 1)
        }

        assertArrayEquals(content.copyOfRange(10, 110), cache.read(10, 100))
        assertArrayEquals(content.copyOfRange(100, 200), cache.read(100, 100))
        assertEquals(1, requestCount)
    }

    /** Verifies that cross-block reads concatenate data at the correct original offsets. */
    @Test
    fun joinsReadsAcrossBlocksCorrectly() = runTest {
        val content = ByteArray(512 * 1024) { (it % 239).toByte() }
        val cache = RemoteRangeBlockCache(content.size.toLong()) { start, end ->
            content.copyOfRange(start.toInt(), end.toInt() + 1)
        }
        val start = 256 * 1024 - 50

        assertArrayEquals(content.copyOfRange(start, start + 100), cache.read(start.toLong(), 100))
    }
}
