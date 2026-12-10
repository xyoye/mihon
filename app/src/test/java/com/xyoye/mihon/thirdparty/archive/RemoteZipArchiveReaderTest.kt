package com.xyoye.mihon.thirdparty.archive

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/10
 * @desc Verifies remote ZIP central-directory indexing and direct entry reads.
 */
class RemoteZipArchiveReaderTest {

    /** Verifies that stored and deflated entries can be read directly from central-directory offsets. */
    @Test
    fun readsStoredAndDeflateEntriesDirectly() {
        val first = ByteArray(128 * 1024) { (it % 251).toByte() }
        val second = ByteArray(256 * 1024) { (it % 239).toByte() }
        val archive = createArchive(first, second)
        val ranges = mutableListOf<LongRange>()
        val reader = RemoteZipArchiveReader(archive.size.toLong()) { offset, size ->
            ranges += offset until offset + size
            archive.copyOfRange(offset.toInt(), offset.toInt() + size)
        }

        val entries = reader.readEntries()
        assertEquals(listOf("001.webp", "002.webp"), entries.map { it.name })
        assertArrayEquals(first, reader.openInputStream(entries[0]).use { it.readBytes() })

        ranges.clear()
        assertArrayEquals(second, reader.openInputStream(entries[1]).use { it.readBytes() })
        assertTrue(ranges.all { it.first > 0L })
    }

    /** Verifies that page data can be read through one continuous range stream. */
    @Test
    fun readsEntryFromSingleContinuousRangeStream() {
        val first = ByteArray(128 * 1024) { (it % 251).toByte() }
        val second = ByteArray(256 * 1024) { (it % 239).toByte() }
        val archive = createArchive(first, second)
        val reader = RemoteZipArchiveReader(archive.size.toLong()) { offset, size ->
            archive.copyOfRange(offset.toInt(), offset.toInt() + size)
        }
        val entry = reader.readEntries()[1]
        val openedRanges = mutableListOf<LongRange>()
        val requestedLengths = mutableListOf<Long>()

        val content = reader.openInputStream(entry) { offset, length ->
            openedRanges += offset until offset + length
            requestedLengths += length
            archive.copyOfRange(offset.toInt(), (offset + length).toInt()).inputStream()
        }.use { it.readBytes() }

        assertArrayEquals(second, content)
        assertEquals(1, openedRanges.size)
        assertEquals(requestedLengths.single(), openedRanges.single().last - openedRanges.single().first + 1L)
    }

    /** Creates a test archive containing both stored and deflated entries. */
    private fun createArchive(first: ByteArray, second: ByteArray): ByteArray {
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                val stored = ZipEntry("001.webp").apply {
                    method = ZipEntry.STORED
                    size = first.size.toLong()
                    compressedSize = first.size.toLong()
                    crc = CRC32().apply { update(first) }.value
                }
                zip.putNextEntry(stored)
                zip.write(first)
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("002.webp"))
                zip.write(second)
                zip.closeEntry()
            }
            output.toByteArray()
        }
    }
}
