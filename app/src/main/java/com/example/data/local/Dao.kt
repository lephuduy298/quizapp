package com.example.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

// Wrapper class to retrieve a complete quiz with all its questions easily
data class QuizWithQuestions(
    @Embedded val quiz: QuizEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "quizId"
    )
    val questions: List<QuestionEntity>
)

@Dao
interface QuizDao {
    @Query("SELECT * FROM quizzes WHERE ownerId=:ownerId ORDER BY createdAt DESC")
    fun getAllQuizzesFlow(ownerId: String): Flow<List<QuizEntity>>

    @Query("SELECT * FROM quizzes WHERE id = :quizId AND ownerId=:ownerId LIMIT 1")
    suspend fun getQuizById(quizId: Long, ownerId: String): QuizEntity?

    @Transaction
    @Query("SELECT * FROM quizzes WHERE id = :quizId AND ownerId=:ownerId LIMIT 1")
    suspend fun getQuizWithQuestionsById(quizId: Long, ownerId: String): QuizWithQuestions?

    @Transaction
    @Query("SELECT * FROM quizzes WHERE ownerId=:ownerId ORDER BY createdAt DESC")
    fun getAllQuizzesWithQuestionsFlow(ownerId: String): Flow<List<QuizWithQuestions>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQuiz(quiz: QuizEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQuestions(questions: List<QuestionEntity>)

    @Transaction
    suspend fun insertQuizWithQuestions(quiz: QuizEntity, questions: List<QuestionEntity>): Long {
        val quizId = insertQuiz(quiz)
        val questionsWithQuizId = questions.map { it.copy(quizId = quizId) }
        insertQuestions(questionsWithQuizId)
        return quizId
    }

    @Insert
    suspend fun insertQuestion(question: QuestionEntity): Long

    @Update
    suspend fun updateQuiz(quiz: QuizEntity)

    @Update
    suspend fun updateQuestion(question: QuestionEntity)

    @Delete
    suspend fun deleteQuestion(question: QuestionEntity)

    @Delete
    suspend fun deleteQuiz(quiz: QuizEntity)

    @Query("DELETE FROM quizzes WHERE id = :quizId AND ownerId=:ownerId")
    suspend fun deleteQuizById(quizId: Long, ownerId: String)
}

@Dao
interface QuizSessionDao {
    @Query("SELECT * FROM quiz_sessions WHERE ownerId=:ownerId ORDER BY endTime DESC")
    fun getAllSessionsFlow(ownerId: String): Flow<List<QuizSessionEntity>>

    @Query("SELECT * FROM quiz_sessions WHERE quizId = :quizId AND ownerId=:ownerId ORDER BY endTime DESC")
    fun getSessionsForQuizFlow(quizId: Long, ownerId: String): Flow<List<QuizSessionEntity>>

    @Query("SELECT * FROM quiz_sessions WHERE id = :sessionId AND ownerId=:ownerId LIMIT 1")
    suspend fun getSessionById(sessionId: Long, ownerId: String): QuizSessionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSession(session: QuizSessionEntity): Long

    @Query("DELETE FROM quiz_sessions WHERE id = :sessionId AND ownerId=:ownerId")
    suspend fun deleteSessionById(sessionId: Long, ownerId: String)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders WHERE id=:id AND ownerId=:ownerId")
    suspend fun get(id: Long, ownerId: String): FolderEntity?
    @Query("UPDATE quizzes SET folderId=NULL WHERE folderId=:id AND ownerId=:ownerId")
    suspend fun unassign(id: Long, ownerId: String)

    @Query("SELECT * FROM folders WHERE ownerId=:ownerId ORDER BY name ASC")
    fun getAllFoldersFlow(ownerId: String): Flow<List<FolderEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFolder(folder: FolderEntity): Long

    @Update
    suspend fun updateFolder(folder: FolderEntity)

    @Delete
    suspend fun deleteFolder(folder: FolderEntity)

    @Query("DELETE FROM folders WHERE id = :folderId AND ownerId=:ownerId")
    suspend fun deleteFolderById(folderId: Long, ownerId: String)
}
