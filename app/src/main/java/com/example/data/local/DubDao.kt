// File: DubDao.kt
// Purpose: Room Data Access Object defining SQL queries and transactions
// for reading, inserting, updating, and deleting dubbing projects and dialogue cues.
package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

// Room DAO exposing reactive Flow streams and suspend CRUD helpers.
@Dao
interface DubDao {
    // Streams all projects sorted by most recently updated first.
    @Query("SELECT * FROM dub_projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<DubProjectEntity>>

    // Streams real-time updates for a single project row.
    @Query("SELECT * FROM dub_projects WHERE id = :projectId")
    fun observeProject(projectId: Long): Flow<DubProjectEntity?>

    // Fetches a one-shot snapshot of a project by ID (or null if missing).
    @Query("SELECT * FROM dub_projects WHERE id = :projectId")
    suspend fun getProjectById(projectId: Long): DubProjectEntity?

    // Streams all dialogue cues for a project ordered chronologically.
    @Query("SELECT * FROM dialogue_segments WHERE projectId = :projectId ORDER BY orderIndex ASC, startMs ASC")
    fun observeSegmentsForProject(projectId: Long): Flow<List<DialogueSegmentEntity>>

    // Fetches a one-shot list of dialogue cues for synthesis or batch updates.
    @Query("SELECT * FROM dialogue_segments WHERE projectId = :projectId ORDER BY orderIndex ASC, startMs ASC")
    suspend fun getSegmentsForProject(projectId: Long): List<DialogueSegmentEntity>

    // Inserts a new project (or replaces on ID conflict) and returns its generated ID.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: DubProjectEntity): Long

    // Updates an existing project row in place.
    @Update
    suspend fun updateProject(project: DubProjectEntity)

    // Deletes a project; foreign key CASCADE also deletes its dialogue cues.
    @Query("DELETE FROM dub_projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: Long)

    // Inserts or replaces a batch of dialogue cue rows.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegments(segments: List<DialogueSegmentEntity>)

    // Updates a single dialogue cue row after inline edit or curve save.
    @Update
    suspend fun updateSegment(segment: DialogueSegmentEntity)

    // Removes all existing dialogue cues belonging to a project.
    @Query("DELETE FROM dialogue_segments WHERE projectId = :projectId")
    suspend fun deleteSegmentsForProject(projectId: Long)

    // Atomically replaces all cues for a project inside one SQLite transaction.
    @Transaction
    suspend fun replaceSegmentsForProject(projectId: Long, segments: List<DialogueSegmentEntity>) {
        deleteSegmentsForProject(projectId)
        insertSegments(segments)
    }
}
