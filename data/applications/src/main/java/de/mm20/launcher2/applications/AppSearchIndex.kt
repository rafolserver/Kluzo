package de.mm20.launcher2.applications

import de.mm20.launcher2.search.ResultScore
import de.mm20.launcher2.search.StringNormalizer

internal data class PreNormalizedAppEntry<T>(
    val item: T,
    val label: String,
    val aliases: List<String>,
    val keywords: List<String>,
    val normalizerId: String,
    val normalizedLabel: String,
    val normalizedAliases: List<String>,
    val normalizedKeywords: List<String>,
)

internal object AppKeywordExtractor {
    private val SPLIT_REGEX = Regex("[._\\-]+")
    private val CAMEL_CASE_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")
    private val GENERIC_TOKENS = setOf(
        "com",
        "org",
        "net",
        "io",
        "app",
        "apps",
        "android",
        "google",
        "mobile",
        "client",
        "launcher",
        "activity",
        "main",
        "ui",
        "sec",
        "samsung",
        "miui",
        "provider",
        "service",
        "impl",
        "core",
        "internal",
    )

    fun extractKeywords(packageName: String, label: String): List<String> {
        val labelLower = label.lowercase()
        val keywords = LinkedHashSet<String>()
        for (rawSegment in packageName.split(SPLIT_REGEX)) {
            if (rawSegment.isBlank()) continue
            for (token in rawSegment.split(CAMEL_CASE_BOUNDARY)) {
                val cleaned = token.trim()
                if (cleaned.length < 3) continue
                val lower = cleaned.lowercase()
                if (lower in GENERIC_TOKENS) continue
                if (lower == labelLower) continue
                keywords.add(cleaned)
            }
        }
        return keywords.toList()
    }

    fun extractAliases(
        className: String,
        targetActivity: String?,
        labelOverride: String?,
    ): List<String> {
        val aliases = LinkedHashSet<String>()
        if (!labelOverride.isNullOrBlank()) {
            aliases.add(labelOverride)
        }
        if (targetActivity != null) {
            val simpleName = className.substringAfterLast('.').substringAfterLast('$')
                .removeSuffix("Activity")
                .removeSuffix("Alias")
                .trim()
            if (simpleName.length >= 3) {
                aliases.add(simpleName)
            }
        }
        return aliases.toList()
    }
}

internal class AppSearchIndex<T>(
    private val stringNormalizer: StringNormalizer,
) {
    fun createEntry(
        item: T,
        label: String,
        aliases: List<String> = emptyList(),
        keywords: List<String> = emptyList(),
    ): PreNormalizedAppEntry<T> {
        val normalizerId = stringNormalizer.id
        val normalizedLabel = stringNormalizer.normalize(label)
        val normalizedAliases = aliases
            .asSequence()
            .filter { it.isNotBlank() }
            .map { stringNormalizer.normalize(it) }
            .filter { it.isNotBlank() && it != normalizedLabel }
            .distinct()
            .toList()
        val normalizedKeywords = keywords
            .asSequence()
            .filter { it.isNotBlank() }
            .map { stringNormalizer.normalize(it) }
            .filter { it.isNotBlank() && it != normalizedLabel && !normalizedAliases.contains(it) }
            .distinct()
            .toList()
        return PreNormalizedAppEntry(
            item = item,
            label = label,
            aliases = aliases,
            keywords = keywords,
            normalizerId = normalizerId,
            normalizedLabel = normalizedLabel,
            normalizedAliases = normalizedAliases,
            normalizedKeywords = normalizedKeywords,
        )
    }

    fun refreshIfNormalizerChanged(
        entries: List<PreNormalizedAppEntry<T>>,
    ): List<PreNormalizedAppEntry<T>> {
        val currentId = stringNormalizer.id
        if (entries.all { it.normalizerId == currentId }) {
            return entries
        }
        return entries.map { entry ->
            if (entry.normalizerId == currentId) {
                entry
            } else {
                createEntry(
                    item = entry.item,
                    label = entry.label,
                    aliases = entry.aliases,
                    keywords = entry.keywords,
                )
            }
        }
    }

    fun scoreEntries(
        entries: List<PreNormalizedAppEntry<T>>,
        query: String,
    ): List<Pair<T, ResultScore>> {
        if (entries.isEmpty()) return emptyList()
        val normalizedQuery = stringNormalizer.normalize(query)
        val includeKeywords = normalizedQuery.length >= MIN_KEYWORD_QUERY_LENGTH
        val refreshed = refreshIfNormalizerChanged(entries)
        val results = ArrayList<Pair<T, ResultScore>>()
        for (entry in refreshed) {
            val primaryFields = if (entry.normalizedAliases.isEmpty()) {
                listOf(entry.normalizedLabel)
            } else {
                buildList(1 + entry.normalizedAliases.size) {
                    add(entry.normalizedLabel)
                    addAll(entry.normalizedAliases)
                }
            }
            val secondaryFields = if (includeKeywords && entry.normalizedKeywords.isNotEmpty()) {
                entry.normalizedKeywords
            } else {
                emptyList()
            }
            val score = ResultScore.from(
                query = normalizedQuery,
                primaryFields = primaryFields,
                secondaryFields = secondaryFields,
            )
            if (score.score >= MATCH_THRESHOLD) {
                results.add(entry.item to score)
            }
        }
        return results
    }

    companion object {
        const val MATCH_THRESHOLD = 0.8f
        const val MIN_KEYWORD_QUERY_LENGTH = 3
    }
}
