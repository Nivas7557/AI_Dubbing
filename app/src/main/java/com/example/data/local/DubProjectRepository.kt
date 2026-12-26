// File: DubProjectRepository.kt
// Purpose: Thin repository abstraction wrapping DubDao so ViewModels do not depend
// directly on Room queries and updatedAt timestamps stay consistent on every edit.
package com.example.data.local

import kotlinx.coroutines.flow.Flow

// Coordinates local persistence for dubbing projects and dialogue segments.
class DubProjectRepository(private val dao: DubDao) {
    // Live stream of all projects sorted by most recent modification.
    val allProjects: Flow<List<DubProjectEntity>> = dao.observeAllProjects()

    // Live stream of a single project row.
    fun observeProject(projectId: Long): Flow<DubProjectEntity?> = dao.observeProject(projectId)

    // Live stream of dialogue cues belonging to a project.
    fun observeSegments(projectId: Long): Flow<List<DialogueSegmentEntity>> =
        dao.observeSegmentsForProject(projectId)

    // One-shot project lookup for background pipeline tasks.
    suspend fun getProject(projectId: Long): DubProjectEntity? = dao.getProjectById(projectId)

    // One-shot dialogue cue list lookup for synthesis or batch edits.
    suspend fun getSegments(projectId: Long): List<DialogueSegmentEntity> =
        dao.getSegmentsForProject(projectId)

    // Inserts a new project and returns its database ID.
    suspend fun createProject(project: DubProjectEntity): Long = dao.insertProject(project)

    // Persists project changes while refreshing the updatedAt timestamp.
    suspend fun updateProject(project: DubProjectEntity) {
        dao.updateProject(project.copy(updatedAt = System.currentTimeMillis()))
    }

    // Deletes a project and cascades deletion to its child cues.
    suspend fun deleteProject(projectId: Long) = dao.deleteProjectById(projectId)

    // Atomically overwrites all dialogue cues for a project.
    suspend fun replaceSegments(projectId: Long, segments: List<DialogueSegmentEntity>) {
        dao.replaceSegmentsForProject(projectId, segments)
    }

    // Updates a single dialogue cue row.
    suspend fun updateSegment(segment: DialogueSegmentEntity) = dao.updateSegment(segment)
}
