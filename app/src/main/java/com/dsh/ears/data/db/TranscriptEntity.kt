package com.dsh.ears.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transcripts",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["session_id"]),
    ]
)
data class TranscriptEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    val speaker: String = "system_audio",
    val text: String,
    val language: String,
    val timestamp: Long,
    @ColumnInfo(name = "start_ms")
    val startMs: Long,
    @ColumnInfo(name = "end_ms")
    val endMs: Long,
    @ColumnInfo(name = "engine_id")
    val engineId: String,
    @ColumnInfo(name = "speech_prob")
    val speechProb: Float = 0f,
)
