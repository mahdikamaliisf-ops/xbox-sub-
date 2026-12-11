package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "translation_history")
data class TranslationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val gameTitle: String,
    val groupId: String,
    val translatedText: String,
    val rawOriginalText: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val sequenceNumber: Long = 0L
)

@Entity(tableName = "custom_glossary")
data class GlossaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceEn: String,
    val targetFa: String,
    val isCharacterOrLocation: Boolean = false
)

@Dao
interface HistoryDao {
    @Query("SELECT * FROM translation_history ORDER BY timestampMs DESC, sequenceNumber DESC")
    fun observeAll(): Flow<List<TranslationHistoryEntity>>

    @Query("SELECT DISTINCT gameTitle FROM translation_history ORDER BY gameTitle ASC")
    fun observeGameTitles(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: TranslationHistoryEntity)

    @Query("DELETE FROM translation_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM translation_history WHERE gameTitle = :gameTitle")
    suspend fun deleteByGame(gameTitle: String)

    @Query("DELETE FROM translation_history")
    suspend fun clearAll()
}

@Dao
interface GlossaryDao {
    @Query("SELECT * FROM custom_glossary ORDER BY sourceEn ASC")
    fun observeAll(): Flow<List<GlossaryEntity>>

    @Query("SELECT * FROM custom_glossary")
    suspend fun getAllSnapshot(): List<GlossaryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: GlossaryEntity)

    @Query("DELETE FROM custom_glossary WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(
    entities = [TranslationHistoryEntity::class, GlossaryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun glossaryDao(): GlossaryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "xboxsub_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

class HistoryRepository(private val db: AppDatabase) {
    val allHistory: Flow<List<TranslationHistoryEntity>> = db.historyDao().observeAll()
    val gameTitles: Flow<List<String>> = db.historyDao().observeGameTitles()
    val customGlossary: Flow<List<GlossaryEntity>> = db.glossaryDao().observeAll()

    suspend fun recordApprovedTranslation(
        gameTitle: String,
        groupId: String,
        translatedText: String,
        rawOriginalText: String?,
        saveRaw: Boolean,
        sequenceNumber: Long
    ) {
        val cleanGame = gameTitle.trim().ifEmpty { "بازی عمومی" }
        db.historyDao().insert(
            TranslationHistoryEntity(
                gameTitle = cleanGame,
                groupId = groupId,
                translatedText = translatedText,
                rawOriginalText = if (saveRaw) rawOriginalText else null,
                timestampMs = System.currentTimeMillis(),
                sequenceNumber = sequenceNumber
            )
        )
    }

    suspend fun deleteEntry(id: Long) = db.historyDao().deleteById(id)

    suspend fun deleteGameHistory(gameTitle: String) = db.historyDao().deleteByGame(gameTitle)

    suspend fun clearAllHistory() = db.historyDao().clearAll()

    suspend fun addGlossaryEntry(sourceEn: String, targetFa: String, isCharacterOrLocation: Boolean) {
        val cleanEn = sourceEn.trim()
        val cleanFa = targetFa.trim()
        if (cleanEn.isNotEmpty() && cleanFa.isNotEmpty()) {
            db.glossaryDao().insert(
                GlossaryEntity(
                    sourceEn = cleanEn,
                    targetFa = cleanFa,
                    isCharacterOrLocation = isCharacterOrLocation
                )
            )
        }
    }

    suspend fun deleteGlossaryEntry(id: Long) = db.glossaryDao().deleteById(id)

    suspend fun getGlossarySnapshot(): List<GlossaryEntity> = db.glossaryDao().getAllSnapshot()
}
