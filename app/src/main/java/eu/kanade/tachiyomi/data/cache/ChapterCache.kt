package eu.kanade.tachiyomi.data.cache

import com.xyoye.mihon.cache.ReaderCacheAccess
import com.xyoye.mihon.cache.ReaderCacheRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** Keeps upstream transient chapter caching separate from the unified Fork reader cache. */
@Inject
@SingleIn(AppScope::class)
class ChapterCache(repository: ReaderCacheRepository) : ReaderCacheAccess(repository)
