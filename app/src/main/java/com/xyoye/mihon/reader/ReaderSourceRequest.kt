package com.xyoye.mihon.reader

import android.content.Context
import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import eu.kanade.tachiyomi.ui.reader.ReaderActivity

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Carries source constraints and cache-only identities into a reader session.
 */
data class ReaderSourceRequest(
    // Explicit source override.
    val sourceOverride: ContentSourceKind? = null,
    // Explicit third-party instance.
    val thirdPartySourceId: String? = null,
    // Cache-only manga identity.
    val cacheMangaIdentity: String? = null,
    // Initial cached chapter identity.
    val cacheChapterIdentity: String? = null,
    // Cached source type.
    val cacheVariantKind: ReaderCacheVariantKind? = null,
    // Cached source ID.
    val cacheSourceKey: String? = null,
    // Source display name.
    val cacheSourceLabel: String? = null,
) {
    // Initialization validates source identity against stable manga and chapter identity together.
    val cacheOnly: Boolean get() = !cacheMangaIdentity.isNullOrBlank() && !cacheChapterIdentity.isNullOrBlank()

    companion object {
        /**
         * Parses a source request from reader saved state.
         *
         * @param state Reader saved state.
         * @return Parsed request.
         */
        fun from(state: SavedStateHandle): ReaderSourceRequest = ReaderSourceRequest(
            sourceOverride = state.get<String>("xyoye_source_kind")?.let { name ->
                ContentSourceKind.entries.firstOrNull { it.name == name }
            },
            thirdPartySourceId = state["xyoye_third_party_source_id"],
            cacheMangaIdentity = state["xyoye_cache_manga_identity"],
            cacheChapterIdentity = state["xyoye_cache_chapter_id"],
            cacheVariantKind = state.get<String>("xyoye_cache_variant_kind")?.let { name ->
                ReaderCacheVariantKind.entries.firstOrNull { it.name == name }
            },
            cacheSourceKey = state["xyoye_cache_source_key"],
            cacheSourceLabel = state["xyoye_cache_source_label"],
        )

        /**
         * Creates a cache-only reader intent that does not require a library or database chapter.
         *
         * @param context Android context.
         * @param mangaIdentity Manga identity in the cache index.
         * @param chapterId Stable chapter identity in the cache index.
         * @param variantKind Cached source type.
         * @param sourceKey Plugin-source or third-party-instance ID.
         * @param sourceLabel Source name displayed by cache management.
         * @return Cache-only reader intent.
         */
        fun cacheIntent(
            context: Context,
            mangaIdentity: String,
            chapterId: String,
            variantKind: ReaderCacheVariantKind,
            sourceKey: String,
            sourceLabel: String,
        ): Intent {
            return Intent(context, ReaderActivity::class.java).apply {
                putExtra("xyoye_cache_manga_identity", mangaIdentity)
                putExtra("xyoye_cache_chapter_id", chapterId)
                putExtra("xyoye_cache_variant_kind", variantKind.name)
                putExtra("xyoye_cache_source_key", sourceKey)
                putExtra("xyoye_cache_source_label", sourceLabel)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }
}
