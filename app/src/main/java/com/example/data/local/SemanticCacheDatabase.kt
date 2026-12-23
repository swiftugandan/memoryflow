package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CachedMemoryEntity::class,
        CachedMemoryFtsEntity::class,
        MemoryEmbeddingEntity::class,
        PendingDeleteEntity::class,
        MemoryEdgeEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class SemanticCacheDatabase : RoomDatabase() {
    abstract fun semanticCacheDao(): SemanticCacheDao

    companion object {
        @Volatile
        private var instance: SemanticCacheDatabase? = null

        /**
         * Targeted migration from v2 -> v3 that preserves existing `cached_memories` and
         * `memory_embeddings` rows (avoiding expensive on-device re-embedding), adds the
         * Room-managed FTS4 content index + sync triggers + rebuild, and creates `pending_deletes`.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `cached_memories_fts` USING FTS4(
                        `title` TEXT NOT NULL,
                        `aiSummary` TEXT NOT NULL,
                        `conceptsJson` TEXT NOT NULL,
                        `entitiesJson` TEXT NOT NULL,
                        `userWhisper` TEXT,
                        `rawText` TEXT,
                        content=`cached_memories`
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_cached_memories_fts_BEFORE_UPDATE
                    BEFORE UPDATE ON `cached_memories`
                    BEGIN
                        DELETE FROM `cached_memories_fts` WHERE `docid`=OLD.`rowid`;
                    END
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_cached_memories_fts_BEFORE_DELETE
                    BEFORE DELETE ON `cached_memories`
                    BEGIN
                        DELETE FROM `cached_memories_fts` WHERE `docid`=OLD.`rowid`;
                    END
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_cached_memories_fts_AFTER_UPDATE
                    AFTER UPDATE ON `cached_memories`
                    BEGIN
                        INSERT INTO `cached_memories_fts`(`docid`, `title`, `aiSummary`, `conceptsJson`, `entitiesJson`, `userWhisper`, `rawText`)
                        VALUES (NEW.`rowid`, NEW.`title`, NEW.`aiSummary`, NEW.`conceptsJson`, NEW.`entitiesJson`, NEW.`userWhisper`, NEW.`rawText`);
                    END
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_cached_memories_fts_AFTER_INSERT
                    AFTER INSERT ON `cached_memories`
                    BEGIN
                        INSERT INTO `cached_memories_fts`(`docid`, `title`, `aiSummary`, `conceptsJson`, `entitiesJson`, `userWhisper`, `rawText`)
                        VALUES (NEW.`rowid`, NEW.`title`, NEW.`aiSummary`, NEW.`conceptsJson`, NEW.`entitiesJson`, NEW.`userWhisper`, NEW.`rawText`);
                    END
                    """.trimIndent()
                )
                // Populate the newly created FTS4 index from existing cached memories
                db.execSQL("INSERT INTO `cached_memories_fts`(`cached_memories_fts`) VALUES('rebuild')")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_deletes` (
                        `key` TEXT NOT NULL,
                        `userId` TEXT NOT NULL,
                        `targetType` TEXT NOT NULL,
                        `targetId` TEXT NOT NULL,
                        `queuedAtEpochMs` INTEGER NOT NULL,
                        PRIMARY KEY(`key`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Targeted migration from v3 -> v4 that preserves all cached memories, FTS4 index,
         * embeddings, and pending deletes while creating the local `memory_edges` graph table.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_edges` (
                        `userId` TEXT NOT NULL,
                        `sourceId` TEXT NOT NULL,
                        `targetId` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `weight` REAL NOT NULL,
                        `rationale` TEXT,
                        `updatedAtEpochMs` INTEGER NOT NULL,
                        PRIMARY KEY(`userId`, `sourceId`, `targetId`, `kind`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_memory_edges_userId_sourceId` ON `memory_edges` (`userId`, `sourceId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_memory_edges_userId_targetId` ON `memory_edges` (`userId`, `targetId`)"
                )
            }
        }

        fun getInstance(context: Context): SemanticCacheDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SemanticCacheDatabase::class.java,
                    "memoryflow_semantic_cache.db"
                )
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
