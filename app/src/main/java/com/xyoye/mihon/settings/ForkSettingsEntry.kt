package com.xyoye.mihon.settings

import com.xyoye.mihon.cache.ui.ReaderCacheManagementScreen
import com.xyoye.mihon.thirdparty.ui.ThirdPartySourceSettingsScreen
import com.xyoye.mihon.thirdparty.ui.ThirdPartyTransferScreen
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.rounded.XyoyeDns
import mihon.icons.custommaterialsymbols.rounded.XyoyeInventory2
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Cloud
import tachiyomi.i18n.MR

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Centralizes the fork settings entry name, icon, and navigation target used by More and Settings screens.
 */
object ForkSettingsEntry {
    // Embedded Setup Identity for Cache Management.
    const val CACHE_MANAGEMENT_DESTINATION = 3

    // Delaying the name of the mouth.
    val cacheTitle = MR.strings.xyoye_reader_cache_management

    // Cache Note.
    val cacheSummary = MR.strings.xyoye_reader_cache_management_summary

    // A slow-in icon.
    val cacheIcon = CustomMaterialSymbols.Rounded.XyoyeInventory2

    // Cache Target Page.
    val cacheScreen = ReaderCacheManagementScreen

    // Third Party Source Name.
    val sourcesTitle = MR.strings.xyoye_third_party_sources

    // Third Party Source Description.
    val sourcesSummary = MR.strings.xyoye_third_party_sources_summary

    // Source entrance icon.
    val sourcesIcon = CustomMaterialSymbols.Rounded.XyoyeDns

    // Source Page.
    val sourcesScreen = ThirdPartySourceSettingsScreen

    // Transfer import name.
    val transferTitle = MR.strings.xyoye_third_party_transfer

    // Transfer entrance icon.
    val transferIcon = MaterialSymbols.Rounded.Cloud

    // Transfer target page.
    val transferScreen = ThirdPartyTransferScreen
}
