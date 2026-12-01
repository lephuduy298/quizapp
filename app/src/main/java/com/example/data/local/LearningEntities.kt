package com.example.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "skills", indices = [Index(value = ["ownerId", "subject", "name"], unique = true)])
data class SkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subject: String,
    val name: String,
    val ownerId: String = LegacyOwners.SHARED
)

@Entity(tableName = "learning_sessions", indices = [Index("ownerId")])
data class LearningSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ownerId: String,
    val quizId: Long? = null,
    val folderId: Long? = null,
    val skillId: Long? = null,
    val targetCount: Int = 10,
    val startedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val currentQuestionId: Long? = null,
    val currentVersion: Int = 1,
    val reason: String = "",
    val answered: Boolean = false,
    val selectedOption: Int? = null,
    val accumulatedMillis: Long = 0,
    val baseline: Map<Long, Int> = emptyMap()
)

// Snapshots preserve historical results when the question is edited or deleted.
@Entity(tableName = "question_attempts", indices = [Index("ownerId"), Index("sessionId"),
    Index(value = ["sessionId", "questionId"], unique = true)])
data class QuestionAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val ownerId: String,
    val questionId: Long,
    val contentVersion: Int,
    val skillId: Long,
    val difficulty: Int,
    val correct: Boolean,
    val skipped: Boolean = false,
    val selectedOption: Int? = null,
    val confidence: Int? = null,
    val activeMillis: Long = 0,
    val answeredAt: Long = System.currentTimeMillis()
)

@Dao
interface LearningDao {
    @Query("SELECT * FROM skills WHERE ownerId = :ownerId ORDER BY subject, name")
    fun observeSkills(ownerId: String): Flow<List<SkillEntity>>
    @Query("SELECT * FROM skills WHERE ownerId = :ownerId ORDER BY subject, name")
    suspend fun skills(ownerId: String): List<SkillEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSkill(skill: SkillEntity): Long
    @Query("SELECT * FROM skills WHERE ownerId = :ownerId AND subject = :subject AND name = :name LIMIT 1")
    suspend fun findSkill(ownerId: String, subject: String, name: String): SkillEntity?
    @Query("SELECT q.* FROM questions q JOIN quizzes z ON z.id=q.quizId WHERE z.ownerId=:ownerId ORDER BY q.id")
    fun observeQuestions(ownerId: String): Flow<List<QuestionEntity>>
    @Query("SELECT q.* FROM questions q JOIN quizzes z ON z.id=q.quizId WHERE z.ownerId=:ownerId ORDER BY q.id")
    suspend fun questions(ownerId: String): List<QuestionEntity>
    @Query("SELECT q.* FROM questions q INNER JOIN quizzes z ON z.id = q.quizId WHERE z.ownerId = :ownerId AND (:quizId IS NULL OR q.quizId = :quizId) AND (:folderId IS NULL OR z.folderId = :folderId) AND (:skillId IS NULL OR q.skillId = :skillId) ORDER BY q.id")
    suspend fun scopedQuestions(ownerId: String, quizId: Long?, folderId: Long?, skillId: Long?): List<QuestionEntity>
    @Query("SELECT * FROM question_attempts WHERE ownerId = :user ORDER BY answeredAt, id")
    fun observeAttempts(user: String): Flow<List<QuestionAttemptEntity>>
    @Query("SELECT * FROM question_attempts WHERE ownerId = :user ORDER BY answeredAt, id")
    suspend fun attempts(user: String): List<QuestionAttemptEntity>
    @Query("SELECT * FROM learning_sessions WHERE ownerId = :user ORDER BY id DESC LIMIT 1")
    fun observeLatestSession(user: String): Flow<LearningSessionEntity?>
    @Query("SELECT * FROM learning_sessions WHERE id = :id AND ownerId = :user")
    suspend fun session(id: Long, user: String): LearningSessionEntity?
    @Query("SELECT * FROM learning_sessions WHERE ownerId = :user AND completedAt IS NULL ORDER BY id DESC LIMIT 1")
    suspend fun unfinished(user: String): LearningSessionEntity?
    @Insert
    suspend fun insertSession(session: LearningSessionEntity): Long
    @Update
    suspend fun updateSession(session: LearningSessionEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAttempt(attempt: QuestionAttemptEntity): Long
    @Query("UPDATE questions SET skillId = :skillId, difficulty = :difficulty, contentVersion = contentVersion + 1 WHERE id IN (:ids) AND quizId IN (SELECT id FROM quizzes WHERE ownerId=:ownerId)")
    suspend fun classify(ownerId: String, ids: List<Long>, skillId: Long, difficulty: Int)
}
