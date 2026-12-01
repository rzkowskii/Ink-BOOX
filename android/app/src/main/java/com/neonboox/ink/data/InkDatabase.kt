package com.neonboox.ink.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        NotebookEntity::class,
        PageEntity::class,
        StrokeEntity::class,
        ContentBlockEntity::class,
        InkwellMemoryEntity::class,
        ReminderEntity::class,
        AgentTaskEntity::class,
        RiddleMemoryEntity::class,
        RiddleMemoryStrokePayloadEntity::class,
    ],
    version = 2,
    exportSchema = true
)
abstract class InkDatabase : RoomDatabase() {
    abstract fun notebookDao(): NotebookDao
    abstract fun pageDao(): PageDao
    abstract fun strokeDao(): StrokeDao
    abstract fun contentBlockDao(): ContentBlockDao
    abstract fun inkwellMemoryDao(): InkwellMemoryDao
    abstract fun reminderDao(): ReminderDao
    abstract fun agentTaskDao(): AgentTaskDao
    abstract fun riddleMemoryDao(): RiddleMemoryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `riddle_memories` (
                        `id` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `dateLabel` TEXT NOT NULL,
                        `transcript` TEXT NOT NULL,
                        `reply` TEXT NOT NULL,
                        `canvasWidth` INTEGER NOT NULL,
                        `canvasHeight` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_riddle_memories_timestampMs` ON `riddle_memories` (`timestampMs`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `riddle_memory_strokes` (
                        `memoryId` TEXT NOT NULL,
                        `strokesJson` TEXT NOT NULL,
                        PRIMARY KEY(`memoryId`),
                        FOREIGN KEY(`memoryId`) REFERENCES `riddle_memories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: InkDatabase? = null

        fun getInstance(context: Context): InkDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    InkDatabase::class.java,
                    "ink_notebook.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
