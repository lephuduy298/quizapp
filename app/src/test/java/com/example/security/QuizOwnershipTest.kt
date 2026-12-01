package com.example.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QuizOwnershipTest {
    private lateinit var db: AppDatabase
    private lateinit var session: SessionManager
    private lateinit var repo: QuizRepository
    private val a = AccountPrincipal("11111111-1111-4111-8111-111111111111", "Alice")
    private val b = AccountPrincipal("22222222-2222-4222-8222-222222222222", "Bob")
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        session = SessionManager()
        repo = QuizRepository(db, session)
    }
    @After fun close() { db.close() }
    private suspend fun create(title: String): Long = repo.insertQuizWithQuestions(
        QuizEntity(title = title, topic = "Test", durationMinutes = 5),
        listOf(QuestionEntity(quizId = 0, text = "Question", options = listOf("A", "B"), correctOptionIndex = 0)))
    @Test fun directIdsAndMutationsCannotAccessAnotherOwner() = runTest {
        session.signIn(a); val aId = create("A")
        session.signIn(b); val bId = create("B")
        val bQuestion = repo.getQuizWithQuestionsById(bId)!!.questions.single()
        val bFolder = repo.insertFolder(FolderEntity(name = "B folder"))
        session.signIn(a)
        assertNull(repo.getQuizById(bId))
        assertEquals(listOf("A"), repo.allQuizzes.first { it.isNotEmpty() }.map { it.title })
        for (write in listOf<suspend () -> Unit>(
            { repo.deleteQuizById(bId) }, { repo.deleteQuestion(bQuestion) },
            { repo.updateQuestion(bQuestion.copy(quizId = aId, text = "forged")) },
            { repo.updateQuizFolder(aId, bFolder) }, { repo.deleteFolderById(bFolder) })) {
            try { write(); fail("Cross-account mutation accepted") } catch (_: DataAccessException) { }
        }
        session.signIn(b)
        assertEquals("B", repo.getQuizById(bId)!!.title)
        assertEquals("Question", repo.getQuizWithQuestionsById(bId)!!.questions.single().text)
    }
    @Test fun delayedOwnerLeaseCannotSaveUnderTheNewAccount() = runTest {
        session.signIn(a); val lease = session.captureOwner()
        session.signIn(b)
        try {
            repo.insertQuizWithQuestions(QuizEntity(title = "late", topic = "T", durationMinutes = 1), emptyList(), lease)
            fail("Old request accepted")
        } catch (_: DataAccessException) { }
        assertTrue(repo.allQuizzes.first().isEmpty())
    }
    @Test fun deletingFolderOnlyUnassignsItsOwnersQuizzes() = runTest {
        session.signIn(a)
        val folder = repo.insertFolder(FolderEntity(name = "folder"))
        val id = create("A"); repo.updateQuizFolder(id, folder)
        repo.deleteFolderById(folder)
        assertNull(repo.getQuizById(id)!!.folderId)
    }
}
