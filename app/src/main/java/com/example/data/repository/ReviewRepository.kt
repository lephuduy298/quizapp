package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.*
import com.example.learning.*
import com.example.security.*

class ReviewRepository(private val db: AppDatabase, val sessionManager: SessionManager,
    private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val dao = db.reviewDao()
    val questions = sessionManager.observe(emptyList<QuestionEntity>()) { db.learningDao().observeQuestions(it) }
    val quizzes = sessionManager.observe(emptyList<QuizEntity>()) { db.quizDao().getAllQuizzesFlow(it) }
    val skills = sessionManager.observe(emptyList<SkillEntity>()) { db.learningDao().observeSkills(it) }
    fun progress() = sessionManager.observe(emptyList<ReviewProgressEntity>()) { dao.observeProgress(it) }
    private suspend fun <T> access(lease: OwnerLease = sessionManager.captureOwner(), block: suspend (String) -> T): T =
        sessionManager.withOwnerWrite(lease) { owner -> db.withTransaction { block(owner) } }
    suspend fun summary(now: Long = clock()) = access { owner ->
        ReviewSummary.calculate(db.learningDao().questions(owner), dao.allProgress(owner), now)
    }
    suspend fun reminderPlan(now: Long = clock()) = access { owner ->
        ReviewReminderPlan.create(db.learningDao().questions(owner), dao.allProgress(owner), now)
    }
    suspend fun rate(questionId: Long, version: Int, rating: ReviewRating, eventKey: String, lease: OwnerLease = sessionManager.captureOwner()) =
        access(lease) { record(it, questionId, version, rating, eventKey, null) }
    suspend fun recordAnswer(questionId: Long, version: Int, option: Int, eventKey: String, lease: OwnerLease = sessionManager.captureOwner()) =
        access(lease) { recordAnswerInTransaction(it, questionId, version, option, eventKey) }
    internal suspend fun recordAnswerInTransaction(ownerId: String, questionId: Long, version: Int, option: Int, eventKey: String): Boolean {
        val question = dao.question(questionId, ownerId) ?: return false
        if (question.contentVersion != version || option !in question.options.indices || question.correctOptionIndex !in question.options.indices) return false
        return record(ownerId, questionId, version, if (option == question.correctOptionIndex) ReviewRating.GOOD else ReviewRating.AGAIN, eventKey, option)
    }
    private suspend fun record(owner: String, questionId: Long, version: Int, rating: ReviewRating, eventKey: String, option: Int?): Boolean {
        require(eventKey.isNotBlank())
        val question = dao.question(questionId, owner) ?: return false
        if (question.contentVersion != version || question.options.size < 2 || question.correctOptionIndex !in question.options.indices) return false
        val now = clock()
        if (dao.insertEvent(ReviewEventEntity(owner, eventKey, questionId, version, now)) == -1L) {
            val saved = dao.event(owner, eventKey)
            return saved?.questionId == questionId && saved.contentVersion == version
        }
        val original = dao.progress(owner, questionId)?.let { ReviewScheduler.current(it, version, now) }
            ?: ReviewProgressEntity(owner, questionId, version)
        var updated = ReviewScheduler.rate(original, rating, now)
        if (option != null && option != question.correctOptionIndex) updated = updated.copy(
            mistakeCount = original.mistakeCount + 1, lastWrongAt = now, lastSelectedOption = option)
        dao.save(updated)
        return true
    }
    suspend fun annotate(questionId: Long, note: String, favorite: Boolean, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner ->
        require(note.length <= 5000) { "Ghi chú tối đa 5000 ký tự." }
        val question = dao.question(questionId, owner) ?: throw DataAccessException()
        val progress = dao.progress(owner, questionId)?.let { ReviewScheduler.current(it, question.contentVersion, clock()) }
            ?: ReviewProgressEntity(owner, questionId, question.contentVersion)
        dao.save(progress.copy(note = note.trim(), isFavorite = favorite))
    }
    suspend fun saveQuizSession(session: QuizSessionEntity, questions: List<QuestionEntity>, eventPrefix: String,
        lease: OwnerLease = sessionManager.captureOwner()): Long = access(lease) { owner ->
        val stored = db.quizDao().getQuizWithQuestionsById(session.quizId, owner) ?: throw DataAccessException()
        if (session.id != 0L || questions.any { q -> q.quizId != session.quizId || stored.questions.none { it.id == q.id } } ||
            session.answersMap.keys.any { id -> stored.questions.none { it.id == id } }) throw DataAccessException()
        val id = db.quizSessionDao().insertSession(session.copy(ownerId = owner))
        questions.forEach { q -> session.answersMap[q.id]?.let { option -> recordAnswerInTransaction(owner, q.id, q.contentVersion, option, "$eventPrefix:${q.id}") } }
        id
    }
}
