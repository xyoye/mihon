package com.xyoye.mihon.archive

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import mihon.core.archive.ArchiveReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Exercises libarchive JNI on a device, including concurrent mapping cleanup and real archive streams.
 */
@RunWith(AndroidJUnit4::class)
class ArchiveReaderLifecycleTest {
    /** Multiple streams that have been opened after a reader closes are still readable and the creation of new streams is prohibited. */
    @Test
    fun openStreamsSurviveReaderClose() = withArchive { reader, bytes ->
        val first = checkNotNull(reader.getInputStream("first.bin"))
        val second = checkNotNull(reader.getInputStream("second.bin"))
        reader.close()
        reader.close()
        assertNull(reader.getInputStream("first.bin"))
        first.use { assertArrayEquals(bytes, it.readBytes()) }
        second.use { assertArrayEquals(bytes, it.readBytes()) }
    }

    /** A separate lease is held throughout the process, and even the recovery chapter in the process does not allow native access to the invalid map. */
    @Test
    fun entryTraversalSurvivesReaderClose() = withArchive { reader, _ ->
        reader.useEntries { entries ->
            val iterator = entries.iterator()
            assertTrue(iterator.hasNext())
            iterator.next()
            reader.close()
            assertTrue(iterator.hasNext())
            assertEquals("second.bin", iterator.next().name)
        }
        assertThrows(IOException::class.java) { reader.useEntries { it.toList() } }
    }

    /** When multiple images are read in competition with chapter recovery, all text must remain complete. */
    @Test
    fun concurrentPageReadsRemainValidDuringRecycle() = withArchive { reader, bytes ->
        val executor = Executors.newFixedThreadPool(4)
        val streams = List(4) { checkNotNull(reader.getInputStream("first.bin")) }
        val start = CountDownLatch(1)
        val started = CountDownLatch(4)
        try {
            val tasks = streams.map { stream ->
                executor.submit {
                    stream.use {
                        assertEquals(bytes[0].toInt() and 0xff, it.read())
                        started.countDown()
                        assertTrue(start.await(10, TimeUnit.SECONDS))
                        assertArrayEquals(bytes.copyOfRange(1, bytes.size), it.readBytes())
                    }
                }
            }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            reader.close()
            start.countDown()
            tasks.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            executor.shutdownNow()
            streams.forEach { it.close() }
        }
    }

    /** Verifies that a native handle can be closed repeatedly and rejects reads with IOException afterward. */
    @Test
    fun streamCloseIsSafeDuringNativeReads() = withArchive { reader, _ ->
        val executor = Executors.newSingleThreadExecutor()
        try {
            repeat(50) {
                val stream = checkNotNull(reader.getInputStream("first.bin"))
                val started = CountDownLatch(1)
                val task = executor.submit {
                    val buffer = ByteArray(127)
                    try {
                        started.countDown()
                        while (stream.read(buffer) >= 0) {
                            // Keep reading until EOF or another thread closes the input stream.
                        }
                    } catch (_: IOException) {
                        // Readers competing with the closure exit as input flow agreed and cannot access the released JNI handle.
                    }
                }
                assertTrue(started.await(10, TimeUnit.SECONDS))
                stream.close()
                task.get(15, TimeUnit.SECONDS)
                assertThrows(IOException::class.java) { stream.read() }
                stream.close()
            }
        } finally {
            executor.shutdownNow()
        }
    }

    /** A line break that is cancelled by the program should terminate the next reading and closes still allows the normal release of the native resource. */
    @Test
    fun interruptedReadStopsBeforeEnteringNative() = withArchive { reader, _ ->
        checkNotNull(reader.getInputStream("first.bin")).use { stream ->
            Thread.currentThread().interrupt()
            try {
                assertThrows(InterruptedIOException::class.java) { stream.read() }
            } finally {
                // Only the interruption of the active settings of the test will be cleared and not the state will be brought into the follow-up test.
                Thread.interrupted()
            }
        }
    }

    /** Read changes only to the request area, with zero length reading and EOF following the InputStream protocol. */
    @Test
    fun respectsRequestedBufferRange() = withArchive { reader, bytes ->
        checkNotNull(reader.getInputStream("first.bin")).use { stream ->
            val target = ByteArray(20) { 0x7f }
            assertEquals(0, stream.read(target, 5, 0))
            assertEquals(7, stream.read(target, 5, 7))
            assertArrayEquals(ByteArray(5) { 0x7f }, target.copyOfRange(0, 5))
            assertArrayEquals(bytes.copyOfRange(0, 7), target.copyOfRange(5, 12))
            assertArrayEquals(ByteArray(8) { 0x7f }, target.copyOfRange(12, 20))
            stream.readBytes()
            assertEquals(-1, stream.read(target, 5, 7))
        }
    }

    /** Release the temporary stream lease when an entry is not found and the reader should remain normal for subsequent closure. */
    @Test
    fun closesMissingEntrySearch() = withArchive { reader, bytes ->
        assertNull(reader.getInputStream("missing.bin"))
        checkNotNull(reader.getInputStream("first.bin")).use { assertArrayEquals(bytes, it.readBytes()) }
    }

    /**
     * Generate independent testing ZIP and create a real mmap reader to clean all test files at the end.
     *
     * @param block The test logic of the archive and the original text.
     */
    private fun withArchive(block: (ArchiveReader, ByteArray) -> Unit) {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("archive-lifetime-", ".zip", directory)
        val bytes = ByteArray(2 * 1024 * 1024) { (it * 31).toByte() }
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                listOf("first.bin", "second.bin").forEach { name ->
                    // The STORED entry copies directly from mmap, exercising the archive_read_data path that originally crashed.
                    val entry = ZipEntry(name).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                    }
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                ArchiveReader(descriptor).use { reader -> block(reader, bytes) }
            }
        } finally {
            file.delete()
        }
    }
}
