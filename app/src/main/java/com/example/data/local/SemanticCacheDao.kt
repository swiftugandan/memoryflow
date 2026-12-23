package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SemanticCacheDao {

    @Query("SELECT * FROM cached_memories WHERE userId = :userId ORDER BY createdAtEpochMs DESC")
    fun observeCachedMemories(userId: String): Flow<List<CachedMemoryEntity>>

    @Query("SELECT * FROM cached_memories WHERE userId = :userId ORDER BY createdAtEpochMs DESC")
    suspend fun getCachedMemories(userId: String): List<CachedMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedMemories(entities: List<CachedMemoryEntity>)

    @Query("DELETE FROM cached_memories WHERE userId = :userId AND itemId = :itemId")
    suspend fun deleteCachedMemory(userId: String, itemId: String)

    @Query("DELETE FROM cached_memories WHERE userId = :userId")
    suspend fun clearCachedMemoriesForUser(userId: String)

    @Query(
        """
        SELECT cm.itemId FROM cached_memories cm
        JOIN cached_memories_fts fts ON cm.rowid = fts.rowid
        WHERE cm.userId = :userId AND cached_memories_fts MATCH :ftsQuery
        ORDER BY cm.createdAtEpochMs DESC
        LIMIT :limit
        """
    )
    suspend fun searchCachedMemoryIdsFts(
        userId: String,
        ftsQuery: String,
        limit: Int = 80
    ): List<String>

    @Query("SELECT * FROM memory_embeddings WHERE userId = :userId")
    suspend fun getEmbeddingsForUser(userId: String): List<MemoryEmbeddingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmbeddings(entities: List<MemoryEmbeddingEntity>)

    @Query("DELETE FROM memory_embeddings WHERE userId = :userId AND itemId = :itemId")
    suspend fun deleteEmbedding(userId: String, itemId: String)

    @Query("DELETE FROM memory_embeddings WHERE userId = :userId")
    suspend fun clearEmbeddingsForUser(userId: String)

    @Query("SELECT * FROM pending_deletes WHERE userId = :userId ORDER BY queuedAtEpochMs ASC")
    fun observePendingDeletes(userId: String): Flow<List<PendingDeleteEntity>>

    @Query("SELECT * FROM pending_deletes WHERE userId = :userId ORDER BY queuedAtEpochMs ASC")
    suspend fun getPendingDeletesForUser(userId: String): List<PendingDeleteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingDeletes(entities: List<PendingDeleteEntity>)

    @Query("DELETE FROM pending_deletes WHERE `key` = :key")
    suspend fun deletePendingDelete(key: String)

    @Query("DELETE FROM pending_deletes WHERE userId = :userId")
    suspend fun clearPendingDeletesForUser(userId: String)
}
