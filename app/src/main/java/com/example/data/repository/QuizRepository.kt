package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.*
import com.example.security.*
import kotlinx.coroutines.flow.Flow

class QuizRepository(private val db: AppDatabase, val sessionManager: SessionManager) {
    private val quizDao = db.quizDao()
    private val folderDao = db.folderDao()
    private val history = db.quizSessionDao()
    val allFolders = sessionManager.observe(emptyList<FolderEntity>()) { folderDao.getAllFoldersFlow(it) }
    val allQuizzes = sessionManager.observe(emptyList<QuizEntity>()) { quizDao.getAllQuizzesFlow(it) }
    val allQuizzesWithQuestions = sessionManager.observe(emptyList<QuizWithQuestions>()) { quizDao.getAllQuizzesWithQuestionsFlow(it) }
    val allSessions = sessionManager.observe(emptyList<QuizSessionEntity>()) { history.getAllSessionsFlow(it) }

    private suspend fun <T> access(lease: OwnerLease = sessionManager.captureOwner(), block: suspend (String) -> T): T =
        sessionManager.withOwnerWrite(lease) { owner -> db.withTransaction { block(owner) } }
    private suspend fun quiz(id: Long, owner: String) = quizDao.getQuizById(id, owner) ?: throw DataAccessException()
    private suspend fun folder(id: Long, owner: String) = folderDao.get(id, owner) ?: throw DataAccessException()
    private suspend fun validateQuestions(questions: List<QuestionEntity>, owner: String) {
        val skills = db.learningDao().skills(owner).map { it.id }.toSet()
        if (questions.any { it.id != 0L || (it.skillId != null && it.skillId !in skills) }) throw DataAccessException()
    }
    suspend fun insertFolder(folder: FolderEntity, lease: OwnerLease = sessionManager.captureOwner()): Long = access(lease) { owner ->
        if (folder.id != 0L) throw DataAccessException()
        folderDao.insertFolder(folder.copy(ownerId = owner))
    }
    suspend fun updateFolder(value: FolderEntity, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        folderDao.updateFolder(folder(value.id, owner).copy(name = value.name))
    }
    suspend fun deleteFolder(value: FolderEntity, lease: OwnerLease = sessionManager.captureOwner()) = deleteFolderById(value.id, lease)
    suspend fun deleteFolderById(id: Long, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        folder(id, owner); folderDao.unassign(id, owner); folderDao.deleteFolderById(id, owner)
    }
    suspend fun updateQuizFolder(quizId: Long, folderId: Long?, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        val original = quiz(quizId, owner)
        folderId?.let { folder(it, owner) }
        quizDao.updateQuiz(original.copy(folderId = folderId))
    }
    suspend fun getQuizById(id: Long, lease: OwnerLease = sessionManager.captureOwner()): QuizEntity? = access(lease) { quizDao.getQuizById(id, it) }
    suspend fun getQuizWithQuestionsById(id: Long, lease: OwnerLease = sessionManager.captureOwner()): QuizWithQuestions? = access(lease) { quizDao.getQuizWithQuestionsById(id, it) }
    suspend fun insertQuizWithQuestions(quiz: QuizEntity, questions: List<QuestionEntity>, lease: OwnerLease = sessionManager.captureOwner()): Long = access(lease) { owner ->
        if (quiz.id != 0L) throw DataAccessException()
        quiz.folderId?.let { folder(it, owner) }
        validateQuestions(questions, owner)
        quizDao.insertQuizWithQuestions(quiz.copy(ownerId = owner), questions)
    }
    suspend fun addQuestion(question: QuestionEntity, lease: OwnerLease = sessionManager.captureOwner()): Long = access(lease) { owner ->
        quiz(question.quizId, owner); validateQuestions(listOf(question), owner)
        quizDao.insertQuestion(question)
    }
    suspend fun addQuestions(questions: List<QuestionEntity>, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        questions.map { it.quizId }.distinct().forEach { quiz(it, owner) }
        validateQuestions(questions, owner)
        quizDao.insertQuestions(questions)
    }
    suspend fun updateQuestion(question: QuestionEntity, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        val original = db.reviewDao().question(question.id, owner) ?: throw DataAccessException()
        if (original.quizId != question.quizId) throw DataAccessException()
        quizDao.updateQuestion(original.copy(text = question.text, options = question.options,
            correctOptionIndex = question.correctOptionIndex, contentVersion = original.contentVersion + 1))
    }
    suspend fun deleteQuestion(question: QuestionEntity, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        val original = db.reviewDao().question(question.id, owner) ?: throw DataAccessException()
        quizDao.deleteQuestion(original)
    }
    suspend fun deleteQuizById(id: Long, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner -> quiz(id, owner); quizDao.deleteQuizById(id, owner) }
    suspend fun deleteQuiz(value: QuizEntity, lease: OwnerLease = sessionManager.captureOwner()) = deleteQuizById(value.id, lease)
    fun getSessionsForQuiz(quizId: Long): Flow<List<QuizSessionEntity>> = sessionManager.observe(emptyList()) { history.getSessionsForQuizFlow(quizId, it) }
    suspend fun getSessionById(id: Long, lease: OwnerLease = sessionManager.captureOwner()): QuizSessionEntity? = access(lease) { history.getSessionById(id, it) }
    suspend fun insertSession(value: QuizSessionEntity, lease: OwnerLease = sessionManager.captureOwner()): Long = access(lease) { owner ->
        quiz(value.quizId, owner)
        if (value.id != 0L) throw DataAccessException()
        history.insertSession(value.copy(ownerId = owner))
    }
    suspend fun deleteSessionById(id: Long, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        history.getSessionById(id, owner) ?: throw DataAccessException()
        history.deleteSessionById(id, owner)
    }
}
