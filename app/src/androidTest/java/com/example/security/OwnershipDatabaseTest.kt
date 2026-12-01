package com.example.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.local.AppDatabase
import com.example.data.local.QuizEntity
import com.example.data.repository.QuizRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OwnershipDatabaseTest {
    @Test fun ownershipSurvivesDatabaseReopenAndRejectsOtherAccount() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "ownership-${UUID.randomUUID()}.db"
        val session = SessionManager()
        val a = AccountPrincipal(UUID.randomUUID().toString(), "A")
        val b = AccountPrincipal(UUID.randomUUID().toString(), "B")
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, filename).build()
        var database = open()
        try {
            session.signIn(a)
            val original = QuizRepository(database, session).insertQuizWithQuestions(
                QuizEntity(title = "Private A", topic = "Test", durationMinutes = 1), emptyList())
            database.close()
            database = open()
            val repository = QuizRepository(database, session)
            session.signIn(b)
            assertNull(repository.getQuizById(original))
            try { repository.deleteQuizById(original); fail("Cross-account delete accepted") }
            catch (_: DataAccessException) { }
            session.signIn(a)
            assertEquals("Private A", repository.getQuizById(original)?.title)
            database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use {
                assertFalse(it.moveToFirst())
            }
        } finally { database.close(); context.deleteDatabase(filename) }
    }
}
