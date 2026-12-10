package com.xyoye.mihon.thirdparty.archive

import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Reads remote CBZ entries directly through the ZIP central directory without scanning the archive from the beginning for every page.
 */
class RemoteZipArchiveReader(
    private val fileSize: Long,
    private val readAt: (offset: Long, size: Int) -> ByteArray,
) {
    /**
     * Parses the ZIP central directory and returns all entries.
     *
     * @return ZIP entries that can be opened directly by offset.
     */
    fun readEntries(): List<RemoteZipEntry> {
        val directory = readDirectoryLocation()
        if (directory.size > Int.MAX_VALUE) throw IOException("ZIP central directory is too large")
        if (directory.entryCount > Int.MAX_VALUE) throw IOException("ZIP contains too many entries")
        val bytes = readExact(directory.offset, directory.size.toInt())
        val entries = ArrayList<RemoteZipEntry>(directory.entryCount.toInt())
        var position = 0
        repeat(directory.entryCount.toInt()) {
            requireSignature(bytes, position, CENTRAL_DIRECTORY_HEADER_SIGNATURE)
            val flags = bytes.readUnsignedShort(position + 8)
            val compressionMethod = bytes.readUnsignedShort(position + 10)
            val compressedSize32 = bytes.readUnsignedInt(position + 20)
            val uncompressedSize32 = bytes.readUnsignedInt(position + 24)
            val nameLength = bytes.readUnsignedShort(position + 28)
            val extraLength = bytes.readUnsignedShort(position + 30)
            val commentLength = bytes.readUnsignedShort(position + 32)
            val diskNumber32 = bytes.readUnsignedShort(position + 34).toLong()
            val localHeaderOffset32 = bytes.readUnsignedInt(position + 42)
            val variableStart = position + CENTRAL_DIRECTORY_HEADER_SIZE
            val variableEnd = variableStart + nameLength + extraLength + commentLength
            if (variableEnd > bytes.size) throw IOException("Truncated ZIP central directory entry")

            val nameBytes = bytes.copyOfRange(variableStart, variableStart + nameLength)
            val extraStart = variableStart + nameLength
            val extra = bytes.copyOfRange(extraStart, extraStart + extraLength)
            val zip64 = readZip64Values(
                extra = extra,
                needsUncompressedSize = uncompressedSize32 == UINT_MAX,
                needsCompressedSize = compressedSize32 == UINT_MAX,
                needsLocalHeaderOffset = localHeaderOffset32 == UINT_MAX,
                needsDiskNumber = diskNumber32 == USHORT_MAX,
            )
            val name = nameBytes.toString(if (flags and UTF8_FLAG != 0) Charsets.UTF_8 else CP437)
            entries += RemoteZipEntry(
                name = name,
                isFile = !name.endsWith('/'),
                compressionMethod = compressionMethod,
                encrypted = flags and ENCRYPTED_FLAG != 0,
                compressedSize = zip64.compressedSize ?: compressedSize32,
                uncompressedSize = zip64.uncompressedSize ?: uncompressedSize32,
                localHeaderOffset = zip64.localHeaderOffset ?: localHeaderOffset32,
            )
            position = variableEnd
        }
        return entries
    }

    /**
     * Opens an entry using the offset recorded in the central directory.
     *
     * @param entry Target ZIP entry.
     * @return A stream of the uncompressed entry data.
     */
    fun openInputStream(entry: RemoteZipEntry): InputStream {
        return openInputStream(entry) { offset, length ->
            RemoteEntryInputStream(offset, length, readAt)
        }
    }

    /**
     * Opens an entry at its recorded offset using a compressed-data stream supplied by the caller.
     *
     * @param entry Target ZIP entry.
     * @param openCompressedStream Opens a stream for the requested compressed-data range.
     * @return A stream of the uncompressed entry data.
     */
    fun openInputStream(
        entry: RemoteZipEntry,
        openCompressedStream: (offset: Long, length: Long) -> InputStream,
    ): InputStream {
        if (entry.encrypted) throw IOException("Encrypted ZIP entries are not supported")
        if (entry.compressionMethod !in SUPPORTED_COMPRESSION_METHODS) {
            throw UnsupportedZipCompressionException(entry.compressionMethod)
        }
        val localHeader = readExact(entry.localHeaderOffset, LOCAL_FILE_HEADER_SIZE)
        requireSignature(localHeader, 0, LOCAL_FILE_HEADER_SIGNATURE)
        val nameLength = localHeader.readUnsignedShort(26)
        val extraLength = localHeader.readUnsignedShort(28)
        val dataOffset = entry.localHeaderOffset + LOCAL_FILE_HEADER_SIZE + nameLength + extraLength
        val compressed = openCompressedStream(dataOffset, entry.compressedSize)
        return when (entry.compressionMethod) {
            COMPRESSION_STORED -> compressed
            COMPRESSION_DEFLATED -> InflaterInputStream(compressed, Inflater(true), INFLATE_BUFFER_SIZE)
            else -> error("Compression method was validated before opening the stream")
        }
    }

    /**
     * Locates the ZIP central directory from the end of the file and reads ZIP64 metadata when required.
     *
     * @return The central directory offset, size, and entry count.
     */
    private fun readDirectoryLocation(): DirectoryLocation {
        val tailSize = fileSize.coerceAtMost(MAX_EOCD_SEARCH_SIZE.toLong()).toInt()
        val tailOffset = fileSize - tailSize
        val tail = readExact(tailOffset, tailSize)
        val eocdPosition = findEndOfCentralDirectory(tail)
        val eocdOffset = tailOffset + eocdPosition
        val entryCount = tail.readUnsignedShort(eocdPosition + 10).toLong()
        val directorySize = tail.readUnsignedInt(eocdPosition + 12)
        val directoryOffset = tail.readUnsignedInt(eocdPosition + 16)
        if (entryCount != USHORT_MAX && directorySize != UINT_MAX && directoryOffset != UINT_MAX) {
            return DirectoryLocation(directoryOffset, directorySize, entryCount)
        }

        val locatorOffset = eocdOffset - ZIP64_LOCATOR_SIZE
        if (locatorOffset < 0) throw IOException("Missing ZIP64 end locator")
        val locator = readExact(locatorOffset, ZIP64_LOCATOR_SIZE)
        requireSignature(locator, 0, ZIP64_LOCATOR_SIGNATURE)
        val zip64EocdOffset = locator.readLong(8)
        val zip64Eocd = readExact(zip64EocdOffset, ZIP64_EOCD_MIN_SIZE)
        requireSignature(zip64Eocd, 0, ZIP64_EOCD_SIGNATURE)
        return DirectoryLocation(
            offset = zip64Eocd.readLong(48),
            size = zip64Eocd.readLong(40),
            entryCount = zip64Eocd.readLong(32),
        )
    }

    /**
     * Finds a valid end-of-central-directory record by scanning the file tail backwards.
     *
     * @param tail Data from the end of the ZIP file.
     * @return The end-of-central-directory record offset within [tail].
     */
    private fun findEndOfCentralDirectory(tail: ByteArray): Int {
        for (position in tail.size - EOCD_MIN_SIZE downTo 0) {
            if (tail.readUnsignedInt(position) != EOCD_SIGNATURE) continue
            val commentLength = tail.readUnsignedShort(position + 20)
            if (position + EOCD_MIN_SIZE + commentLength == tail.size) return position
        }
        throw IOException("Missing ZIP end of central directory")
    }

    /**
     * Reads values from the ZIP64 extra field when their 32-bit fields contain sentinel values.
     *
     * @param extra Extra-field data from the central directory entry.
     * @param needsUncompressedSize Whether the uncompressed size is stored in ZIP64 data.
     * @param needsCompressedSize Whether the compressed size is stored in ZIP64 data.
     * @param needsLocalHeaderOffset Whether the local-header offset is stored in ZIP64 data.
     * @param needsDiskNumber Whether the disk number is stored in ZIP64 data.
     * @return Values decoded from the ZIP64 extra field.
     */
    private fun readZip64Values(
        extra: ByteArray,
        needsUncompressedSize: Boolean,
        needsCompressedSize: Boolean,
        needsLocalHeaderOffset: Boolean,
        needsDiskNumber: Boolean,
    ): Zip64Values {
        if (!needsUncompressedSize && !needsCompressedSize && !needsLocalHeaderOffset && !needsDiskNumber) {
            return Zip64Values()
        }
        var position = 0
        while (position + EXTRA_HEADER_SIZE <= extra.size) {
            val id = extra.readUnsignedShort(position)
            val size = extra.readUnsignedShort(position + 2)
            val dataStart = position + EXTRA_HEADER_SIZE
            val dataEnd = dataStart + size
            if (dataEnd > extra.size) throw IOException("Truncated ZIP extra field")
            if (id == ZIP64_EXTRA_ID) {
                var valuePosition = dataStart
                val uncompressedSize = if (needsUncompressedSize) {
                    extra.readLong(valuePosition).also { valuePosition += 8 }
                } else {
                    null
                }
                val compressedSize = if (needsCompressedSize) {
                    extra.readLong(valuePosition).also { valuePosition += 8 }
                } else {
                    null
                }
                val localHeaderOffset = if (needsLocalHeaderOffset) {
                    extra.readLong(valuePosition).also { valuePosition += 8 }
                } else {
                    null
                }
                if (needsDiskNumber) {
                    if (valuePosition + 4 > dataEnd) throw IOException("Truncated ZIP64 disk number")
                    valuePosition += 4
                }
                if (valuePosition > dataEnd) throw IOException("Truncated ZIP64 extra field")
                return Zip64Values(uncompressedSize, compressedSize, localHeaderOffset)
            }
            position = dataEnd
        }
        throw IOException("Missing ZIP64 extra field")
    }

    /**
     * Reads exactly the requested byte range from the remote file.
     *
     * @param offset Start offset in the remote file.
     * @param size Number of bytes to read.
     * @return Exactly [size] bytes from the requested range.
     */
    private fun readExact(offset: Long, size: Int): ByteArray {
        if (offset < 0 || size < 0 || offset + size > fileSize) throw IOException("Invalid ZIP read range")
        return readAt(offset, size).also { bytes ->
            if (bytes.size != size) throw IOException("Unexpected end of ZIP file")
        }
    }

    /** Verifies a ZIP structure signature at the requested offset. */
    private fun requireSignature(bytes: ByteArray, offset: Int, expected: Long) {
        if (bytes.readUnsignedInt(offset) != expected) throw IOException("Invalid ZIP structure")
    }

    companion object {
        private val CP437 = Charset.forName("CP437")

        private const val ENCRYPTED_FLAG = 1
        private const val UTF8_FLAG = 1 shl 11
        private const val COMPRESSION_STORED = 0
        private const val COMPRESSION_DEFLATED = 8
        private val SUPPORTED_COMPRESSION_METHODS = setOf(COMPRESSION_STORED, COMPRESSION_DEFLATED)
        private const val INFLATE_BUFFER_SIZE = 64 * 1024

        private const val LOCAL_FILE_HEADER_SIGNATURE = 0x04034B50L
        private const val CENTRAL_DIRECTORY_HEADER_SIGNATURE = 0x02014B50L
        private const val EOCD_SIGNATURE = 0x06054B50L
        private const val ZIP64_EOCD_SIGNATURE = 0x06064B50L
        private const val ZIP64_LOCATOR_SIGNATURE = 0x07064B50L
        private const val ZIP64_EXTRA_ID = 0x0001

        private const val LOCAL_FILE_HEADER_SIZE = 30
        private const val CENTRAL_DIRECTORY_HEADER_SIZE = 46
        private const val EOCD_MIN_SIZE = 22
        private const val ZIP64_LOCATOR_SIZE = 20
        private const val ZIP64_EOCD_MIN_SIZE = 56
        private const val EXTRA_HEADER_SIZE = 4
        private const val MAX_EOCD_SEARCH_SIZE = 65_557
        private const val UINT_MAX = 0xFFFF_FFFFL
        private const val USHORT_MAX = 0xFFFFL
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Describes a remote ZIP entry that can be opened directly by offset.
 */
class RemoteZipEntry internal constructor(
    val name: String,
    val isFile: Boolean,
    internal val compressionMethod: Int,
    internal val encrypted: Boolean,
    internal val compressedSize: Long,
    val uncompressedSize: Long,
    internal val localHeaderOffset: Long,
)

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Indicates that a ZIP entry uses a compression method unsupported by the direct reader.
 */
class UnsupportedZipCompressionException(val compressionMethod: Int) : IOException(
    "Unsupported ZIP compression method $compressionMethod",
)

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Streams only the compressed-data range declared for a remote ZIP entry.
 */
private class RemoteEntryInputStream(
    offset: Long,
    private val length: Long,
    private val readAt: (offset: Long, size: Int) -> ByteArray,
) : InputStream() {
    private var position = offset
    private var consumed = 0L

    /** Reads a single byte. */
    override fun read(): Int {
        val bytes = ByteArray(1)
        return if (read(bytes, 0, 1) < 0) -1 else bytes[0].toUByte().toInt()
    }

    /** Reads compressed data without crossing the current entry's declared boundary. */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (consumed >= this.length) return -1
        val readSize = length.toLong().coerceAtMost(this.length - consumed).toInt()
        val bytes = readAt(position, readSize)
        if (bytes.isEmpty()) throw IOException("Unexpected end of ZIP entry")
        bytes.copyInto(buffer, offset)
        position += bytes.size
        consumed += bytes.size
        return bytes.size
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Stores the ZIP central directory location and entry count.
 */
private data class DirectoryLocation(
    val offset: Long,
    val size: Long,
    val entryCount: Long,
)

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/10
 * desc  : Stores optional ZIP64 values from a central directory entry.
 */
private data class Zip64Values(
    val uncompressedSize: Long? = null,
    val compressedSize: Long? = null,
    val localHeaderOffset: Long? = null,
)

/** Reads an unsigned 16-bit little-endian integer. */
private fun ByteArray.readUnsignedShort(offset: Int): Int {
    if (offset < 0 || offset + 2 > size) throw IOException("Truncated ZIP structure")
    return this[offset].toUByte().toInt() or (this[offset + 1].toUByte().toInt() shl 8)
}

/** Reads an unsigned 32-bit little-endian integer. */
private fun ByteArray.readUnsignedInt(offset: Int): Long {
    if (offset < 0 || offset + 4 > size) throw IOException("Truncated ZIP structure")
    return (0 until 4).fold(0L) { value, index ->
        value or (this[offset + index].toUByte().toLong() shl (index * 8))
    }
}

/** Reads a non-negative 64-bit little-endian integer. */
private fun ByteArray.readLong(offset: Int): Long {
    if (offset < 0 || offset + 8 > size) throw IOException("Truncated ZIP structure")
    val value = (0 until 8).fold(0L) { result, index ->
        result or (this[offset + index].toUByte().toLong() shl (index * 8))
    }
    if (value < 0) throw IOException("ZIP64 value exceeds supported range")
    return value
}
