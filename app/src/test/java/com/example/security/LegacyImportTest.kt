package com.example.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.QuizRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LegacyImportTest {
    private lateinit var db: AppDatabase
    private lateinit var users: UserManager
    private lateinit var importer: LegacyDataMigrator
    private val a = AccountPrincipal("11111111-1111-4111-8111-111111111111", "Alice")
    private val b = AccountPrincipal("22222222-2222-4222-8222-222222222222", "Bob")
    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        users = UserManager.getInstance(context)
        users.prefs.edit().clear().commit()
        users.legacyPrefs.edit().clear().putString("user_pass_old", "old-password").putInt("streak_count_old", 7).commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        importer = LegacyDataMigrator(db, users.sessionManager, users)
    }
    @After fun close() { db.close() }
    private suspend fun seed(): Long {
        val quiz = db.quizDao().insertQuiz(QuizEntity(title = "Shared", topic = "T", durationMinutes = 5))
        val q = db.quizDao().insertQuestion(QuestionEntity(quizId = quiz, text = "Q", options = listOf("A", "B"), correctOptionIndex = 0))
        db.reviewDao().save(ReviewProgressEntity(LegacyOwners.user("old"), q, 1, note = "private old note"))
        db.reviewDao().save(ReviewProgressEntity(LegacyOwners.user("other"), q, 1, note = "other secret"))
        return q
    }
    @Test fun importClonesContentOnceAndOnlyCopiesVerifiedUsersPrivateEvidence() = runTest {
        val sourceId = seed(); users.sessionManager.signIn(a)
        val preview = importer.preview("old", "old-password")
        assertEquals(1, preview.quizCount)
        importer.confirmImport(preview.id); importer.confirmImport(preview.id)
        val repo = QuizRepository(db, users.sessionManager)
        val bank = repo.allQuizzesWithQuestions.first { it.isNotEmpty() }.single()
        assertNotEquals(sourceId, bank.questions.single().id)
        assertEquals("private old note", db.reviewDao().allProgress(a.id).single().note)
        assertFalse(db.reviewDao().allProgress(a.id).toString().contains("other secret"))
        assertNull(users.legacyPrefs.getString("user_pass_old", null))
        assertEquals(7, users.getStreakCount())
        assertEquals("COMPLETE", db.legacyDao().link("old")!!.state)
        assertEquals(1, db.learningDao().questions(LegacyOwners.SHARED).size)
        users.sessionManager.signIn(b)
        assertTrue(repo.allQuizzes.first().isEmpty())
        try { importer.confirmImport(preview.id); fail("B imported A preview") } catch (_: DataAccessException) { }
    }
    @Test fun failedCloneRollsBackMappingAndRetainsLegacyCredential() = runTest {
        seed(); users.sessionManager.signIn(a)
        val preview = importer.preview("old", "old-password")
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_clone BEFORE INSERT ON questions BEGIN SELECT RAISE(ABORT,'test failure'); END")
        try { importer.confirmImport(preview.id); fail("Trigger was ignored") } catch (_: android.database.SQLException) { }
        assertNull(db.legacyDao().link("old"))
        assertTrue(db.quizDao().getAllQuizzesFlow(a.id).first().isEmpty())
        assertTrue(users.verifyLegacy("old", "old-password"))
    }
    @Test fun pendingSettingsCanRecoverWithoutDeletedCredentialAndCannotBeClaimedByB() = runTest {
        users.sessionManager.signIn(a)
        db.legacyDao().saveLink(LegacyAccountLinkEntity("old", a.id, "PENDING_SETTINGS"))
        users.legacyPrefs.edit().remove("user_pass_old").commit()
        users.sessionManager.signIn(b); importer.recover()
        assertEquals("PENDING_SETTINGS", db.legacyDao().link("old")!!.state)
        users.sessionManager.signIn(a); importer.recover()
        assertEquals("COMPLETE", db.legacyDao().link("old")!!.state)
        assertEquals(7, users.getStreakCount())
    }
}
