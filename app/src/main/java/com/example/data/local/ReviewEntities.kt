package com.example.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "review_progress", primaryKeys = ["ownerId", "questionId"],
    foreignKeys = [ForeignKey(entity = QuestionEntity::class, parentColumns = ["id"],
        childColumns = ["questionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("questionId"), Index(value = ["ownerId", "nextReviewAt"])])
data class ReviewProgressEntity(
    val ownerId: String,
    val questionId: Long,
    val contentVersion: Int,
    val stage: Int = 0,
    val nextReviewAt: Long? = null,
    val lastReviewedAt: Long? = null,
    val reviewCount: Int = 0,
    val mistakeCount: Int = 0,
    val lastWrongAt: Long? = null,
    val lastSelectedOption: Int? = null,
    val note: String = "",
    val isFavorite: Boolean = false
)

// A durable idempotency key prevents a restored UI or repeated submission from grading twice.
@Entity(tableName = "review_events", primaryKeys = ["ownerId", "eventKey"],
    foreignKeys = [ForeignKey(entity = QuestionEntity::class, parentColumns = ["id"],
        childColumns = ["questionId"], onDelete = ForeignKey.CASCADE)], indices = [Index("questionId")])
data class ReviewEventEntity(val ownerId: String, val eventKey: String, val questionId: Long,
    val contentVersion: Int, val createdAt: Long)

@Dao
interface ReviewDao {
    @Query("SELECT * FROM review_progress WHERE ownerId = :user")
    suspend fun allProgress(user: String): List<ReviewProgressEntity>
    @Query("SELECT * FROM review_progress WHERE ownerId = :user")
    fun observeProgress(user: String): Flow<List<ReviewProgressEntity>>
    @Query("SELECT * FROM review_progress WHERE ownerId = :user AND questionId = :questionId")
    suspend fun progress(user: String, questionId: Long): ReviewProgressEntity?
    @Upsert suspend fun save(progress: ReviewProgressEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvent(event: ReviewEventEntity): Long
    @Query("SELECT * FROM review_events WHERE ownerId = :user AND eventKey = :eventKey")
    suspend fun event(user: String, eventKey: String): ReviewEventEntity?
    @Query("SELECT q.* FROM questions q JOIN quizzes z ON z.id=q.quizId WHERE q.id = :id AND z.ownerId=:ownerId")
    suspend fun question(id: Long, ownerId: String): QuestionEntity?
}
