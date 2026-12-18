package eu.kanade.tachiyomi.ui.library

import com.xyoye.mihon.library.LibrarySyncState
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import tachiyomi.domain.library.model.LibraryManga

data class LibraryItem(
    val libraryManga: LibraryManga,
    val downloadCount: Int,
    val unreadCount: Long,
    val isLocal: Boolean,
    val sourceName: String,
    val sourceLanguage: String,
    val badges: Badges,
    // Filtering always uses synchronization state, independent of badge visibility.
    val syncState: LibrarySyncState = LibrarySyncState.NOT_SYNCED,
) {
    val id: Long = libraryManga.id

    data class Badges(
        val downloadCount: Int,
        val unreadCount: Long,
        val isLocal: Boolean,
        val sourceLanguage: String,
        // Hide empty cloud badges without changing third-party synchronization filters.
        val syncCoverage: ThirdPartyMangaSyncCoverage? = null,
    )
}
