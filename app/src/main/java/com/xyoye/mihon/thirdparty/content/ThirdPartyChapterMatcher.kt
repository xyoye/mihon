package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.model.ThirdPartyChapterMatchLevel
import com.xyoye.mihon.thirdparty.webdav.WebDavResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadProvider
import tachiyomi.domain.chapter.model.Chapter
import java.math.BigDecimal
import java.text.Normalizer
import java.util.Locale

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Matches a current chapter to third-party resource names using fixed priority tiers.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyChapterMatcher(
    private val downloadProvider: DownloadProvider,
) {

    /**
     * Select the resources for the current chapter from the name of the remote resource.
     *
     * @param mangaTitle Manga title.
     * @param chapter Local chapter information.
     * @param resourceNames The name of the remote resource that has been verified with the format and size.
     * @param index An index of manga that is maintained by App uploads.
     * @return Match results; returns null when no candidate is available.
     */
    fun match(
        mangaTitle: String,
        chapter: Chapter,
        resourceNames: Collection<String>,
        index: ThirdPartyMangaIndex = ThirdPartyMangaIndex(),
    ): ThirdPartyChapterMatch? {
        if (resourceNames.isEmpty()) return null
        val names = resourceNames.distinct()
        val validNames = downloadProvider.getValidChapterDirNames(
            chapter.name,
            chapter.scanlator,
            chapter.url,
        )

        // Current-rule names keep highest priority and preserve Mihon's directory-before-CBZ order.
        findExact(validNames.take(CURRENT_NAME_CANDIDATE_COUNT), names)?.let { resourceName ->
            return ThirdPartyChapterMatch(resourceName, ThirdPartyChapterMatchLevel.CURRENT_NAME)
        }

        // Historical names only resolve naming differences for the same chapter metadata under older versions or settings.
        findExact(validNames.drop(CURRENT_NAME_CANDIDATE_COUNT), names)?.let { resourceName ->
            return ThirdPartyChapterMatch(resourceName, ThirdPartyChapterMatchLevel.LEGACY_NAME)
        }

        val semanticParts = createSemanticParts(mangaTitle, chapter)
        if (semanticParts != null) {
            // Prefer the primary resource for each index; multiple compatible indexes still use stable file-name ordering.
            val indexedMatches = index.entries
                .filter { semanticParts.matchesKey(it.key) }
                .mapNotNull { entry -> findExact(listOf(entry.resourceName) + entry.aliases.sorted(), names) }
                .distinct()
                .stableSorted()
            if (indexedMatches.isNotEmpty()) {
                return ThirdPartyChapterMatch(
                    resourceName = indexedMatches.first(),
                    level = ThirdPartyChapterMatchLevel.INDEX,
                    candidateCount = indexedMatches.size,
                )
            }
        }

        val normalizedChapterName = normalizeResourceName(chapter.name, chapter.scanlator)
        val normalizedMatches = names
            .filter { normalizeResourceName(it, chapter.scanlator) == normalizedChapterName }
            .stableSorted()
        if (normalizedMatches.isNotEmpty()) {
            return ThirdPartyChapterMatch(
                resourceName = normalizedMatches.first(),
                level = ThirdPartyChapterMatchLevel.NORMALIZED_NAME,
                candidateCount = normalizedMatches.size,
            )
        }

        if (semanticParts != null) {
            val semanticMatches = names
                .filter { resourceName ->
                    parseSemanticParts(mangaTitle, resourceName)?.let(semanticParts::matches) == true
                }
                .stableSorted()
            if (semanticMatches.isNotEmpty()) {
                // Sort equivalent resources by normalized full file name so every device chooses the same result.
                return ThirdPartyChapterMatch(
                    resourceName = semanticMatches.first(),
                    level = ThirdPartyChapterMatchLevel.SEMANTIC,
                    candidateCount = semanticMatches.size,
                )
            }
        }
        return null
    }

    /**
     * Generates cross-plugin index keys for chapters uploaded by App.
     *
     * @param mangaTitle Manga title.
     * @param chapter Local chapter information.
     * @return Regular chapter keys; returns null when the number cannot be confirmed.
     */
    fun createSemanticKey(mangaTitle: String, chapter: Chapter): String? {
        return createSemanticParts(mangaTitle, chapter)?.asKey()
    }

    /**
     * Builds semantic fields from the plugin chapter number and supplemental name fields.
     *
     * @param mangaTitle Manga title.
     * @param chapter Local chapter information.
     * @return Regular chapter keys; returns null when the number cannot be confirmed.
     */
    private fun createSemanticParts(mangaTitle: String, chapter: Chapter): ChapterSemanticParts? {
        val parsed = parseSemanticParts(mangaTitle, chapter.name)
        val chapterNumber = chapter.chapterNumber
            .takeIf { it.isFinite() && it >= 0.0 }
            ?.let(::formatNumber)
            ?: parsed?.chapter
            ?: return null
        return ChapterSemanticParts(
            volume = parsed?.volume,
            chapter = chapterNumber,
            part = parsed?.part,
            kind = parsed?.kind ?: ChapterKind.NORMAL,
        )
    }

    /**
     * Returns the current name and historical alias that you can write to the index.
     *
     * @param chapter Local chapter information.
     * @return Remove the chapter resource name.
     */
    fun createIndexAliases(chapter: Chapter): Set<String> {
        return downloadProvider.getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url).toSet()
    }

    /**
     * Finds an exact-name remote resource in candidate order.
     *
     * @param chapter Local chapter information.
     * @param resourceNames The name of the remote resource that has been verified with the format and size.
     * @return Remove the chapter resource name.
     */
    private fun findExact(candidates: Collection<String>, resourceNames: Collection<String>): String? {
        return candidates.firstNotNullOfOrNull { candidate -> resourceNames.firstOrNull { it == candidate } }
    }

    /**
     * Extracts volume number, chapter number, segment, and chapter type.
     *
     * @param mangaTitle Manga title.
     * @param resourceNames The name of the remote resource that has been verified with the format and size.
     * @return Regular chapter keys; returns null when the number cannot be confirmed.
     */
    private fun parseSemanticParts(mangaTitle: String, rawName: String): ChapterSemanticParts? {
        val normalizedMangaTitle = mangaTitle.normalizeWidth().lowercase(Locale.ROOT)
        val normalizedName = normalizeForParsing(rawName)
        val name = if (normalizedMangaTitle.isEmpty()) {
            normalizedName
        } else {
            normalizedName.replace(normalizedMangaTitle, " ")
        }
        val volumeMatch = VOLUME_PATTERNS.firstNotNullOfOrNull { it.find(name) }
        val volume = volumeMatch?.groupValues?.get(1)?.normalizeNumber()
        val chapterMatch = CHAPTER_PATTERNS.firstNotNullOfOrNull { it.find(name) }
        val chapter = chapterMatch?.groupValues?.get(1)?.normalizeNumber()
            ?: name.removeRangeOrSelf(volumeMatch?.range)
                .let { NUMBER_PATTERN.findAll(it) }
                .map { it.value.normalizeNumber() }
                .toList()
                .singleOrNull()
            ?: return null
        val suffix = chapterMatch?.let { name.substring(it.range.last + 1) }.orEmpty()
        return ChapterSemanticParts(
            volume = volume,
            chapter = chapter,
            part = parsePart(suffix),
            kind = parseKind(name),
        )
    }

    /**
     * Converts a resource name into deterministic comparable text.
     *
     * @param resourceNames The name of the remote resource that has been verified with the format and size.
     * @param chapter Local chapter information.
     * @return Remove the chapter resource name.
     */
    private fun normalizeResourceName(rawName: String, scanlator: String?): String {
        var name = normalizeForParsing(rawName)
            .replace(SEPARATOR_PATTERN, " ")
            .trim()
        val normalizedScanlator = scanlator
            ?.normalizeWidth()
            ?.lowercase(Locale.ROOT)
            ?.replace(SEPARATOR_PATTERN, " ")
            ?.trim()
        if (!normalizedScanlator.isNullOrEmpty() && name.startsWith("$normalizedScanlator ")) {
            name = name.removePrefix(normalizedScanlator).trimStart()
        }
        return name
    }

    /**
     * Removes format suffixes and Mihon's six-character hash, then normalizes character width and case.
     *
     * @param resourceNames The name of the remote resource that has been verified with the format and size.
     * @return Remove the chapter resource name.
     */
    private fun normalizeForParsing(rawName: String): String {
        return rawName
            .replace(CBZ_SUFFIX, "")
            .replace(HASH_SUFFIX, "")
            .normalizeWidth()
            .lowercase(Locale.ROOT)
            .trim()
    }

    /**
     * Identifies segment markers following a chapter number.
     *
     * @param index An index of manga that is maintained by App uploads.
     * @return Match results; returns null when no candidate is available.
     */
    private fun parsePart(suffix: String): String? {
        val normalized = suffix.trimStart(' ', '_', '-', '.', '·', '(', '（', '[', '【')
        val chinese = CHINESE_PART.find(normalized)?.groupValues?.get(1)
        if (chinese != null) return CHINESE_PART_ORDER.getValue(chinese)
        return ENGLISH_PART.find(normalized)?.groupValues?.get(1)?.toIntOrNull()?.toString()
    }

    /**
     * Identifies regular chapters, extras, bonuses, prologues, and epilogues.
     *
     * @param chapter Local chapter information.
     * @return Remove the chapter resource name.
     */
    private fun parseKind(name: String): ChapterKind {
        return when {
            PROLOGUE_PATTERN.containsMatchIn(name) -> ChapterKind.PROLOGUE
            AFTERWORD_PATTERN.containsMatchIn(name) -> ChapterKind.AFTERWORD
            EXTRA_PATTERN.containsMatchIn(name) -> ChapterKind.EXTRA
            SPECIAL_PATTERN.containsMatchIn(name) -> ChapterKind.SPECIAL
            else -> ChapterKind.NORMAL
        }
    }

    /**
     * Applies Unicode normalization and converts full-width ASCII characters to half-width forms.
     *
     * @return Remove the chapter resource name.
     */
    private fun String.normalizeWidth(): String {
        return Normalizer.normalize(this, Normalizer.Form.NFC).map { character ->
            when (character.code) {
                in FULL_WIDTH_ASCII_RANGE -> (character.code - FULL_WIDTH_ASCII_OFFSET).toChar()
                FULL_WIDTH_SPACE -> ' '
                else -> character
            }
        }.joinToString("")
    }

    /**
     * Normalizes numeric text by removing insignificant trailing decimal zeros.
     *
     * @return Remove the chapter resource name.
     */
    private fun String.normalizeNumber(): String = BigDecimal(this).stripTrailingZeros().toPlainString()

    /**
     * Normalizes the chapter number supplied by the plugin.
     *
     * @param chapter Local chapter information.
     * @return Remove the chapter resource name.
     */
    private fun formatNumber(number: Double): String = BigDecimal.valueOf(number).stripTrailingZeros().toPlainString()

    /**
     * Removes matched range text when present so a volume number is not mistaken for a chapter number.
     *
     * @param mangaTitle Manga title.
     * @return Remove the chapter resource name.
     */
    private fun String.removeRangeOrSelf(range: IntRange?): String {
        return range?.let { replaceRange(it, " ") } ?: this
    }

    /**
     * Sorts by normalized and original names consistently across devices.
     *
     * @return Remove the chapter resource name.
     */
    private fun Collection<String>.stableSorted(): List<String> {
        return sortedWith(compareBy<String>({ normalizeForParsing(it) }, { it }))
    }

    companion object {
        private const val CURRENT_NAME_CANDIDATE_COUNT = 2
        private const val FULL_WIDTH_ASCII_OFFSET = 0xFEE0
        private const val FULL_WIDTH_SPACE = 0x3000
        private val FULL_WIDTH_ASCII_RANGE = 0xFF01..0xFF5E
        private val CBZ_SUFFIX = Regex("\\.cbz$", RegexOption.IGNORE_CASE)
        private val HASH_SUFFIX = Regex("_[0-9a-f]{6}$", RegexOption.IGNORE_CASE)
        private val SEPARATOR_PATTERN = Regex("[\\s_\\-\\u2010-\\u2015]+")
        private val NUMBER_PATTERN = Regex("[0-9]+(?:\\.[0-9]+)?")
        private val VOLUME_PATTERNS = listOf(
            Regex("第\\s*([0-9]+(?:\\.[0-9]+)?)\\s*[卷季]"),
            Regex("\\b(?:vol(?:ume)?|season|v|s)\\.?\\s*([0-9]+(?:\\.[0-9]+)?)\\b"),
        )
        private val CHAPTER_PATTERNS = listOf(
            Regex("第\\s*([0-9]+(?:\\.[0-9]+)?)\\s*[话話章回]"),
            Regex("\\b(?:chapter|chap|ch|episode|ep)\\.?\\s*#?\\s*([0-9]+(?:\\.[0-9]+)?)\\b"),
            Regex("#\\s*([0-9]+(?:\\.[0-9]+)?)\\b"),
        )
        private val CHINESE_PART = Regex("^([上中下前后])(?=$|[篇部\\s_.\\-]|\\)|）|】|\\])")
        private val CHINESE_PART_ORDER = mapOf("上" to "1", "前" to "1", "中" to "2", "后" to "2", "下" to "3")
        private val ENGLISH_PART = Regex("^(?:part|pt)\\.?\\s*([0-9]+)\\b")
        private val PROLOGUE_PATTERN = Regex("序章|序幕|\\b(?:prologue|pilot|one[ -]?shot)\\b")
        private val AFTERWORD_PATTERN = Regex("后记|後記|\\bafterword\\b")
        private val EXTRA_PATTERN = Regex("番外|外传|外傳|\\b(?:extra|bonus|omake|side[ -]?story)\\b")
        private val SPECIAL_PATTERN = Regex("特典|特别篇|特別篇|\\bspecial\\b")
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Match results for third-party chapter resources
 */
data class ThirdPartyChapterMatch(
    // The name of the remote resource that was eventually selected.
    val resourceName: String,
    // The rule level used for hit resources.
    val level: ThirdPartyChapterMatchLevel,
    // Number of candidates participating in stable ordering at the selected match tier.
    val candidateCount: Int = 1,
)

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Match results for third-party chapter resources
 */
private data class ChapterSemanticParts(
    // Volume number, or null when the file name has none.
    val volume: String?,
            // Normalized name.
    val chapter: String,
    // Segment markers such as upper, middle, lower, or Part numbers.
    val part: String?,
    // Regular chapter, extra, bonus, prologue, or epilogue.
    val kind: ChapterKind,
) {
    /**
     * Returns a stable index key without plugin URLs or device database IDs.
     *
     * @return Remove the chapter resource name.
     */
    fun asKey(): String = "v=${volume.orEmpty()}|c=$chapter|p=${part.orEmpty()}|k=${kind.name}"

    /**
     * Compares two chapter semantic records, using volume number as an exclusion only when both provide one.
     *
     * @param chapter Local chapter information.
     * @return Remove the chapter resource name.
     */
    fun matches(other: ChapterSemanticParts): Boolean {
        val volumeMatches = volume == null || other.volume == null || volume == other.volume
        return volumeMatches && chapter == other.chapter && part == other.part && kind == other.kind
    }

    /**
     * Restores semantic fields from an index key and performs compatibility comparison.
     *
     * @param chapter Local chapter information.
     * @return Remove the chapter resource name.
     */
    fun matchesKey(key: String): Boolean {
        val values = key.split('|').mapNotNull { item ->
            val separator = item.indexOf('=')
            if (separator <= 0) null else item.substring(0, separator) to item.substring(separator + 1)
        }.toMap()
        val other = ChapterSemanticParts(
            volume = values["v"]?.takeIf { it.isNotEmpty() },
            chapter = values["c"] ?: return false,
            part = values["p"]?.takeIf { it.isNotEmpty() },
            kind = values["k"]?.let { runCatching { ChapterKind.valueOf(it) }.getOrNull() } ?: return false,
        )
        return matches(other)
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Match results for third-party chapter resources
 */
private enum class ChapterKind {
            // The current official name is identical.
    NORMAL,

            // Chapter semantic inference of consistency.
    EXTRA,

    // Bonus or special chapter.
    SPECIAL,

    // Prologue, prelude, or standalone pilot.
    PROLOGUE,

            // Normalized name.
    AFTERWORD,
}

/**
 * Filter temporary files, empty CBZs and unsupported ordinary files.
 *
 * @return Participating in remote resources for chapter matching.
 */
internal fun Collection<WebDavResource>.validChapterResources(): List<WebDavResource> {
    return filter { resource ->
        val name = resource.displayName
        when {
            name.endsWith(".part", ignoreCase = true) -> false
            name.endsWith("_tmp", ignoreCase = true) -> false
            resource.isDirectory -> true
            name.endsWith(".cbz", ignoreCase = true) -> (resource.contentLength ?: 0L) > 0L
            else -> false
        }
    }
}
