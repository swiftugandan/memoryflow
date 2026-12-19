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

    @Query("SELECT * FROM memory_embeddings WHERE userId = :userId")
    suspend fun getEmbeddingsForUser(userId: String): List<MemoryEmbeddingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmbeddings(entities: List<MemoryEmbeddingEntity>)

    @Query("DELETE FROM memory_embeddings WHERE userId = :userId AND itemId = :itemId")
    suspend fun deleteEmbedding(userId: String, itemId: String)

    @Query("DELETE FROM memory_embeddings WHERE userId = :userId")
    suspend fun clearEmbeddingsForUser(userId: String)
}
