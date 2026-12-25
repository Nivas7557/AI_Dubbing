package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DubDao {
    @Query("SELECT * FROM dub_projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<DubProjectEntity>>

    @Query("SELECT * FROM dub_projects WHERE id = :projectId")
    fun observeProject(projectId: Long): Flow<DubProjectEntity?>

    @Query("SELECT * FROM dub_projects WHERE id = :projectId")
    suspend fun getProjectById(projectId: Long): DubProjectEntity?

    @Query("SELECT * FROM dialogue_segments WHERE projectId = :projectId ORDER BY orderIndex ASC, startMs ASC")
    fun observeSegmentsForProject(projectId: Long): Flow<List<DialogueSegmentEntity>>

    @Query("SELECT * FROM dialogue_segments WHERE projectId = :projectId ORDER BY orderIndex ASC, startMs ASC")
    suspend fun getSegmentsForProject(projectId: Long): List<DialogueSegmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: DubProjectEntity): Long

    @Update
    suspend fun updateProject(project: DubProjectEntity)

    @Query("DELETE FROM dub_projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegments(segments: List<DialogueSegmentEntity>)

    @Update
    suspend fun updateSegment(segment: DialogueSegmentEntity)

    @Query("DELETE FROM dialogue_segments WHERE projectId = :projectId")
    suspend fun deleteSegmentsForProject(projectId: Long)

    @Transaction
    suspend fun replaceSegmentsForProject(projectId: Long, segments: List<DialogueSegmentEntity>) {
        deleteSegmentsForProject(projectId)
        insertSegments(segments)
    }
}
