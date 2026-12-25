package com.example.data.local

import kotlinx.coroutines.flow.Flow

class DubProjectRepository(private val dao: DubDao) {
    val allProjects: Flow<List<DubProjectEntity>> = dao.observeAllProjects()

    fun observeProject(projectId: Long): Flow<DubProjectEntity?> = dao.observeProject(projectId)

    fun observeSegments(projectId: Long): Flow<List<DialogueSegmentEntity>> =
        dao.observeSegmentsForProject(projectId)

    suspend fun getProject(projectId: Long): DubProjectEntity? = dao.getProjectById(projectId)

    suspend fun getSegments(projectId: Long): List<DialogueSegmentEntity> =
        dao.getSegmentsForProject(projectId)

    suspend fun createProject(project: DubProjectEntity): Long = dao.insertProject(project)

    suspend fun updateProject(project: DubProjectEntity) {
        dao.updateProject(project.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteProject(projectId: Long) = dao.deleteProjectById(projectId)

    suspend fun replaceSegments(projectId: Long, segments: List<DialogueSegmentEntity>) {
        dao.replaceSegmentsForProject(projectId, segments)
    }

    suspend fun updateSegment(segment: DialogueSegmentEntity) = dao.updateSegment(segment)
}
