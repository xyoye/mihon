package com.xyoye.mihon.cache

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Manages reader page disk cache using global capacity, sliding expiration, and source namespaces.
 */
@Inject
@SingleIn(AppScope::class)
class ReaderDiskCache(
    context: Context,
    private val preferences: ReaderCachePreferences,
    @AppCoroutineScope appScope: CoroutineScope,
) {
    // Standardize the root directory of the reader cache. The reader cache needs to be retained across process restarts and cannot be placed in the Android cacheDir, which can be reclaimed at any time.
    private val root = File(context.filesDir, ROOT_DIRECTORY)

    // The upstream chapter cache will not be reused by the unified cache. Its residual space will be cleared on the first load.
    private val obsoleteRoots = OBSOLETE_DIRECTORIES.map { directory -> File(context.cacheDir, directory) }

    // In-process lock to protect entry index, lease count, and cleanup status.
    private val lock = Any()

    // Cache entries identified by namespace and hash file name.
    private val entries = mutableMapOf<CacheIdentity, CacheEntry>()

    // The total number of bytes of valid cache, excluding entries to be deleted, to avoid traversing all files every time a page is submitted.
    private var activeBytes = 0L

    // Whether the disk directory has been scanned to create an index.
    private var loaded = false

    // Test replaceable wall clocks.
    internal var nowProvider: () -> Long = System::currentTimeMillis

    // Unit tests can use a small capacity to verify eviction behavior, while the production environment always reads user preferences.
    internal var maxSizeOverride: Long? = null

    init {
        appScope.launch(Dispatchers.IO) {
            synchronized(lock) {
                loadLocked()
                trimCapacityLocked()
            }
        }
        appScope.launch(Dispatchers.IO) {
            combine(
                preferences.maxSizeBytes.changes(),
                preferences.retentionDays.changes(),
            ) { _, _ -> Unit }
                .drop(1)
                .collect { trim() }
        }
    }

    /**
     * Open a valid cache entry and hold a read lease.
     *
     * @param namespace Cache namespace.
     * @param key Unhashed stable cache key.
     * @return Input stream with lease; returns null when the cache does not exist or has expired.
     */
    fun open(namespace: ReaderCacheNamespace, key: String): InputStream? {
        synchronized(lock) {
            loadLocked()
            val entry = entries[identity(namespace, key)] ?: return null
            if (entry.pendingDelete || isExpiredLocked(entry)) {
                scheduleRemovalLocked(entry)
                return null
            }
            if (!entry.file.exists()) {
                discardMissingLocked(entry)
                return null
            }
            touchLocked(entry)
            val stream = try {
                FileInputStream(entry.file)
            } catch (_: IOException) {
                discardMissingLocked(entry)
                return null
            }
            entry.leaseCount++
            return LeaseInputStream(stream) { release(entry) }
        }
    }

    /**
     * Opens a cache entry; reads the source when there is no hit and submits the cache after it has been read in full.
     *
     * @param namespace Cache namespace.
     * @param key Unhashed stable cache key.
     * @param expectedLength Expected body length; null if unknown.
     * @param readCacheFirst Whether to read the existing cache before creating the source stream.
     * @param source Function to create the original source input stream.
     * @return Cached input stream or wrapped source input stream.
     */
    fun openOrCache(
        namespace: ReaderCacheNamespace,
        key: String,
        expectedLength: Long?,
        readCacheFirst: Boolean = true,
        source: () -> InputStream,
    ): InputStream {
        if (readCacheFirst) open(namespace, key)?.let { return it }
        val maxSize = normalizedMaxSize()
        if (expectedLength != null && expectedLength > maxSize) {
            // When a single page has exceeded the total cache budget, only this reading is provided to prevent it from clearing other valid pages.
            return source()
        }
        val pending = beginWrite(namespace, key) ?: return source()
        return CachingInputStream(
            source = try {
                source()
            } catch (error: Throwable) {
                abortWrite(pending)
                throw error
            },
            pending = pending,
            expectedLength = expectedLength,
        )
    }

    /**
     * Save the complete content written by the caller to the cache.
     *
     * @param namespace Cache namespace.
     * @param key Unhashed stable cache key.
     * @param write Content writing logic.
     * @return Returns true when the content is successfully submitted.
     */
    fun put(
        namespace: ReaderCacheNamespace,
        key: String,
        write: (OutputStream) -> Unit,
    ): Boolean {
        val pending = beginWrite(namespace, key) ?: return false
        return try {
            pending.output.use(write)
            commitWrite(pending, pending.file.length())
        } catch (error: Throwable) {
            abortWrite(pending)
            if (error is IOException) return false
            throw error
        }
    }

    /**
     * Check whether the specified cache entry exists and is still valid.
     *
     * @param namespace Cache namespace.
     * @param key Unhashed stable cache key.
     * @return Returns true when the entry can be read.
     */
    fun contains(namespace: ReaderCacheNamespace, key: String): Boolean {
        synchronized(lock) {
            loadLocked()
            val entry = entries[identity(namespace, key)] ?: return false
            if (entry.pendingDelete || isExpiredLocked(entry)) {
                scheduleRemovalLocked(entry)
                return false
            }
            if (!entry.file.exists()) {
                discardMissingLocked(entry)
                return false
            }
            return true
        }
    }

    /**
     * Determines whether a single entry of the specified size is allowed to enter the cache.
     *
     * @param expectedLength Expected body length; null if unknown.
     * @return Returns true when the current total cache budget has not been exceeded.
     */
    fun canStore(expectedLength: Long?): Boolean {
        return expectedLength == null || expectedLength in 1..normalizedMaxSize()
    }

    /**
     * Gets the number of bytes of valid cache entries without changing the last access time.
     *
     * @param namespace Cache namespace.
     * @param key Unhashed stable cache key.
     * @return Number of bytes in the entry; returns null if it does not exist or has expired.
     */
    fun size(namespace: ReaderCacheNamespace, key: String): Long? {
        synchronized(lock) {
            loadLocked()
            val entry = entries[identity(namespace, key)] ?: return null
            if (entry.pendingDelete || isExpiredLocked(entry)) return null
            if (!entry.file.exists()) {
                discardMissingLocked(entry)
                return null
            }
            return entry.size
        }
    }

    /**
     * Reads all valid entries under the namespace without changing the last access time.
     *
     * This interface is only for small metadata index enumeration and cannot be used to read page bodies in bulk.
     *
     * @param namespace Cache namespace.
     * @return Successfully read entry content.
     */
    fun readAll(namespace: ReaderCacheNamespace): List<ByteArray> {
        require(namespace.isMetadata) { "Only metadata namespaces can be enumerated" }
        synchronized(lock) {
            loadLocked()
            return entries.values
                .asSequence()
                .filter { entry -> entry.identity.namespace == namespace && !entry.pendingDelete }
                .filterNot { entry -> isExpiredLocked(entry) }
                .mapNotNull { entry -> runCatching(entry.file::readBytes).getOrNull() }
                .toList()
        }
    }

    /**
     * Deletes the specified cache entry.
     *
     * Entries being read will be deleted after the last lease is released.
     *
     * @param namespace Cache namespace.
     * @param key Unhashed stable cache key.
     */
    fun remove(namespace: ReaderCacheNamespace, key: String) {
        synchronized(lock) {
            loadLocked()
            entries[identity(namespace, key)]?.let(::scheduleRemovalLocked)
        }
    }

    /**
     * Get the categorized usage of the currently valid cache.
     *
     * @return Current cache statistics.
     */
    fun stats(): ReaderCacheStats {
        synchronized(lock) {
            loadLocked()
            removeExpiredLocked()
            removeMissingLocked()
            var pageBytes = 0L
            var metadataBytes = 0L
            entries.values.filterNot { it.pendingDelete }.forEach { entry ->
                if (entry.identity.namespace.isMetadata) {
                    metadataBytes += entry.size
                } else {
                    pageBytes += entry.size
                }
            }
            return ReaderCacheStats(
                totalBytes = activeBytes,
                pageBytes = pageBytes,
                metadataBytes = metadataBytes,
                entryCount = entries.values.count { !it.pendingDelete },
            )
        }
    }

    /**
     * Clear the cache by source or expiration status.
     *
     * Entries being read will first be marked for deletion, and the files will be deleted after the last lease is released.
     *
     * @param scope Scope of cleanup.
     * @return The number of entries and bytes involved in this cleanup.
     */
    fun clear(scope: ReaderCacheClearScope): ReaderCacheClearResult {
        synchronized(lock) {
            loadLocked()
            val targets = entries.values.filter { entry ->
                when (scope) {
                    ReaderCacheClearScope.EXPIRED -> isExpiredLocked(entry)
                    ReaderCacheClearScope.ALL -> true
                }
            }
            targets.forEach(::scheduleRemovalLocked)
            return ReaderCacheClearResult(
                entryCount = targets.size,
                bytes = targets.sumOf(CacheEntry::size),
            )
        }
    }

    /**
     * Apply the current capacity and retention time settings immediately.
     */
    fun trim() {
        synchronized(lock) {
            loadLocked()
            removeExpiredLocked()
            trimCapacityLocked()
        }
    }

    /** Create a temporary file in the same directory for new cached content. */
    private fun beginWrite(namespace: ReaderCacheNamespace, key: String): PendingWrite? {
        return try {
            synchronized(lock) { loadLocked() }
            val directory = File(root, namespace.directoryName).apply { mkdirs() }
            val file = File(directory, "$TEMP_PREFIX${UUID.randomUUID()}")
            PendingWrite(
                identity = identity(namespace, key),
                file = file,
                output = file.outputStream().buffered(),
            )
        } catch (_: IOException) {
            null
        }
    }

    /** Submit the complete temporary file and perform eviction based on the capacity settings. */
    private fun commitWrite(pending: PendingWrite, writtenBytes: Long): Boolean {
        synchronized(lock) {
            loadLocked()
            if (writtenBytes <= 0L || writtenBytes > normalizedMaxSize()) {
                // Empty content and single items that exceed the total budget cannot become valid cache.
                abortWrite(pending)
                return false
            }
            val old = entries[pending.identity]
            if (old != null && old.leaseCount > 0) {
                // Retain old files while old pages are still being decoded to prevent the lease from mistakenly deleting new content due to replacement in the same path.
                abortWrite(pending)
                return false
            }
            val target = File(pending.file.parentFile, pending.identity.fileName)
            old?.let(::removeImmediatelyLocked)
            if (!pending.file.renameTo(target)) {
                target.delete()
                if (!pending.file.renameTo(target)) {
                    abortWrite(pending)
                    return false
                }
            }
            val now = nowProvider()
            target.setLastModified(now)
            entries[pending.identity] = CacheEntry(
                identity = pending.identity,
                file = target,
                size = target.length(),
                lastAccessMillis = now,
            )
            activeBytes += target.length()
            trimCapacityLocked(protectedIdentity = pending.identity)
            return true
        }
    }

    /** Delete uncommitted temporary files. */
    private fun abortWrite(pending: PendingWrite) {
        runCatching(pending.output::close)
        pending.file.delete()
    }

    /** Scan each namespace and clean up upstream residual caches and temporary files left by interrupted writes. */
    private fun loadLocked() {
        if (loaded) return
        loaded = true
        activeBytes = 0L
        obsoleteRoots.forEach(File::deleteRecursively)
        ReaderCacheNamespace.entries.forEach { namespace ->
            val directory = File(root, namespace.directoryName)
            directory.listFiles().orEmpty().forEach { file ->
                if (!file.isFile || file.name.startsWith(TEMP_PREFIX)) {
                    file.deleteRecursively()
                    return@forEach
                }
                val identity = CacheIdentity(namespace, file.name)
                entries[identity] = CacheEntry(
                    identity = identity,
                    file = file,
                    size = file.length(),
                    lastAccessMillis = file.lastModified().coerceAtLeast(0L),
                )
                activeBytes += file.length()
            }
        }
        removeExpiredLocked()
    }

    /**
     * Converge the valid cache to the capacity limit in the order of most recent access.
     *
     * Regular page submissions are O(1) when within capacity; expired entries are scanned and candidates for eviction are sorted only after the limit is exceeded.
     *
     * @param protectedIdentity The identity of an entry that has just been submitted and cannot be immediately discarded.
     */
    private fun trimCapacityLocked(protectedIdentity: CacheIdentity? = null) {
        val maxSize = normalizedMaxSize()
        if (activeBytes <= maxSize) return
        removeExpiredLocked()
        if (activeBytes <= maxSize) return
        val candidates = entries.values
            .asSequence()
            .filter { it.identity != protectedIdentity && !it.pendingDelete }
            // Page body takes precedence over small manifests for eviction, avoiding situations where the body remains but the chapter structure is lost.
            .sortedWith(compareBy<CacheEntry>({ it.identity.namespace.isMetadata }, { it.lastAccessMillis }))
            .iterator()
        while (activeBytes > maxSize && candidates.hasNext()) {
            val candidate = candidates.next()
            scheduleRemovalLocked(candidate)
        }
    }

    /** Remove all entries that have exceeded the sliding retention time from the readable index. */
    private fun removeExpiredLocked() {
        entries.values.filter(::isExpiredLocked).forEach(::scheduleRemovalLocked)
    }

    /**
     * Remove the index of body files that have been purged by the system or externally to prevent capacity statistics from retaining invalid bytes for an extended period.
     */
    private fun removeMissingLocked() {
        entries.values.filterNot { entry -> entry.file.exists() }.forEach(::discardMissingLocked)
    }

    /** Determine whether the entry has exceeded the number of days without access configured by the user. */
    private fun isExpiredLocked(entry: CacheEntry): Boolean {
        val retentionDays = preferences.retentionDays.get()
        if (retentionDays == ReaderCachePreferences.NEVER_EXPIRE_DAYS) return false
        val now = nowProvider()
        if (now < entry.lastAccessMillis) {
            // When the device time is set back, recalculate from the current time to avoid additional clock offset for the entry's lifetime.
            entry.lastAccessMillis = now
            entry.file.setLastModified(now)
            return false
        }
        return now - entry.lastAccessMillis >= retentionDays.coerceAtLeast(1) * MILLIS_PER_DAY
    }

    /** Batch update the last access time to reduce file system writes when paging continuously. */
    private fun touchLocked(entry: CacheEntry) {
        val now = nowProvider()
        val persistedAccess = entry.file.lastModified()
        entry.lastAccessMillis = now
        if (now < persistedAccess || now - persistedAccess >= TOUCH_INTERVAL_MILLIS) {
            entry.file.setLastModified(now)
        }
    }

    /** Mark entries for deletion; delete immediately if no read lease exists. */
    private fun scheduleRemovalLocked(entry: CacheEntry) {
        if (entry.pendingDelete) return
        entry.pendingDelete = true
        activeBytes = (activeBytes - entry.size).coerceAtLeast(0L)
        if (entry.leaseCount == 0) removeImmediatelyLocked(entry)
    }

    /** Release the read lease and process files whose deletion was delayed during cleanup. */
    private fun release(entry: CacheEntry) {
        synchronized(lock) {
            entry.leaseCount = (entry.leaseCount - 1).coerceAtLeast(0)
            if (entry.leaseCount == 0 && entry.pendingDelete) removeImmediatelyLocked(entry)
        }
    }

    /** Immediately delete the specified entry from the index and file system. */
    private fun removeImmediatelyLocked(entry: CacheEntry) {
        if (!entry.pendingDelete) activeBytes = (activeBytes - entry.size).coerceAtLeast(0L)
        if (entries[entry.identity] === entry) entries.remove(entry.identity)
        entry.file.delete()
    }

    /** Remove cached files that no longer exist from the in-memory index. */
    private fun discardMissingLocked(entry: CacheEntry) {
        if (!entry.pendingDelete) activeBytes = (activeBytes - entry.size).coerceAtLeast(0L)
        if (entries[entry.identity] === entry) entries.remove(entry.identity)
    }

    /** Create a disk identity based on the namespace and the original key. */
    private fun identity(namespace: ReaderCacheNamespace, key: String): CacheIdentity {
        return CacheIdentity(namespace, key.encodeUtf8().sha256().hex())
    }

    /** Get the cache capacity corrected by the security boundary. */
    private fun normalizedMaxSize(): Long {
        maxSizeOverride?.let { return it.coerceAtLeast(1L) }
        return preferences.maxSizeBytes.get().coerceIn(
            ReaderCachePreferences.MIN_CACHE_SIZE_BYTES,
            ReaderCachePreferences.MAX_CACHE_SIZE_BYTES,
        )
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/11
     * desc  : Identifies a hash cache file in a namespace.
     */
    private data class CacheIdentity(
        // The namespace to which the entry belongs.
        val namespace: ReaderCacheNamespace,
        // SHA-256 file name of the original key.
        val fileName: String,
    )

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/11
     * desc  : Records the size, access time, and read lease of the in-process cache entry.
     */
    private data class CacheEntry(
        // Entry disk identity.
        val identity: CacheIdentity,
        // Entry body file.
        val file: File,
        // Number of bytes in the body.
        val size: Long,
        // Access time of the most recent batch write-back.
        var lastAccessMillis: Long,
        // Number of input streams currently held.
        var leaseCount: Int = 0,
        // Whether it should be deleted after the last lease is released.
        var pendingDelete: Boolean = false,
    )

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/11
     * desc  : Holds an uncommitted cache temporary file and output stream.
     */
    private data class PendingWrite(
        // Final cache-file identity.
        val identity: CacheIdentity,
        // Temporary files in the same directory.
        val file: File,
        // Temporary file output stream.
        val output: OutputStream,
    )

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/11
     * desc  : Releases a cache-entry read lease when closed.
     */
    private class LeaseInputStream(
        source: InputStream,
        private val onClosed: () -> Unit,
    ) : FilterInputStream(source) {
        // Prevent repeated closing from causing the lease count to be reduced multiple times.
        private val closed = AtomicBoolean(false)

        /** Close the underlying stream and release one read lease. */
        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                super.close()
            } finally {
                onClosed()
            }
        }
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/11
     * desc  : Mirrors source reads into a temporary file and commits the cache only after the source reaches EOF.
     */
    private inner class CachingInputStream(
        source: InputStream,
        private val pending: PendingWrite,
        private val expectedLength: Long?,
    ) : FilterInputStream(source) {
        // Total number of bytes read from the source.
        private var readBytes = 0L

        // Whether the cache write is still available.
        private var cacheEnabled = true

        // Whether the temporary file has been committed or discarded.
        private var finalized = false

        /** Read a single byte and synchronously write it to a temporary file. */
        override fun read(): Int {
            val value = super.read()
            if (value < 0) {
                complete()
            } else {
                writeToCache(byteArrayOf(value.toByte()), 0, 1)
            }
            return value
        }

        /** Read a block of bytes and synchronously write it to a temporary file. */
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count < 0) {
                complete()
            } else if (count > 0) {
                writeToCache(buffer, offset, count)
            }
            return count
        }

        /** Close the source stream; discard the temporary file if it has not been fully read. */
        override fun close() {
            try {
                super.close()
            } finally {
                if (!finalized) abort()
            }
        }

        /** Write the current read to the cache, and only disable the cache bypass when the disk fails. */
        private fun writeToCache(buffer: ByteArray, offset: Int, length: Int) {
            readBytes += length
            if (!cacheEnabled) return
            try {
                pending.output.write(buffer, offset, length)
            } catch (_: IOException) {
                cacheEnabled = false
                abortWrite(pending)
            }
        }

        /** Verify the full length and submit the temporary file. */
        private fun complete() {
            if (finalized) return
            finalized = true
            if (!cacheEnabled || (expectedLength != null && expectedLength != readBytes)) {
                abortWrite(pending)
                return
            }
            try {
                pending.output.close()
                commitWrite(pending, readBytes)
            } catch (_: IOException) {
                abortWrite(pending)
            }
        }

        /** Discard temporary files that have not been fully read. */
        private fun abort() {
            finalized = true
            abortWrite(pending)
        }
    }

    companion object {
        private const val ROOT_DIRECTORY = "xyoye_reader_cache"
        private val OBSOLETE_DIRECTORIES = listOf("chapter_disk_cache")
        private const val TEMP_PREFIX = ".tmp-"
        private const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000
        private const val TOUCH_INTERVAL_MILLIS = 60L * 60 * 1000
    }
}
