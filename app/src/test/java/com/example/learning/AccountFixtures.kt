package com.example.learning

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.*
import com.example.security.*
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.drop

/** Test actors represent successful backend authentication; they never exercise local password login. */
object TestAccounts {
    val STUDENT = id("student")
    fun id(name: String): String = if (name.matches(SessionManager.UUID_PATTERN)) name
        else UUID.nameUUIDFromBytes(name.trim().lowercase().toByteArray()).toString()
    fun manager() = UserManager.getInstance(ApplicationProvider.getApplicationContext<Context>())
    fun current() = manager().getCurrentUser() ?: STUDENT
    fun actor(session: SessionManager, name: String) = runBlocking {
        val id = id(name)
        if (session.state.value?.id != id) session.signIn(AccountPrincipal(id, name))
    }
}
fun testSignIn(manager: UserManager, name: String): Boolean {
    TestAccounts.actor(manager.sessionManager, name); return true
}
fun testSignOut(manager: UserManager) = runBlocking { manager.sessionManager.signOut() }
fun testLearning(db: AppDatabase): LearningRepository {
    val session = TestAccounts.manager().sessionManager
    TestAccounts.actor(session, TestAccounts.STUDENT)
    return LearningRepository(db, session)
}
fun testReview(db: AppDatabase, clock: () -> Long = { System.currentTimeMillis() }): ReviewRepository {
    val session = TestAccounts.manager().sessionManager
    TestAccounts.actor(session, TestAccounts.STUDENT)
    return ReviewRepository(db, session, clock)
}
suspend fun LearningDao.questions() = questions(TestAccounts.current())
suspend fun LearningDao.skills() = skills(TestAccounts.current())
suspend fun LearningDao.findSkill(subject: String, name: String) = findSkill(TestAccounts.current(), subject, name)
suspend fun QuizDao.getQuizWithQuestionsById(id: Long) = getQuizWithQuestionsById(id, TestAccounts.current())
suspend fun QuizSessionDao.getSessionById(id: Long) = getSessionById(id, TestAccounts.current())
fun QuizDao.getAllQuizzesFlow() = getAllQuizzesFlow(TestAccounts.current())
fun LearningRepository.attempts(user: String) = attempts().drop(1).also { TestAccounts.actor(sessionManager, user) }
fun LearningRepository.latestSession(user: String) = latestSession().drop(1).also { TestAccounts.actor(sessionManager, user) }
suspend fun LearningRepository.start(user: String, count: Int, quizId: Long?, folderId: Long?, skillId: Long?): Long {
    TestAccounts.actor(sessionManager, user); return start(count, quizId, folderId, skillId)
}
suspend fun LearningRepository.answer(user: String, id: Long, q: Long?, version: Int, option: Int?, confidence: Int?, elapsed: Long) {
    TestAccounts.actor(sessionManager, user); answer(id, q, version, option, confidence, elapsed)
}
suspend fun LearningRepository.next(user: String, id: Long, q: Long?, version: Int, skip: Boolean = false) {
    TestAccounts.actor(sessionManager, user); next(id, q, version, skip)
}
suspend fun LearningRepository.finish(user: String, id: Long) { TestAccounts.actor(sessionManager, user); finish(id) }
suspend fun LearningRepository.saveElapsed(user: String, id: Long, q: Long, version: Int, millis: Long) {
    TestAccounts.actor(sessionManager, user); saveElapsed(id, q, version, millis)
}
fun ReviewRepository.progress(user: String) = progress().drop(1).also { TestAccounts.actor(sessionManager, user) }
suspend fun ReviewRepository.summary(user: String, now: Long? = null): ReviewSummary {
    TestAccounts.actor(sessionManager, user); return if (now == null) summary() else summary(now)
}
suspend fun ReviewRepository.rate(user: String, q: Long, version: Int, rating: ReviewRating, event: String): Boolean {
    TestAccounts.actor(sessionManager, user); return rate(q, version, rating, event)
}
suspend fun ReviewRepository.recordAnswer(user: String, q: Long, version: Int, option: Int, event: String): Boolean {
    TestAccounts.actor(sessionManager, user); return recordAnswer(q, version, option, event)
}
suspend fun ReviewRepository.annotate(user: String, q: Long, note: String, favorite: Boolean) {
    TestAccounts.actor(sessionManager, user); annotate(q, note, favorite)
}
suspend fun ReviewRepository.saveQuizSession(user: String, value: QuizSessionEntity, questions: List<QuestionEntity>, eventPrefix: String): Long {
    TestAccounts.actor(sessionManager, user); return saveQuizSession(value, questions, eventPrefix)
}
