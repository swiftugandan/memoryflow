package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [CachedMemoryEntity::class, MemoryEmbeddingEntity::class],
    version = 2,
    exportSchema = false
)
abstract class SemanticCacheDatabase : RoomDatabase() {
    abstract fun semanticCacheDao(): SemanticCacheDao

    companion object {
        @Volatile
        private var instance: SemanticCacheDatabase? = null

        fun getInstance(context: Context): SemanticCacheDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SemanticCacheDatabase::class.java,
                    "memoryflow_semantic_cache.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
