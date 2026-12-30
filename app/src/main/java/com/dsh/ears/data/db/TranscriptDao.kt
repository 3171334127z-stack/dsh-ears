package com.dsh.ears.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TranscriptDao {
    @Query("SELECT * FROM transcripts ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<TranscriptEntity>>

    @Query("SELECT * FROM transcripts ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 50): List<TranscriptEntity>

    @Query(
        "SELECT * FROM transcripts WHERE text LIKE '%' || :query || '%' " +
            "ORDER BY timestamp DESC LIMIT :limit"
    )
    fun search(query: String, limit: Int = 200): Flow<List<TranscriptEntity>>

    @Query(
        "SELECT * FROM transcripts WHERE language = :language " +
            "ORDER BY timestamp DESC LIMIT :limit"
    )
    fun observeByLanguage(language: String, limit: Int = 200): Flow<List<TranscriptEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TranscriptEntity)

    @Query("DELETE FROM transcripts WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM transcripts")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM transcripts")
    fun observeCount(): Flow<Int>
}
