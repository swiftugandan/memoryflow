package com.example.core

/**
 * Pure, stateless HTML entity decoder and whitespace normalizer.
 * Shared by [com.example.data.UrlMetadataExtractor] and [com.example.data.GoogleKeepImporter]
 * without allocating networking resources.
 */
object HtmlTextCleaner {

    private val NUMERIC_ENTITY_REGEX = Regex("""&#(x[0-9a-fA-F]+|[0-9]+);""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun clean(input: String): String {
        val withNamed = decodeNamedEntities(input)
        val withNumeric = decodeNumericEntities(withNamed)
        return withNumeric.replace(WHITESPACE_REGEX, " ").trim()
    }

    /**
     * Decodes HTML entities while preserving intentional line breaks (useful for Keep notes).
     */
    fun decodeEntitiesPreservingNewlines(input: String): String {
        val withNamed = decodeNamedEntities(input)
        return decodeNumericEntities(withNamed)
    }

    private fun decodeNamedEntities(input: String): String = input
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&mdash;", "—")
        .replace("&ndash;", "–")
        .replace("&rsquo;", "’")
        .replace("&lsquo;", "‘")
        .replace("&rdquo;", "”")
        .replace("&ldquo;", "“")
        .replace("&hellip;", "…")

    private fun decodeNumericEntities(input: String): String =
        NUMERIC_ENTITY_REGEX.replace(input) { match ->
            val raw = match.groupValues[1]
            val codePoint = if (raw.startsWith("x", ignoreCase = true)) {
                raw.drop(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull(10)
            }
            if (codePoint != null && codePoint in 32..0x10FFFF) {
                runCatching { String(Character.toChars(codePoint)) }.getOrDefault(" ")
            } else {
                " "
            }
        }
}
