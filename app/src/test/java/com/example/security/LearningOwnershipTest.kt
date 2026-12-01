package com.example.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.*
import com.example.learning.ReviewRating
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearningOwnershipTest {
    private lateinit var db: AppDatabase
    private lateinit var manager: SessionManager
    private lateinit var learning: LearningRepository
    private lateinit var review: ReviewRepository
    private val a = AccountPrincipal("11111111-1111-4111-8111-111111111111", "A")
    private val b = AccountPrincipal("22222222-2222-4222-8222-222222222222", "B")
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        manager = SessionManager(); review = ReviewRepository(db, manager) { 1000L }; learning = LearningRepository(db, manager, review)
    }
    @After fun close() { db.close() }
    @Test fun demoAndSkillsAreIndependentAndMixedClassificationRollsBack() = runTest {
        manager.signIn(a); learning.installDemo()
        val qa = db.learningDao().questions(a.id).first()
        manager.signIn(b); learning.installDemo(); learning.installDemo()
        val qb = db.learningDao().questions(b.id).first()
        assertEquals(18, db.learningDao().questions(a.id).size)
        assertEquals(18, db.learningDao().questions(b.id).size)
        assertEquals(3, db.learningDao().skills(b.id).size)
        assertNotEquals(qa.skillId, qb.skillId)
        manager.signIn(a)
        try { learning.classify(listOf(qa.id, qb.id), "X", "Y", 3); fail("Mixed batch accepted") }
        catch (_: DataAccessException) { }
        assertEquals(qa.skillId, db.reviewDao().question(qa.id, a.id)!!.skillId)
        assertEquals(qb.skillId, db.reviewDao().question(qb.id, b.id)!!.skillId)
        assertNull(db.learningDao().findSkill(a.id, "X", "Y"))
    }
    @Test fun privateAnnotationsAndEventsCannotBeAttachedToAnotherOwnersQuestion() = runTest {
        manager.signIn(a); learning.installDemo()
        val q = db.learningDao().questions(a.id).first()
        assertTrue(review.rate(q.id, 1, ReviewRating.GOOD, "same-event"))
        review.annotate(q.id, "A secret", true)
        manager.signIn(b)
        assertFalse(review.rate(q.id, 1, ReviewRating.GOOD, "same-event"))
        try { review.annotate(q.id, "overwrite", false); fail("Cross-account note accepted") } catch (_: DataAccessException) { }
        assertEquals(0, review.summary().questionCount)
        assertTrue(db.reviewDao().allProgress(b.id).isEmpty())
        assertEquals("A secret", db.reviewDao().progress(a.id, q.id)!!.note)
        learning.installDemo()
        val own = db.learningDao().questions(b.id).first()
        assertTrue(review.rate(own.id, 1, ReviewRating.GOOD, "same-event"))
        assertEquals(1, db.reviewDao().progress(b.id, own.id)!!.reviewCount)
    }
    @Test fun answeringCreatesOneAttemptAndReviewAtomicallyWithoutReentrantGate() = runTest {
        manager.signIn(a); learning.installDemo()
        val id = learning.start(5, null, null, null)
        val state = db.learningDao().session(id, a.id)!!
        learning.answer(id, state.currentQuestionId, state.currentVersion, 1, 2, 100)
        learning.answer(id, state.currentQuestionId, state.currentVersion, 1, 2, 100)
        assertEquals(1, db.learningDao().attempts(a.id).size)
        assertEquals(1, db.reviewDao().allProgress(a.id).single().reviewCount)
        manager.signIn(b)
        learning.answer(id, state.currentQuestionId, state.currentVersion, 0, 2, 100)
        learning.finish(id)
        assertTrue(db.learningDao().attempts(b.id).isEmpty())
        assertNull(db.learningDao().session(id, a.id)!!.completedAt)
        try { learning.start(5, db.quizDao().getAllQuizzesFlow(a.id).first().first().id, null, null); fail("Foreign scope accepted") }
        catch (_: DataAccessException) { }
    }
}
