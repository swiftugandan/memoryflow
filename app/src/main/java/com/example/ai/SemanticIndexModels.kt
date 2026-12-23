package com.example.ai

import androidx.compose.runtime.Immutable
import com.example.data.MemoryItem

enum class SemanticIndexStage {
    IDLE,
    DOWNLOADING_MODEL,
    INDEXING,
    READY,
    DEGRADED_LEXICAL
}

@Immutable
data class SemanticIndexStatus(
    val stage: SemanticIndexStage = SemanticIndexStage.IDLE,
    val totalCorpusCount: Int = 0,
    val indexedCount: Int = 0,
    val pendingEnrichmentCount: Int = 0,
    val topThemes: List<String> = emptyList(),
    val errorMessage: String? = null
) {
    val isVectorSearchReady: Boolean
        get() = indexedCount > 0 && stage != SemanticIndexStage.DEGRADED_LEXICAL
}

@Immutable
data class HybridSearchHit(
    val item: MemoryItem,
    val rrfScore: Double,
    val cosineSimilarity: Float?,
    val lexicalMatched: Boolean,
    val isSemanticOnly: Boolean
)

data class SemanticCollisionPair(
    val itemA: MemoryItem,
    val itemB: MemoryItem,
    val cosineSimilarity: Float
)

data class CollisionSelection(
    val pool: List<MemoryItem>,
    val goldilocksPairs: List<SemanticCollisionPair>
)
