package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.*
import com.example.learning.*
import com.example.security.*

class LearningRepository(private val db: AppDatabase, val sessionManager: SessionManager, private val review: ReviewRepository = ReviewRepository(db, sessionManager)) {
    private val dao = db.learningDao()
    val skills = sessionManager.observe(emptyList<SkillEntity>()) { dao.observeSkills(it) }
    val questions = sessionManager.observe(emptyList<QuestionEntity>()) { dao.observeQuestions(it) }
    val quizzes = sessionManager.observe(emptyList<QuizEntity>()) { db.quizDao().getAllQuizzesFlow(it) }
    val folders = sessionManager.observe(emptyList<FolderEntity>()) { db.folderDao().getAllFoldersFlow(it) }
    fun attempts() = sessionManager.observe(emptyList<QuestionAttemptEntity>()) { dao.observeAttempts(it) }
    fun latestSession() = sessionManager.observe<LearningSessionEntity?>(null) { dao.observeLatestSession(it) }

    companion object { fun userKey(name: String): String { require(name.matches(SessionManager.UUID_PATTERN)); return name } }
    private suspend fun <T> access(lease: OwnerLease = sessionManager.captureOwner(), block: suspend (String) -> T): T =
        sessionManager.withOwnerWrite(lease) { owner -> db.withTransaction { block(owner) } }

    suspend fun classify(ids: List<Long>, subject: String, name: String, difficulty: Int, lease: OwnerLease = sessionManager.captureOwner()) {
        require(ids.isNotEmpty() && subject.isNotBlank() && name.isNotBlank())
        require(difficulty in 1..3)
        access(lease) { user ->
            if (!dao.questions(user).map { it.id }.containsAll(ids)) throw DataAccessException()
            val subjectName = subject.trim()
            val skillName = name.trim()
            dao.insertSkill(SkillEntity(subject = subjectName, name = skillName, ownerId = user))
            val skill = requireNotNull(dao.findSkill(user, subjectName, skillName))
            dao.classify(user, ids, skill.id, difficulty)
        }
    }

    private suspend fun bank(session: LearningSessionEntity): List<QuestionEntity> {
        return dao.scopedQuestions(session.ownerId, session.quizId, session.folderId, session.skillId)
    }

    suspend fun start(count: Int, quizId: Long?, folderId: Long?, skillId: Long?, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { user ->
        require(count in listOf(5, 10, 15))
        if (quizId != null && db.quizDao().getQuizById(quizId, user) == null ||
            folderId != null && db.folderDao().get(folderId, user) == null ||
            skillId != null && dao.skills(user).none { it.id == skillId }) throw DataAccessException()
        val unfinished = dao.unfinished(user)
        check(unfinished == null) { "Hãy tiếp tục hoặc kết thúc phiên đang làm trước." }
        val skills = dao.skills(user)
        val history = dao.attempts(user)
        val initial = LearningSessionEntity(ownerId = user, quizId = quizId, folderId = folderId,
            skillId = skillId, targetCount = count)
        val questions = bank(initial)
        val choice = AdaptiveQuestionSelector.choose(questions, skills, history, emptyList())
            ?: error("Chưa có câu hỏi hợp lệ được gắn kỹ năng trong phạm vi này.")
        val baseline = MasteryCalculator.calculate(skills, questions, history).associate { it.skill.id to it.score }
        dao.insertSession(initial.copy(currentQuestionId = choice.question.id, currentVersion = choice.question.contentVersion,
            reason = choice.reason, baseline = baseline))
    }

    suspend fun answer(sessionId: Long, questionId: Long?, version: Int, option: Int?, confidence: Int?, elapsed: Long, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { user ->
        val session = dao.session(sessionId, user) ?: return@access
        if (session.completedAt != null || session.answered || session.currentQuestionId != questionId || session.currentVersion != version) return@access
        val question = bank(session).find { it.id == session.currentQuestionId }
        check(question != null && question.contentVersion == session.currentVersion) {
            "Câu hỏi đã thay đổi hoặc bị xóa. Bấm bỏ qua để chọn câu khác."
        }
        require(option == null || option in question.options.indices)
        require(option == null || (confidence != null && confidence in 1..3))
        val inserted = dao.insertAttempt(QuestionAttemptEntity(sessionId = session.id, ownerId = user, questionId = question.id,
            contentVersion = question.contentVersion, skillId = requireNotNull(question.skillId), difficulty = question.difficulty,
            correct = option == question.correctOptionIndex, skipped = option == null,
            selectedOption = option, confidence = if (option == null) null else confidence, activeMillis = elapsed.coerceAtLeast(0)))
        if (inserted != -1L && option != null) review.recordAnswerInTransaction(user, question.id,
            question.contentVersion, option, "adaptive:${session.id}:${question.id}")
        dao.updateSession(session.copy(answered = true, selectedOption = option))
    }

    suspend fun next(sessionId: Long, questionId: Long?, version: Int, skip: Boolean = false, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { user ->
        var session = dao.session(sessionId, user) ?: return@access
        if (session.completedAt != null || session.currentQuestionId != questionId || session.currentVersion != version) return@access
        if (!session.answered) {
            if (!skip) return@access
            val question = dao.questions(user).find { it.id == session.currentQuestionId }
            if (question != null) dao.insertAttempt(QuestionAttemptEntity(sessionId = session.id, ownerId = user,
                questionId = question.id, contentVersion = question.contentVersion, skillId = question.skillId ?: 0,
                difficulty = question.difficulty, correct = false, skipped = true))
            session = session.copy(answered = true)
        }
        val history = dao.attempts(user)
        val attempts = history.filter { it.sessionId == session.id }
        val choice = if (attempts.count { !it.skipped } >= session.targetCount) null else
            AdaptiveQuestionSelector.choose(bank(session), dao.skills(user), history, attempts)
        if (choice == null) dao.updateSession(session.copy(completedAt = System.currentTimeMillis(), currentQuestionId = null))
        else dao.updateSession(session.copy(currentQuestionId = choice.question.id, currentVersion = choice.question.contentVersion,
            reason = choice.reason, answered = false, selectedOption = null, accumulatedMillis = 0))
    }

    suspend fun saveElapsed(id: Long, questionId: Long, version: Int, millis: Long, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { user ->
        val session = dao.session(id, user) ?: return@access
        if (session.completedAt == null && !session.answered && session.currentQuestionId == questionId && session.currentVersion == version)
            dao.updateSession(session.copy(accumulatedMillis = maxOf(session.accumulatedMillis, millis)))
    }

    suspend fun finish(id: Long, lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { user ->
        val session = dao.session(id, user) ?: return@access
        if (session.completedAt == null) dao.updateSession(session.copy(completedAt = System.currentTimeMillis(), currentQuestionId = null))
    }

    suspend fun installDemo(lease: OwnerLease = sessionManager.captureOwner()) = access(lease) { owner -> LearningDemo.install(db, owner) }
}
