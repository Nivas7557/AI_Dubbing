package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.DubEngineMode
import com.example.domain.model.EmotionTag
import com.example.domain.model.ProjectStatus

@Entity(tableName = "dub_projects")
data class DubProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val videoUri: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Float,
    val sourceLanguage: String = "Auto-Detect",
    val targetLanguageCode: String = "en",
    val engineMode: String = DubEngineMode.ON_DEVICE_GEMINI.name,
    val status: String = ProjectStatus.DRAFT.name,
    val detectedPitchHz: Float = 135f,
    val voiceProfileSummary: String = "",
    val dubbedAudioPath: String? = null,
    val colabResultVideoPath: String? = null,
    val exportedMp4Path: String? = null,
    val pitchShift: Float = 1.0f,
    val throatDepth: Float = 0.0f,
    val bgmBalance: Float = 0.35f,
    val lipOffsetMs: Int = 0,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "dialogue_segments",
    foreignKeys = [
        ForeignKey(
            entity = DubProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class DialogueSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val speakerId: String = "Speaker 1",
    val originalText: String,
    val dubbedText: String,
    val syllableCount: Int,
    val emotion: String = EmotionTag.NEUTRAL.name,
    val pitchScale: Float = 1.0f,
    val speakingRate: Float = 1.0f,
    val pauseBeforeMs: Int = 0,
    val energyLevel: Float = 0.7f,
    val inflectionCurveJson: String = ""
)
