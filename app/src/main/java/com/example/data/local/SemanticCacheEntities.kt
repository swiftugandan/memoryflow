package com.example.data.local

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.MemoryItem
import com.google.firebase.Timestamp
import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Date

@Entity(
    tableName = "cached_memories",
    primaryKeys = ["userId", "itemId"]
)
data class CachedMemoryEntity(
    val userId: String,
    val itemId: String,
    val type: String,
    val title: String,
    val rawUrl: String?,
    val sourceDomain: String?,
    val rawText: String?,
    val imageUrl: String?,
    val imageBase64Thumbnail: String?,
    val userWhisper: String?,
    val aiSummary: String,
    val aestheticOrTone: String?,
    val conceptsJson: String,
    val entitiesJson: String,
    val nuggetsJson: String,
    val relatedItemIdsJson: String,
    val relatedBridgesJson: String,
    val enrichmentStatus: String,
    val bookmarked: Boolean,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val intent: String? = null,
    val classificationConfidence: Double? = null,
    val classificationState: String? = null,
    val classificationLocked: Boolean = false,
    val suggestedProjectId: String? = null,
    val suggestedProjectReason: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
) {
    fun toMemoryItem(): MemoryItem = MemoryItem(
        id = itemId,
        userId = userId,
        type = type,
        title = title,
        rawUrl = rawUrl,
        sourceDomain = sourceDomain,
        rawText = rawText,
        imageUrl = imageUrl,
        imageBase64Thumbnail = imageBase64Thumbnail,
        userWhisper = userWhisper,
        aiSummary = aiSummary,
        aestheticOrTone = aestheticOrTone,
        concepts = jsonToStringList(conceptsJson),
        entities = jsonToStringList(entitiesJson),
        nuggets = jsonToStringList(nuggetsJson),
        relatedItemIds = jsonToStringList(relatedItemIdsJson),
        relatedBridges = jsonToStringList(relatedBridgesJson),
        enrichmentStatus = enrichmentStatus,
        bookmarked = bookmarked,
        categoryId = categoryId,
        categoryName = categoryName,
        intent = intent,
        classificationConfidence = classificationConfidence,
        classificationState = classificationState,
        classificationLocked = classificationLocked,
        suggestedProjectId = suggestedProjectId,
        suggestedProjectReason = suggestedProjectReason,
        createdAt = createdAtEpochMs.takeIf { it > 0L }?.let { Timestamp(Date(it)) },
        updatedAt = updatedAtEpochMs.takeIf { it > 0L }?.let { Timestamp(Date(it)) }
    )

    companion object {
        fun fromMemoryItem(userId: String, item: MemoryItem): CachedMemoryEntity = CachedMemoryEntity(
            userId = userId,
            itemId = item.id,
            type = item.type,
            title = item.title,
            rawUrl = item.rawUrl,
            sourceDomain = item.sourceDomain,
            rawText = item.rawText,
            imageUrl = item.imageUrl,
            imageBase64Thumbnail = item.imageBase64Thumbnail,
            userWhisper = item.userWhisper,
            aiSummary = item.aiSummary,
            aestheticOrTone = item.aestheticOrTone,
            conceptsJson = stringListToJson(item.concepts),
            entitiesJson = stringListToJson(item.entities),
            nuggetsJson = stringListToJson(item.nuggets),
            relatedItemIdsJson = stringListToJson(item.relatedItemIds),
            relatedBridgesJson = stringListToJson(item.relatedBridges),
            enrichmentStatus = item.enrichmentStatus,
            bookmarked = item.bookmarked,
            categoryId = item.categoryId,
            categoryName = item.categoryName,
            intent = item.intent,
            classificationConfidence = item.classificationConfidence,
            classificationState = item.classificationState,
            classificationLocked = item.classificationLocked,
            suggestedProjectId = item.suggestedProjectId,
            suggestedProjectReason = item.suggestedProjectReason,
            createdAtEpochMs = item.createdAt?.toDate()?.time ?: 0L,
            updatedAtEpochMs = item.updatedAt?.toDate()?.time ?: 0L
        )
    }
}

/**
 * Room-managed SQLite FTS4 content table mirroring searchable text columns of [CachedMemoryEntity].
 * Uses FTS4 (not FTS5) for guaranteed compatibility across API 24–37.
 */
@Fts4(contentEntity = CachedMemoryEntity::class)
@Entity(tableName = "cached_memories_fts")
data class CachedMemoryFtsEntity(
    val title: String,
    val aiSummary: String,
    val conceptsJson: String,
    val entitiesJson: String,
    val userWhisper: String?,
    val rawText: String?
)

/**
 * Durable outbox for undo-window deletions so swiping the app away mid-snackbar still commits
 * deletions cleanly via [com.example.work.PendingDeleteWorker].
 */
@Entity(tableName = "pending_deletes")
data class PendingDeleteEntity(
    @PrimaryKey val key: String,
    val userId: String,
    val targetType: String,
    val targetId: String,
    val queuedAtEpochMs: Long
) {
    companion object {
        const val TYPE_ITEM = "item"
        const val TYPE_PROJECT = "project"

        fun create(
            userId: String,
            targetType: String,
            targetId: String,
            queuedAtEpochMs: Long = System.currentTimeMillis()
        ): PendingDeleteEntity = PendingDeleteEntity(
            key = "$userId|$targetType|$targetId",
            userId = userId,
            targetType = targetType,
            targetId = targetId,
            queuedAtEpochMs = queuedAtEpochMs
        )
    }
}

@Entity(
    tableName = "memory_embeddings",
    primaryKeys = ["userId", "itemId"]
)
data class MemoryEmbeddingEntity(
    val userId: String,
    val itemId: String,
    val contentHash: String,
    val modelVersion: String,
    val dimensions: Int,
    val vectorBlob: ByteArray,
    val indexedAtEpochMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MemoryEmbeddingEntity) return false
        return userId == other.userId &&
            itemId == other.itemId &&
            contentHash == other.contentHash &&
            modelVersion == other.modelVersion &&
            dimensions == other.dimensions &&
            indexedAtEpochMs == other.indexedAtEpochMs &&
            vectorBlob.contentEquals(other.vectorBlob)
    }

    override fun hashCode(): Int {
        var result = userId.hashCode()
        result = 31 * result + itemId.hashCode()
        result = 31 * result + contentHash.hashCode()
        result = 31 * result + modelVersion.hashCode()
        result = 31 * result + dimensions
        result = 31 * result + vectorBlob.contentHashCode()
        result = 31 * result + indexedAtEpochMs.hashCode()
        return result
    }
}

/**
 * Local knowledge-graph edge table persisting explicit AI bridges, semantic neighbor links,
 * and shared-entity relationships for fast multi-hop retrieval and insight queries.
 */
@Entity(
    tableName = "memory_edges",
    primaryKeys = ["userId", "sourceId", "targetId", "kind"],
    indices = [
        Index(value = ["userId", "sourceId"]),
        Index(value = ["userId", "targetId"])
    ]
)
data class MemoryEdgeEntity(
    val userId: String,
    val sourceId: String,
    val targetId: String,
    val kind: String,
    val weight: Float,
    val rationale: String? = null,
    val updatedAtEpochMs: Long
) {
    companion object {
        const val KIND_EXPLICIT_BRIDGE = "explicit_bridge"
        const val KIND_SEMANTIC_NEIGHBOR = "semantic_neighbor"
        const val KIND_SHARED_ENTITY = "shared_entity"
    }
}

/**
 * Sanitizes free-form user input into a safe SQLite FTS4 MATCH prefix query.
 */
object FtsQueryBuilder {
    private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}]{2,}")
    private val RESERVED_OPERATORS = setOf("and", "or", "not", "near")

    fun buildMatchQuery(rawQuery: String): String? {
        val tokens = TOKEN_REGEX.findAll(rawQuery.lowercase())
            .map { it.value }
            .filter { it !in RESERVED_OPERATORS }
            .distinct()
            .take(8)
            .toList()
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" ") { "$it*" }
    }
}

object VectorBlobCodec {
    fun encode(vector: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) {
            buf.putFloat(v)
        }
        return buf.array()
    }

    fun decode(blob: ByteArray): FloatArray {
        if (blob.isEmpty() || blob.size % 4 != 0) return FloatArray(0)
        val count = blob.size / 4
        val buf = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(count) { buf.getFloat() }
    }
}

private fun stringListToJson(items: List<String>): String {
    if (items.isEmpty()) return "[]"
    val arr = JSONArray()
    items.forEach { arr.put(it) }
    return arr.toString()
}

private fun jsonToStringList(raw: String): List<String> {
    if (raw.isBlank() || raw == "[]") return emptyList()
    return try {
        val arr = JSONArray(raw)
        List(arr.length()) { idx -> arr.optString(idx, "") }.filter { it.isNotEmpty() }
    } catch (_: Exception) {
        emptyList()
    }
}
