package com.xyoye.mihon.cache.ui

import android.content.SharedPreferences
import com.xyoye.mihon.cache.ReaderCacheChapterSortType
import com.xyoye.mihon.cache.ReaderCachePreferences
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import com.xyoye.mihon.cache.ReaderCachedSourceSummary
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.util.lang.compareToWithCollator

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/17
 * desc  : Verifies cached-chapter sort direction, deterministic ordering of equal values, and per-manga preference persistence.
 */
class ReaderCachedChapterSortTest {
    /** Validation time sorting only uses the source time and allows to switch the ascending order. */
    @Test
    fun sortsByCacheTimeInBothDirections() {
        val chapters = listOf(chapter("c", "第三话", 30L), chapter("a", "第一话", 10L), chapter("b", "第二话", 20L))

        assertEquals(
            listOf("a", "b", "c"),
            chapters.sortedWith(cachedChapterComparator(ReaderCacheChapterSortType.TIME, false)).map { it.chapterId },
        )
        assertEquals(
            listOf("c", "b", "a"),
            chapters.sortedWith(cachedChapterComparator(ReaderCacheChapterSortType.TIME, true)).map { it.chapterId },
        )
    }

    /** A comparison of authentication names follows the upstream local language rule and differs in a stable identity when the name is the same. */
    @Test
    fun sortsNamesWithUpstreamCollatorAndStableIdentity() {
        val chapters = listOf(chapter("c", "中篇", 30L), chapter("b", "Alpha", 20L), chapter("a", "Alpha", 10L))
        val sorted = chapters.sortedWith(cachedChapterComparator(ReaderCacheChapterSortType.NAME, false))

        assertEquals(listOf("a", "b"), sorted.filter { it.displayName == "Alpha" }.map { it.chapterId })
        sorted.zipWithNext().forEach { (first, second) ->
            assertEquals(true, first.displayName.compareToWithCollator(second.displayName) <= 0)
        }
    }

    /** Validates default ascending by name, recreates the preferred object while retaining the selection without affecting another manga. */
    @Test
    fun persistsSortingPerManga() {
        // Production Preference adapters are used; each query at the upstream InMemoryPreferenceStore is a stand-alone copy that cannot be verified for durability.
        val values = mutableMapOf<String, Any?>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.putBoolean(any(), any()) } answers {
            values[firstArg()] = secondArg<Boolean>()
            editor
        }
        val sharedPreferences = mockk<SharedPreferences> {
            every { edit() } returns editor
            every { getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg<String?>() }
            every { getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg<Boolean>() }
        }
        val store = AndroidPreferenceStore(sharedPreferences)
        val preferences = ReaderCachePreferences(store)
        assertEquals(ReaderCacheChapterSortType.NAME, preferences.chapterSortType("a").get())
        assertEquals(false, preferences.chapterSortDescending("a").get())

        preferences.chapterSortType("a").set(ReaderCacheChapterSortType.TIME)
        preferences.chapterSortDescending("a").set(true)
        val restored = ReaderCachePreferences(store)

        assertEquals(ReaderCacheChapterSortType.TIME, restored.chapterSortType("a").get())
        assertEquals(true, restored.chapterSortDescending("a").get())
        assertEquals(ReaderCacheChapterSortType.NAME, restored.chapterSortType("b").get())
        assertEquals(false, restored.chapterSortDescending("b").get())
    }

    /**
     * Creates a source chapter summary with an independent cache time.
     *
     * @param id Stable chapter identity.
     * @param name A chapter display name.
     * @param time Cache Update Timemark in milliseconds.
     * @return A cache chapter that can be used for sorting.
     */
    private fun chapter(id: String, name: String, time: Long): CachedSourceChapterItem {
        return CachedSourceChapterItem(
            chapterId = id,
            displayName = name,
            summary = ReaderCachedSourceSummary(
                variantKind = ReaderCacheVariantKind.PLUGIN,
                sourceKey = "source",
                sourceLabel = "source",
                chapterName = name,
                selectedVariantKey = id,
                updatedAtMillis = time,
                pageCount = 1,
                cachedPageCount = 1,
                bytes = 1L,
            ),
        )
    }
}
