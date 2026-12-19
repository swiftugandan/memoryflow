package com.example.ai

import com.example.data.MemoryItem
import org.json.JSONArray

/**
 * Keeps AI prose human-readable by:
 * 1. Resolving compact 1-based reference indices ([Ref 1], [Ref 2], ...) back to Firestore IDs
 *    so models never see or echo random document IDs.
 * 2. Cleaning any leaked Firestore/Keep IDs or bracketed ref tags from both new AI output
 *    and previously persisted chat messages.
 */
object CitationFormatter {

    // Matches explicit id=... tags such as [id=8fK2xPq9LmN3vRtY1wZ0], (id: keep_abc12345), etc.
    private val BRACKETED_ID_TAG_REGEX = Regex(
        """\s*[\[(]\s*(?:item\s*)?id\s*[:=]\s*[A-Za-z0-9_-]{6,64}(?:\s*,\s*(?:id\s*[:=]\s*)?[A-Za-z0-9_-]{6,64})*\s*[\])]""",
        RegexOption.IGNORE_CASE
    )

    // Matches bare "id=..." or "itemId=..." outside brackets
    private val BARE_ID_ASSIGNMENT_REGEX = Regex(
        """\b(?:item)?id\s*[:=]\s*[A-Za-z0-9_-]{8,64}\b""",
        RegexOption.IGNORE_CASE
    )

    // Matches bracketed/parenthetical Keep IDs like (keep_9a8f12c34b56...) or [keep_9a8f12c34b56...]
    private val BRACKETED_KEEP_ID_REGEX = Regex(
        """\s*[\[(]\s*keep_[A-Za-z0-9_-]{6,48}(?:\s*,\s*keep_[A-Za-z0-9_-]{6,48})*\s*[\])]""",
        RegexOption.IGNORE_CASE
    )

    // Matches standalone Keep IDs like keep_9a8f12c34b567890
    private val BARE_KEEP_ID_REGEX = Regex(
        """\bkeep_[A-Za-z0-9_-]{8,48}\b""",
        RegexOption.IGNORE_CASE
    )

    // Matches Firestore auto-generated 18-28 char alphanumeric IDs wrapped in (...) or [...]
    // Requires at least one digit and at least one uppercase + lowercase letter to avoid normal words.
    private val BRACKETED_RANDOM_ID_REGEX = Regex(
        """\s*[\[(]\s*(?=[A-Za-z0-9_-]*[0-9])(?=[A-Za-z0-9_-]*[a-z])(?=[A-Za-z0-9_-]*[A-Z])[A-Za-z0-9_-]{16,32}\s*[\])]"""
    )

    // Matches bare 20-char mixed-case+digit Firestore IDs (e.g., 8fK2xPq9LmN3vRtY1wZ0)
    private val BARE_RANDOM_ID_REGEX = Regex(
        """\b(?=[A-Za-z0-9]*[0-9])(?=[A-Za-z0-9]*[a-z])(?=[A-Za-z0-9]*[A-Z])[A-Za-z0-9]{18,28}\b"""
    )

    // Matches bracketed reference numbers such as [Ref 1], [Ref 1, 2], (Ref 3), [1], [1, 2]
    private val BRACKETED_REF_REGEX = Regex(
        """\s*(?:\[\s*(?:Ref\s*#?\s*)?\d+(?:\s*,\s*(?:Ref\s*#?\s*)?\d+)*\s*\]|\(\s*Ref\s*#?\s*\d+(?:\s*,\s*(?:Ref\s*#?\s*)?\d+)*\s*\))""",
        RegexOption.IGNORE_CASE
    )

    // Collapses repeated horizontal spaces while keeping line breaks intact
    private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")
    private val SPACE_BEFORE_PUNCT_REGEX = Regex("""[ \t]+([.,;:!?])""")
    private val EMPTY_PARENS_REGEX = Regex("""\s*(?:\(\s*\)|\[\s*\])""")

    /**
     * Resolves a 1-based ref number (integer or string like "1", "Ref 1", "[1]") to an item ID.
     */
    fun resolveRefToItemId(rawRef: Any?, indexedItems: List<MemoryItem>): String? {
        if (rawRef == null || indexedItems.isEmpty()) return null
        val index = when (rawRef) {
            is Int -> rawRef
            is Number -> rawRef.toInt()
            is String -> {
                val trimmed = rawRef.trim()
                // Fallback: if model returned an exact valid ID anyway, accept it
                indexedItems.firstOrNull { it.id == trimmed }?.let { return it.id }
                Regex("""\d+""").find(trimmed)?.value?.toIntOrNull()
            }
            else -> null
        } ?: return null
        return indexedItems.getOrNull(index - 1)?.id
    }

    /**
     * Extracts valid deduplicated item IDs from a JSONArray of 1-based ref numbers.
     */
    fun resolveRefArray(
        arr: JSONArray?,
        indexedItems: List<MemoryItem>,
        max: Int = 6
    ): List<String> {
        if (arr == null || indexedItems.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            if (arr.isNull(i)) continue
            val resolved = resolveRefToItemId(arr.opt(i), indexedItems)
            if (resolved != null && resolved !in out) {
                out.add(resolved)
                if (out.size >= max) break
            }
        }
        return out
    }

    /**
     * Cleans leaked document IDs and bracketed reference markers from AI prose.
     * If a known archive item ID appears without its title nearby, replaces it with the
     * item's human-readable title; if the title is already right beside it, strips the ID cleanly.
     */
    fun cleanProse(
        text: String,
        itemsById: Map<String, MemoryItem> = emptyMap(),
        stripRefNumbers: Boolean = true
    ): String {
        if (text.isBlank()) return text
        var cleaned = text

        // 1. Replace or strip known item IDs with awareness of their human titles
        if (itemsById.isNotEmpty()) {
            val knownItems = itemsById.values
                .filter { it.id.length >= 8 }
                .sortedByDescending { it.id.length }

            for (item in knownItems) {
                if (!cleaned.contains(item.id, ignoreCase = false)) continue
                val escapedId = Regex.escape(item.id)
                val title = item.title.trim()

                // Bracketed/parenthetical forms like [id=XYZ], (id: XYZ), (XYZ), [XYZ]
                val bracketPattern = Regex(
                    """\s*[\[(]\s*(?:(?:item\s*)?id\s*[:=]\s*)?$escapedId\s*[\])]""",
                    RegexOption.IGNORE_CASE
                )
                cleaned = bracketPattern.replace(cleaned) { match ->
                    val prefixWindow = cleaned.substring(
                        (match.range.first - (title.length + 16)).coerceAtLeast(0),
                        match.range.first
                    )
                    if (title.isBlank() || prefixWindow.contains(title, ignoreCase = true)) {
                        ""
                    } else {
                        " \"$title\""
                    }
                }

                // Bare id=XYZ or standalone XYZ
                val barePattern = Regex(
                    """(?:\b(?:item)?id\s*[:=]\s*)?$escapedId""",
                    RegexOption.IGNORE_CASE
                )
                cleaned = barePattern.replace(cleaned) { match ->
                    val prefixWindow = cleaned.substring(
                        (match.range.first - (title.length + 16)).coerceAtLeast(0),
                        match.range.first
                    )
                    if (title.isBlank() || prefixWindow.contains(title, ignoreCase = true)) {
                        ""
                    } else {
                        "\"$title\""
                    }
                }
            }
        }

        // 2. Strip any remaining unrecognized raw IDs (e.g. deleted items or mutated IDs)
        cleaned = BRACKETED_ID_TAG_REGEX.replace(cleaned, "")
        cleaned = BRACKETED_KEEP_ID_REGEX.replace(cleaned, "")
        cleaned = BRACKETED_RANDOM_ID_REGEX.replace(cleaned, "")
        cleaned = BARE_ID_ASSIGNMENT_REGEX.replace(cleaned, "")
        cleaned = BARE_KEEP_ID_REGEX.replace(cleaned, "")
        cleaned = BARE_RANDOM_ID_REGEX.replace(cleaned, "")

        // 3. Strip leaked bracketed ref indices like [Ref 1] or [1, 2]
        if (stripRefNumbers) {
            cleaned = BRACKETED_REF_REGEX.replace(cleaned, "")
        }

        // 4. Clean up punctuation/spacing artifacts while preserving line breaks
        cleaned = EMPTY_PARENS_REGEX.replace(cleaned, "")
        cleaned = SPACE_BEFORE_PUNCT_REGEX.replace(cleaned, "$1")
        cleaned = MULTI_SPACE_REGEX.replace(cleaned, " ")

        return cleaned.lines()
            .joinToString("\n") { it.trimEnd() }
            .trim()
    }
}
